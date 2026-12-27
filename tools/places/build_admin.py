#!/usr/bin/env python3
"""
Offline administrative-area pack for the phone (see docs/GEOCODING.md): regions, provinces, cities /
municipalities and barangays with simplified polygons and PSGC codes, plus OpenStreetMap informal districts
(Cubao, Diliman, BGC...) as points, for point-in-polygon `AdminAreas.locate(lat, lon)` and `AdminAreas.find(name)`.

Sources (licences checked 2026-12-27, see docs/GEOCODING.md):
  - OCHA COD-AB Philippines (cod-ab-phl on HDX, NAMRIA + PSA): boundaries levels 1-4 with PSGC codes,
    CC BY-IGO 3.0. Attribution: "Boundaries: NAMRIA and PSA, via OCHA COD-AB (CC BY-IGO 3.0)".
  - OpenStreetMap place=suburb/quarter/neighbourhood/locality nodes: ODbL, "(c) OpenStreetMap contributors".

Writes <out>/admin-areas.bin: independently deflated text blocks (read one at a time with
NavHost.readChunk(file, offset, len, inflate=true)); their compressed lengths go in the manifest ("blocks", base36):
  block 0  areas: "#admin\\t1" then one line per region / province / city-municipality (line i = area id i):
           level \\t psgc \\t parentId \\t name \\t alt|alt \\t minLat,minLon,maxLat,maxLon (E5) \\t polygonBlock
           level 1 region, 2 province (NCR: its four districts), 3 city / municipality. For a level-3 area the
           polygon block also holds its barangays.
  block 1  barangay names: one line per barangay "cityId \\t localIndex \\t name \\t alt|alt \\t key|key", grouped by
           city in the order of the city's polygon block (barangay id = 100000 + line number)
  block 2  districts (OpenStreetMap points): "kind \\t name \\t alt|alt \\t latE5 \\t lonE5 \\t cityId \\t key|key"
           (id = 200000 + line)
  key|key  the name keys AdminAreas.find indexes, precomputed by ph_names.py (= PhAddress.adminKey / normalize;
           checked by admin_key_parity.js)
  block 3+ polygons. Region / province blocks: one line = the polygon. City blocks: line 0 = the city polygon,
           then one line per barangay "psgc \\t minLat,minLon,maxLat,maxLon \\t polygon".
  polygon  rings separated by ';', each ring "lat,lon" (E5, absolute) then " dlat,dlon" deltas; holes are just
           more rings (even-odd rule over all rings of the area).

Usage:
  python -I tools/places/build_admin.py --codab <dir with phl_admin1..4.geojson> --osm-places places.json
         --out <dir> [--tol 150,100,40,15]   (simplification tolerance in metres for levels 1,2,3,4)
  --eval N : also compares locate() on the simplified vs the original polygons for N sample points.
places.json comes from tools/places/osm_places.py (OpenStreetMap place nodes).
"""
import argparse, json, math, os, random, re, sys, time, zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from ph_names import name_keys  # noqa: E402

M_LAT = 110574.0


def simplify(ring, tol_m):
    """Douglas-Peucker on a closed ring [(lon, lat)...] in local metres. Returns [(lat, lon)...] (open)."""
    if len(ring) > 1 and ring[0] == ring[-1]:
        ring = ring[:-1]
    n = len(ring)
    if n < 4 or tol_m <= 0:
        return [(p[1], p[0]) for p in ring]
    lat0 = ring[0][1]
    kx = 111320.0 * math.cos(math.radians(lat0))
    xs = [p[0] * kx for p in ring]
    ys = [p[1] * M_LAT for p in ring]
    # Split the ring at the point farthest from the first, then simplify both halves.
    far = max(range(n), key=lambda i: (xs[i] - xs[0]) ** 2 + (ys[i] - ys[0]) ** 2)
    keep = [False] * (n + 1)
    keep[0] = keep[far] = keep[n] = True
    X = xs + [xs[0]]
    Y = ys + [ys[0]]
    stack = [(0, far), (far, n)]
    t2 = tol_m * tol_m
    while stack:
        a, b = stack.pop()
        if b - a < 2:
            continue
        ax, ay, bx, by = X[a], Y[a], X[b], Y[b]
        dx, dy = bx - ax, by - ay
        L = dx * dx + dy * dy
        best, bi = -1.0, -1
        for i in range(a + 1, b):
            px, py = X[i] - ax, Y[i] - ay
            if L == 0:
                d = px * px + py * py
            else:
                t = max(0.0, min(1.0, (px * dx + py * dy) / L))
                ex, ey = px - t * dx, py - t * dy
                d = ex * ex + ey * ey
            if d > best:
                best, bi = d, i
        if best > t2:
            keep[bi] = True
            stack.append((a, bi)); stack.append((bi, b))
    return [(ring[i][1], ring[i][0]) for i in range(n) if keep[i]]


