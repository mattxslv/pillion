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

# DAY: colours sampled from a Google Maps phone screenshot (Quezon City, Dec 2026): pale grey land, light
# grey-blue streets without outlines, blue-grey highways and main avenues, mint parks, pale yellow
# commercial areas, pink hospitals, grey campuses. NIGHT: DashTheme.NIGHT (navcore DashTheme.kt).
DAY = dict(bg="#F5F3F3", minor="#D8E0E7", major="#D3DCE5", casing="#D8E0E7", path="#E4E9EE",
           highway="#8AA4C0", highway_casing="#7C97B5", secondary="#8AA4C0", commercial="#F8F0DE",
           building="#E9EAEE", park="#C3F1D5", wood="#B7EBCB", water="#90DAEE", label="#525960",
           halo="rgba(255,255,255,0.96)", plaza="#EFECEC", rail="#C9CFD8", boundary="#B9A9C9",
           residential="#F5F3F3", school="#EFECEC", hospital="#FCE8E6", sand="#F3EFE3", major_label="#3D4F5E")
NIGHT = dict(bg="#1C3B5A", minor="#6579AC", major="#7B88AE", casing="#4D5F8C", path="#3D5A77",
             highway="#7B88AE", highway_casing="#4D5F8C", secondary="#7B88AE", commercial="#1F405F",
             building="#264B6E", park="#1E4350", wood="#1A3C48", water="#12304F", label="#FFFFFF",
             halo="rgba(28,59,90,0.9)", plaza="#2A4A6A", rail="#4A6283", boundary="#6A6A9A",
             residential="#1F405F", school="#22425F", hospital="#2E4560", sand="#294866", major_label="#FFFFFF")

MAJOR = ("motorway", "trunk_primary", "trunk", "primary")
# Like Google: highways and main avenues (motorway, trunk, primary: EDSA, Commonwealth, Quezon Ave) blue-grey,
# secondary avenues (Luzon Ave, Tandang Sora) the same blue-grey (OpenStreetMap often switches a road between
# primary and secondary mid-way; two shades showed as a cut in the road), tertiary and smaller streets light grey.
HIGHWAY_CLASSES = ["motorway", "trunk", "primary"]
DROP = {"building-3d", "road_area_pattern", "natural_earth",
        "road_one_way_arrow", "road_one_way_arrow_opposite"}
# place / building names much earlier than liberty (15 / 16 / 17), like Google Maps: the best-known places
# (top ranks: universities, malls, hospitals, landmarks) already from city zoom; collisions keep it readable
MINZOOM = {"poi_r1": 12}

# Google-Maps-like place pins (our own look; OpenStreetMap data): one colour per kind of place, the name in the
# same colour, beside the pin. The pin images ("wp-poi-<group>") are drawn by the app (HomeMap.poiPin) and by
# phonejs/home.html (styleimagemissing), so no sprite sheet is needed.
# (group, OpenMapTiles poi classes, label colour day, label colour night)
POI_GROUPS = [
    ("food", ["restaurant", "fast_food", "food_court", "bar", "pub", "beer", "biergarten", "ice_cream", "bakery"], "#D9640A", "#FFB067"),
    ("cafe", ["cafe"], "#D9640A", "#FFB067"),
    ("shop", ["shop", "grocery", "alcohol_shop", "clothing_store", "furniture", "hardware", "florist", "jewelry",
              "mobile_phone", "laundry", "books", "gift", "convenience", "supermarket", "marketplace"], "#3B5BDB", "#9DB6FF"),
    ("bank", ["bank", "atm", "money_transfer", "bureau_de_change"], "#5C62B8", "#B9BCF2"),
    ("health", ["hospital", "pharmacy", "doctors", "doctor", "dentist", "veterinary", "clinic"], "#C5221F", "#FF9C94"),
    ("lodging", ["lodging"], "#C2185B", "#FF9DBE"),
    ("fuel", ["fuel"], "#3B5BDB", "#9DB6FF"),
    ("car", ["car", "bicycle", "motorcycle"], "#3B5BDB", "#9DB6FF"),
    ("education", ["school", "college", "university", "library", "kindergarten"], "#3B5BDB", "#9DB6FF"),
    ("worship", ["place_of_worship"], "#3B5BDB", "#9DB6FF"),
    ("park", ["park", "playground", "garden", "zoo", "pitch", "stadium", "golf", "swimming", "campsite", "dog_park", "sports"], "#188038", "#8FE0A6"),
    ("fun", ["cinema", "theatre", "museum", "art_gallery", "attraction", "music", "castle", "monument", "entertainment"], "#0B8A9B", "#7FE3F0"),
    ("civic", ["town_hall", "police", "fire_station", "post", "prison", "embassy"], "#3B5BDB", "#9DB6FF"),
]
# Like Google Maps: food, shops / malls, banks, fuel, hospitals, hotels, churches and fun places win the space
# (placed first) and show early even when OpenStreetMap ranks them low; offices, schools, clubhouses and the rest
# only when zoomed well in. Places without a name are not drawn (a bare pin says nothing).
# Minimum zoom per rank layer: (priority kinds, the others); poi_r1 (top-ranked) shows everything from 12.
SPLIT_MINZOOM = {"poi_r7": (14, 16), "poi_r20": (14.5, 17)}
PRIORITY_GROUPS = ("food", "cafe", "shop", "bank", "fuel", "health", "lodging", "worship", "fun")
PRIORITY_CLASSES = [c for g, classes, _, _ in POI_GROUPS if g in PRIORITY_GROUPS for c in classes]


