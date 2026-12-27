#!/usr/bin/env python3
"""
Offline map pack for the phone (OpenStreetMap data, ODbL: "© OpenStreetMap contributors").

Reads an OSM extract (.osm.pbf or .osm) and writes a pack the app downloads once and reads cell by cell:

  <out>/manifest.json   what to download (parts, sizes, bbox, build date)
  <out>/index.txt       one line per cell: "<latCell> <lonCell> <part> <offset> <length>"
  <out>/part<N>.bin     concatenated raw-DEFLATE cell blobs (each part < 90 MB so GitHub can serve it)
  <out>/MAP-LICENSE.txt ODbL notice (Contains information from OpenStreetMap... ODbL 1.0 + link)

A cell is 0.01° × 0.01° (~1.1 km). Each cell holds every road / area touching it (full geometry, so a road
crossing cells is repeated; the app merges cells by OSM id and node position). Cell text format (UTF-8):

  W <id> <highway> <oneway -1|0|1> <maxspeed> <roundabout 0|1> <name>|<lat>,<lon> <dlat>,<dlon> ...
  A <id> <kind 0 building|1 park|2 water|3 pedestrian square|4 car park|5 residential|6 commercial|7 industrial|8 school/hospital|9 wood> <lat>,<lon> <dlat>,<dlon> ...
  R <id> <kind 0 rail|1 light rail/metro> <layer> <lat>,<lon> <dlat>,<dlon> ...   (railway lines, drawn only)
  L <id> <kind 2 river/canal|3 stream/drain/ditch> 0 <lat>,<lon> <dlat>,<dlon> ...   (waterway lines, drawn only)
Area kinds: 0 building, 1 park, 2 water, 3 pedestrian square, 4 car park, 5 residential, 6 commercial,
7 industrial, 8 school/hospital, 9 wood, 10 grass/meadow, 11 sports pitch, 12 cemetery, 13 scrub.

Areas come from closed ways and from multipolygon relations (outer rings; id "r<relation>_<ring>"). Big areas
(more than a few cells) are clipped to each cell, so a lake or a large park doesn't repeat its whole outline
in hundreds of cells.

Coordinates are integers in 1e-6 degrees; after the first point, deltas to the previous point.
--raw writes uncompressed blobs (for the desktop simulator).
"""
import argparse, json, math, os, sys, time, zlib
import osmium

DRIVABLE = {"motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "living_street",
            "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link"}
MINOR = {"service", "track", "pedestrian", "footway", "path", "steps", "cycleway"}
PARK_LEISURE = {"park", "garden", "pitch", "playground", "golf_course"}
PARK_LANDUSE = {"grass", "recreation_ground", "cemetery", "forest", "meadow"}
RAIL = {"rail": 0, "light_rail": 1, "subway": 1, "monorail": 1}
WATERWAY = {"river": 2, "canal": 2, "stream": 3, "drain": 3, "ditch": 3}
CELL = 0.01
BIG_AREA_CELLS = 4
PART_MAX = 90 * 1024 * 1024


def clean(s):
    return (s or "").replace("|", "/").replace("\n", " ").replace("\r", " ").strip()


def road_token(hw, t):
    """highway, or highway/lanes/flags (b = bridge, t = tunnel, then the layer), e.g. primary/5/b1.
    Same as Way.token in navcore RoadNetwork.kt."""
    try:
        lanes = max(0, min(12, int((t.get("lanes") or "0").split(";")[0].strip())))
    except ValueError:
        lanes = 0
    try:
        layer = max(-5, min(5, int((t.get("layer") or "0").strip())))
    except ValueError:
        layer = 0
    b = t.get("bridge") not in (None, "no")
    tu = t.get("tunnel") not in (None, "no", "building_passage")
    if not lanes and not layer and not b and not tu:
        return hw
    return "%s/%d/%s%s%s" % (hw, lanes, "b" if b else "", "t" if tu else "", str(layer) if layer else "")


def maxspeed(v):
    try:
        return int((v or "0").split(" ")[0])
    except ValueError:
        return 0


