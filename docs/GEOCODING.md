# Offline geocoding: nationwide name search, Philippine addresses, admin areas

Written 2026-12-27 (accuracy rework, branch `acc/geocode`). Code: `navcore/src/commonMain/.../search/NameIndex.kt`,
`PhAddress.kt`, `AdminAreas.kt`, `AddressText.kt` (now a thin view over `PhAddress`), `jsMain/.../js/OfflinePlaces.kt`
(pack loading, `OfflineGeo` JSON API). Builders: `tools/places/build_places.py`, `name_index.py`, `build_admin.py`,
`osm_places.py`, `ph_names.py`. Checks: `tools/places/geocode_check.js`, `tools/places/admin_key_parity.js`.

## 1. Offline search depended on the rider's GPS position (measured)

Places pack format 2 had one DEFLATE stream per 0.5° tile, and `OfflinePlaces` loaded only the tiles within ~28 km of
the rider (at most 4). Same queries, same pack, real `navcore.js` in node (`suggest(query, lat, lon)`), rider at
Congressional / Visayas Ave (QC), in Davao, in Cebu, and with no fix (2026-12-27, before the change):

| query | rider QC | rider Davao | no GPS fix |
|---|---|---|---|
| SM Lanang Davao | "SM Lanang Premier, Davao City" **in Cainta** (a misplaced copy), 10 km | Sm Lanang Davao, 1 km | nothing |
| Abreeza Mall | "Island Grill, Abreeza Mall, **Marikina**" (street-only match) | Abreeza Ayala Malls, Davao | nothing |
| SM Seaside Cebu | "SM Seaside City – Ice Skating Rink, **Quezon City**" | Cebu Pacific counter in Davao | (whatever tiles were loaded) |
| SM City Dasmariñas | "SM City Dasmariñas Jeep Terminal, **Manila**" | nothing | nothing |
| Trinoma | TriNoma terminal, 3 km | nothing | Clinique "TriNoma" listed in Cebu |

121 random pack places searched by their own name (`bench_index.js`, deterministic sample, 60 of them > 100 km from
QC): own place in the top 8 for **49 / 121** (rider QC) and 50 / 121 (no fix). So: proven — the result depended on
where the rider was, and nothing outside ~28 km could be found offline.

## 2. Design chosen: block-deflated tiles + a nationwide name-token index (format 3)

Options considered:

- **SQLite FTS5 + R-Tree**: good queries, but the phone runs `navcore.js` in JavaScriptCore and only has
  `NavHost.readChunk(name, offset, len, inflate)` (text out); SQLite needs a Swift bridge, and Swift is only built in CI
  here (untestable locally). Rejected for now.
- **Load all tiles**: 72.6 MB of text (≈ 150 MB as JS strings). Rejected.
- **Token index + record store readable in chunks** (chosen): works unchanged on the phone and in node, no Swift change.

Format 3 (`places-manifest.json` `"format": 3`):

| file | content |
|---|---|
| `places-manifest.json` | as format 2, but `"format": 3`, the tile list under **`"tiles3"`** (not `"tiles"`), plus `"lpb"`, `"index"`, `"admin"` |
| `places3-<lat>_<lon>.bin` (278) | the same tile text as format 2 (two table lines `#cities`, `#cats`, then `name \t street \t cityIdx \t catIdx \t conf \t latE5 \t lonE5`), cut into independently raw-DEFLATEd blocks: block 0 = the two table lines, blocks 1.. = 128 place lines each. The manifest tile entry has `"first"` (global id of its first place), `"count"` and `"blocks"` (compressed length of every block, base36, comma separated). |
| `places-index.bin` | block 0 = directory, one line per chunk `firstKey \t compressedLen(base36)`; then 368 chunks, each a deflated text of `token \t delta,delta,…` (place ids, base36 deltas), tokens sorted, a chunk boundary only between 3-letter keys (`key = token[:3]`). Manifest `"index": {file, size, dir, chunks, tokens, postings, rawBytes, lpb, largestChunkRaw}`. |
| `admin-areas.bin` | the admin pack (section 4); manifest `"admin": {…}` |