def ring_area_m2(r):
    if len(r) < 3:
        return 0.0
    kx = 111320.0 * math.cos(math.radians(r[0][0]))
    s = 0.0
    for i in range(len(r)):
        y1, x1 = r[i]; y2, x2 = r[(i + 1) % len(r)]
        s += (x1 * kx) * (y2 * M_LAT) - (x2 * kx) * (y1 * M_LAT)
    return abs(s) / 2


def geom_rings(g):
    polys = g["coordinates"] if g["type"] == "MultiPolygon" else [g["coordinates"]]
    return [ring for poly in polys for ring in poly]


def simplify_geom(g, tol):
    out = []
    for ring in geom_rings(g):
        s = simplify(ring, tol)
        if len(s) >= 3:
            out.append(s)
    # Drop specks (islets smaller than a tolerance-sized square) unless nothing else is left.
    big = [r for r in out if ring_area_m2(r) >= tol * tol * 4]
    if big:
        out = big
    elif out:
        out = [max(out, key=ring_area_m2)]
    return out


def enc_poly(rings):
    parts = []
    for r in rings:
        pts = [(round(a * 1e5), round(b * 1e5)) for a, b in r]
        # Drop repeated points after rounding.
        q = [pts[0]] + [p for i, p in enumerate(pts[1:], 1) if p != pts[i - 1]]
        s = [f"{q[0][0]},{q[0][1]}"]
        for i in range(1, len(q)):
            s.append(f"{q[i][0] - q[i - 1][0]},{q[i][1] - q[i - 1][1]}")
        parts.append(" ".join(s))
    return ";".join(parts)


def bbox_of(rings):
    lats = [p[0] for r in rings for p in r]; lons = [p[1] for r in rings for p in r]
    return min(lats), min(lons), max(lats), max(lons)


def enc_bbox(b):
    return ",".join(str(round(v * 1e5)) for v in b)


def inside(rings, lat, lon):
    c = False
    for r in rings:
        n = len(r)
        j = n - 1
        for i in range(n):
            yi, xi = r[i]; yj, xj = r[j]
            if (yi > lat) != (yj > lat) and lon < (xj - xi) * (lat - yi) / (yj - yi) + xi:
                c = not c
            j = i
    return c


_PAREN = re.compile(r"\s*\(([^)]*)\)")
MARKERS = {"capital": None, "pob.": "Poblacion", "pob": "Poblacion", "poblacion": "Poblacion", "not a province": None}


def names(raw):
    """COD-AB name -> (display name, [alt names]). 'Balagtas (Bigaa)' -> ('Balagtas', ['Bigaa']);
    'City of Malolos (Capital)' -> ('City of Malolos', ['Malolos']); 'Adams (Pob.)' -> ('Adams (Pob.)', ['Adams', 'Poblacion'])."""
    raw = (raw or "").strip()
    alts = []
    display = raw
    for m in _PAREN.finditer(raw):
        inner = m.group(1).strip()
        k = inner.lower()
        if k in MARKERS:
            if MARKERS[k]:
                alts.append(MARKERS[k])
            if k in ("capital", "not a province"):
                display = display.replace(m.group(0), "")
        else:
            alts.append(inner)
            display = display.replace(m.group(0), "")
    base = _PAREN.sub("", raw).strip()
    if base != display:
        alts.insert(0, base)
    m = re.match(r"^City of (.+)$", base)
    if m:
        alts.append(m.group(1))
    m = re.match(r"^(.+) City$", base)
    if m and base not in ("Quezon City",):
        alts.append(m.group(1))
    elif base == "Quezon City":
        pass
    out = []
    for a in alts:
        a = a.strip()
        if a and a != display and a not in out:
            out.append(a)
    return display.strip(), out


def deflate(b):
    co = zlib.compressobj(9, zlib.DEFLATED, -15)
    return co.compress(b) + co.flush()


def b36(n):
    s = ""
    while True:
        n, r = divmod(n, 36)
        s = "0123456789abcdefghijklmnopqrstuvwxyz"[r] + s
        if n == 0:
            return s


