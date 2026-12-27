#!/usr/bin/env python3
"""
Places pack format 3: block-deflated tiles + a nationwide name-token index (see docs/GEOCODING.md).

Format 2 kept one DEFLATE stream per 0.5-degree tile, so a place could only be found by loading (inflating and
scanning) its whole tile: the phone loaded the tiles around the rider and nothing else, which made offline search
depend on the GPS position (a rider in Quezon City could not find "Abreeza Mall" in Davao). Format 3 keeps the same
tile text, but cut into independently deflated blocks of LPB lines, and adds one index file:

  places3-<lat>_<lon>.bin  block 0 = the tile's "#cities" and "#cats" lines; blocks 1.. = LPB place lines each
                           (the format-2 line format). The manifest lists every block's compressed length, so the
                           phone can read ONE block (NavHost.readChunk(file, offset, len, inflate=true)) or all of
                           them (whole tile, for the nearby scan that format 2 did).
  places-index.bin         block 0 = directory: one line per chunk "<firstKey>\\t<compressedLen base36>"; then
                           chunks, each a deflated text of lines "<token>\\t<id deltas base36, comma separated>",
                           tokens sorted, chunks split only between 3-letter keys (key = token[:3]). Place id =
                           tile's "first" + line number in the tile (tiles in manifest order, so ids are spatially
                           grouped: the ids of a tile are one range).

Tokens = PlaceText.words(name) (lowercase, Latin accents folded, split on non [a-z0-9]) with length >= 2 that are
not in PlaceText.GENERIC, plus the canonical spelling of abbreviations (sta -> santa, sto -> santo, ...) from
PhAddress.TOKEN_CANON. Keep these three lists in sync with the Kotlin side (tests check the samples).

Usage (convert an existing format-2 pack, no Overture download):
    python tools/places/name_index.py --from-pack ../ovt/ph --out ../work-geocode/ph3 [--lpb 128]
build_places.py --format 3 calls write_format3() directly.
"""
import argparse, json, os, re, time, zlib

# Kotlin PlaceText.GENERIC (PlaceIndex.kt): never indexed (they say little about which place is meant).
GENERIC = {
    "the", "of", "and", "at", "in", "near", "ng", "sa", "shop", "store", "branch", "inc", "corp", "co", "ltd",
    "ave", "avenue", "st", "street", "rd", "road", "blvd", "hwy", "highway", "cor", "corner", "ext", "extension",
    "city", "brgy", "barangay", "metro", "manila", "philippines", "ph", "village", "subd", "subdivision",
}
# Kotlin PhAddress.TOKEN_CANON: abbreviations also indexed under their full word.
TOKEN_CANON = {"sta": "santa", "sto": "santo", "gen": "general", "mt": "mount", "ft": "fort", "pres": "president",
               "sr": "senor", "dr": "doctor", "hosp": "hospital", "univ": "university", "mkt": "market",
               "ctr": "center", "centre": "center", "intl": "international", "natl": "national", "elem": "elementary",
               "pob": "poblacion", "bgc": "bonifacio", "qc": "quezon"}

_ACC = str.maketrans({**{c: "a" for c in "àáâãäå"}, "ç": "c", **{c: "e" for c in "èéêë"}, **{c: "i" for c in "ìíîï"},
                      "ñ": "n", **{c: "o" for c in "òóôõöø"}, **{c: "u" for c in "ùúûü"}, "ý": "y", "ÿ": "y"})
_SPLIT = re.compile(r"[^a-z0-9]+")


def words(s):
    """Kotlin PlaceText.words."""
    return [w for w in _SPLIT.split(s.lower().translate(_ACC)) if w]


def index_tokens(name):
    out = set()
    for w in words(name):
        if len(w) < 2 or w in GENERIC:
            continue
        out.add(w)
        c = TOKEN_CANON.get(w)
        if c and c != w:
            out.add(c)
    return out


def b36(n):
    if n == 0:
        return "0"
    s = ""
    while n:
        n, r = divmod(n, 36)
        s = "0123456789abcdefghijklmnopqrstuvwxyz"[r] + s
    return s


def deflate(b):
    co = zlib.compressobj(9, zlib.DEFLATED, -15)
    return co.compress(b) + co.flush()


