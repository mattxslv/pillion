# POI position accuracy: landmark pack + PositionCheck

Why: open place data names the RIGHT business but sometimes puts it in the wrong place. Overture's
`confidence` is *existence* confidence, not position accuracy. This layer gives the confidence / arrival layers
independent evidence about a candidate's position: OpenStreetMap property outlines (malls, campuses,
hospitals…), Wikidata coordinates, and coordinates that many unrelated listings reuse (stacked pins and
geocoder placeholders). It never averages coordinates and never overwrites a position silently: it returns
evidence and, when one landmark is uniquely identified, a *proposed* position.

Code: `tools/places/osm_landmarks.py` (pack builder; helpers `osm_landmarks_geo.py`, `osm_landmarks_admin.py`,
`osm_landmarks_eval.sh`), `tools/places/wikidata_landmarks.py`, `navcore/.../search/Landmarks.kt` (reader +
identity matching), `search/PositionCheck.kt` (checks), `js/LandmarkPack.kt` (phone loader), tests
`commonTest/PositionCheckTest.kt`, evaluation `jvmTest/LandmarkEvalTest.kt`.

## Building

```
pip install osmium duckdb          # pyosmium 4.x has Windows wheels; no osmium-tool needed
python -I tools/places/wikidata_landmarks.py --cache ../work-poi/data/wikidata --out ../work-poi/data/wikidata/landmarks.json
python -X utf8 -I tools/places/osm_landmarks.py --pbf ../data/osm/philippines-latest.osm.pbf --out ../work-poi/landmarks \
    --wikidata ../work-poi/data/wikidata/landmarks.json --overture ../ovt/ph.parquet \
    --stats ../work-poi/landmarks-stats.json [--dump all.jsonl] [--tolerance 5]
```

Measured 2026-12-27 on the PC (Geofabrik philippines-latest, 618 MB): pass 1 (locations + libosmium area
assembly of ways and multipolygon relations) 63 s, pass 2 (service-road junctions) 20 s, total 102 s with the
Overture table. Output: **276 tiles, 10.5 MB compressed (38.0 MB text)**, largest tile 4.6 MB text
(14.5_121, Metro Manila: 8 409 landmarks, parse 49 ms on the JVM). Wikidata: 6 SPARQL queries, cached.

| category | count | category | count |
|---|---|---|---|
| school | 50 432 | college | 1 854 |
| government (office=government) | 10 662 | station | 1 399 |
| townhall | 10 172 | retail_area (landuse=retail) | 1 323 |
| fuel | 9 768 | mall | 1 093 |
| building (named retail/commercial) | 8 281 | department_store | 1 083 |
| supermarket | 3 316 | university | 757 |
| clinic | 2 727 | museum | 401 |
| park (named) | 2 431 | airport / terminal | 190 / 65 |
| attraction | 2 127 | theme_park | 61 |
| market | 2 087 | Wikidata-only points | 501 |
| hospital | 1 998 | **total** | **112 728** |

Arrival features written (counted once per owning tile): service_junction 82 931, gate 25 365, parking 9 587,
entrance 8 558, parking_entrance 1 124, moto_parking 496.

Outline simplification (Douglas–Peucker, measured on the 30 000 mall / campus / hospital / school / market /
airport outlines, 403 907 vertices): 1 m -> 316 k vertices, area change p99 0.9 %; 2 m -> 303 k, p99 2.3 %;
**5 m -> 277 k, p99 7.9 %** (max 65 %, only tiny 4-6-vertex buildings); 10 m -> 251 k, p99 34 %. 5 m was chosen:
the outline moves by at most 5 m, far below the 75 / 150 m tolerances below, and 10 m starts to distort
real buildings. Coordinates are stored at 1e-5° (~1.1 m).

Not included (honest gaps): shop=* POIs other than mall/supermarket/department store (e.g. motorcycle shops),
unnamed buildings, OSM admin polygons (geocode layer).