def poi_layout(l, night):
    lay = l.setdefault("layout", {})
    img = ["match", ["get", "class"]]
    col = ["match", ["get", "class"]]
    for g, classes, day_c, night_c in POI_GROUPS:
        img += [classes, "wp-poi-" + g]
        col += [classes, night_c if night else day_c]
    img.append("wp-poi-other")
    col.append("#9DB6FF" if night else "#3B5BDB")
    lay["icon-image"] = img
    lay["icon-anchor"] = "center"
    lay.pop("text-anchor", None)
    lay.pop("text-offset", None)
    lay["text-variable-anchor"] = ["left", "right"]
    lay["text-radial-offset"] = 1.25   # clear of the 30 px pin
    lay["text-justify"] = "auto"
    lay["text-font"] = ["Noto Sans Regular"]
    lay["text-size"] = 12.5
    lay["text-max-width"] = 8
    # placement order inside the layer: priority kinds first, then by OpenStreetMap rank
    lay["symbol-sort-key"] = ["+", ["match", ["get", "class"], PRIORITY_CLASSES, 0, 100], ["coalesce", ["get", "rank"], 99]]
    paint = l.setdefault("paint", {})
    paint["text-color"] = col
    paint["icon-opacity"] = 1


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
                    # top-down). Like Google Maps: no buildings zoomed out, they fade in from zoom 16.
                    l.pop("maxzoom", None)
                    l["minzoom"] = 15.5
                    paint["fill-color"] = "#2C5680" if p is NIGHT else "#E4E6EB"
                    paint["fill-outline-color"] = "#3D6893" if p is NIGHT else "#CFD3DB"
                    paint["fill-opacity"] = ["interpolate", ["linear"], ["zoom"], 15.5, 0, 16.3, 1]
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
                casing = lid.endswith("_casing")
                hw, other = (p["highway_casing"], p["casing"]) if casing else (p["highway"], p["major"])
                if "path" in lid and not casing:
                    paint["line-color"] = p["path"]
                    paint.pop("line-dasharray", None)
                elif "motorway" in lid:
                    paint["line-color"] = hw
                elif "trunk_primary" in lid:
                    paint["line-color"] = ["match", ["get", "class"], HIGHWAY_CLASSES, hw, other]
                elif "secondary_tertiary" in lid and not casing:
                    paint["line-color"] = ["match", ["get", "class"], "secondary", p["secondary"], p["major"]]
                elif casing:
                    paint["line-color"] = p["casing"]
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
            if lid in ("poi_r1", "poi_r7", "poi_r20"):
                poi_layout(l, p is NIGHT)
            if lid in ("poi_r1", "poi_r7", "poi_r20"):
                l["filter"] = ["all", l["filter"], ["has", "name"]]
            if lid in SPLIT_MINZOOM:
                # the priority kinds in their own layer above (placed first), the others later and from closer in
                zp, zo = SPLIT_MINZOOM[lid]
                major = copy.deepcopy(l)
                major["id"] = lid + "_major"; major["minzoom"] = zp
                major["filter"] = ["all", l["filter"], ["match", ["get", "class"], PRIORITY_CLASSES, True, False]]
                l["filter"] = ["all", l["filter"], ["match", ["get", "class"], PRIORITY_CLASSES, False, True]]
                l["minzoom"] = zo
                out.append(l)
                out.append(major)
                continue
        out.append(l)
        if lid == "landuse_residential":
            # commercial / retail areas: pale yellow like Google (liberty has no such layer)
            out.append({"id": "landuse_commercial", "type": "fill", "source": l["source"], "source-layer": l["source-layer"],
                        "filter": ["match", ["get", "class"], ["commercial", "retail"], True, False],
                        "paint": {"fill-color": p["commercial"]}})
    s["layers"] = out
    s["name"] = "Waypoint " + ("night" if p is NIGHT else "day") + " (OpenFreeMap liberty, dash colours)"
    return s


def main():
    src, out_dir = sys.argv[1], sys.argv[2]
    style = json.load(open(src, encoding="utf-8"))
    for name, p in (("day", DAY), ("night", NIGHT)):
        path = f"{out_dir}/map-style2-{name}.json"   # v2: wp-poi-* pins drawn by the app (older builds keep map-style-*.json)
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            json.dump(recolour(style, p), f, ensure_ascii=False, separators=(",", ":"))
        print("wrote", path)


if __name__ == "__main__":
    main()