Place id = tile `first` + line number in the tile; tiles are in manifest (south-west first) order, so a tile's ids are
one range and "candidates nearest a point" is a cheap sort by tile. Tokens = `PlaceText.words(name)` of length ≥ 2,
not in `PlaceText.GENERIC`, plus the full word of unambiguous abbreviations (`PhAddress.TOKEN_CANON`: sta → santa,
sto → santo, gen → general, mt → mount…), so "Santa Lucia" finds "Sta. Lucia".

A query (`NameIndex.search`): postings of each distinctive word (prefix match while typing, whole word for shares),
candidate sets in order (1) names with every word, (2) names with every non-place word (Overture keeps the town in the
city field: "SM Lanang Premier", city "Davao City"), (3) every word but one; at most 150 candidates, nearest the
anchor first when a set is bigger; then the 128-line blocks holding them are inflated and scored exactly like the
tile scan (`PlaceText.score` / `scoreShared`, confidence, distance penalty). The anchor is the town / province /
informal district the query names (`OfflinePlaces.namedArea`, via the admin pack; a city wins over a same-named
province, "Bacolod City" over the municipality of Bacolod; ambiguous names such as "Naga" give no anchor), else the
rider, else none.

`OfflinePlaces.search` (used by `suggest`, `suggestOnline`, Online.kt and ShareResolver) now returns the nationwide
matches merged with the old whole-tile scan around the rider (street / category matches nearby), sorted
**name matches first, then score** (SEARCH.md: "a shop beats the street it is on" — this is what stops the
"Island Grill, Abreeza Mall, Marikina" street match from beating the real mall). With no GPS fix the tile scan is
skipped (it used to search "whatever tiles were loaded"). Format 1 / 2 packs still work (tile scan only, status line
says "search near you only (update the map for nationwide search)").

### Sizes and build time (Overture 2026-12-16.0, 1 092 595 places, PC)

| | format 2 (before) | format 3 (now) |
|---|---|---|
| tiles | 28.4 MB (278 files) | 34.5 MB (278 files, 128-line blocks; 64 → 36.4 MB, 256 → 32.7 MB) |
| name index | — | 6.4 MB (252 543 tokens, 3.53 M postings, 368 chunks, largest 149 kB text) |
| admin pack | — | 8.9 MB |
| **total download** | 28.4 MB | **49.8 MB** (+21.4 MB) |
| build | ~35 s | `build_places.py --parquet ph.parquet --tiles 0.5 --admin <dir>`: 34.5 s total (index 2.7 s); `build_admin.py` 36 s; `osm_places.py` 2 s |

### Measured in node 24 (PC; the iPhone's JavaScriptCore runs without JIT and is NOT measured — expect several times slower)

`node --expose-gc tools/places/geocode_check.js phonejs/navcore.js <pack>` (129 queries: 29 hand-written + 100 pack
names), `work-geocode/bench/*.js` for the rest:

| | result |
|---|---|
| init (index directory + admin area table) | 113–183 ms (3 runs), +1.4 MB heap |
| nationwide name search only, rider QC (cold / warm), 129 queries | median 3.6–5.9 / 3.5–5.7 ms, p90 14–18 / 9–15 ms, max 51 ms (3 runs); ~265 kB inflated per query |
| nationwide name search, no GPS fix | median 2.9–4.7 ms, p90 8–15 ms |
| full `suggest()` (nationwide + tile scan near QC), 121 pack names | median 68 ms, p90 219 ms (before: 75 / 302 ms — the tile scan dominates, unchanged) |
| own place in top 8, 121 random pack names, rider QC | **107 / 121** (before 49), top 1: 89 (before 45) |
| same, no GPS fix | **113 / 121** (before 50), top 1: 95 (before 42) |
| heap of index + admin caches when full | +19 MB (index chunk / block caches) + 20 MB (admin polygons, 42 k barangay names, key map); both released after 10 idle minutes (`OfflinePlaces.tick`) |

