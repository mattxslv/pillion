#!/usr/bin/env python3
"""
Evaluation helper (tools only): OSM admin boundaries (boundary=administrative, admin_level 4 = province,
6 = city/municipality) as simplified polygons, so the landmark evaluation can test "outside the stated admin
area" without the geocode layer. The app's own admin locator belongs to the geocode layer.

Output text, one polygon per line:  level <TAB> name <TAB> osmId <TAB> rings
rings as in the landmark pack (docs/POI_ACCURACY.md) with tile origin 0,0.

Usage: python -I tools/places/osm_landmarks_admin.py --pbf ../data/osm/philippines-latest.osm.pbf --out ../work-poi/admin.txt
"""
import argparse, os, sys, time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from osm_landmarks_geo import simplify_ring
from osm_landmarks import enc_rings, clean


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pbf", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--tolerance", type=float, default=20.0)
    a = ap.parse_args()
    import osmium
    from osmium.filter import KeyFilter, TagFilter
    t0 = time.time()
    n = 0
    with open(a.out, "w", encoding="utf-8") as f:
        fp = (osmium.FileProcessor(a.pbf).with_locations("flex_mem")
              .with_areas(TagFilter(("boundary", "administrative")))
              .with_filter(KeyFilter("admin_level")))
        for o in fp:
            if not o.is_area():
                continue
            lv = o.tags.get("admin_level")
            if lv not in ("4", "6") or o.tags.get("boundary") != "administrative" or not o.tags.get("name"):
                continue
            rings = []
            for outer in o.outer_rings():
                rings.append((True, simplify_ring([(p.lat, p.lon) for p in outer], a.tolerance)))
                for inner in o.inner_rings(outer):
                    rings.append((False, simplify_ring([(p.lat, p.lon) for p in inner], a.tolerance)))
            oid = ("w" if o.from_way() else "r") + str(o.orig_id())
            f.write(f"{lv}\t{clean(o.tags['name'])}\t{oid}\t{enc_rings(rings, 0, 0)}\n")
            n += 1
    print(f"{n} admin polygons in {time.time() - t0:.0f} s -> {a.out}")


if __name__ == "__main__":
    main()