## Pack format (format 1)

`landmarks-manifest.json`: `{name, format: 1, tileDeg: 0.5, built, tolerance_m, source, attribution,
tiles: [{key, bbox:[minLon,minLat,maxLon,maxLat], file, size, rawBytes, landmarks}], size, rawBytes, landmarks}`.
`landmarks-<lat>_<lon>.bin`: raw DEFLATE (like the places pack) of UTF-8 text, Latin-1 characters only. A
landmark lives in the tile of its representative point (its outline may cross into the next tile: callers load
the tiles around the point, `LandmarkPack.index` does). All coordinates are E5 integers relative to the tile
origin: `lat = originLat + v / 1e5`.

```
#landmarks <TAB> 1 <TAB> originLat <TAB> originLon
L  id  category  name  altNames(|)  brand  brand:wikidata  wikidata  repLat  repLon  bbox  rings  wdPos  tags
A  id  kind  owners  lat  lon  tags  rings
W  Qid  category  name  altNames(|)  lat  lon  adminLabel  coordRef
S  kind  lat  lon  count  label
```

- `L` (OSM landmark): `id` = `n123` / `w123` / `r123`; `category` from the table above; `altNames` = name:en,
  alt_name, old_name, official_name, short_name, name:tl, loc_name (`;`-lists split); `rep` = a point inside the
  outline (area centroid of the largest outer ring when inside, else the middle of the widest inside stretch of
  a horizontal line); `bbox` = `minLat,minLon,maxLat,maxLon`; `rings` empty for nodes, else `;`-separated rings,
  each `o` (outer) or `i` (hole) followed by a comma list: first lat,lon pair absolute (vs origin), then deltas
  from the previous point; not closed. `wdPos` = `lat,lon,Qid,ref` (Wikidata's P625 for the linked item, see
  below) or empty. `tags` = `k=v;…` of addr:city, addr:street, addr:province, operator, access, opening_hours.
- `A` (arrival feature, written after the landmarks it belongs to): `kind` = `entrance` (entrance=*),
  `parking_entrance` (amenity=parking_entrance), `parking` (amenity=parking, area or node; rings given for
  areas, lat/lon = inside point), `moto_parking` (amenity=motorcycle_parking), `gate` (barrier=gate|lift_gate),
  `service_junction` (a node where a highway=service way that touches the property meets a public road:
  motorway…living_street/road and links). `owners` = `i:d,i:d` = index of the owning `L` line in this tile
  (0-based, `L` lines only) and distance in metres to its outline (0 = inside, -1 = only the service way touches
  the property). Features count when inside or within 50 m of an outline (75 m of a point landmark).
  `tags` (when present): entrance, access, motorcycle, motor_vehicle, vehicle, foot, barrier, parking, fee,
  capacity, capacity:motorcycle, service, oneway, name, ref, level, amenity, highway, covered, opening_hours;
  service_junction adds `road=<public road name or ref>`, `road_class`, `way=w<service way id>`, `end=yes|no`
  (the junction is an end node of the service way). A feature shared by landmarks in two tiles is written in both.
- `W` (Wikidata item with a coordinate and no OSM landmark linked): category mall / hospital / university /
  college / airport; `coordRef` = how P625 is referenced (below).
- `S` (suspect coordinate): `stack` = 4-19 differently named Overture places on exactly this point (1e-6°);
  `placeholder` = 20+ names, or names listed in 3+ different towns, on one point; `place` = an OSM
  city/town/municipality node. `label` = `<n> towns: name / name / name` (Overture rows) or `Name (city)`.

## Kotlin API