def clip_ring(pts, s, w, n, e):
    """Sutherland-Hodgman clip of a closed ring [(lat, lon) ints] to the box (ints). Returns the clipped ring."""
    def clip(poly, inside, cut):
        out = []
        for i in range(len(poly)):
            a, b = poly[i - 1], poly[i]
            ia, ib = inside(a), inside(b)
            if ib:
                if not ia:
                    out.append(cut(a, b))
                out.append(b)
            elif ia:
                out.append(cut(a, b))
        return out

    def at_lat(v):
        return lambda a, b: (v, int(round(a[1] + (b[1] - a[1]) * (v - a[0]) / ((b[0] - a[0]) or 1))))

    def at_lon(v):
        return lambda a, b: (int(round(a[0] + (b[0] - a[0]) * (v - a[1]) / ((b[1] - a[1]) or 1))), v)

    poly = pts[:-1] if pts[0] == pts[-1] else list(pts)
    for inside, cut in ((lambda p: p[0] >= s, at_lat(s)), (lambda p: p[0] <= n, at_lat(n)),
                        (lambda p: p[1] >= w, at_lon(w)), (lambda p: p[1] <= e, at_lon(e))):
        if not poly:
            break
        poly = clip(poly, inside, cut)
    return poly


def ring_area_m2(pts):
    lat0 = math.radians(pts[0][0] / 1e6)
    k = 111320.0 / 1e6
    a = 0.0
    for i in range(len(pts) - 1):
        x1, y1 = pts[i][1] * k * math.cos(lat0), pts[i][0] * k
        x2, y2 = pts[i + 1][1] * k * math.cos(lat0), pts[i + 1][0] * k
        a += x1 * y2 - x2 * y1
    return abs(a) / 2


def area_kind(t):
    if "building" in t:
        return 0
    if t.get("natural") == "water" or t.get("waterway") == "riverbank":
        return 2
    if t.get("natural") == "wood" or t.get("landuse") == "forest":
        return 9
    if t.get("leisure") in ("pitch", "track"):
        return 11
    if t.get("landuse") == "cemetery":
        return 12
    if t.get("natural") == "scrub":
        return 13
    if t.get("landuse") in ("grass", "meadow", "village_green") or t.get("natural") == "grassland":
        return 10
    if t.get("leisure") in PARK_LEISURE or t.get("landuse") in PARK_LANDUSE:
        return 1
    if (t.get("highway") == "pedestrian" and t.get("area") == "yes") or t.get("place") == "square":
        return 3
    if t.get("amenity") == "parking" and t.get("parking") in (None, "surface"):
        return 4
    lu = t.get("landuse")
    if lu == "residential":
        return 5
    if lu in ("commercial", "retail"):
        return 6
    if lu == "industrial":
        return 7
    if t.get("amenity") in ("university", "college", "school", "hospital") or lu == "education":
        return 8
    return None


