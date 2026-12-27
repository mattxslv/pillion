#!/usr/bin/env python3
"""
Offline places pack for the phone's destination search, from Overture Maps Places.

Overture Places is open data (each record keeps its source's licence: mostly CDLA-Permissive-2.0 (Meta,
Microsoft), Apache-2.0 (Foursquare), CC0-1.0 (AllThePlaces)). Unlike Google or Apple place data, it may be
shown on our own OpenStreetMap-based map. Attribution: "© Overture Maps Foundation" plus the source
licences (PLACES-LICENSE.txt, written next to the pack).

Writes:
  <out>/places-manifest.json   release, bbox, count, size, build date, licences; with --tiles: format 2, a
                               list of tiles {key, bbox, file, size, count} (the phone loads only the tiles
                               around the rider / the place being checked)
  <out>/places.bin             (or places-<lat>_<lon>.bin per tile) raw DEFLATE of UTF-8 text, Latin-1 characters only (the phone then keeps it
                               as a compact 8-bit string). Two table lines, then one place per line:
                                 #cities <TAB> city0 <TAB> city1 ...
                                 #cats <TAB> category0 <TAB> ...
                                 name <TAB> street <TAB> cityIndex <TAB> catIndex <TAB> confidence 0-9 <TAB> latE5 <TAB> lonE5
                                 [<TAB> upstream letter, format 3 only: m meta, f foursquare, s microsoft,
                                  a alltheplaces, u uberall, p pinmeto, d dac, o opentravel]
                               latE5 = round((lat - minLat) * 1e5), lonE5 = round((lon - minLon) * 1e5).
  <out>/PLACES-LICENSE.txt     attribution and licences
With --tiles and --format 3 (default): places3-<lat>_<lon>.bin (the same text in deflated blocks of --lpb lines) +
places-index.bin (nationwide name index) instead of places-*.bin; see name_index.py and docs/GEOCODING.md.

Usage:  pip install duckdb
        python tools/places/build_places.py --out <dir> [--release 2026-12-16.0]
                [--bbox 120.85,14.30,121.30,14.95] [--min-conf 0.3] [--tiles 0.5]
--tiles D: the box is cut into D-degree tiles (nationwide pack: --bbox 116.9,4.5,126.7,21.2 --tiles 0.5).
The default box is Metro Manila with nearby Rizal, Bulacan, Cavite and Laguna. Only the rows inside the box
are read, straight from Overture's public S3 bucket (no account needed, about a minute).
"""
import argparse, json, math, os, re, sys, time, unicodedata, zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from pack_licenses import places_license  # noqa: E402