"Davao from QC" (`geocode_check.js`, all pass, rider in QC and with no fix): "SM Lanang Davao", "SM Seaside Cebu",
"Abreeza Mall", "Robinsons Place Iloilo", "SM City General Santos" each have a result inside the right city (checked
with `locate`) in the top 8. Typed far-away queries from QC now go to the right city (SM Seaside Cebu, IT Park Cebu, SM
City Bacolod, Robinsons Place Iloilo, Vigan Cathedral, Burnham Park Baguio, Jollibee Dumaguete, …). Still wrong at the
top: Overture's misplaced copies whose name says the town ("SM Naga City" listed in Quezon City; "Ayala Center Cebu" on
P. Tuazon Blvd QC; "Abreeza Mall, Davao City" placed in Iloilo) — the right place is in the list, and an
admin check (`locate` vs the town in the name) is what flags them; that is the confidence layer's job.

## 3. Philippine addresses (`PhAddress`)

- `normalize(s)`: folded (ñ = n, accents dropped; display text untouched), punctuation dropped, abbreviations expanded:
  Brgy./Bgy./Brg. → barangay, Blk./Bk → block, Lt → lot, Ph 2 → phase 2 (only before a number / roman numeral, so "PH"
  alone stays), Subd → subdivision, Sta./Sto. → santa/santo, Ave/Av → avenue, Hwy/Hiway → highway, Rd → road, Ext →
  extension, Blvd, Cor → corner, Gen → general, Gov/Governor's → governor, Mt, Ft, Natl, Pob → poblacion, Bldg, Flr…;
  "St" = street at the end of a name, saint before one; "Dr" = drive at the end, doctor before a name.