def clean(s):
    return re.sub(r"[\t\n|;]+", " ", s or "").strip()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--codab", required=True)
    ap.add_argument("--osm-places")
    ap.add_argument("--out", required=True)
    ap.add_argument("--tol", default="150,100,40,15")
    ap.add_argument("--eval", type=int, default=0)
    ap.add_argument("--eval-points", help="text file 'lat lon' per line (e.g. place positions) for --eval")
    a = ap.parse_args()
    tol = [float(v) for v in a.tol.split(",")]
    t0 = time.time()
    feats = {}
    for lv in (1, 2, 3, 4):
        with open(os.path.join(a.codab, f"phl_admin{lv}.geojson"), encoding="utf-8") as f:
            feats[lv] = json.load(f)["features"]
        print(f"level {lv}: {len(feats[lv])} areas ({time.time() - t0:.0f} s)")
    # Spratly Islands / Scarborough Reef / Special Geographic Area: kept (they are real PSGC units) but tiny.
    areas = []      # dicts for levels 1-3
    by_pcode = {}
    for lv in (1, 2, 3):
        for ft in feats[lv]:
            p = ft["properties"]
            rings = simplify_geom(ft["geometry"], tol[lv - 1])
            if not rings:
                continue
            disp, alts = names(p[f"adm{lv}_name"])
            for k in ("1", "2", "3"):
                v = p.get(f"adm{lv}_name{k}")
                if v and v not in alts:
                    alts.append(v)
            parent = by_pcode.get(p.get(f"adm{lv - 1}_pcode")) if lv > 1 else None
            ar = {"level": lv, "pcode": p[f"adm{lv}_pcode"], "psgc": (p.get(f"adm{lv}_srcid") or "").replace("PH", ""),
                  "name": disp, "alts": alts, "parent": -1 if parent is None else parent, "rings": rings,
                  "orig": geom_rings(ft["geometry"]) if a.eval else None, "brgy": []}
            if lv == 1 and "NCR" in disp:
                ar["alts"] += ["Metro Manila", "NCR", "National Capital Region"]
            by_pcode[ar["pcode"]] = len(areas)
            areas.append(ar)
    brgys = []
    for ft in feats[4]:
        p = ft["properties"]
        city = by_pcode.get(p["adm3_pcode"])
        if city is None:
            continue
        rings = simplify_geom(ft["geometry"], tol[3])
        if not rings:
            continue
        disp, alts = names(p["adm4_name"])
        b = {"psgc": (p.get("adm4_srcid") or "").replace("PH", ""), "name": disp, "alts": alts, "city": city,
             "rings": rings, "orig": geom_rings(ft["geometry"]) if a.eval else None}
        b["local"] = len(areas[city]["brgy"])
        areas[city]["brgy"].append(b)
        brgys.append(b)
    print(f"{len(areas)} regions/provinces/cities, {len(brgys)} barangays simplified ({time.time() - t0:.0f} s)")

    # Districts from OpenStreetMap (points), with the city that holds them.
    districts = []
    if a.osm_places:
        with open(a.osm_places, encoding="utf-8") as f:
            pts = json.load(f)
        cities = [(i, ar) for i, ar in enumerate(areas) if ar["level"] == 3]
        for kind, name, alt, old, lat, lon, *_ in pts:
            if kind not in ("suburb", "quarter", "neighbourhood", "locality"):
                continue
            cid = -1
            for i, ar in cities:
                b = ar.get("bb") or bbox_of(ar["rings"]); ar["bb"] = b
                if b[0] <= lat <= b[2] and b[1] <= lon <= b[3] and inside(ar["rings"], lat, lon):
                    cid = i; break
            alts = [clean(x) for x in (alt + ";" + old).split(";") if clean(x)]
            districts.append((kind, clean(name), alts, lat, lon, cid))
        print(f"{len(districts)} OpenStreetMap districts ({time.time() - t0:.0f} s)")

    # Blocks.
    blocks = []
    area_lines = ["#admin\t1"]
    poly_blocks = []
    for i, ar in enumerate(areas):
        bb = bbox_of(ar["rings"])
        lines = [enc_poly(ar["rings"])]
        for b in ar["brgy"]:
            lines.append(f"{b['psgc']}\t{enc_bbox(bbox_of(b['rings']))}\t{enc_poly(b['rings'])}")
        poly_blocks.append("\n".join(lines) + "\n")
        area_lines.append("\t".join([str(ar["level"]), ar["psgc"], str(ar["parent"]), clean(ar["name"]),
                                     "|".join(clean(x) for x in ar["alts"]), enc_bbox(bb), str(3 + i)]))
    blocks.append("\n".join(area_lines) + "\n")
    # Grouped by city, in each city block's order (barangay id = 100000 + line; a city's barangays are one run).
    # Last field: the name keys AdminAreas.find indexes (ph_names.name_keys = PhAddress.adminKey / normalize),
    # precomputed because computing them for ~65 000 names in JavaScriptCore would take seconds.
    def keys(name, alts):
        return "|".join(name_keys(clean(name), [clean(x) for x in alts]))
    blocks.append("".join(f"{b['city']}\t{b['local']}\t{clean(b['name'])}\t{'|'.join(clean(x) for x in b['alts'])}\t{keys(b['name'], b['alts'])}\n"
                          for ar in areas for b in ar["brgy"]))
    blocks.append("".join(f"{k}\t{n}\t{'|'.join(al)}\t{round(la * 1e5)}\t{round(lo * 1e5)}\t{c}\t{keys(n, al)}\n"
                          for k, n, al, la, lo, c in districts))
    blocks += poly_blocks
    blobs = [deflate(b.encode("utf-8")) for b in blocks]
    os.makedirs(a.out, exist_ok=True)
    with open(os.path.join(a.out, "admin-areas.bin"), "wb") as f:
        for b in blobs:
            f.write(b)
    raw = sum(len(b.encode("utf-8")) for b in blocks)
    size = sum(len(b) for b in blobs)
    entry = {"file": "admin-areas.bin", "size": size, "rawBytes": raw, "format": 1, "blocks": ",".join(b36(len(b)) for b in blobs),
             "regions": sum(1 for x in areas if x["level"] == 1), "provinces": sum(1 for x in areas if x["level"] == 2),
             "cities": sum(1 for x in areas if x["level"] == 3), "barangays": len(brgys), "districts": len(districts),
             "toleranceM": tol, "source": "OCHA COD-AB cod-ab-phl (NAMRIA, PSA), CC BY-IGO 3.0; districts (c) OpenStreetMap contributors, ODbL",
             "attribution": "Boundaries: NAMRIA and PSA via OCHA COD-AB (CC BY-IGO 3.0) · Districts © OpenStreetMap contributors",
             "built": time.strftime("%Y-%m-%d"),
             "largestBlockRaw": max(len(b.encode("utf-8")) for b in blocks)}
    with open(os.path.join(a.out, "admin-manifest.json"), "w", encoding="utf-8") as f:
        json.dump(entry, f, indent=1)
    print(f"admin-areas.bin: {size / 1e6:.2f} MB ({raw / 1e6:.1f} MB text, {len(blobs)} blocks, largest {entry['largestBlockRaw'] / 1e6:.2f} MB text), "
          f"{time.time() - t0:.0f} s")

    if a.eval:
        evaluate(a, areas, brgys)