# Overture sources[].dataset -> one-letter code in format-3 tile lines (keep in sync with NameIndex.UPSTREAM).
UPSTREAM_CODE = {"meta": "m", "foursquare": "f", "microsoft": "s", "alltheplaces": "a", "uberall": "u",
                 "pinmeto": "p", "dac": "d", "opentravel": "o"}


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
    ap.add_argument("--tiles", type=float, default=0, help="tile size in degrees (0 = one file)")
    ap.add_argument("--format", type=int, default=3, choices=(2, 3),
                    help="with --tiles: 3 = block-deflated tiles + nationwide name index (name_index.py), 2 = old tiles")
    ap.add_argument("--lpb", type=int, default=128, help="format 3: place lines per block")
    ap.add_argument("--admin", help="format 3: folder with admin-areas.bin + admin-manifest.json (build_admin.py) to include")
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

    lic_count = {}
    os.makedirs(a.out, exist_ok=True)

    def pack_text(items, oy, ox):
        """Tile text (two table lines, then one place per line): positions relative to (oy, ox)."""
        cities, cats, lines = {}, {}, []

        def idx(table, v):
            if v not in table:
                table[v] = len(table)
            return str(table[v])

        for key, nm, street, city, conf, cat, lat, lon, src, lic in sorted(items):
            lic_count[(src, lic)] = lic_count.get((src, lic), 0) + 1
            row = [nm, street, idx(cities, city), idx(cats, cat), str(min(9, int(conf * 10))),
                   str(round((lat - oy) * 1e5)), str(round((lon - ox) * 1e5))]
            if a.format == 3:
                # 8th field: the Overture upstream dataset as one letter (NameIndex.UPSTREAM), so the confidence
                # layer can tell Overture-Foursquare from Overture-Meta. Format 2 keeps 7 fields.
                row.append(UPSTREAM_CODE.get((src or "").lower(), ""))
            lines.append("\t".join(row))
        head = ["#cities\t" + "\t".join(cities), "#cats\t" + "\t".join(cats)]
        return "\n".join(head + lines) + "\n"

    def write_pack(items, oy, ox, fname):
        """One pack file (one DEFLATE stream): positions relative to (oy, ox). Returns (count, rawBytes, size)."""
        text = pack_text(items, oy, ox).encode("utf-8")
        co = zlib.compressobj(9, zlib.DEFLATED, -15)
        blob = co.compress(text) + co.flush()
        with open(os.path.join(a.out, fname), "wb") as f:
            f.write(blob)
        return text.count(b"\n") - 2, len(text), len(blob)

    man = {"name": "Places (Overture Maps)", "release": a.release, "bbox": [x0, y0, x1, y1], "built": time.strftime("%Y-%m-%d"),
           "minConfidence": a.min_conf,
           "attribution": "Places © Overture Maps Foundation (CDLA-Permissive-2.0 / Apache-2.0 / CC0-1.0)"}
    if a.tiles > 0:
        d = a.tiles
        by_tile = {}
        for v in best.values():
            lat, lon = v[6], v[7]
            ty, tx = math.floor(lat / d) * d, math.floor(lon / d) * d
            by_tile.setdefault((round(ty, 4), round(tx, 4)), []).append(v)
        tiles = []
        if a.format == 3:
            from name_index import write_format3, add_admin
            texts = [(f"{ty:g}_{tx:g}", [tx, ty, round(tx + d, 4), round(ty + d, 4)], pack_text(items, ty, tx))
                     for (ty, tx), items in sorted(by_tile.items())]
            tiles, idx = write_format3(a.out, texts, a.lpb)
            man.update({"lpb": a.lpb, "index": idx})
            if a.admin:
                add_admin(a.out, man, a.admin)
        for (ty, tx), items in (sorted(by_tile.items()) if a.format == 2 else []):
            fname = f"places-{ty:g}_{tx:g}.bin"
            n, raw, size = write_pack(items, ty, tx, fname)
            tiles.append({"key": f"{ty:g}_{tx:g}", "bbox": [tx, ty, round(tx + d, 4), round(ty + d, 4)], "file": fname,
                          "size": size, "rawBytes": raw, "count": n})
        # Format 3 lists its tiles under "tiles3" (an older navcore.js must not read blocked tiles as one stream).
        man.update({"format": a.format, "tileDeg": d, ("tiles3" if a.format == 3 else "tiles"): tiles, "count": sum(t["count"] for t in tiles),
                    "size": sum(t["size"] for t in tiles), "rawBytes": sum(t["rawBytes"] for t in tiles)})
        text = b"x" * man["rawBytes"]; blob = b"x" * man["size"]; lines = range(man["count"])
        print(f"{len(tiles)} tiles, largest {max(t['rawBytes'] for t in tiles) / 1e6:.1f} MB text")
    else:
        n, raw, size = write_pack(best.values(), y0, x0, "places.bin")
        man.update({"format": 1, "file": "places.bin", "count": n, "rawBytes": raw, "size": size})
        text = b"x" * raw; blob = b"x" * size; lines = range(n)
    lic_list = sorted(lic_count.items(), key=lambda kv: -kv[1])
    man["sources"] = [{"dataset": s, "license": l, "count": n} for (s, l), n in lic_list]
    cities = {}; cats = {}
    with open(os.path.join(a.out, "places-manifest.json"), "w", encoding="utf-8") as f:
        json.dump(man, f, indent=1)
    with open(os.path.join(a.out, "PLACES-LICENSE.txt"), "w", encoding="utf-8") as f:
        f.write(places_license(a.release, a.bbox, a.min_conf, lic_list, admin=bool(a.format == 3 and a.tiles > 0 and a.admin),
                               upstream_kept=a.format == 3 and a.tiles > 0))
    print(f"{len(lines)} places, {len(text) / 1e6:.1f} MB text, {len(blob) / 1e6:.1f} MB compressed -> {a.out}")


if __name__ == "__main__":
    main()