- `adminKey(s)`: comparison key of a place name: aliases (QC → quezon city, BGC → bonifacio global city, SJDM → san
  jose del monte, Dasma → dasmarinas, GenTri / Gen. Trias → general trias, CDO → cagayan de oro, GenSan → general
  santos, Nova → novaliches, NCR / MM → metro manila, Pque, Mla, MOA…), and admin wrappers dropped ("City of X" = "X
  City" = "x", "Brgy. X" = "x", "Municipality of X", "Province of X"; "Quezon City" and numbered barangays "Barangay
  176" keep their word).
- `classify(name, admin?, context)` → REGION / PROVINCE / CITY / BARANGAY / DISTRICT / STREET / BUSINESS. Informal
  districts (Cubao, Ortigas, BGC, Divisoria, Diliman, Project 8, Eastwood, Alabang, IT Park…) are DISTRICT, never
  admin units; with an admin lookup and the address's city as context, a name that is an actual barangay there
  ("Fairview, Quezon City") is BARANGAY.
- `parse(address, admin?)` → `Parts {houseNo, unit, building, block, lot, phase, street, crossStreet, purok, sitio,
  subdivision, barangay, district, city, province, region, zip, extra}`: comma segments; from the end ZIP (leading
  "1116 Metro Manila" or trailing "Antipolo City 1870"), region, province ("Lucena, Quezon": a province name that is
  also a town is the province when a town precedes it), city; then from the start: block / lot / phase anywhere
  ("Blk 5 Lot 12 Ph 2", "B12 L4 Phase II"), purok / sitio / zone, unit / floor ("Unit 1203", "2nd Floor", "G/F"),
  building, the street segment (house number "#45", "12-B"; "cor." / "corner" / "&" → cross street; "near X" → extra
  landmark), subdivision (Subd./Village/Homes/Heights/Estates…), barangay ("Brgy. X", or known to the admin pack),
  district. Without the admin pack only built-in lists are used (~400 towns, all provinces, regions, districts).
- `AddressText.parse` (used by ShareResolver) keeps its 4-field result (`number, street, district, city`) but is now
  computed by `PhAddress.parse` (with the admin pack once loaded: `OfflinePlaces.adminAreas()` sets
  `AddressText.adminLookup`); the full parse is in `Parsed.parts`.

Tests: `PhAddressTest` (53 address strings written from general knowledge of PH address styles, normalisation,
aliases, kinds), `ShareMatchTest.addressParts` unchanged and green.

## 4. Administrative areas (`AdminAreas`)

### Licences (checked 2026-12-27)

| dataset | licence | verdict |
|---|---|---|
| OCHA COD-AB Philippines, <https://data.humdata.org/dataset/cod-ab-phl> (HDX API `package_show?id=cod-ab-phl`: licence "Creative Commons Attribution for Intergovernmental Organisations (CC BY-IGO)", <http://creativecommons.org/licenses/by/3.0/igo/legalcode>; source NAMRIA + PSA; resources updated 2026-12-18, `valid_from` 2025-02-13) | CC BY-IGO 3.0: reuse, adaptation, redistribution with attribution | **used** (boundaries levels 1–4 + PSGC codes). Attribution: "Boundaries: NAMRIA and PSA via OCHA COD-AB (CC BY-IGO 3.0)" (in the manifest `admin.attribution`, appended to the places attribution line). |
| PSA PSGC, <https://psa.gov.ph/classification/psgc> (site returns 403 to scripts; terms from <https://psa.gov.ph/terms-of-use> via search: site material "classified under Open Data with Creative Commons Attribution License (cc-by)", CC BY 4.0) | CC BY 4.0 | names / codes come through COD-AB (its `srcid` = PSGC code); the PSGC file itself was not downloaded |
| github.com/faeldon/philippines-json-maps | repo MIT (LICENSE: "Copyright (c) James Faeldon"); data derived from COD-AB → CC BY-IGO (README: credit NAMRIA and PSA through OCHA COD-AB) | not used (same upstream, older; COD-AB used directly) |
| OpenStreetMap admin boundaries / place nodes (Geofabrik `philippines-latest.osm.pbf`) | ODbL 1.0 | **used for informal districts only** (place=suburb/quarter/neighbourhood/locality nodes, 21 579); OSM barangay polygons not used (COD-AB is complete: 42 048 barangays) |
| GeoNames PH dump, <https://download.geonames.org/export/dump/> (readme: "Creative Commons Attribution 4.0 License") | CC BY 4.0 | downloaded and checked, **not used yet** (alias source for a later step) |

### Pack `admin-areas.bin` (format 1, built by `build_admin.py`)

Independently deflated text blocks (lengths in the manifest `admin.blocks`): block 0 = area table (19 regions,
90 provinces incl. the four NCR districts, 1 643 cities / municipalities: level, PSGC, parent, name, alt names, bbox,
polygon block); block 1 = barangay names + precomputed name keys; block 2 = OSM districts (points + keys); then one
polygon block per region / province / city, a city block also holding its barangays' polygons. Polygons:
Douglas–Peucker in metres, E5 delta text, holes as extra rings (even-odd). Format details: docstring of
`build_admin.py`.

Simplification chosen by measurement (4 441 sample points = every ~250th Overture place position; "same" = same
result as the unsimplified COD-AB polygons):

| tolerance m (region, province, city, barangay) | size | same city | same barangay |
|---|---|---|---|
| 300, 200, 80, 30 | 5.9 MB | 99.32 % | 97.86 % |
| 150, 100, 40, 15 | 7.3 MB | 99.64 % | 98.92 % |
| **100, 60, 20, 8 (used)** | **8.6 MB** (8.9 MB with name keys) | **99.77 %** | **99.32 %** |

(90 of the 4 441 points are outside every polygon even unsimplified: Sabah / sea inside the pack's box.)

Name keys for the 63 627 barangay and district names are precomputed at build time (`ph_names.py`, a Python twin of
`PhAddress.normalize / adminKey` that reads the abbreviation / alias tables from `PhAddress.kt` itself); computing
them in JavaScriptCore would take seconds. `node tools/places/admin_key_parity.js phonejs/navcore.js <admin dir>`:
**63 627 names, 0 mismatches**.

Measured (node, PC, 2 runs): `locate` median 1.5–2.9 ms, p90 2.3–4.8 ms (300 Metro Manila points), median 1.5–2.8 ms / p90 8–16 ms (500
points across the country, more polygon blocks to read); first `find` that needs barangay / district names ~0.4 s
(reads and splits the two name blocks, once); town / province `find` needs only the area table.

### Known gaps

- **BGC**: COD-AB still puts the Fort Bonifacio barangays (Post Proper Northside / Southside…) in the City of Makati
  (the Makati–Taguig dispute), so `locate` in BGC says Makati, and the OSM "Bonifacio Global City" district point is
  filed under Makati. A "BGC, Taguig" share checked against `locate` alone would look wrong — the confidence layer
  should treat a Makati/Taguig mismatch inside BGC as a known boundary dispute (or rely on the district).
- **Reclaimed land / coast**: COD-AB coastlines leave out some reclaimed land (SM Seaside on Cebu's South Road
  Properties is 540 m outside Cebu City's polygon). `locate` snaps to the nearest city / barangay within 1 km and
  returns `exact = false`.
- **Informal districts are points**, not polygons (OSM nodes); `contains` / `distanceM` treat them as a 1.5 km radius.
  Some well-known districts are not nodes in OSM (Ortigas Center, Divisoria in Manila) and are missing from the pack;
  `PhAddress.isInformalDistrict` still knows them by name.
- NCR has no provinces: `AdminLocation.province` for an NCR city is its COD-AB district ("Metropolitan Manila Second
  District").
- Overture position errors (misplaced Facebook-page copies) are untouched; `locate` makes them detectable.

## 5. Public Kotlin API (for the confidence / resolver layers)

```kotlin
// commonMain app.pillion.nav.search
object PhAddress {
    enum class Kind { REGION, PROVINCE, CITY, BARANGAY, DISTRICT, STREET, BUSINESS }
    fun interface AdminLookup { fun level(name: String, context: List<String>): Int? }   // AdminAreas implements it
    class Parts(houseNo, unit, building, block, lot, phase, street, crossStreet, purok, sitio, subdivision,
                barangay, district, city, province, region, zip: String, extra: List<String>) { val adminHints: List<String> }
    fun parse(address: String, admin: AdminLookup? = null): Parts
    fun normalize(s: String): String
    fun adminKey(s: String): String
    fun classify(name: String, admin: AdminLookup? = null, context: List<String> = emptyList()): Kind
    fun isInformalDistrict(name: String): Boolean
    fun isProvince(name: String): Boolean; fun isRegion(name: String): Boolean; fun looksLikeCity(name: String): Boolean
    val TOKEN_CANON: Map<String, String>; val ALIASES: Map<String, String>
}

class AdminArea(val id: Int, val level: Int, val psgc: String, val name: String, val altNames: List<String>,
                val parentId: Int, val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double,
                val kind: String) { val isDistrict: Boolean; val center: LatLng; fun inBox(lat, lon, padDeg = 0.0): Boolean }
class AdminLocation(val barangay: AdminArea?, val city: AdminArea?, val province: AdminArea?, val region: AdminArea?,
                    val exact: Boolean, val districts: List<AdminArea>)
class AdminAreas(store: AdminAreas.Store) : PhAddress.AdminLookup {
    companion object { const val REGION = 1; PROVINCE = 2; CITY = 3; BARANGAY = 4; DISTRICT = 5; SNAP_M = 1000.0;
                       DISTRICT_NEAR_M = 1500.0; DISTRICT_RADIUS_M = 1500.0 }
    fun locate(lat: Double, lon: Double): AdminLocation
    fun find(name: String, context: List<String> = emptyList(), levels: Set<Int>? = null, limit: Int = 20): List<AdminArea>
    fun contains(a: AdminArea, lat: Double, lon: Double, padM: Double = 0.0): Boolean
    fun distanceM(a: AdminArea, lat: Double, lon: Double): Double          // 0 inside, else metres to the border
    fun polygon(a: AdminArea): List<List<LatLng>>
    fun area(id: Int): AdminArea?; fun chain(a: AdminArea): List<AdminArea>   // a, parent, ..., region
    fun childrenOf(a: AdminArea): List<AdminArea>; fun barangays(city: AdminArea): List<AdminArea>
}

class NameIndex(store: NameIndex.Store, tiles: List<NameIndex.Tile>, lpb: Int, source: String = "Overture Maps") {
    fun search(query: String, anchor: LatLng?, limit: Int = 8, exact: Boolean = false, maxFetch: Int = 150,
               placeWord: (String) -> Boolean = { false }, within: ((LatLng) -> Boolean)? = null): List<Place>
    fun postings(token: String, prefix: Boolean, cap: Int = 200_000): IntArray?
    fun place(id: Int): Place?
}

// jsMain app.pillion.nav.js
object OfflinePlaces {
    fun search(query: String, near: LatLng?, limit: Int, exact: Boolean = false): List<Place>          // nationwide + nearby tiles
    fun searchNationwide(query: String, near: LatLng?, limit: Int, exact: Boolean = false): List<Place>
    fun namedArea(query: String): AdminArea?        // the town / province / district a query names, if unambiguous
    fun adminAreas(): AdminAreas?                   // null without the admin pack
    fun locate(lat: Double, lon: Double): AdminLocation?
    fun findAdmin(name: String, context: List<String> = emptyList(), levels: Set<Int>? = null): List<AdminArea>
    fun nameIndex(): NameIndex?
}
@JsExport object OfflineGeo {   // JSON strings, for node tests / the app
    fun locate(lat: Double, lon: Double): String; fun findAdmin(name: String, contextCsv: String): String
    fun distanceToArea(id: Int, lat: Double, lon: Double): Double; fun parseAddress(address: String): String
    fun searchNationwide(query: String, lat: Double, lon: Double, limit: Int, exact: Boolean): String
    fun adminKey(s: String): String; fun normalize(s: String): String; fun ready(): String
}
```

Suggested use for admin checks instead of Nominatim / Photon bounding boxes: `find(townWord, otherWordsOfTheShare,
setOf(CITY, PROVINCE, BARANGAY, DISTRICT))` → candidate areas; `distanceM(area, lat, lon)` (0 = inside) for each
candidate position; `locate(lat, lon)` to name where a candidate really is ("listed in Quezon City, the share says
Naga"). Districts have no polygon (radius check). `PhPlaces.isPlace` is unchanged (the resolver decides whether to
widen it with `find`).

## 6. Building and shipping

```
python -I tools/places/osm_places.py ../data/osm/philippines-latest.osm.pbf work/places.json
python -I tools/places/build_admin.py --codab <dir of phl_admin1..4.geojson from cod-ab-phl geojson zip> \
       --osm-places work/places.json --out work/admin --tol 100,60,20,8 [--eval 4441 --eval-points pts.txt]
python tools/places/build_places.py --out <pack> --parquet ../ovt/ph.parquet --bbox 116.9,4.5,126.7,21.2 --tiles 0.5 \
       --admin work/admin                       # format 3 (default); --format 2 = old tiles
# or convert an existing format-2 pack:  python tools/places/name_index.py --from-pack ../ovt/ph --out <pack> --admin work/admin
node tools/places/admin_key_parity.js phonejs/navcore.js work/admin
node --expose-gc tools/places/geocode_check.js phonejs/navcore.js <pack>
```

Upload the whole `<pack>` folder to the `mapdata` branch (`OfflineMap.baseUrl`): `places-manifest.json`,
`places3-*.bin` (278), `places-index.bin`, `admin-areas.bin`, `PLACES-LICENSE.txt` (with `--admin` the builder
appends the COD-AB / OpenStreetMap lines). `OfflinePlaces.download` fetches the manifest, then every file it lists that is
missing or of a different size (tiles, index, admin pack), and deletes files of the previous pack the new manifest no
longer lists (the old `places-*.bin`). Older app builds without `readChunk` keep searching online only. An older
`navcore.js` finds no `"tiles"` in a format-3 manifest and reports "Places: not available yet on the map server",
keeping its format-2 files (it would otherwise have read each blocked tile as one DEFLATE stream and seen only its
first block).

Not verified: anything on the iPhone (JavaScriptCore speed and memory, the download of the ~50 MB pack, the Swift
`readChunk` with offset/length on many small blocks).

## 7. Wave 2 additions (2026-12-27)

**Upstream dataset per place.** Format-3 place lines carry an 8th field, one letter for Overture's
`sources[0].dataset`: `m` meta, `f` foursquare, `s` microsoft, `a` alltheplaces, `u` uberall, `p` pinmeto, `d` dac,
`o` opentravel (`build_places.py` `UPSTREAM_CODE` = `NameIndex.UPSTREAM`). `NameIndex` and the tile scan
(`PlaceIndex`, one-line hook) fill `Place.upstream` ("meta", "foursquare"…), which `Confidence.upstreamOf` already
understands, so Overture-Foursquare and Overture-Meta count as different upstreams. Format 1 / 2 lines have 7 fields
→ `upstream = ""` (Confidence then falls back to "overture"). Cost: +0.2 MB (tiles 34.7 MB). Counts in the current
pack: meta 1 044 259, foursquare 35 902, microsoft 6 259, alltheplaces 5 504, uberall 622, pinmeto 31, dac 17,
opentravel 1.

**Licence files** (`tools/places/pack_licenses.py`, texts in `tools/places/licenses/`):
- `PLACES-LICENSE.txt` (17.5 kB): Overture citation, one line per source with counts, the changes made, Foursquare's
  `NOTICE.txt` in full (Apache-2.0 §4(d)), the full CDLA-Permissive-2.0 text (its §2.1: the recipient must "make
  available the text of this agreement with the shared Data" — a URL alone is not enough), the full Apache-2.0
  text (§4(a)), the CC0 URL, and for the admin pack the COD-AB CC BY 3.0 IGO credit + licence URI and the ODbL
  statement for the OSM district points. Written by `build_places.py` and by `name_index.py --from-pack`.
- `MAP-LICENSE.txt`: written by `tools/mappack/build_mappack.py` ("Contains information from OpenStreetMap, which is
  made available here under the Open Database License (ODbL) 1.0: https://opendatacommons.org/licenses/odbl/1-0/",
  source extract, build date, changes). `publish_packs.sh` writes one for the map pack already on the branch.
- `LANDMARKS-LICENSE.txt` (POI agent's builder) credits "(c) OpenStreetMap contributors, ODbL 1.0" but did not say
  the database is made available under ODbL nor give the ODbL URI (ODbL §4.2); `publish_packs.sh` appends that
  statement (and points the Overture-derived suspect table to PLACES-LICENSE.txt) when it is missing. The POI
  builder's `LICENSE_TEXT` should get the same sentence.

**Hosting** (`tools/places/publish_packs.sh <places pack> <landmarks dir> [stage dir] [remote]`): fetches
`fork/mapdata` (github.com/mattxslv/pillion, served as `https://raw.githubusercontent.com/mattxslv/pillion/mapdata/`
= `OfflineMap.baseUrl`), makes a worktree, adds `places3-*.bin`, `places-index.bin`, `admin-areas.bin`,
`PLACES-LICENSE.txt`, `landmarks-*`, `LANDMARKS-LICENSE.txt`, keeps the map pack (`manifest.json`, `index.txt`,
`part0..2.bin`) and the format-2 `places-*.bin`, and writes ONE `places-manifest.json` listing both `"tiles"`
(format 2, for older app scripts) and `"tiles3"` + `"index"` + `"admin"` (format 3). Commits one orphan commit (as the
mappack workflow does), **does not push**. Checked on the staged branch: the old `navcore.js` still searches the
format-2 tiles, the new one uses format 3 (`geocode_check.js`: all pass). The mappack workflow's "keep" step now also
keeps `admin-areas*`, `landmarks*` and `LANDMARKS-LICENSE.txt` (it kept only `places*` before, so the next map rebuild
would have dropped them).

Sizes (staged 2026-12-27): branch 844 files, 281.1 MB; largest files `part0.bin` / `part1.bin` 94.4 MB (GitHub warns
over 50 MB, rejects over 100 MB; raw.githubusercontent.com serves them). A new app script downloads for places
**282 files, 50.1 MB** (278 tiles 34.7 MB + index 6.4 MB + admin 8.9 MB + manifest 110 kB + licence); landmarks 278
files, 10.5 MB.

**Cold start, `node --jitless`** (V8 interpreter only, closer to JavaScriptCore without JIT; zlib inflate is native in
both node and the app; 3 runs, PC — still NOT the iPhone): script load 32 ms; index + admin init 63–65 ms; FIRST
nationwide query 309–317 ms; then 60 nationwide queries median 37–47 ms, p90 168–170 ms, max ~430–450 ms; first
`locate` 298–446 ms (reads the district list and the city block), then 100 Metro Manila locates median 5–9 ms, p90
48–76 ms; first barangay-level `find` 280–457 ms; `parseAddress` 2–3 ms; first `suggest()` including loading the
tiles around QC 724–980 ms. With JIT: first query 118 ms, median 6 ms / p90 18 ms, locate median 2 ms.
