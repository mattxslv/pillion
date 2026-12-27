#!/usr/bin/env python3
"""
Landmark pack for POI position checks and arrival points, from an OpenStreetMap extract (ODbL).

Reads a .osm.pbf (Geofabrik philippines-latest.osm.pbf) with pyosmium (`pip install osmium`, wheels exist for
Windows) and writes 0.5-degree tiles (same grid as the places pack) holding, per landmark: OSM id, names,
category, brand / wikidata, simplified outline (multipolygons assembled by libosmium's area assembler),
representative point, bbox, and the arrival features in or around the property (entrances, parking
entrances, parking areas, motorcycle parking, gates, service-road junctions with public roads). Optionally
merges Wikidata coordinates (tools/places/wikidata_landmarks.py) and Overture "suspect coordinate" points
(stacked pins, town-centre placeholders) computed from the Overture places parquet.

Format: docs/POI_ACCURACY.md ("Landmark pack"). Reader: navcore search/Landmarks.kt.

Usage:
  python -I tools/places/osm_landmarks.py --pbf ../data/osm/philippines-latest.osm.pbf --out ../work-poi/landmarks
         [--wikidata ../work-poi/data/wikidata/landmarks.json] [--overture ../ovt/ph.parquet] [--tolerance 5]
         [--stats ../work-poi/landmarks-stats.json] [--dump ../work-poi/landmarks-all.jsonl]
"""
import argparse, array, json, math, os, re, sys, time, unicodedata, zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from osm_landmarks_geo import (simplify_ring, ring_area_m2, rep_point, point_in_poly, dist_to_poly_m, Grid,
                               M_PER_DEG)

TILE = 0.5
LICENSE_TEXT = """Landmark data: (c) OpenStreetMap contributors, ODbL 1.0, https://www.openstreetmap.org/copyright
Extract: {pbf} (Geofabrik GmbH download of OpenStreetMap data), built {built}.
Changes: filtered to named landmarks and arrival features, outlines simplified ({tol} m), fields reduced.
{extra}"""

# ------------------------------------------------------------------ classification

AMENITY_CAT = {"hospital": "hospital", "school": "school", "university": "university", "college": "college",
               "clinic": "clinic", "fuel": "fuel", "marketplace": "market", "townhall": "townhall"}
TOURISM_CAT = {"attraction": "attraction", "museum": "museum", "theme_park": "theme_park"}
PUBLIC_ROADS = {"motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential",
                "living_street", "road", "motorway_link", "trunk_link", "primary_link", "secondary_link",
                "tertiary_link"}
NAME_KEYS = ("name:en", "alt_name", "old_name", "official_name", "short_name", "brand", "name:tl", "loc_name")
LM_TAGS = ("addr:city", "addr:street", "addr:province", "operator", "access", "opening_hours")
ARRIVAL_TAGS = ("entrance", "access", "motorcycle", "motor_vehicle", "vehicle", "foot", "barrier", "parking",
                "fee", "capacity", "capacity:motorcycle", "service", "oneway", "name", "ref", "level",
                "amenity", "highway", "covered", "opening_hours")


def landmark_cat(t):
    """Category of a named landmark, or None."""
    g = t.get
    if g("shop") == "mall":
        return "mall"
    if g("aeroway") == "aerodrome":
        return "airport"
    if g("aeroway") == "terminal":
        return "airport_terminal"
    a = g("amenity")
    if a in AMENITY_CAT:
        return AMENITY_CAT[a]
    if g("tourism") in TOURISM_CAT:
        return TOURISM_CAT[g("tourism")]
    if g("public_transport") == "station" or g("railway") == "station":
        return "station"
    if g("office") == "government":
        return "government"
    if g("shop") in ("department_store", "supermarket"):
        return g("shop")
    if g("landuse") == "retail":
        return "retail_area"
    if g("leisure") == "park":
        return "park"
    if g("building") in ("retail", "commercial"):
        return "building"
    return None


def arrival_kind(t):
    g = t.get
    if g("amenity") == "parking_entrance":
        return "parking_entrance"
    if g("amenity") == "motorcycle_parking":
        return "moto_parking"
    if g("amenity") == "parking":
        return "parking"
    if g("entrance"):
        return "entrance"
    if g("barrier") in ("gate", "lift_gate"):
        return "gate"
    return None


# ------------------------------------------------------------------ text helpers (same rules as build_places.py)