def evaluate(a, areas, brgys):
    """Simplified vs original polygons: same barangay / city for sample points?"""
    rnd = random.Random(1)
    pts = []
    if a.eval_points:
        with open(a.eval_points) as f:
            allp = [tuple(map(float, l.split())) for l in f if l.strip()]
        pts = rnd.sample(allp, min(a.eval, len(allp)))
    cities = [ar for ar in areas if ar["level"] == 3]
    for ar in cities:
        ar["bb"] = bbox_of(ar["rings"]); ar["obb"] = bbox_of([[(p[1], p[0]) for p in r] for r in ar["orig"]])

    def loc(lat, lon, simple):
        for ar in cities:
            bb = ar["bb"] if simple else ar["obb"]
            if not (bb[0] - 0.01 <= lat <= bb[2] + 0.01 and bb[1] - 0.01 <= lon <= bb[3] + 0.01):
                continue
            rings = ar["rings"] if simple else [[(p[1], p[0]) for p in r] for r in ar["orig"]]
            if inside(rings, lat, lon):
                for b in ar["brgy"]:
                    br = b["rings"] if simple else [[(p[1], p[0]) for p in r] for r in b["orig"]]
                    if inside(br, lat, lon):
                        return ar["psgc"], b["psgc"]
                return ar["psgc"], None
        return None, None
    same_c = same_b = none_s = none_o = 0
    t = time.time()
    for lat, lon in pts:
        o = loc(lat, lon, False)
        s = loc(lat, lon, True)
        same_c += o[0] == s[0]; same_b += o[1] == s[1]
        none_s += s[0] is None; none_o += o[0] is None
    n = len(pts)
    print(f"eval {n} points: same city {same_c / n:.4f}, same barangay {same_b / n:.4f}, no city (simplified) {none_s}, "
          f"no city (original) {none_o}  ({time.time() - t:.0f} s)")


if __name__ == "__main__":
    main()
