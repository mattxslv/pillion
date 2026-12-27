"""Builds the phone home-map styles (phonejs/map-style-day.json, map-style-night.json) from OpenFreeMap's
"liberty" style, recoloured with the dash palette (navcore DashTheme.DAY / NIGHT), so the phone map (MapLibre)
looks like the dash map (our own renderer). Same OpenStreetMap data, same tiles / fonts / icons from
OpenFreeMap (free, no key); only colours change and most shop icons are dropped (the dash shows none).

  python -I tools/mapstyle/make_style.py <liberty.json> <out-dir>
  (liberty.json = https://tiles.openfreemap.org/styles/liberty)

Re-run when OpenFreeMap changes the style or the dash palette changes. The app downloads the styles from the
phonejs/ folder on GitHub (like navcore.js), so colour changes reach the phone without a new build.
"""
import copy
import json
import sys

# DashTheme.DAY / NIGHT (navcore/src/commonMain/kotlin/app/pillion/nav/render/DashTheme.kt)
DAY = dict(bg="#F8F7F7", minor="#B1C0CF", major="#95ACC7", casing="#A7B7C7", path="#D3DCE6",
           building="#E8E9ED", park="#C6EBD0", wood="#B4E2BF", water="#90DAEE", label="#4A5868",
           halo="rgba(255,255,255,0.94)", plaza="#EDEEF1", rail="#C9CFD8", boundary="#B9A9C9",
           residential="#F3F3F3", school="#ECEEF2", hospital="#F6E6E9", sand="#F1EEE6", major_label="#3C4856")
NIGHT = dict(bg="#1C3B5A", minor="#6579AC", major="#7B88AE", casing="#4D5F8C", path="#3D5A77",
             building="#264B6E", park="#1E4350", wood="#1A3C48", water="#12304F", label="#FFFFFF",
             halo="rgba(28,59,90,0.9)", plaza="#2A4A6A", rail="#4A6283", boundary="#6A6A9A",
             residential="#1F405F", school="#22425F", hospital="#2E4560", sand="#294866", major_label="#FFFFFF")

MAJOR = ("motorway", "trunk_primary", "trunk", "primary")
DROP = {"building-3d", "road_area_pattern", "natural_earth",
        "road_one_way_arrow", "road_one_way_arrow_opposite"}
# place / building names one zoom earlier than liberty (like Google Maps); collisions keep them readable
MINZOOM = {"poi_r1": 14, "poi_r7": 15, "poi_r20": 16}


def recolour(style, p):
    s = copy.deepcopy(style)
    out = []
    for l in s["layers"]:
        lid, t = l["id"], l["type"]
        if lid in DROP:
            continue
        if lid in MINZOOM:
            l["minzoom"] = MINZOOM[lid]
        paint = l.setdefault("paint", {})
        if t == "background":
            paint["background-color"] = p["bg"]
        elif t == "fill":
            c = {"park": p["park"], "landcover_wood": p["wood"], "landcover_grass": p["park"], "landcover_wetland": p["park"],
                 "water": p["water"], "building": p["building"], "landuse_residential": p["residential"],
                 "landuse_school": p["school"], "landuse_hospital": p["hospital"], "landuse_cemetery": p["park"],
                 "landuse_pitch": p["park"], "landuse_track": p["park"], "landcover_sand": p["sand"],
                 "aeroway_fill": p["plaza"], "landcover_ice": p["bg"]}.get(lid)
            if c:
                paint["fill-color"] = c
                paint.pop("fill-pattern", None)
                if lid == "building":
                    # liberty draws flat buildings only to zoom 14 and 3-D ones above (dropped here: the map is
                    # top-down), so the flat layer is used at every zoom.
                    l.pop("maxzoom", None)
                    paint["fill-color"] = "#2C5680" if p is NIGHT else "#E4E6EB"
                    paint["fill-outline-color"] = "#3D6893" if p is NIGHT else "#CFD3DB"
                    paint["fill-opacity"] = 1
        elif t == "line":
            if lid.startswith("waterway"):
                paint["line-color"] = p["water"]
            elif lid == "park_outline":
                paint["line-color"] = p["park"]
            elif "rail" in lid:
                paint["line-color"] = p["rail"]
            elif lid.startswith("boundary"):
                paint["line-color"] = p["boundary"]
            elif lid.startswith("aeroway"):
                paint["line-color"] = p["plaza"]
            elif lid.startswith(("road_", "tunnel_", "bridge_")):
                if lid.endswith("_casing"):
                    paint["line-color"] = p["casing"]
                elif "path" in lid:
                    paint["line-color"] = p["path"]
                    paint.pop("line-dasharray", None)
                elif any(m in lid for m in MAJOR):
                    paint["line-color"] = p["major"]
                else:
                    paint["line-color"] = p["minor"]
        elif t == "symbol":
            if "text-field" in l.get("layout", {}):
                major = lid.startswith("label_") or lid == "highway-name-major"
                paint["text-color"] = p["major_label"] if major else p["label"]
                paint["text-halo-color"] = p["halo"]
                paint["text-halo-width"] = 1.4
            if lid.startswith(("poi_", "airport")):
                paint["icon-opacity"] = 0.85
        out.append(l)
    s["layers"] = out
    s["name"] = "Waypoint " + ("night" if p is NIGHT else "day") + " (OpenFreeMap liberty, dash colours)"
    return s


def main():
    src, out_dir = sys.argv[1], sys.argv[2]
    style = json.load(open(src, encoding="utf-8"))
    for name, p in (("day", DAY), ("night", NIGHT)):
        path = f"{out_dir}/map-style-{name}.json"
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            json.dump(recolour(style, p), f, ensure_ascii=False, separators=(",", ":"))
        print("wrote", path)


if __name__ == "__main__":
    main()