def clean(s, n=80):
    s = re.sub(r"[\t\r\n|;=]+", " ", (s or "")).strip()
    s = "".join(ch for ch in s if ord(ch) < 256 and len(ch.lower()) == 1)
    s = re.sub(r"\s{2,}", " ", s)
    return s[:n].strip()


def fold(s):
    s = unicodedata.normalize("NFKD", s or "")
    return re.sub(r"[^a-z0-9]", "", s.encode("ascii", "ignore").decode().lower())


def tagstr(t, keys):
    return ";".join(f"{k}={clean(t[k], 60)}" for k in keys if k in t and clean(t[k], 60))


# ------------------------------------------------------------------ pass 1

def pass1(pbf):
    import osmium
    from osmium.filter import KeyFilter
    landmarks = []      # dict(id, cat, tags, rings=[(outer?, [(lat,lon)...])] or None, pt=(lat,lon))
    arrivals = []       # dict(id, kind, tags, pt, rings?)
    places = []         # (kind, name, lat, lon)
    service = []        # (wayid, tags, node ids array, lat array, lon array)
    n_obj = 0
    fp = (osmium.FileProcessor(pbf).with_locations("flex_mem")
          .with_areas(KeyFilter("name", "amenity"))
          .with_filter(KeyFilter("name", "amenity", "entrance", "barrier", "highway", "place")))
    for o in fp:
        n_obj += 1
        t = dict(o.tags)
        if o.is_area():
            cat = landmark_cat(t) if t.get("name") else None
            ak = arrival_kind(t) if cat is None else None
            if cat is None and ak not in ("parking", "moto_parking"):
                continue
            rings = []
            try:
                for outer in o.outer_rings():
                    rings.append((True, [(n.lat, n.lon) for n in outer]))
                    for inner in o.inner_rings(outer):
                        rings.append((False, [(n.lat, n.lon) for n in inner]))
            except Exception:
                continue
            if not rings:
                continue
            oid = ("w" if o.from_way() else "r") + str(o.orig_id())
            rec = {"id": oid, "tags": t, "rings": rings}
            if cat:
                rec["cat"] = cat
                landmarks.append(rec)
            else:
                rec["kind"] = ak
                arrivals.append(rec)
        elif o.is_node():
            if not o.location.valid():
                continue
            pt = (o.location.lat, o.location.lon)
            p = t.get("place")
            if p in ("city", "town", "municipality") and t.get("name"):
                places.append((p, t["name"], pt[0], pt[1]))
            cat = landmark_cat(t) if t.get("name") else None
            if cat:
                landmarks.append({"id": "n" + str(o.id), "cat": cat, "tags": t, "rings": None, "pt": pt})
                continue
            ak = arrival_kind(t)
            if ak:
                arrivals.append({"id": "n" + str(o.id), "kind": ak, "tags": t, "pt": pt})
        elif o.is_way():
            if t.get("highway") == "service":
                try:
                    ids = array.array("q", (n.ref for n in o.nodes))
                    la = array.array("d", (n.lat for n in o.nodes))
                    lo = array.array("d", (n.lon for n in o.nodes))
                except Exception:
                    continue
                if len(ids) >= 2:
                    st = {k: t[k] for k in ARRIVAL_TAGS if k in t}
                    service.append((o.id, st, ids, la, lo))
    return landmarks, arrivals, places, service, n_obj


def pass2_junctions(pbf, want):
    """Nodes in `want` that lie on a public road: node id -> (road name, highway class)."""
    import osmium
    from osmium.filter import KeyFilter
    hit = {}
    for w in osmium.FileProcessor(pbf, osmium.osm.WAY).with_filter(KeyFilter("highway")):
        hw = w.tags.get("highway")
        if hw not in PUBLIC_ROADS:
            continue
        for n in w.nodes:
            r = n.ref
            if r in want and r not in hit:
                hit[r] = (w.tags.get("name") or w.tags.get("ref") or "", hw)
    return hit


# ------------------------------------------------------------------ geometry prep

def prep_landmark(rec, tol):
    if rec["rings"] is None:
        lat, lon = rec["pt"]
        rec["rep"] = (lat, lon)
        rec["bbox"] = (lat, lon, lat, lon)
        rec["srings"] = None
        rec["area"] = 0.0
        return rec
    srings = []
    for outer, pts in rec["rings"]:
        s = simplify_ring(pts, tol)
        if len(s) >= 3:
            srings.append((outer, s))
    if not any(o for o, _ in srings):     # degenerate after simplification: keep the raw outer rings
        srings = [(o, p[:-1] if p[0] == p[-1] else p) for o, p in rec["rings"] if o]
    rec["srings"] = srings
    lats = [p[0] for _, r in srings for p in r]
    lons = [p[1] for _, r in srings for p in r]
    rec["bbox"] = (min(lats), min(lons), max(lats), max(lons))
    rec["area"] = sum(ring_area_m2(r) * (1 if o else -1) for o, r in srings)
    rec["rep"] = rep_point(srings)
    return rec


