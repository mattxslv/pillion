"""Big properties (malls, hospitals, universities, colleges, named retail areas) and their mapped arrival
features from an OpenStreetMap extract, for tools/route/arrival_eval.js.

    python -I tools/route/osm_properties.py <philippines-latest.osm.pbf> <out.json> [minLat,minLon,maxLat,maxLon]

Per property: outline (outer rings), centre, area, and every feature inside it or within 40 m of it:
  entrance=*            -> type entrance
  amenity=parking_entrance -> parking_entrance
  amenity=parking / motorcycle_parking (node or area centre) -> parking
  barrier=gate|lift_gate|swing_gate|sliding_gate|entrance|... -> gate
  a highway way crossing the outline -> service_road_end (service=driveway -> driveway), at the crossing,
                                         with the way's tags (foot-only ways too, so the filter is exercised)
Data: (c) OpenStreetMap contributors, ODbL. Used only as test input in tools/.
"""
import json
import math
import sys

import osmium

PBF, OUT = sys.argv[1], sys.argv[2]
BBOX = [float(x) for x in (sys.argv[3] if len(sys.argv) > 3 else "14.25,120.85,14.85,121.20").split(",")]
KEEP_TAGS = ("access", "motor_vehicle", "motorcycle", "vehicle", "foot", "service", "highway", "barrier", "entrance",
             "amenity", "parking", "name", "ref", "fee", "level", "layer", "bridge", "tunnel", "covered")
GATES = {"gate", "lift_gate", "swing_gate", "sliding_gate", "entrance", "toll_booth", "bollard", "chain", "kissing_gate",
         "turnstile", "full-height_turnstile", "barrier_board", "jersey_barrier"}
HIGHWAYS = {"service", "residential", "unclassified", "tertiary", "secondary", "primary", "living_street", "track",
            "tertiary_link", "secondary_link", "primary_link", "footway", "path", "pedestrian", "steps", "cycleway"}


def in_bbox(lat, lon):
    return BBOX[0] <= lat <= BBOX[2] and BBOX[1] <= lon <= BBOX[3]


def kind_of(t):
    if t.get("shop") == "mall":
        return "mall"
    a = t.get("amenity")
    if a in ("hospital", "university", "college"):
        return a
    if t.get("landuse") == "retail" and "name" in t:
        return "retail"
    return None


def small_tags(t):
    return {k: t[k] for k in KEEP_TAGS if k in t}


props, feats, roads = [], [], []


class H(osmium.SimpleHandler):
    def node(self, n):
        if not n.location.valid() or not in_bbox(n.location.lat, n.location.lon):
            return
        t = n.tags
        typ = None
        if "entrance" in t:
            typ = "entrance"
        elif t.get("amenity") == "parking_entrance":
            typ = "parking_entrance"
        elif t.get("amenity") in ("parking", "motorcycle_parking"):
            typ = "parking"
        elif t.get("barrier") in GATES:
            typ = "gate"
        if typ:
            feats.append({"id": f"n{n.id}", "lat": n.location.lat, "lon": n.location.lon, "type": typ,
                          "tags": small_tags(dict(t)), "label": t.get("name", "")})

    def way(self, w):
        hw = w.tags.get("highway")
        if hw not in HIGHWAYS:
            return
        try:
            pts = [(nd.location.lat, nd.location.lon) for nd in w.nodes]
        except osmium.InvalidLocationError:
            return
        if not any(in_bbox(a, b) for a, b in pts):
            return
        roads.append({"id": w.id, "pts": pts, "tags": small_tags(dict(w.tags))})

    def area(self, a):
        t = dict(a.tags)
        k = kind_of(t)
        is_parking = t.get("amenity") in ("parking", "motorcycle_parking")
        if not k and not is_parking:
            return
        rings = []
        try:
            for outer in a.outer_rings():
                rings.append([(nd.location.lat, nd.location.lon) for nd in outer])
        except osmium.InvalidLocationError:
            return
        if not rings or not rings[0]:
            return
        lat = sum(p[0] for p in rings[0]) / len(rings[0])
        lon = sum(p[1] for p in rings[0]) / len(rings[0])
        if not in_bbox(lat, lon):
            return
        oid = ("w" if a.from_way() else "r") + str(a.orig_id())
        if is_parking:
            feats.append({"id": oid, "lat": lat, "lon": lon, "type": "parking", "tags": small_tags(t),
                          "label": t.get("name", ""), "area": True})
        if k and "name" in t:
            props.append({"id": oid, "name": t["name"], "kind": k, "rings": rings, "centre": [lat, lon]})


def proj(lat0):
    ky = 111320.0
    kx = 111320.0 * math.cos(math.radians(lat0))
    return kx, ky


