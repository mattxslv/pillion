#!/usr/bin/env python3
"""
Offline places pack for the phone's destination search, from Overture Maps Places.

Overture Places is open data (each record keeps its source's licence: mostly CDLA-Permissive-2.0 (Meta,
Microsoft), Apache-2.0 (Foursquare), CC0-1.0 (AllThePlaces)). Unlike Google or Apple place data, it may be
shown on our own OpenStreetMap-based map. Attribution: "© Overture Maps Foundation" plus the source
licences (PLACES-LICENSE.txt, written next to the pack).

Writes:
  <out>/places-manifest.json   release, bbox, count, size, build date, licences
  <out>/places.bin             raw DEFLATE of UTF-8 text, Latin-1 characters only (the phone then keeps it
                               as a compact 8-bit string). Two table lines, then one place per line:
                                 #cities <TAB> city0 <TAB> city1 ...
                                 #cats <TAB> category0 <TAB> ...
                                 name <TAB> street <TAB> cityIndex <TAB> catIndex <TAB> confidence 0-9 <TAB> latE5 <TAB> lonE5
                               latE5 = round((lat - minLat) * 1e5), lonE5 = round((lon - minLon) * 1e5).
  <out>/PLACES-LICENSE.txt     attribution and licences

Usage:  pip install duckdb
        python tools/places/build_places.py --out <dir> [--release 2026-12-16.0]
                [--bbox 120.85,14.30,121.30,14.95] [--min-conf 0.3]
The default box is Metro Manila with nearby Rizal, Bulacan, Cavite and Laguna. Only the rows inside the box
are read, straight from Overture's public S3 bucket (no account needed, about a minute).
"""
import argparse, json, os, re, time, unicodedata, zlib

LICENSE_TEXT = """Places data: (c) Overture Maps Foundation, https://overturemaps.org
Overture Maps Places, release {release}. Each record keeps its source's licence:
{licences}
CDLA-Permissive-2.0: https://cdla.dev/permissive-2-0/
Apache-2.0: https://www.apache.org/licenses/LICENSE-2.0
CC0-1.0: https://creativecommons.org/publicdomain/zero/1.0/
Changes: filtered to the box {bbox}, confidence >= {min_conf}, not permanently closed, duplicates merged,
fields reduced to name, street, city, category, confidence and position.
"""


def fold(s):
    """Lowercase ASCII letters/digits only (accents dropped: Paranaque = Parañaque)."""
    s = unicodedata.normalize("NFKD", s or "")
    return re.sub(r"[^a-z0-9]", "", s.encode("ascii", "ignore").decode().lower())