```kotlin
// search/Landmarks.kt
class LandmarkTile(text: String) { val originLat; val originLon; val landmarks: List<Landmark>;
                                   val arrivals: List<ArrivalFeature>; val suspects: List<SuspectPoint>; fun boxDistanceM(p) }
class LandmarkIndex(tiles: List<LandmarkTile> = emptyList()) {
    fun add(t: LandmarkTile); val landmarks; val suspects
    fun near(p: LatLng, radiusM: Double): List<Landmark>
    fun suspectsNear(p: LatLng, radiusM: Double): List<SuspectPoint>
    fun byId(id: String): List<Landmark> }
class Landmark(id, category, name, altNames, brand, brandWikidata, wikidata, rep: LatLng, minLat, minLon, maxLat, maxLon,
               …, wikidataPos: LatLng?, wikidataRef: String, tags: Map<String,String>) {
    val source: String /* osm|wikidata */; val hasOutline; val ref: String /* "relation/8646163" */
    var arrivals: List<ArrivalFeature>; val rings: List<LandmarkRing>
    fun contains(p: LatLng): Boolean; fun distanceM(p: LatLng): Double /* 0 inside */; fun boxDistanceM(p: LatLng): Double }
class ArrivalFeature(id, kind, pos: LatLng, tags, owners: List<Pair<Landmark, Int>>, …) { val rings }
class SuspectPoint(kind: String, pos: LatLng, count: Int, label: String)
object LandmarkMatch {
    enum class Relation { SAME, WIKIDATA, NAMED_INSIDE }
    class Hit(landmark: Landmark, relation: Relation, via: String)
    fun identify(name: String, brand: String?, wikidata: String?, landmarks: List<Landmark>, admin: Set<String> = emptySet()): List<Hit>
    fun sameName(cand: String, lmName: String, candAdmin: Set<String>, lmAdmin: Set<String> = emptySet()): Boolean
    fun namesInside(cand: String, lmName: String, admin: Set<String>): Boolean
    fun adminWords(vararg names: String?): Set<String>; fun words(s: String): List<String> }

// search/PositionCheck.kt
data class AdminHit(val city: String?, val province: String?, val barangay: String? = null)
data class PoiCandidate(name, lat, lon, source, upstream = null, category = null, brand = null, wikidata = null,
                        claimedCity = null, claimedProvince = null, id = null)
enum class Severity { INFO, WARN, BAD }
data class Evidence(val kind: String, val severity: Severity, val distanceM: Double?, val text: String)
data class PropertyRef(val osm: String, val name: String, val category: String, val inside: Boolean, val distanceM: Double)
data class ProposedPosition(val lat: Double, val lon: Double, val property: String, val name: String, val text: String)
enum class PositionFamily(val toleranceM: Double?) { POINT(75.0), PROPERTY(150.0), AREA(null) }
class PositionReport(evidence, family, matches: List<LandmarkMatch.Hit>, property: PropertyRef?, proposed: ProposedPosition?) { val worst; fun has(kind) }
object PositionCheck {
    fun check(c: PoiCandidate, landmarks: List<Landmark>, suspects: List<SuspectPoint> = emptyList(),
              adminAt: ((Double, Double) -> AdminHit?)? = null, others: List<PoiCandidate> = emptyList()): PositionReport
    fun check(c: PoiCandidate, index: LandmarkIndex, adminAt: …? = null, others: … = emptyList(),
              centres: List<LatLng> = emptyList(), radiusM: Double = 30_000.0): PositionReport
    fun family(category: String?, landmark: Landmark? = null): PositionFamily
    fun adminAgrees(a: String?, b: String?): Boolean? }

// js/LandmarkPack.kt (phone)
object LandmarkPack { fun available(); fun index(points: List<LatLng>): LandmarkIndex
    fun check(c, adminAt = null, others = emptyList(), centres = emptyList()): PositionReport?
    fun download(done); fun tick(nowMs); fun delete(); var status }
```

