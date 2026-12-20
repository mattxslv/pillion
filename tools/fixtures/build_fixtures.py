"""Convert raw OpenStreetMap (Overpass) + Valhalla responses into the compact text fixtures used by
navcore/navsim. Run once when refreshing fixtures; the outputs are committed so tests stay offline.

  python -I tools/fixtures/build_fixtures.py <osm.json> <valhalla_route.json> <out_dir> <name>

Data (c) OpenStreetMap contributors, ODbL 1.0. Route geometry/instructions computed by the public
Valhalla demo server (FOSSGIS) from OSM data, motorcycle costing.
"""
import json
import sys

DRIVABLE = {"motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential",
            "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link", "living_street"}


def decode_polyline6(s):
    pts, idx, lat, lon = [], 0, 0, 0
    while idx < len(s):
        for which in (0, 1):
            shift = result = 0
            while True:
                b = ord(s[idx]) - 63
                idx += 1
                result |= (b & 0x1F) << shift
                shift += 5
                if b < 0x20:
                    break
            d = ~(result >> 1) if result & 1 else result >> 1
            if which == 0:
                lat += d
            else:
                lon += d
        pts.append((lat / 1e6, lon / 1e6))
    return pts


def token(t):
    """`highway` or `highway/lanes/flags` (b bridge, t tunnel, layer), same as RoadNetwork.Way.token in Kotlin."""
    hw = t["highway"]
    try:
        ln = max(0, min(12, int((t.get("lanes") or "0").split(";")[0].strip())))
    except ValueError:
        ln = 0
    try:
        ly = max(-5, min(5, int((t.get("layer") or "0").strip())))
    except ValueError:
        ly = 0
    b = t.get("bridge") not in (None, "no")
    tn = t.get("tunnel") not in (None, "no", "building_passage")
    if ln == 0 and ly == 0 and not b and not tn:
        return hw
    return f"{hw}/{ln}/{'b' if b else ''}{'t' if tn else ''}{ly if ly != 0 else ''}"


def pick_name(names):
    """A real name over a route number ("1", "AH26"), like Online.kt."""
    import re
    out = ""
    for nm in names:
        if not out or (re.match(r"^(AH|N|E|R)?-?[0-9]+[A-Z]?$", out.strip()) and not re.match(r"^(AH|N|E|R)?-?[0-9]+[A-Z]?$", nm.strip())):
            out = nm
    return out


def clean(s):
    return (s or "").replace("|", "/").replace("\n", " ").strip()


def main(osm_path, route_path, out_dir, name):
    osm = json.load(open(osm_path, encoding="utf-8"))
    nodes = {e["id"]: (e["lat"], e["lon"]) for e in osm["elements"] if e["type"] == "node"}
    ways = [e for e in osm["elements"] if e["type"] == "way" and e["tags"].get("highway") in DRIVABLE]
    used, out_ways = {}, []
    for w in ways:
        t = w["tags"]
        ow = t.get("oneway", "no")
        oneway = 1 if ow in ("yes", "true", "1") else -1 if ow == "-1" else 0
        rb = 1 if t.get("junction") in ("roundabout", "circular") else 0
        if rb and oneway == 0:
            oneway = 1  # roundabouts are implicitly one-way in OSM
        ms = t.get("maxspeed", "0").split()[0]
        ms = int(ms) if ms.isdigit() else 0
        ids = []
        for nid in w["nodes"]:
            if nid not in nodes:
                continue
            if nid not in used:
                used[nid] = len(used)
            ids.append(used[nid])
        if len(ids) >= 2:
            out_ways.append((token(t), oneway, ms, rb, clean(t.get("name") or t.get("ref")), ids))
    with open(f"{out_dir}/{name}.roads.txt", "w", encoding="utf-8", newline="\n") as f:
        f.write("# navcore road fixture v1. Data (c) OpenStreetMap contributors, ODbL 1.0.\n")
        f.write("# N <lat> <lon>   (implicit index = order)\n")
        f.write("# W <highway> <oneway 1|0|-1> <maxspeedKmh> <roundabout 0|1> <name>|<node idx...>\n")
        for nid, _ in sorted(used.items(), key=lambda kv: kv[1]):
            la, lo = nodes[nid]
            f.write(f"N {la:.6f} {lo:.6f}\n")
        for hw, ow, ms, rb, nm, ids in out_ways:
            f.write(f"W {hw} {ow} {ms} {rb} {nm}|{' '.join(map(str, ids))}\n")

    route = json.load(open(route_path, encoding="utf-8"))
    leg = route["trip"]["legs"][0]
    pts = decode_polyline6(leg["shape"])
    with open(f"{out_dir}/{name}.route.txt", "w", encoding="utf-8", newline="\n") as f:
        f.write("# navcore route fixture v1. Valhalla (motorcycle costing) over OSM data, (c) OSM contributors, ODbL 1.0.\n")
        f.write("# P <lat> <lon>\n# M <beginShapeIdx> <valhallaType> <street>|<instruction>\n")
        for la, lo in pts:
            f.write(f"P {la:.6f} {lo:.6f}\n")
        for m in leg["maneuvers"]:
            street = clean(pick_name(m.get("street_names") or []))
            f.write(f"M {m['begin_shape_index']} {m['type']} {street}|{clean(m['instruction'])}\n")
    print(f"{len(used)} nodes, {len(out_ways)} ways, {len(pts)} route points, {len(leg['maneuvers'])} maneuvers")


if __name__ == "__main__":
    main(*sys.argv[1:5])