def area_m2(ring):
    kx, ky = proj(ring[0][0])
    s = 0.0
    for i in range(len(ring) - 1):
        (y1, x1), (y2, x2) = ring[i], ring[i + 1]
        s += (x1 * kx) * (y2 * ky) - (x2 * kx) * (y1 * ky)
    return abs(s) / 2


def inside(rings, lat, lon):
    hit = False
    for r in rings:
        j = len(r) - 1
        for i in range(len(r)):
            yi, xi = r[i]
            yj, xj = r[j]
            if (yi > lat) != (yj > lat) and lon < (xj - xi) * (lat - yi) / (yj - yi + 1e-15) + xi:
                hit = not hit
            j = i
    return hit


def dist_to_rings(rings, lat, lon):
    kx, ky = proj(lat)
    best = 1e18
    for r in rings:
        for i in range(len(r) - 1):
            ax, ay = (r[i][1] - lon) * kx, (r[i][0] - lat) * ky
            bx, by = (r[i + 1][1] - lon) * kx, (r[i + 1][0] - lat) * ky
            dx, dy = bx - ax, by - ay
            L = dx * dx + dy * dy
            u = 0 if L == 0 else max(0, min(1, -(ax * dx + ay * dy) / L))
            best = min(best, math.hypot(ax + u * dx, ay + u * dy))
    return best


def bbox_of(rings, pad):
    la = [p[0] for r in rings for p in r]
    lo = [p[1] for r in rings for p in r]
    return min(la) - pad, min(lo) - pad, max(la) + pad, max(lo) + pad


def main():
    H().apply_file(PBF, locations=True, idx="flex_mem")
    print(f"properties {len(props)}  point features {len(feats)}  highway ways {len(roads)}", file=sys.stderr)
    # grid index for features and roads
    cell = 0.01
    fgrid, rgrid = {}, {}
    for f in feats:
        fgrid.setdefault((int(f["lat"] / cell), int(f["lon"] / cell)), []).append(f)
    for r in roads:
        cells = {(int(a / cell), int(b / cell)) for a, b in r["pts"]}
        for c in cells:
            rgrid.setdefault(c, []).append(r)
    out = []
    for p in props:
        rings = p["rings"]
        a = area_m2(rings[0])
        if a < 20000:
            continue
        b = bbox_of(rings, 0.0005)
        cells = [(i, j) for i in range(int(b[0] / cell), int(b[2] / cell) + 1) for j in range(int(b[1] / cell), int(b[3] / cell) + 1)]
        fs, seen = [], set()
        for c in cells:
            for f in fgrid.get(c, []):
                if f["id"] in seen or f["id"] == p["id"]:
                    continue
                if inside(rings, f["lat"], f["lon"]) or dist_to_rings(rings, f["lat"], f["lon"]) <= 40:
                    seen.add(f["id"])
                    fs.append(f)
        rs = set()
        for c in cells:
            for r in rgrid.get(c, []):
                if r["id"] in rs:
                    continue
                rs.add(r["id"])
                pts = r["pts"]
                ins = [inside(rings, la, lo) for la, lo in pts]
                for i in range(len(pts) - 1):
                    if ins[i] == ins[i + 1]:
                        continue
                    lo_p, hi_p = (pts[i], pts[i + 1]) if not ins[i] else (pts[i + 1], pts[i])   # outside, inside
                    for _ in range(16):
                        m = ((lo_p[0] + hi_p[0]) / 2, (lo_p[1] + hi_p[1]) / 2)
                        if inside(rings, *m):
                            hi_p = m
                        else:
                            lo_p = m
                    t = r["tags"]
                    typ = "driveway" if t.get("service") == "driveway" else "service_road_end"
                    fs.append({"id": f"w{r['id']}x{i}", "lat": hi_p[0], "lon": hi_p[1], "type": typ, "tags": t,
                               "label": t.get("name", "")})
        simple = [[[round(x, 6) for x in pt] for pt in ring[:: max(1, len(ring) // 200)]] for ring in rings]
        for s, ring in zip(simple, rings):
            if s[-1] != [round(ring[-1][0], 6), round(ring[-1][1], 6)]:
                s.append([round(ring[-1][0], 6), round(ring[-1][1], 6)])
        out.append({"id": p["id"], "name": p["name"], "kind": p["kind"], "areaM2": round(a), "centre": p["centre"],
                    "rings": simple, "features": fs})
    out.sort(key=lambda x: -x["areaM2"])
    with open(OUT, "w", encoding="utf-8") as fh:
        json.dump(out, fh, ensure_ascii=False)
    kinds = {}
    for o in out:
        kinds[o["kind"]] = kinds.get(o["kind"], 0) + 1
    print(f"kept {len(out)} properties >= 20000 m2: {kinds}; with features: {sum(1 for o in out if o['features'])}", file=sys.stderr)


main()