def enc_rings(srings, oy, ox):
    out = []
    for outer, pts in srings:
        vals, py, px = [], None, None
        for la, lo in pts:
            y, x = round((la - oy) * 1e5), round((lo - ox) * 1e5)
            if py is None:
                vals += [y, x]
            else:
                if y == py and x == px:
                    continue
                vals += [y - py, x - px]
            py, px = y, x
        if len(vals) >= 6:
            out.append(("o" if outer else "i") + ",".join(map(str, vals)))
    return ";".join(out)


# ------------------------------------------------------------------ main

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pbf", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--tolerance", type=float, default=5.0, help="outline simplification, metres")
    ap.add_argument("--near", type=float, default=50.0, help="arrival features within this of a property, metres")
    ap.add_argument("--wikidata", help="JSON from wikidata_landmarks.py")
    ap.add_argument("--overture", help="Overture places parquet (stacked-pin / town-centre table)")
    ap.add_argument("--stack-min", type=int, default=4, help="distinct names sharing one coordinate = stacked")
    ap.add_argument("--stats")
    ap.add_argument("--dump", help="also write every landmark as JSON lines (for tools / evaluation)")
    a = ap.parse_args()
    T0 = time.time()
    stats = {"tolerance_m": a.tolerance}

    landmarks, arrivals, places, service, n_obj = pass1(a.pbf)
    stats["pass1_s"] = round(time.time() - T0, 1)
    print(f"pass 1: {n_obj} objects, {len(landmarks)} landmarks, {len(arrivals)} arrival features, "
          f"{len(service)} service ways, {len(places)} town nodes ({stats['pass1_s']} s)", flush=True)

    # Simplification measurement on the property outlines (mall / campus / hospital / airport)
    meas = {}
    big = [r for r in landmarks if r["rings"] and r["cat"] in ("mall", "university", "college", "hospital", "airport", "school", "market")]
    for tol in (1, 2, 5, 10):
        nv0 = nv1 = 0; worst = []
        for r in big:
            for outer, pts in r["rings"]:
                s = simplify_ring(pts, tol)
                nv0 += len(pts); nv1 += len(s)
            a0 = sum(ring_area_m2(p) * (1 if o else -1) for o, p in r["rings"])
            a1 = sum(ring_area_m2(simplify_ring(p, tol)) * (1 if o else -1) for o, p in r["rings"])
            if a0 > 100:
                worst.append(abs(a1 - a0) / a0)
        worst.sort()
        meas[tol] = {"vertices_raw": nv0, "vertices": nv1,
                     "area_change_p50": round(worst[len(worst) // 2], 4) if worst else 0,
                     "area_change_p99": round(worst[int(len(worst) * 0.99)], 4) if worst else 0,
                     "area_change_max": round(worst[-1], 4) if worst else 0}
    stats["simplify"] = meas
    print("simplify:", json.dumps(meas), flush=True)

    for r in landmarks:
        prep_landmark(r, a.tolerance)
    for r in arrivals:
        if r.get("rings"):
            prep_landmark(r, a.tolerance)
            r["pt"] = r["rep"]

    # Landmark grid (by bbox, padded by --near)
    pad = a.near / M_PER_DEG
    grid = Grid(0.01)
    for i, r in enumerate(landmarks):
        b = r["bbox"]
        if r["srings"] is None:
            grid.add_box(i, b[0] - pad * 1.5, b[1] - pad * 1.5, b[2] + pad * 1.5, b[3] + pad * 1.5)
        else:
            grid.add_box(i, b[0] - pad, b[1] - pad, b[2] + pad, b[3] + pad)

    def owners(lat, lon):
        out = []
        for i in grid.query(lat, lon):
            r = landmarks[i]
            if r["srings"] is None:
                d = math.hypot((lat - r["rep"][0]) * M_PER_DEG, (lon - r["rep"][1]) * M_PER_DEG * math.cos(math.radians(lat)))
                if d <= a.near * 1.5:
                    out.append((i, d))
            else:
                b = r["bbox"]
                if not (b[0] - pad <= lat <= b[2] + pad and b[1] - pad <= lon <= b[3] + pad):
                    continue
                d = 0.0 if point_in_poly(lat, lon, r["srings"]) else dist_to_poly_m(lat, lon, r["srings"])
                if d <= a.near:
                    out.append((i, d))
        return out

    # Arrival features -> owning landmarks
    for r in arrivals:
        r["own"] = owners(*r["pt"])

    # Service roads touching a property: candidate junction nodes
    t1 = time.time()
    want = set(); svc_keep = []
    for wid, st, ids, la, lo in service:
        own = set()
        for k in range(len(ids)):
            for i, _ in owners(la[k], lo[k]):
                own.add(i)
        if own:
            svc_keep.append((wid, st, ids, la, lo, own))
            want.update(ids)
    print(f"service ways near a property: {len(svc_keep)} ({time.time() - t1:.0f} s)", flush=True)
    junc = pass2_junctions(a.pbf, want)
    stats["pass2_s"] = round(time.time() - t1, 1)
    seen = set()
    for wid, st, ids, la, lo, own in svc_keep:
        for k in range(len(ids)):
            j = junc.get(ids[k])
            if j is None or (ids[k], wid) in seen:
                continue
            seen.add((ids[k], wid))
            tags = dict(st)
            tags["road"] = j[0]; tags["road_class"] = j[1]; tags["way"] = f"w{wid}"
            tags["end"] = "yes" if k in (0, len(ids) - 1) else "no"
            o2 = owners(la[k], lo[k])
            arrivals.append({"id": f"n{ids[k]}", "kind": "service_junction", "tags": tags, "pt": (la[k], lo[k]),
                             "own": o2 if o2 else [(i, -1.0) for i in own]})
    print(f"service junctions with public roads: {sum(1 for r in arrivals if r['kind'] == 'service_junction')}", flush=True)

    # Wikidata
    wd_by_osm, wd_by_q, wd_extra = {}, {}, []
    if a.wikidata:
        items = json.load(open(a.wikidata, encoding="utf-8"))
        for it in items:
            wd_by_q[it["q"]] = it
            for oid in it.get("osm", []):
                wd_by_osm[oid] = it
        linked = set()
        for r in landmarks:
            t = r["tags"]
            it = wd_by_osm.get(r["id"]) or wd_by_q.get(t.get("wikidata", ""))
            if it:
                r["wd"] = it; linked.add(it["q"])
        wd_extra = [it for it in items if it["q"] not in linked and it.get("lat") is not None]
        stats["wikidata"] = {"items": len(items), "linked_to_osm_landmark": len(linked), "standalone": len(wd_extra)}
        print("wikidata:", stats["wikidata"], flush=True)

    # Suspect coordinates from Overture: stacked pins and town-centre placeholders
    suspects = []
    if a.overture:
        suspects, sst = overture_suspects(a.overture, places, a.stack_min)
        stats["suspects"] = sst
        print("suspects:", sst, flush=True)
    for p, name, lat, lon in places:
        suspects.append(("place", lat, lon, 0, f"{name} ({p})"))

    # ------------------------------------------------------------------ write tiles
    os.makedirs(a.out, exist_ok=True)
    tiles = {}

    def tkey(lat, lon):
        return (round(math.floor(lat / TILE) * TILE, 4), round(math.floor(lon / TILE) * TILE, 4))

    for i, r in enumerate(landmarks):
        tiles.setdefault(tkey(*r["rep"]), {"L": [], "W": [], "S": []})["L"].append(i)
    for it in wd_extra:
        tiles.setdefault(tkey(it["lat"], it["lon"]), {"L": [], "W": [], "S": []})["W"].append(it)
    for s in suspects:
        tiles.setdefault(tkey(s[1], s[2]), {"L": [], "W": [], "S": []})["S"].append(s)
    by_owner = {}
    for j, r in enumerate(arrivals):
        for i, d in r.get("own", []):
            by_owner.setdefault(i, []).append((j, d))

    man_tiles = []; cat_count = {}; kind_count = {}; tot_raw = tot_size = 0
    for (ty, tx), tl in sorted(tiles.items()):
        lines = [f"#landmarks\t1\t{ty:g}\t{tx:g}"]
        local = {}
        tl["L"].sort(key=lambda i: landmarks[i]["id"])
        for i in tl["L"]:
            local[i] = len(local)
        for i in tl["L"]:
            r = landmarks[i]; t = r["tags"]
            cat_count[r["cat"]] = cat_count.get(r["cat"], 0) + 1
            alts = []
            for k in NAME_KEYS:
                for v in (t.get(k) or "").split(";"):
                    v = clean(v)
                    if v and v != clean(t.get("name")) and v not in alts and k != "brand":
                        alts.append(v)
            wd = r.get("wd")
            wdpos = f"{round((wd['lat'] - ty) * 1e5)},{round((wd['lon'] - tx) * 1e5)},{wd['q']},{wd.get('ref', '')}" if wd and wd.get("lat") is not None else ""
            b = r["bbox"]
            lines.append("\t".join([
                "L", r["id"], r["cat"], clean(t.get("name")), "|".join(alts), clean(t.get("brand", ""), 40),
                clean(t.get("brand:wikidata", ""), 20), clean(t.get("wikidata", ""), 20),
                str(round((r["rep"][0] - ty) * 1e5)), str(round((r["rep"][1] - tx) * 1e5)),
                ",".join(str(round(v * 1e5)) for v in ((b[0] - ty), (b[1] - tx), (b[2] - ty), (b[3] - tx))),
                enc_rings(r["srings"], ty, tx) if r["srings"] else "", wdpos, tagstr(t, LM_TAGS)]))
        # arrival features of this tile's landmarks (a feature shared by landmarks in two tiles is written twice)
        afs = {}
        for i in tl["L"]:
            for j, d in by_owner.get(i, []):
                afs.setdefault(j, []).append((local[i], d))
        for j in sorted(afs, key=lambda j: (arrivals[j]["kind"], arrivals[j]["id"])):
            r = arrivals[j]
            kind_count[r["kind"]] = kind_count.get(r["kind"], 0) + 1
            own = ",".join(f"{li}:{max(-1, round(d))}" for li, d in sorted(afs[j]))
            geom = enc_rings(r["srings"], ty, tx) if r.get("srings") else ""
            tags = tagstr(r["tags"], ARRIVAL_TAGS) if r["kind"] != "service_junction" else tagstr(r["tags"], ARRIVAL_TAGS + ("road", "road_class", "way", "end"))
            lines.append("\t".join(["A", r["id"], r["kind"], own, str(round((r["pt"][0] - ty) * 1e5)),
                                    str(round((r["pt"][1] - tx) * 1e5)), tags, geom]))
        for it in sorted(tl["W"], key=lambda it: it["q"]):
            cat_count["wikidata:" + it["cat"]] = cat_count.get("wikidata:" + it["cat"], 0) + 1
            lines.append("\t".join(["W", it["q"], it["cat"], clean(it.get("name")), "|".join(clean(x) for x in it.get("alt", [])[:4] if clean(x)),
                                    str(round((it["lat"] - ty) * 1e5)), str(round((it["lon"] - tx) * 1e5)),
                                    clean(it.get("admin", ""), 40), it.get("ref", "")]))
        for s in sorted(tl["S"]):
            lines.append("\t".join(["S", s[0], str(round((s[1] - ty) * 1e5)), str(round((s[2] - tx) * 1e5)), str(s[3]), clean(s[4], 120)]))
        text = ("\n".join(lines) + "\n").encode("utf-8")
        co = zlib.compressobj(9, zlib.DEFLATED, -15)
        blob = co.compress(text) + co.flush()
        fname = f"landmarks-{ty:g}_{tx:g}.bin"
        with open(os.path.join(a.out, fname), "wb") as f:
            f.write(blob)
        man_tiles.append({"key": f"{ty:g}_{tx:g}", "bbox": [tx, ty, round(tx + TILE, 4), round(ty + TILE, 4)], "file": fname,
                          "size": len(blob), "rawBytes": len(text), "landmarks": len(tl["L"])})
        tot_raw += len(text); tot_size += len(blob)

    built = time.strftime("%Y-%m-%d")
    man = {"name": "Landmarks (OpenStreetMap)", "format": 1, "tileDeg": TILE, "built": built, "tolerance_m": a.tolerance,
           "source": os.path.basename(a.pbf),
           "attribution": "Landmarks © OpenStreetMap contributors (ODbL)" + (", Wikidata (CC0)" if a.wikidata else "") +
                          (", Overture Maps Foundation" if a.overture else ""),
           "tiles": man_tiles, "size": tot_size, "rawBytes": tot_raw, "landmarks": len(landmarks)}
    with open(os.path.join(a.out, "landmarks-manifest.json"), "w", encoding="utf-8") as f:
        json.dump(man, f, indent=1)
    extra = ""
    if a.wikidata:
        extra += "Wikidata coordinates and labels: CC0 1.0 (https://www.wikidata.org/wiki/Wikidata:Licensing).\n"
    if a.overture:
        extra += "Suspect-coordinate table derived from Overture Maps Places (CDLA-Permissive-2.0 / Apache-2.0 / CC0-1.0), (c) Overture Maps Foundation.\n"
    with open(os.path.join(a.out, "LANDMARKS-LICENSE.txt"), "w", encoding="utf-8") as f:
        f.write(LICENSE_TEXT.format(pbf=os.path.basename(a.pbf), built=built, tol=a.tolerance, extra=extra))
    stats.update({"landmarks": len(landmarks), "per_category": dict(sorted(cat_count.items(), key=lambda kv: -kv[1])),
                  "arrival_per_kind_written": kind_count, "tiles": len(man_tiles), "size_bytes": tot_size, "raw_bytes": tot_raw,
                  "largest_tile_raw": max(t["rawBytes"] for t in man_tiles), "total_s": round(time.time() - T0, 1)})
    print(json.dumps(stats, indent=1))
    if a.stats:
        json.dump(stats, open(a.stats, "w"), indent=1)
    if a.dump:
        with open(a.dump, "w", encoding="utf-8") as f:
            for r in landmarks:
                f.write(json.dumps({"id": r["id"], "cat": r["cat"], "name": r["tags"].get("name"), "tags": r["tags"],
                                    "rep": r["rep"], "bbox": r["bbox"], "area": round(r["area"]),
                                    "rings": r["srings"]}, ensure_ascii=False) + "\n")


def overture_suspects(parquet, places, stack_min, placeholder_min=20):
    """Coordinates reused by many Overture places (exactly equal to 1e-6 deg).
    stack: >= stack_min distinct names on one coordinate (a building's tenants, a mall's shops, or a placeholder);
    placeholder: >= placeholder_min distinct names, or names listed in >= 3 different cities, on one coordinate
    (geocoder fallbacks: e.g. 231 Meta places in 13 different cities on one Quezon City point).
    Also measures whether OSM town nodes attract Overture points (they do not: see stats)."""
    import duckdb
    c = duckdb.connect()
    rows = c.sql(f"""SELECT round(lat,6) la, round(lon,6) lo, count(DISTINCT lower(name)) n, count(DISTINCT city) nc,
                            list(DISTINCT name)[1:3] names
                     FROM read_parquet('{parquet}') WHERE name IS NOT NULL GROUP BY 1,2 HAVING n >= 2""").fetchall()
    hist = {}
    out = []
    for la, lo, n, nc, names in rows:
        hist[min(n, 20)] = hist.get(min(n, 20), 0) + 1
        if n >= stack_min:
            kind = "placeholder" if (n >= placeholder_min or nc >= 3) else "stack"
            out.append((kind, la, lo, n, f"{nc} towns: " + " / ".join(clean(x, 30) for x in names)))
    # Do Overture points sit on OSM town nodes? Count within 2 m vs within 25 m (area ratio 156).
    pts = c.sql(f"SELECT lat, lon FROM read_parquet('{parquet}')").fetchall()
    g = Grid(0.002)
    for i, (p, name, la, lo) in enumerate(places):
        g.add_box(i, la - 0.0003, lo - 0.0003, la + 0.0003, lo + 0.0003)
    n25 = n2 = 0
    for la, lo in pts:
        for i in g.query(la, lo):
            d = math.hypot((la - places[i][2]) * M_PER_DEG, (lo - places[i][3]) * M_PER_DEG * math.cos(math.radians(la)))
            if d <= 25:
                n25 += 1
                if d <= 2:
                    n2 += 1
    sst = {"coords_shared_by_n_names": dict(sorted(hist.items())), "stack": sum(1 for o in out if o[0] == "stack"),
           "placeholder": sum(1 for o in out if o[0] == "placeholder"),
           "places_on_placeholders": sum(o[3] for o in out if o[0] == "placeholder"),
           "town_nodes": len(places), "pois_within_2m_of_town_nodes": n2, "pois_within_25m_of_town_nodes": n25,
           "expected_within_2m_if_uniform": round(n25 * 4 / 625, 1)}
    return out, sst


if __name__ == "__main__":
    main()