def write_format3(out, tiles_text, lpb=128, chunk_bytes=24000, log=print):
    """tiles_text: list of (key, bbox, text) in manifest order (format-2 tile text). Returns (tile entries, index
    entry) for the manifest; writes places3-*.bin and places-index.bin into [out]."""
    t0 = time.time()
    entries, postings, first = [], {}, 0
    for key, bbox, text in tiles_text:
        lines = text.rstrip("\n").split("\n")
        # The two table lines; a place NAME may start with '#' too ("#1 Barbershop"), so only these two are the head.
        nh = sum(1 for l in lines[:2] if l.startswith("#cities\t") or l.startswith("#cats\t") or l in ("#cities", "#cats"))
        head, body = lines[:nh], lines[nh:]
        blobs = [deflate(("\n".join(head) + "\n").encode("utf-8"))]
        for i in range(0, len(body), lpb):
            blobs.append(deflate(("\n".join(body[i:i + lpb]) + "\n").encode("utf-8")))
        for i, line in enumerate(body):
            for tok in index_tokens(line.split("\t", 1)[0]):
                postings.setdefault(tok, []).append(first + i)
        fname = f"places3-{key}.bin"
        with open(os.path.join(out, fname), "wb") as f:
            for b in blobs:
                f.write(b)
        entries.append({"key": key, "bbox": bbox, "file": fname, "size": sum(len(b) for b in blobs),
                        "rawBytes": len(text.encode("utf-8")), "count": len(body), "first": first,
                        "blocks": ",".join(b36(len(b)) for b in blobs)})
        first += len(body)
    t1 = time.time()
    # Index chunks.
    toks = sorted(postings)
    chunks, cur, cur_len, cur_first, last_key = [], [], 0, None, None
    for t in toks:
        key = t[:3]
        if cur and key != last_key and cur_len >= chunk_bytes:
            chunks.append((cur_first, "".join(cur)))
            cur, cur_len, cur_first = [], 0, None
        ids = postings[t]
        prev, parts = 0, []
        for i in ids:
            parts.append(b36(i - prev)); prev = i
        line = t + "\t" + ",".join(parts) + "\n"
        if cur_first is None:
            cur_first = key
        cur.append(line); cur_len += len(line); last_key = key
    if cur:
        chunks.append((cur_first, "".join(cur)))
    blobs = [deflate(c.encode("ascii")) for _, c in chunks]
    directory = "".join(f"{k}\t{b36(len(b))}\n" for (k, _), b in zip(chunks, blobs))
    dblob = deflate(directory.encode("ascii"))
    with open(os.path.join(out, "places-index.bin"), "wb") as f:
        f.write(dblob)
        for b in blobs:
            f.write(b)
    n_post = sum(len(v) for v in postings.values())
    idx = {"file": "places-index.bin", "size": len(dblob) + sum(len(b) for b in blobs), "dir": len(dblob),
           "chunks": len(chunks), "tokens": len(toks), "postings": n_post,
           "rawBytes": sum(len(c) for _, c in chunks), "lpb": lpb,
           "largestChunkRaw": max(len(c) for _, c in chunks)}
    log(f"format 3: {len(entries)} tiles, {first} places, blocks of {lpb} lines: {sum(e['size'] for e in entries) / 1e6:.1f} MB "
        f"({t1 - t0:.1f} s); index {len(toks)} tokens, {n_post} postings, {len(chunks)} chunks, "
        f"{idx['size'] / 1e6:.1f} MB ({time.time() - t1:.1f} s)")
    return entries, idx


ADMIN_LICENSE = """
Administrative boundaries (admin-areas.bin): OCHA Common Operational Dataset - Administrative Boundaries,
Philippines (cod-ab-phl, https://data.humdata.org/dataset/cod-ab-phl), produced by NAMRIA and the Philippine Statistics
Authority; licence CC BY-IGO 3.0 (https://creativecommons.org/licenses/by/3.0/igo/legalcode). Changes: polygons
simplified, names normalised, PSGC codes kept.
Informal districts (admin-areas.bin): (c) OpenStreetMap contributors, ODbL 1.0 (https://opendatacommons.org/licenses/odbl/).
"""


def add_admin(out, man, admin_dir):
    """Copy the admin pack next to the places pack and list it in the manifest ("admin")."""
    import shutil
    with open(os.path.join(admin_dir, "admin-manifest.json"), encoding="utf-8") as f:
        man["admin"] = json.load(f)
    shutil.copyfile(os.path.join(admin_dir, man["admin"]["file"]), os.path.join(out, man["admin"]["file"]))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--from-pack", required=True, help="format-2 pack folder (places-manifest.json + places-*.bin)")
    ap.add_argument("--out", required=True)
    ap.add_argument("--lpb", type=int, default=128, help="place lines per block")
    ap.add_argument("--admin", help="folder with admin-areas.bin + admin-manifest.json (build_admin.py) to add to the pack")
    a = ap.parse_args()
    t = time.time()
    with open(os.path.join(a.from_pack, "places-manifest.json"), encoding="utf-8") as f:
        man = json.load(f)
    if man.get("format") != 2:
        raise SystemExit("needs a format-2 (tiled) pack")
    tiles = []
    for tl in man["tiles"]:
        with open(os.path.join(a.from_pack, tl["file"]), "rb") as f:
            tiles.append((tl["key"], tl["bbox"], zlib.decompress(f.read(), -15).decode("utf-8")))
    os.makedirs(a.out, exist_ok=True)
    entries, idx = write_format3(a.out, tiles, a.lpb)
    man.pop("tiles", None)
    # "tiles3", not "tiles": an older navcore.js must not read blocked tiles as one DEFLATE stream.
    man.update({"format": 3, "lpb": a.lpb, "tiles3": entries, "index": idx, "size": sum(e["size"] for e in entries),
                "built": man.get("built", "") + "+f3"})
    if a.admin:
        add_admin(a.out, man, a.admin)
    with open(os.path.join(a.out, "places-manifest.json"), "w", encoding="utf-8") as f:
        json.dump(man, f, indent=1)
    lic = os.path.join(a.from_pack, "PLACES-LICENSE.txt")
    if os.path.exists(lic):
        with open(lic, encoding="utf-8") as f, open(os.path.join(a.out, "PLACES-LICENSE.txt"), "w", encoding="utf-8") as g:
            text = f.read().split("\nAdministrative boundaries")[0]
            g.write(text + (ADMIN_LICENSE if a.admin else ""))
    print(f"done in {time.time() - t:.1f} s -> {a.out}")


if __name__ == "__main__":
    main()
