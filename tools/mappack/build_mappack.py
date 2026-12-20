#!/usr/bin/env python3
"""
Offline map pack for the phone (OpenStreetMap data, ODbL: "© OpenStreetMap contributors").

Reads an OSM extract (.osm.pbf or .osm) and writes a pack the app downloads once and reads cell by cell:

  <out>/manifest.json   what to download (parts, sizes, bbox, build date)
  <out>/index.txt       one line per cell: "<latCell> <lonCell> <part> <offset> <length>"
  <out>/part<N>.bin     concatenated raw-DEFLATE cell blobs (each part < 90 MB so GitHub can serve it)

A cell is 0.01° × 0.01° (~1.1 km). Each cell holds every road / area touching it (full geometry, so a road
crossing cells is repeated; the app merges cells by OSM id and node position). Cell text format (UTF-8):

  W <id> <highway> <oneway -1|0|1> <maxspeed> <roundabout 0|1> <name>|<lat>,<lon> <dlat>,<dlon> ...
  A <id> <kind 0 building|1 park|2 water> <lat>,<lon> <dlat>,<dlon> ...

Coordinates are integers in 1e-6 degrees; after the first point, deltas to the previous point.
--raw writes uncompressed blobs (for the desktop simulator).
"""
import argparse, json, math, os, time, zlib
import osmium

DRIVABLE = {"motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "living_street",
            "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link"}
MINOR = {"service", "track", "pedestrian", "footway", "path", "steps", "cycleway"}
PARK_LEISURE = {"park", "garden", "pitch", "playground", "golf_course"}
PARK_LANDUSE = {"grass", "recreation_ground", "cemetery", "forest", "meadow"}
CELL = 0.01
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


def ring_area_m2(pts):
    lat0 = math.radians(pts[0][0] / 1e6)
    k = 111320.0 / 1e6
    a = 0.0
    for i in range(len(pts) - 1):
        x1, y1 = pts[i][1] * k * math.cos(lat0), pts[i][0] * k
        x2, y2 = pts[i + 1][1] * k * math.cos(lat0), pts[i + 1][0] * k
        a += x1 * y2 - x2 * y1
    return abs(a) / 2


class Collect(osmium.SimpleHandler):
    def __init__(self, bbox):
        super().__init__()
        self.bbox = bbox
        self.cells = {}          # (latCell, lonCell) -> list of lines
        self.stats = {"roads": 0, "areas": 0, "skipped_small": 0}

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
        if "building" in t:
            kind = 0
        elif t.get("natural") == "water":
            kind = 2
        elif t.get("leisure") in PARK_LEISURE or t.get("landuse") in PARK_LANDUSE or t.get("natural") == "wood":
            kind = 1
        else:
            return
        if kind == 0 and ring_area_m2(pts) < 10:
            self.stats["skipped_small"] += 1
            return
        self.add("A %d %d %s" % (w.id, kind, self.coords(pts[:-1])), pts, True)
        self.stats["areas"] += 1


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
    print(json.dumps({k: manifest[k] for k in ("cells", "roads", "areas", "skipped_small", "totalBytes")}),
          "raw text MB %.1f" % (raw_total / 1e6))


if __name__ == "__main__":
    main()