def clean(s, n):
    s = re.sub(r"[\t\r\n]+", " ", (s or "").replace("\\n", " ")).strip()
    # Latin-1 only (no emoji/CJK) and length-preserving lowercase, so the phone's lowercased copy lines up.
    s = "".join(ch for ch in s if ord(ch) < 256 and len(ch.lower()) == 1)
    s = re.sub(r"\s{2,}", " ", s)
    return s[:n].strip()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--release", default="2026-12-16.0")
    ap.add_argument("--bbox", default="120.85,14.30,121.30,14.95", help="minLon,minLat,maxLon,maxLat")
    ap.add_argument("--min-conf", type=float, default=0.3)
    ap.add_argument("--parquet", help="local extract with columns name,cat,tax,confidence,street,city,lat,lon,src,lic,operating_status")
    a = ap.parse_args()
    x0, y0, x1, y1 = (float(v) for v in a.bbox.split(","))
    import duckdb
    t = time.time()
    c = duckdb.connect()
    if a.parquet:
        q = f"""SELECT name, cat, tax, confidence, street, city, lat, lon, src, lic, operating_status
                FROM read_parquet('{a.parquet}') WHERE lon BETWEEN {x0} AND {x1} AND lat BETWEEN {y0} AND {y1}"""
    else:
        c.sql("INSTALL httpfs; LOAD httpfs; SET s3_region='us-west-2';")
        q = f"""SELECT names.primary, basic_category, taxonomy.primary, confidence,
                addresses[1].freeform, addresses[1].locality,
                (bbox.ymin+bbox.ymax)/2, (bbox.xmin+bbox.xmax)/2, sources[1].dataset, sources[1].license, operating_status
                FROM read_parquet('s3://overturemaps-us-west-2/release/{a.release}/theme=places/type=place/*', hive_partitioning=1)
                WHERE bbox.xmin BETWEEN {x0} AND {x1} AND bbox.ymin BETWEEN {y0} AND {y1}"""
    rows = c.sql(q).fetchall()
    print(f"{len(rows)} places in the box ({time.time() - t:.0f} s)")

    # Filter, then merge duplicates: same folded name within ~60 m -> keep the most confident.
    best = {}
    for name, cat, tax, conf, street, city, lat, lon, src, lic, status in rows:
        if not name or conf is None or conf < a.min_conf or status == "permanently_closed":
            continue
        if lat is None or lon is None or not (x0 <= lon <= x1 and y0 <= lat <= y1):
            continue
        nm = clean(name, 70)
        key = fold(nm)
        if len(key) < 2:
            continue
        cell = (key, round(lat / 0.0006), round(lon / 0.0006))
        old = best.get(cell)
        if old is None or conf > old[4]:
            best[cell] = (key, nm, clean(street, 50), clean(city, 30), conf,
                          clean((cat or tax or "").replace("_", " "), 40), lat, lon, src or "?", lic or "?")

    cities, cats, lic_count, lines = {}, {}, {}, []

    def idx(table, v):
        if v not in table:
            table[v] = len(table)
        return str(table[v])

    for key, nm, street, city, conf, cat, lat, lon, src, lic in sorted(best.values()):
        lic_count[(src, lic)] = lic_count.get((src, lic), 0) + 1
        lines.append("\t".join([nm, street, idx(cities, city), idx(cats, cat), str(min(9, int(conf * 10))),
                                str(round((lat - y0) * 1e5)), str(round((lon - x0) * 1e5))]))
    head = ["#cities\t" + "\t".join(cities), "#cats\t" + "\t".join(cats)]
    text = ("\n".join(head + lines) + "\n").encode("utf-8")
    co = zlib.compressobj(9, zlib.DEFLATED, -15)
    blob = co.compress(text) + co.flush()
    os.makedirs(a.out, exist_ok=True)
    with open(os.path.join(a.out, "places.bin"), "wb") as f:
        f.write(blob)
    lic_list = sorted(lic_count.items(), key=lambda kv: -kv[1])
    man = {"name": "Places (Overture Maps)", "release": a.release, "bbox": [x0, y0, x1, y1], "count": len(lines),
           "rawBytes": len(text), "size": len(blob), "file": "places.bin", "built": time.strftime("%Y-%m-%d"),
           "minConfidence": a.min_conf, "format": 1,
           "attribution": "Places © Overture Maps Foundation (CDLA-Permissive-2.0 / Apache-2.0 / CC0-1.0)",
           "sources": [{"dataset": s, "license": l, "count": n} for (s, l), n in lic_list]}
    with open(os.path.join(a.out, "places-manifest.json"), "w", encoding="utf-8") as f:
        json.dump(man, f, indent=1)
    with open(os.path.join(a.out, "PLACES-LICENSE.txt"), "w", encoding="utf-8") as f:
        f.write(LICENSE_TEXT.format(release=a.release, bbox=a.bbox, min_conf=a.min_conf,
                                    licences="\n".join(f"  {s}: {l} ({n} places)" for (s, l), n in lic_list)))
    print(f"{len(lines)} places, {len(cities)} cities, {len(cats)} categories, "
          f"{len(text) / 1e6:.1f} MB text, {len(blob) / 1e6:.1f} MB compressed -> {a.out}")


if __name__ == "__main__":
    main()