class Collect(osmium.SimpleHandler):
    def __init__(self, bbox):
        super().__init__()
        self.bbox = bbox
        self.cells = {}          # (latCell, lonCell) -> list of lines
        self.stats = {"roads": 0, "areas": 0, "skipped_small": 0}

    def add_area(self, aid, kind, pts):
        """An area line in every cell it touches; big ones clipped to each cell (a little margin)."""
        lats = [p[0] for p in pts]; lons = [p[1] for p in pts]
        a0, a1 = math.floor(min(lats) / 1e6 / CELL), math.floor(max(lats) / 1e6 / CELL)
        b0, b1 = math.floor(min(lons) / 1e6 / CELL), math.floor(max(lons) / 1e6 / CELL)
        if (a1 - a0 + 1) * (b1 - b0 + 1) <= BIG_AREA_CELLS:
            self.add("A %s %d %s" % (aid, kind, self.coords(pts[:-1] if pts[0] == pts[-1] else pts)), pts, True)
            return
        s, w, n, e = self.bbox
        m = int(CELL * 1e6 * 0.02)
        for a in range(a0, a1 + 1):
            for b in range(b0, b1 + 1):
                cs, cw = int(a * CELL * 1e6), int(b * CELL * 1e6)
                if cs / 1e6 > n or (cs / 1e6 + CELL) < s or cw / 1e6 > e or (cw / 1e6 + CELL) < w:
                    continue
                ring = clip_ring(pts, cs - m, cw - m, cs + int(CELL * 1e6) + m, cw + int(CELL * 1e6) + m)
                if len(ring) < 3:
                    continue
                self.cells.setdefault((a, b), []).append("A %s_%d_%d %d %s" % (aid, a, b, kind, self.coords(ring)))

    def add(self, line, pts, area):
        s, w, n, e = self.bbox
        lats = [p[0] / 1e6 for p in pts]; lons = [p[1] / 1e6 for p in pts]
        if max(lats) < s or min(lats) > n or max(lons) < w or min(lons) > e:
            return
        keys = set()
        if area:
            for a in range(math.floor(min(lats) / CELL), math.floor(max(lats) / CELL) + 1):
                for b in range(math.floor(min(lons) / CELL), math.floor(max(lons) / CELL) + 1):
                    keys.add((a, b))
        else:
            # Sample along each segment so a long straight segment still lands in every cell it crosses.
            for i in range(len(pts)):
                la, lo = lats[i], lons[i]
                keys.add((math.floor(la / CELL), math.floor(lo / CELL)))
                if i + 1 < len(pts):
                    steps = int(max(abs(lats[i + 1] - la), abs(lons[i + 1] - lo)) / (CELL / 4))
                    for k in range(1, steps + 1):
                        f = k / (steps + 1)
                        keys.add((math.floor((la + (lats[i + 1] - la) * f) / CELL), math.floor((lo + (lons[i + 1] - lo) * f) / CELL)))
        for k in keys:
            self.cells.setdefault(k, []).append(line)

    @staticmethod
    def coords(pts):
        out = ["%d,%d" % pts[0]]
        for i in range(1, len(pts)):
            out.append("%d,%d" % (pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]))
        return " ".join(out)

    def way(self, w):
        t = w.tags
        hw = t.get("highway")
        try:
            pts = [(int(round(nd.location.lat * 1e6)), int(round(nd.location.lon * 1e6))) for nd in w.nodes]
        except osmium.InvalidLocationError:
            return
        if len(pts) < 2:
            return
        rk = RAIL.get(t.get("railway") or "")
        if hw is None and rk is not None and t.get("service") is None:
            try:
                layer = max(-5, min(5, int((t.get("layer") or "0").strip())))
            except ValueError:
                layer = 0
            if t.get("tunnel") not in (None, "no"):
                layer = min(layer, -1)
            self.add("R %d %d %d %s" % (w.id, rk, layer, self.coords(pts)), pts, False)
            self.stats["rails"] = self.stats.get("rails", 0) + 1
            return
        wk = WATERWAY.get(t.get("waterway") or "")
        if hw is None and wk is not None and t.get("tunnel") is None and "natural" not in t:
            self.add("L %d %d 0 %s" % (w.id, wk, self.coords(pts)), pts, False)
            self.stats["waterways"] = self.stats.get("waterways", 0) + 1
            return
        if hw is not None and t.get("area") == "yes" and len(pts) >= 4 and pts[0] == pts[-1]:
            kind = area_kind(t)
            if kind is not None:
                self.add_area(str(w.id), kind, pts)
                self.stats["areas"] += 1
            return
        if hw is not None:
            ok = hw in DRIVABLE or (hw in MINOR and t.get("footway") not in ("sidewalk", "crossing") and t.get("area") != "yes")
            if not ok:
                return
            ow = t.get("oneway", "no")
            rb = t.get("junction") in ("roundabout", "circular")
            oneway = 1 if ow in ("yes", "true", "1") else -1 if ow == "-1" else 0
            if rb and oneway == 0:
                oneway = 1
            name = clean(t.get("name") or t.get("ref"))
            line = "W %d %s %d %d %d %s|%s" % (w.id, road_token(hw, t), oneway, maxspeed(t.get("maxspeed")), 1 if rb else 0, name, self.coords(pts))
            self.add(line, pts, False)
            self.stats["roads"] += 1
            return
        if len(pts) < 4 or pts[0] != pts[-1]:
            return
        kind = area_kind(t)
        if kind is None:
            return
        if kind == 0 and ring_area_m2(pts) < 10:
            self.stats["skipped_small"] += 1
            return
        self.add_area(str(w.id), kind, pts)
        self.stats["areas"] += 1

    def area(self, a):
        # Multipolygon relations only (closed ways are handled in way()): their outer rings.
        if a.from_way():
            return
        kind = area_kind(a.tags)
        if kind is None and a.tags.get("highway") == "pedestrian":
            kind = 3                      # a multipolygon is an area anyway (no area=yes needed)
        if kind is None:
            return
        try:
            for k, ring in enumerate(a.outer_rings()):
                pts = [(int(round(nd.lat * 1e6)), int(round(nd.lon * 1e6))) for nd in ring]
                if len(pts) >= 4:
                    self.add_area("r%d_%d" % (a.orig_id(), k), kind, pts)
                    self.stats["relation_rings"] = self.stats.get("relation_rings", 0) + 1
        except osmium.InvalidLocationError:
            return


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("input")
    ap.add_argument("out")
    ap.add_argument("--bbox", default="13.60,119.90,16.50,121.95", help="south,west,north,east")
    ap.add_argument("--name", default="Luzon (Batangas to Baguio)")
    ap.add_argument("--raw", action="store_true")
    a = ap.parse_args()
    bbox = [float(x) for x in a.bbox.split(",")]
    h = Collect(bbox)
    h.apply_file(a.input, locations=True, idx="flex_mem")
    os.makedirs(a.out, exist_ok=True)
    parts, index, cur, part_no, offset, raw_total = [], [], None, 0, 0, 0
    for key in sorted(h.cells):
        text = ("\n".join(h.cells[key]) + "\n").encode("utf-8")
        raw_total += len(text)
        blob = text if a.raw else (lambda c: c.compress(text) + c.flush())(zlib.compressobj(9, zlib.DEFLATED, -15))
        if cur is None or offset + len(blob) > PART_MAX:
            if cur:
                cur.close(); parts.append({"file": "part%d.bin" % part_no, "size": offset}); part_no += 1
            cur = open(os.path.join(a.out, "part%d.bin" % part_no), "wb"); offset = 0
        cur.write(blob)
        index.append("%d %d %d %d %d" % (key[0], key[1], part_no, offset, len(blob)))
        offset += len(blob)
    if cur:
        cur.close(); parts.append({"file": "part%d.bin" % part_no, "size": offset})
    idx = ("\n".join(index) + "\n").encode()
    open(os.path.join(a.out, "index.txt"), "wb").write(idx)
    manifest = {
        "format": 1, "name": a.name, "bbox": bbox, "cellDeg": CELL, "compressed": not a.raw,
        "built": time.strftime("%Y-%m-%d"), "source": os.path.basename(a.input),
        "attribution": "© OpenStreetMap contributors (ODbL)",
        "index": {"file": "index.txt", "size": len(idx)}, "parts": parts,
        "totalBytes": len(idx) + sum(p["size"] for p in parts), "cells": len(index), **h.stats,
    }
    json.dump(manifest, open(os.path.join(a.out, "manifest.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    # ODbL 4.2 notice next to the pack (docs/DATA_SOURCES.md 2.1); text shared with the places tools.
    sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "places"))
    from pack_licenses import map_license
    with open(os.path.join(a.out, "MAP-LICENSE.txt"), "w", encoding="utf-8") as f:
        f.write(map_license(os.path.basename(a.input), manifest["built"], a.bbox))
    print(json.dumps({k: manifest[k] for k in ("cells", "roads", "areas", "skipped_small", "totalBytes")}),
          "raw text MB %.1f" % (raw_total / 1e6))


if __name__ == "__main__":
    main()
