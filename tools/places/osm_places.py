#!/usr/bin/env python3
"""
OpenStreetMap place nodes (city, town, suburb, quarter, neighbourhood, locality) from a .osm.pbf, for the admin pack's
informal districts (build_admin.py --osm-places). ODbL: "(c) OpenStreetMap contributors".
Usage: pip install osmium;  python -I tools/places/osm_places.py philippines-latest.osm.pbf places.json   (~3 s)
"""
import json, sys, time
import osmium

KINDS = ("suburb", "quarter", "neighbourhood", "city", "town", "locality")


def main():
    src, dst = sys.argv[1], sys.argv[2]
    t, out = time.time(), []
    flt = osmium.filter.TagFilter(*[("place", k) for k in KINDS])
    for o in osmium.FileProcessor(src, osmium.osm.NODE).with_filter(flt):
        if "name" in o.tags:
            out.append([o.tags["place"], o.tags["name"], o.tags.get("alt_name", ""), o.tags.get("old_name", ""),
                        round(o.location.lat, 5), round(o.location.lon, 5)])
    with open(dst, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False)
    print(f"{len(out)} place nodes in {time.time() - t:.1f} s -> {dst}")


if __name__ == "__main__":
    main()