`PropertyRef` is destinationInfo's `candidate.property`; a `ProposedPosition` becomes an `alternatives[]` entry
(or the selected position after the rider confirms); evidence -> `reasons[]`: outside_property /
far_from_landmark / wikidata_disagrees -> `position_conflict`; outside_admin -> `outside_admin`;
admin_centroid, stacked_coordinates -> `admin_centroid`; branch_name_conflict, duplicate_branch ->
`branch_conflict`; no landmark -> nothing (absence of evidence is not evidence).

## Identity matching (strict)

Names are folded (accents dropped) to words; filler words (the, of, inc, branch…) and stray letters ("McDonald's"
-> mcdonald) dropped.
- **SAME**: same words, or the same letters with different spacing ("Market Mall" = "Marketmall"). Extra words
  are allowed on ONE side only: candidate words naming its stated town/province or the landmark's
  addr:city/addr:province ("SM City Dasmariñas, Cavite"), or landmark words naming the candidate's stated town.
  What is left must be 2+ words or one 5+ letter word. So SM City Dasmariñas ≠ SM Marketmall Dasmariñas ≠ SM
  Savemore Dasmariñas, "SM Dasmariñas" matches none, and "SM City San Pablo" never matches "SM City Santa Rosa".
  A brand on both sides must agree.
- **WIKIDATA**: the same item.
- **NAMED_INSIDE**: the candidate's name contains a property's whole name (2+ words, not only admin words) as
  consecutive words plus words of its own ("Jollibee SM City Dasmariñas"). Only the most specific property
  counts ("Jeepney Terminal - SM City X" -> SM City X, not some "Jeepney Terminal"). Property categories: mall,
  university, college, school, hospital, airport(+terminal), market, retail_area, theme_park, department_store,
  supermarket, station, park.

## Checks (PositionCheck)

1. Identity -> one property: OSM identity hits first, then Wikidata, else premises. Duplicates collapse (an OSM
   node inside / within 300 m of a matched outline, Wikidata items linked to a matched OSM element). Still more
   than one -> `landmark_ambiguous` (INFO), no proposal.
2. Tolerance by family: **POINT 75 m** (shops, restaurants; also a shop vs the property its name puts it in),
   **PROPERTY: inside the outline or ≤ 150 m of it** (≤ 250 m of a point-only landmark), **AREA: none**.
   `inside_property` / `near_property` / `landmark_point_agrees` (INFO) or `outside_property` /
   `far_from_landmark` (BAD vs an OSM element, WARN vs a Wikidata point).
3. Proposal: only when the check failed against a single OSM element: its representative point
   (`ProposedPosition.property` = `relation/…`); never from Wikidata alone, never averaged.
4. Wikidata second opinion: `wikidata_agrees` / `wikidata_disagrees` (INFO; Wikidata coordinates are often
   imported or unreferenced).
5. Admin (needs the geocode layer's `adminAt`): `outside_admin` (WARN; BAD when the name says the stated town
   too, or the province differs); `branch_name_conflict` when the name and the point agree but the listing's city
   does not.
6. Suspect coordinates within 3 m: `stacked_coordinates` (stack) and `admin_centroid` (placeholder WARN, OSM
   town node INFO); INFO only when the point is inside its own property (a mall's shops share the mall's point).
   One evidence per kind (the biggest pile).
7. `duplicate_branch` (WARN): another candidate of the same request with the same name > 1 km away.

### Calibration (why 75 m / 150 m), measured with `osm_landmarks_eval.sh`

- Point businesses: 3 096 OSM fuel stations with a brand vs the nearest Overture station of that brand within
  500 m: p50 11 m, p75 19 m, **p90 55 m**, p95 222 m; **91 % within 75 m**. (The pairing is by brand and distance,
  so the tail mixes in neighbouring stations of the same brand.)
- Properties: Overture records that are an OSM property (strict SAME, unique within 30 km), distance to the
  outline:

| category | n | inside | ≤ 50 m | ≤ 150 m | ≤ 500 m | > 500 m |
|---|---|---|---|---|---|---|
| hospital | 1 440 | 53 % | 65 % | 67 % | 70 % | 30 % |
| college | 909 | 47 % | 60 % | 62 % | 66 % | 34 % |
| mall | 876 | 43 % | 54 % | 54 % | 57 % | 43 % |
| market | 732 | 55 % | 74 % | 78 % | 85 % | 15 % |
| university | 554 | 47 % | 52 % | 53 % | 59 % | 41 % |
| airport | 151 | 58 % | 66 % | 68 % | 76 % | 24 % |

  The distribution is bimodal: inside or close, then almost nothing between 50 and 150 m (+0-4 points), then a
  long tail of kilometres. 150 m keeps every "near" case; widening it to 500 m would mostly admit wrong
  positions. A share of the > 500 m tail may be wrong matches (generic names); see the sample listed in the
  eval report.
- Tenants (Overture places whose name contains a mall's full name, e.g. "BDO SM City Cabanatuan"):
  all 711 unique pairs: inside 45 %, ≤ 75 m 59 %, ≤ 150 m 62 %, > 500 m 32 % (p50 7 m, p90 5.4 km); **random
  sample of 300 (seed 42): inside 41 %, ≤ 75 m 56 %, ≤ 150 m 59 %, > 500 m 34 %** (p50 17 m, p90 8.0 km). So
  roughly 4 in 10 Overture shops "in" a mall are inside its OSM outline and 1 in 3 is kilometres away; 75 m
  around the outline keeps entrances/kiosks at the edge.
- Spot check of 15 random mall records > 500 m from the outline (378 of them): 12 are the right mall placed
  kilometres away (SM Megamall 2.9 km, SM City Marilao 6.2 km, SM City Lucena 4.0 km…), 3 are chain names
  matching one branch ("Robinsons Supermarket", "City Supermarket", "Unicity"). Hence the chain-name guard:
  a name that is only the brand, or that 2+ loaded landmarks share, never gets a proposal (`chain_name`).

## Measured results (2026-12-27, offline; Google's pin in the link = oracle, tools only)

Command: `tools/places/osm_landmarks_eval.sh ../work-poi/landmarks ../ovt/ph ../work-poi/admin.txt report.txt`
(JVM, no network, ~13 min; admin polygons from `osm_landmarks_admin.py`, eval only).

**The four "SM" benchmark failures are SEC Motosupply shops, not SM malls.** The share links in
`share_links.tsv` are "SEC Motosupply Dasmariñas / Cabanatuan / San Pablo / Trece Martires Cavite"; SEARCH.md's
"SEC Dasmariñas 3.6 km…" refers to them. They are motorcycle shops, not in OSM as landmarks, so no landmark can
fix them. What the checks do on the Overture record the strict name finds (one record each):

| share | Overture record, distance to Google's pin | evidence (WARN+) |
|---|---|---|
| SEC Motosupply Dasmariñas | "SEC Motosupply - Dasmariñas Cavite", 3 617 m | admin_centroid (24 unrelated places on exactly this point), stacked_coordinates (8) |
| Sec Motosupply-San Pablo | "Sec Motosupply - San Pablo", 711 m | stacked_coordinates (4 names: Isuzu Gencars San Pablo…) |
| SEC Motosupply Trece Martires Cavite | "SEC Motosupply - Trece Cavite", 460 m | none (missed) |
| SEC Motosupply Cabanatuan | "SEC Motosupply Cabanatuan", 1 362 m | none (missed) |

Whole benchmark (51 links carry a place name + Google pin):
- Landmark identity match exists for **1** share (SM City Novaliches: 2 OSM elements, one outline); its proposed
  position is **68 m** from the oracle (within 250 m: 1 of 1). Named-premises matches: 0 ("Muji Café SM North
  Towers": no OSM landmark named SM North Towers). The benchmark is mostly restaurants and motorcycle shops.
- **Single-candidate cases** (the strict share matcher finds exactly one Overture record, i.e. the business
  itself): 22. Right position (≤ 250 m) 18, **flagged 0** (no false alarms); wrong position 4 (the SEC rows
  above), **flagged 2**.
- All strict-name Overture candidates (982 in 38 shares, including other branches and other businesses
  containing the words, e.g. 719 for "Cubao, Quezon City"): of 120 within 250 m of the oracle, 8 flagged
  (false-alarm rate 7 %; 1 in the SM City Novaliches share, 3 in Cubao, 4 in Vertis North: dense malls / towers, evidence kinds not itemised in this run); of 787 at 250 m–20 km, 173
  flagged (22 %). With proposals applied, 135 of 982 end within 250 m (120 before).

The four SM malls from the brief (verified in the extract): SM City Dasmariñas relation 8646163 (shop=mall, 21
outline vertices after simplification, 111 700 m², wikidata Q7391462, alt names "SM City Dasmarinas", "SMD",
"SM Dasma"; 41 entrances, 3 parking entrances, 3 motorcycle parkings, 30 service junctions), SM Marketmall
Dasmariñas way 158626610 (shop=mall + building, 7 030 m², 3 km north of SM City; a different destination: the
matcher keeps them apart), SM City Cabanatuan way 160105347 (shop=mall + landuse=retail, 62 200 m², no wikidata),
SM City San Pablo way 42401251 (64 400 m², Q7391481). Overture's own record of each mall: SM City Dasmariñas,
SM Marketmall and SM City Cabanatuan inside their outlines; SM City San Pablo has one record inside and two at
3.2 km and 10.1 km (both flagged outside_property BAD with a proposal at the outline); "SM City Trece Martires,
Cavite" (r8754473) sits in Caloocan, 42.7 km away, beyond the 30 km landmark search unless the caller passes the
stated town as a `centre`. Tenants of SM City Dasmariñas placed 0.5–7 km away (Samsung Store 3.3 km, Starbucks
7.2 km…) are flagged with a proposal inside the mall.

## Data and licences

- OpenStreetMap: © OpenStreetMap contributors, ODbL 1.0 (Geofabrik extract). The pack is a derived database:
  attribution "Landmarks © OpenStreetMap contributors (ODbL)"; LANDMARKS-LICENSE.txt is written next to it;
  if the pack is distributed it must stay under ODbL (share-alike for the derived database).
- Wikidata: CC0 1.0 (no attribution required; credited anyway). 1 307 Philippine items (mall 159, hospital
  199, university/HEI 717, college 123, airport 109); 973 with coordinates, 195 with an OSM id. P625 references:
  617 none, 345 "imported from" a Wikimedia project, 4 stated in, 3 URL, 4 other: Wikidata coordinates are
  weak evidence and only reported, never proposed. Queries: query.wikidata.org, sequential, descriptive
  User-Agent, cached (`--refresh` to re-query).
- Overture Maps Places (CDLA-Permissive-2.0 / Apache-2.0 / CC0-1.0): only the suspect-coordinate table (points
  and counts, three sample names) is derived from it.

## Known limits

- OSM coverage: 1 093 malls but only 112 k landmarks in total; shops (motorcycle dealers, restaurants) are not
  landmarks, so a single-shop listing can only be checked by admin area and suspect coordinates.
- OSM town nodes are NOT where Overture placeholders sit (25 Overture places within 2 m of the 1 660 town nodes
  vs 17 expected at random from the 2 664 within 25 m), so placeholders are derived from Overture itself.
- Stack rows are a weak signal: 1 576 of the 19 882 stack points lie inside a landmark outline (a mall's or a
  building's tenants).
- Admin checks were evaluated with OSM admin_level 4/6 polygons (976 cities/municipalities: not all ~1 630
  LGUs are mapped at level 6); the app needs the geocode layer's locator.
- Phone: tile parse time and memory are measured on the JVM only.
