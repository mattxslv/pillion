# Destination confidence and disambiguation

How Waypoint decides whether a found destination may be routed to straight away (VERIFIED), must be checked by
the rider on the iPhone first (NEEDS_CONFIRMATION, incl. a choice between branches), or was not found
(UNRESOLVED). It implements the JS side of [DESTINATION_MODEL.md](DESTINATION_MODEL.md). Code:
`navcore/src/commonMain/.../search/Confidence.kt` (dimensions, classification, chains, plug-in interfaces),
`search/PersonalPlaces.kt`, `jsMain/.../js/ShareResolver.kt` (candidates), `js/Destination.kt` (request state +
JSON), `js/PhoneNav.kt` (JS API, dash behaviour). Tests: `commonTest/.../ConfidenceTest.kt`,
`tools/search/share_flow_test.js`.

## 1. Review: paths that produced a silently wrong destination or unjustified confidence

Line numbers refer to commit `31733d9` (before this work). "Silent" = routed (route choice on the dash, Go
starts it) with at most a toast.

| # | Where | What went wrong |
|---|---|---|
| 1 | `ShareResolver.kt:218-220` | A full name match with no "twin" was `verified = true` from ONE record (often one Overture/Facebook entry): no second source, no geometry. Overture positions of the right business were 0.5–3.6 km off (SEC Dasmariñas, Cabanatuan, San Pablo, Trece) and went through as verified. |
| 2 | `ShareResolver.kt:219` | Chain names (Al Dente, Italianni's, La Piazza, Jollibee…) with another branch found: the **nearest branch was routed** ("nearest of several"), only a 6 s toast; Go on the dash started it. Proximity picked the branch. |
| 3 | `ShareResolver.kt:107-108, 208-217` | Twin detection only saw the candidate set: 8 offline results from ~4 tiles around the rider + Nominatim/Photon biased to the rider. A chain whose other branches are outside that set looked unique → `verified = true` for whichever branch was near (e.g. "Mercury Drug" → nearest Mercury Drug, verified). No brand knowledge at all. |
| 4 | `ShareResolver.kt:175-178` | A shared AREA (Cubao, BGC, Ortigas…) was the OSM place's **centre point**, `verified = true`, label = the area name: presented like an exact business (Cubao centre is 0.87 km from Google's pin). |
| 5 | `ShareResolver.kt:174-178` | When the area lookup failed (no connection) the area name went on to the business search, where any shop containing the word could win. |
| 6 | `ShareResolver.kt:186-190, 170` | When the specific query ("Name, address") found nothing, the next, shorter query (bare name) was matched with missing words computed against the SHORT query only, so the address/branch information was thrown away: "Jollibee, 123 X St, Davao" with no exact hit → nearest Jollibee anywhere, verified if no twin. |
| 7 | `ShareResolver.kt:107-118` (`candidates`) | "Found by two sources within 300 m" bonus: Photon and Nominatim (both OpenStreetMap, the same OSM object) counted as two independent sources (`source` strings differ). Agreement was overstated; the bonus also changed the ranking. |
| 8 | `Online.kt:163` | Nominatim's 1 request/s guard returned an **empty list** ("skipped") instead of waiting: whether Nominatim took part depended on how recently another request was sent (the second query of a share, and every query right after an anchor lookup, lost Nominatim). Same input, different outcome. |
| 9 | `Online.kt:137, 151-152, 168, 187-188` | Every network failure (no connection, timeout, HTTP 500, skipped) came back as an empty list = indistinguishable from "no match". The resolver then said "no place found" (`ShareResolver.kt:144, 161`) when the network was down. |
| 10 | `Online.kt:116-121` | A failed host was skipped for 30 s, also by the NEXT request: a retry right after the connection came back still "found nothing" — a network failure effectively cached as not found. |
| 11 | `ShareResolver.kt:122` | An exact offline match waited only 4 s for the cross-check; slower answers were dropped and the offline-only match was then `verified = true`. (Timing-dependent; acceptable as a deadline, but the result must not then be called verified.) |
| 12 | `ShareResolver.kt:231-236` | An unchecked match (place lookup failed) was refused when > 15 km from the rider and accepted (routed, "unchecked") when nearer: the **rider's GPS position filtered results**; the same share gave different destinations in different places. |
| 13 | `ShareResolver.kt:237-241` | Missing words that were not places, or could not be checked, were routed with only a toast ("Check the place"): missing evidence treated as good enough to start. |
| 14 | `ShareResolver.kt:263-268` (`aroundAnchor`) | Around a named town, the FIRST candidate within the radius won (score includes distance to the town centre) and was `verified = true`: with two branches in that town, the one nearer the centre was picked silently. |
| 15 | `ShareResolver.kt:148-154` | Same-address fallback took the first shop at that house number + street words, filtered by `distance < 60 km from the rider` (GPS filter again; no admin check): "119 Visayas" can match another town's "119 Visayas St". Routed immediately with a toast. |
| 16 | `ShareResolver.kt:158-163` → `Online.kt:201-203` | Street fallback used `Online.search`, whose last resort is the best WEAK match ("approximate (no exact match)", only logged): a same-named street in another town. Routed with "Not exact: going to the address". |
| 17 | `ShareCheck.kt:314-321` | Town bounds are bounding BOXES (padded 300 m): an irregular city's box covers parts of its neighbours, so "in X" can be accepted for the next town. Admin agreement overstated (needs real admin polygons: AdminAreas plug-in). |
| 18 | `ShareCheck.kt:358-370, 388-391` | Any one anchor containing the point = ACCEPT; anchor queries include single words of multi-word names ("san jose del monte" → also "monte"…), and `ShareResolver.kt:45-53` takes the FIRST Photon place with that name (many barangays share names: "San Isidro", "Bagong Silang"). An ambiguous anchor was treated as exact. |
| 19 | `Online.kt:78`, `PlaceText.distancePenalty` | Distance from the rider is part of every score, so proximity decided between equal names (fine for ordering, wrong for choosing a branch). |
| 20 | `PhoneNav.kt:548, 605, 709, 759` | No fix → `lastPos`, however old (hours, another city), was used to rank and to pick the offline tiles. |
| 21 | `OfflinePlaces.kt:128` | No position → only the tiles already loaded are searched: with nothing loaded the offline pack silently contributes nothing. (Not changed here; documented.) |
| 22 | `PhoneNav.kt:604-627` (`resolveShare`) | Every non-verified result (nearest of several, address only, unchecked) still went to `navigate()` → the dash route choice; a press on Go started the wrong branch. The "did you mean" list was only in the app panel. |
| 23 | `PhoneNav.kt:631-654` (`navigateDirections`) | Stops/destination of shared directions used `res?.pos` regardless of `verified` (nearest branch silently), and stops not found were skipped silently. |
| 24 | `PhoneNav.kt:776` → `Online.kt:194-215` | Typed Go: first name match in source order (offline, then Nominatim, then Photon), else the best weak match, only logged as approximate. (Kept for typed queries, see §5.) |
| 25 | `PlaceIndex.kt:172-184` (`dedupe`) | Merging across sources kept only the first record: the evidence that a second source agreed was lost after ranking (no source count possible). |
| 26 | `ShareResolver.kt:140-142` | The 20 s deadline raced with slow answers; when it fired, the message was "took too long" (fine) but it was reported like a not-found failure to the caller (no error code). |
| 27 | `PhoneNav.kt:582` | The share's first line went into the query raw ("Wing2x Korean Chicken · Google Maps"): "google", "maps" became words missing from the match ("words not matched" → toast). |

## 2. What is implemented now

### Per-request state machine (`Destination.kt`, `PhoneNav.kt`)

```
submitRequest(reqId, …) ─> resolving ─┬─> confirmed (VERIFIED) ─> dash route choice ─> navigating
                                      ├─> needs_choice ──chooseCandidate──> needs_confirmation
                                      ├─> needs_confirmation ──confirmDestination──> confirmed ─> route
                                      ├─> unresolved (not_found) / error (code)
                                      └─ cancelDestination / stopNavigation ─> idle
```
- Newest request wins: `PhoneNav.dest` is the only request that may change; every async step checks it
  (`alive = dest === r && r.state == "resolving"`), older answers are dropped (logged "result dropped").
- `submitRequest` with the current reqId is ignored unless that request ended in error / unresolved / idle (a
  retry). `navigateShared` wraps it (`share-N` ids); `navigateTo` (typed) and `navigateToPlace` (picked
  suggestion / "Did you mean?" tap) create a request in state `confirmed` (the rider chose it explicitly).
- Determinism: every source is awaited (or its deadline); merged lists are sorted by `Place.RANK` (score, then
  source, name, lat, lon); candidates by `Confidence.order` (distance with a fix, else town / name, then
  position); ids `c1…` after ordering. Nominatim waits for its 1 req/s slot instead of being skipped. Tested:
  the same request with Photon slow vs Nominatim slow gives byte-identical JSON apart from `reqId`.
- Failures: `Online.photonQuery` / `nominatimQuery` report `failed` separately from "no match";
  `Online.resetSearchDown()` on every new request (a retry really retries). Error codes: `missing_info`
  (nothing usable / map-view link), `not_found`, `network_unavailable` (link could not be opened, both OSM
  servers failed and the offline pack had nothing, town word uncheckable offline, around-town search
  offline-only, 20 s deadline), `ambiguous` (with needs_choice), `gps_unavailable` (confirmed, waiting for a
  fix — no 30 s expiry), `routing_failed`. `initializing` and `location_denied` are not produced by JS (the pack
  loads synchronously; location permission is Swift's).
- No fix: search runs without a position (lat/lon NaN); `lastPos` is used for ranking only if it came from a
  real fix within 10 minutes. Without a fix candidates have `distanceKm: null` and are ordered by town / name.

### Confidence dimensions (`Confidence.assess`)

Each 0..1 or **null when there is no evidence** (null is never treated as high).

| dimension | evidence |
|---|---|
| identity | picked point / personal name match 1.0; full name match 0.9; area by its own name 0.8; descriptive extra words 0.6; words that could not be checked 0.45; same-address shop 0.3; street only 0.15 |
| branch | null when not a chain and no conflict; branch named 0.9 (0.95 if also inside the named town); chain, no branch named 0.2; same name at disagreeing spots 0.3 |
| position | picked point / personal place 1.0; inside the property outline 0.95 (PositionCheck plug-in), outside 0.25; area centroid 0.3; street 0.2; same-address 0.5; position conflict 0.25; ≥ 2 independent upstreams 0.85; OSM alone 0.6; one other upstream 0.5; +0.05 when inside the named town; ≤ 0.2 when outside |
| address | shared street words vs the candidate's street: 1 / 0.5 / 0.2; null without both |
| admin | 1 inside the town the request names, 0 outside, null unchecked |
| freshness | null (no source dates yet) |
| independentSources | distinct UPSTREAMS: Nominatim + Photon + offline OSM = 1 (`osm`); Overture-Foursquare + Foursquare = 1; current Overture pack records = `overture` (the pack drops the per-record dataset) |
| arrival | the ArrivalPlanner's confidence (default: null) |

**VERIFIED** only if identity ≥ 0.8 and position ≥ 0.8 and branch is null or ≥ 0.8 and admin ≠ 0 and none of
branch_conflict, position_conflict, outside_admin, area_result, admin_centroid, approximate_address,
unmatched_words. In practice: a picked point, a personal place, or a uniquely named place on which two
independent upstreams agree within the category tolerance (or a property outline contains it).
Everything else found is **NEEDS_CONFIRMATION** with reasons; nothing found is **UNRESOLVED**.

Category tolerances (`Confidence.toleranceM`): shop / restaurant 200 m, fuel 150 m, school 300 m, hospital /
park / stadium / terminal 400 m, mall / market 500 m, campus 1 km, subdivision 1.2 km, barangay 1.5 km,
area 3 km, street 1 km. Used to merge records of one place and to tell agreement from conflict.

### Chains and areas

- `Confidence.CHAINS`: ~110 Philippine chains / brands (Jollibee, McDonald's, Starbucks, Italianni's, Al Dente,
  SM, Robinsons, Petron, Shell, Caltex, Mercury Drug, 7-Eleven, banks, pawnshops, motorcycle dealers, St.
  Luke's, The Medical City…). A chain is also recognised from the data: two credible records of the same name
  far apart in the SAME upstream.
- Branch words = the request's distinctive words after the brand, minus outlet-type words (city,
  supermarket, gas station, drug, branch…), house numbers and postal codes, plus the shared street (or town).
  "SM City" names no branch; "SM Megamall", "SM City Dasmariñas", "Jollibee" + "Visayas Avenue" do. A
  candidate is identified when every branch word is in its name / street / towns or verified as its town.
- One identified → that branch (branch 0.9; can be VERIFIED). Several or none → **needs_choice with all
  credible branches**, nearest first with a fix, else by town / name; never auto-routed. A known chain with
  only one record found → needs_confirmation with branch_conflict ("only this one was found").
- Areas (OSM place found by the request's own name) → kind `area`, NEEDS_CONFIRMATION, reasons
  `area_result` + `admin_centroid`; never presented as an exact business.
- Sources that disagree on a non-chain name (different upstreams, beyond tolerance) → needs_choice with both,
  `position_conflict`, each with the other as `alternatives`.

### Personal verified places (`PersonalPlaces.kt`)

Swift stores them and passes JSON to `setPersonalPlaces(json)` (returns the count, −1 on bad JSON; the
previous list is kept). Format (`arrival`, `aliases`, `address`, `category` optional):
`[{"id":"p1","name":"…","aliases":["…"],"lat":14.6,"lon":121.0,"arrival":{"lat":…,"lon":…},"verifiedAt":"2026-12-27","address":"…","category":"…"}]`.
A request whose name equals a personal name / alias (same distinctive words or same letters) resolves to it
immediately (VERIFIED, kind personal, no network, routed to its arrival point). A partial match is added as a
choice. A search result within 100 m of a personal place with the same brand word takes the personal position
and arrival point (position 1.0).

### Dash behaviour

- needs_choice / needs_confirmation: no route preview exists (an older preview is cleared when a request
  starts), the dash shows the busy card **"Check destination on iPhone"** (a 6 s toast instead while another
  route is being followed), the Start key answers "Check destination on iPhone".
- VERIFIED: unchanged flow (route choice on the dash, Go / Start).
- After `confirmDestination`: the route choice appears on the dash (same as VERIFIED).
- For the current iPhone app (until the new confirmation UI lands) the candidates are also published in
  `shareChoices` ("Did you mean?" list); a tap calls `navigateToPlace`, which confirms that candidate and routes.

## 3. Plug-in interfaces (commonMain `Confidence.kt`) and wiring

(Wave 1 design; the integrated wiring as built is in §6.)

All registered in `DestinationPlugins` (a Kotlin object; set them once at start, e.g. in `PhoneNav`'s init or
the module's own init called from `PhoneNav.load`). Defaults are no-ops, so nothing changes until wired.

```kotlin
interface EvidenceProvider {                      // DestinationPlugins.evidence (default NoEvidence)
    fun property(name: String, category: String, pos: LatLng): PropertyEvidence? = null   // outline check
    fun adminAt(pos: LatLng): AdminAreas? = null                                          // barangay/city/province
    fun inAdmin(name: String, pos: LatLng): Boolean? = null                               // pos inside admin area "name"?
}
interface ArrivalPlanner {                        // DestinationPlugins.arrival (default PlacePointArrival)
    fun plan(c: DestCandidate, personalArrival: LatLng?, cb: (ArrivalPlan) -> Unit)
    fun choose(current: ArrivalPlan, entranceId: String): ArrivalPlan?                   // default: pick from current.entrances
}
interface CandidateSource {                       // DestinationPlugins.sources += …
    val name: String
    fun search(query: String, near: LatLng?, cb: (places: List<Place>, failed: Boolean) -> Unit)
}
```

- **PositionCheck / Landmarks (POI agent)** → implement `EvidenceProvider.property`: return
  `PropertyEvidence(osm = "way/123", inside, distanceM)` when the candidate names a landmark / property whose
  outline is in the landmark pack (match by name + category near `pos`), else null. Inside → position 0.95
  (a single-source mall/campus can become VERIFIED); outside → position 0.25 + `position_conflict`. Called
  synchronously for every candidate (keep it fast, offline). Suspicious coordinates (water, centroid of an
  admin area) can be reported by returning `inside = false` with the distance, or tell me to add a field.
- **AdminAreas (geocode agent)** → implement `EvidenceProvider.adminAt` (fills empty barangay / city /
  province of candidates) and `inAdmin(name, pos)` (true / false / null). `inAdmin` is consulted for a match's
  missing town words BEFORE the online Photon/Nominatim lookup, so offline admin polygons replace the bounding
  boxes of finding 17 and make the town check work without a connection. Combine both providers in one object
  (e.g. `object Evidence : EvidenceProvider { property = Landmarks…; adminAt/inAdmin = AdminAreas… }`).
- **PhAddress / nationwide index (geocode agent)** → a `CandidateSource` (e.g. `name = "nationwide"`)
  returning `Place`s scored with `PlaceText.scoreShared` (set `missing`), `upstream = "osm"` (or the real
  upstream) and `id`, `street`, `city`, `barangay`, `province` filled. It is awaited like Photon/Nominatim
  (report `failed = true` instead of an empty list on errors). If PhAddress gives better query parsing
  (name vs address vs admin hints), the hook is `ShareResolver.Request(queries, name, address)` built in
  `PhoneNav.resolveShare` / `startRequest`; `DestRequest.admin` is currently `AddressText` district + city.
- **Arrival (arrival agent)** → implement `ArrivalPlanner.plan` (async; call `cb` once) returning
  `ArrivalPlan(pos, type, description, snapM, confidence, entrances)`; `chooseEntrance` calls `choose`,
  `setArrival` sets a `manual` plan. The route goes to `arrival.pos`. A low `confidence` (< 0.5) adds
  `arrival_uncertain`. Snap distance from Valhalla after routing (`snap_far`) is not yet fed back into the
  JSON: the existing dash warning (> 250 m) still fires.
- **UI agent**: `confirmFrame(...)` is NOT stubbed here (ConfirmMap.kt does not exist on this branch; a
  delegating stub would not compile). Add `fun confirmFrame(nowMs, w, h, centerLat, centerLon, zoom) =
  ConfirmMap.frame(...)` to PhoneNav when merging. Read `destinationInfo().candidates[].{lat,lon}` and
  `arrival` for the map.

## 4. Benchmark

`share_eval.js` now counts a request left waiting for the rider (needs_choice / needs_confirmation) as flagged
with no route; its position for the verdict is the selected candidate, else the first (nearest) one;
`truthInCandidates` = Google's pin within 250 m of ANY candidate offered.

61 links, url mode, rider in QC, 2026-12-27. **Photon (photon.komoot.io) did not answer from this machine
during the whole run** (timeouts for ~1 h; other hosts reachable), so only the offline pack + Nominatim
contributed, and every Photon call cost its 8–12 s deadline. Baseline = the QA agent's run of the previous
code earlier the same day, Photon working (`work-qa/base-url-1.json`).

| | OK | OK, flagged | WRONG, flagged | **WRONG, silent** | NONE | no truth | routed | resolve median / p90 |
|---|---|---|---|---|---|---|---|---|
| before (QA baseline, Photon up) | 21 | 9 | 8 | **5** | 10 | 8 | 51 | 1.3 s / 2.5 s |
| this branch (Photon down) | 0 | 26 | 17 | **0** | 10 | 8 | 2 | 10.8 s / 15.7 s |

States: needs_confirmation 32, needs_choice 17, unresolved 8, error 2 (map-view links), confirmed (VERIFIED) 2.
Google's pin is among the offered candidates in 34 cases. All 5 former silent errors (SEC Dasmariñas 3.6 km,
Cabanatuan 1.4 km, San Pablo 0.7 km, Trece 0.46 km, the Cubao area centroid) now wait for the rider. 4 cases
went OK-flagged → WRONG-flagged only because the verdict looks at the FIRST (nearest) candidate of a
needs_choice list (Café Eight, SM City Novaliches, Vertis North, SEC General Trias); the right place is in the
list in all 4. Almost nothing is VERIFIED here because single-source (mostly Overture-only) matches are not
strong position evidence, and with Photon down fewer OSM agreements existed. The latency is dominated by the
Photon outage; the Nominatim slot now waits (≤ 1.2 s per extra query) instead of being skipped.

## 5. Known limits / not done

- Typed Go (`navigateTo`) keeps the old first-match search (finding 24): typed queries are often category
  searches ("vulcanizing", "hardware") where the nearest result is what the rider wants, and the dash shows the
  place FOUND before Go. The request is reported as `confirmed` with its real classification.
- Ambiguous anchors (finding 18) and bounding-box town checks (17) stay until AdminAreas is wired.
- Overture records carry no dataset in the current pack, so Overture-Meta vs Overture-Foursquare cannot be told
  apart (`upstream = "overture"`); the pack builder could keep `sources[1].dataset`.
- Freshness is always null (no dates in the sources used).
- Offline without a fix only searches already-loaded tiles (finding 21).
## 6. Wave 2 (integrated branch `acc2/confidence`): wiring, calibration, lifecycle

### Wiring (`jsMain/.../js/Wiring.kt`, installed on every request)

| plug-in | implementation | what it feeds |
|---|---|---|
| `EvidenceProvider.adminAt` | `OfflinePlaces.locate` (COD-AB polygons) | empty barangay / city / province of candidates |
| `EvidenceProvider.adminMatch(name, pos, context)` | `AdminAreas.find` + `contains` (pad 100 m barangay / 200 m town) | level containing the point (4 barangay, 3 city/district, 2 province), 0 = clearly outside, null = undecidable: within 500 m (barangay) / 1 km (town, `SNAP_M`) / 3 km (district point) of the border, or a Makati / Taguig / BGC / Fort Bonifacio name with the point in Makati or Taguig (COD-AB boundary dispute) — never a hard contradiction there |
| `EvidenceProvider.position` | `LandmarkPack.check` → `PositionCheck` (radius 8 km, new optional `radiusM` hook in LandmarkPack) | `property` (inside / within the family tolerance), `osmPointAgrees` (an OSM point of the name within 75 m = an osm upstream), suspects (`admin_centroid` / `stacked_coordinates` WARN → position ≤ 0.3, reason admin_centroid), `outside_property` / `far_from_landmark` → position_conflict, `outside_admin` (BAD only), branch conflicts; a `ProposedPosition` becomes its own candidate (source osm, the landmark's name, property inside) |
| `EvidenceProvider.landmarksNamed` | `LandmarkMatch.identify` (strict SAME, OSM only) around the found records (5 km) and the stated towns (15 km); > 3 hits = a generic name, none used; not for chains | an outline of exactly the requested name: a found record at it gains an osm source (often → VERIFIED), else the landmark is added as a candidate |
| `ArrivalPlanner` | `LandmarkArrival`: `Arrival.plan` with the matched outline's rings and its mapped entrances (else entrances within 150 m), the personal arrival, the place | `arrival` (type, entrances); the chosen `ArrivalCandidate` goes to `Online.routes(arrival=)`; `Online.checkArrival` → `arrival.snapM`, `confidence.arrival`, reasons `snap_far` / `arrival_uncertain`; `needsConfirmation` on a destination the rider has not confirmed takes it off the dash's route choice and back to `needs_confirmation` |
| candidate source "nationwide" | none needed: `OfflinePlaces.search` (the resolver's offline source) already queries the format-3 name index nationwide, ranked from the named town else the rider (order only) | — |
| request building | `AddressText.parse` = `PhAddress.parse` (admin lookup when loaded): barangay / district / city / province of the shared address = the request's admin hints; no address: a town / district the NAME ends with ("Estrella Hospital Silang") | admin agreement of every candidate; town checks of missing words; drops candidates clearly outside the stated town when another one is inside |

Landmark pack download: `PhoneNav.downloadMap` → places pack, then `LandmarkPack.download` (an older map server
without it: "Landmarks: not available", everything else unchanged); `LandmarkPack.tick` in the frame loop;
`deleteMap` deletes it; `mapStatus` shows its status line.

### Calibration (VERIFIED needs one of these, plus strong identity, no branch conflict, no blocking reason)

| path | position |
|---|---|
| two independent upstreams within the category tolerance (Nominatim + Photon + offline OSM = one) | 0.85 (+0.1 inside the named town) |
| inside / within tolerance of the OSM outline it names (PositionCheck), or an OSM landmark of exactly that name agrees | 0.95 |
| an OSM point of the same name within 75 m of an Overture record | counts as the second upstream |
| one OpenStreetMap POI, **and** it lies inside the town / barangay the request names | 0.7 + 0.1 = 0.8 |
| one Overture record lying inside the **barangay** the request names | 0.75 + 0.1 = 0.85 |
| one Overture record, town only / no town | ≤ 0.6 → needs confirmation |
| suspect coordinate (placeholder / stack), outside the outline, position conflict, outside the named town | ≤ 0.3 |

Identity / disambiguation rules added:
- **Exact names beat tenants and departments** (non-chain, or a chain request that names its branch): records whose
  name is the request's apart from generic / outlet words and town or street words at the END of the name
  ("Lucky Chinatown Mall - Binondo, Manila") are the place; "Timezone Fairview Terraces", "Admitting Section -
  Davao Doctors Hospital", "San Simon High School, Pampanga" (a town at the start is part of the name) drop out
  when an exact one exists. A number in the request must not be contradicted ("Makati Homes 1" ≠ "… 2").
  Record clustering follows the same idea (a tenant is never merged into its mall).
- **Copies of one place**: several records of the same name (non-chain, or the same named branch of a chain)
  far apart: when exactly one has independent evidence (outline, two upstreams, OSM point) and the others have
  none, it is the place and the others become `alternatives` (evidence decides, never distance).
- **Branch named only by the address** (a street / town, not the name): branch 0.7 + reason branch_conflict
  ("check it is the right one") — a long street has several branches ("Mercury Drug, Aguinaldo Highway, Imus").
  A street word must be in the candidate's street or name ("Quezon Avenue" is not "Quezon City").
- **Chain names with words of their own** ("Petron Treats" for "Petron"): identity ≤ 0.6, unmatched_words.
- **Areas**: offline first (admin pack: barangay with the share's town as context, town, province, OSM district;
  "San Pedro Cutud" = barangay San Pedro inside the stated town), its point = the OSM town node for a town (the
  poblacion), else the polygon's centre; **several places of that name** ("San Isidro", "Malanday") → needs_choice
  of the areas. The online Photon area lookup only for informal districts missing from the pack, or without it.
- Street fallback: the result must be inside the shared town and carry the street's own words (the geocoder's
  last resort used to be any weak match: "Dapitan Street, Quezon City" went to Dapitan City).

### Lifecycle

- Confirm → the route **starts** (no second step on the dash); a VERIFIED destination still shows the dash's route
  choice.
- A share while a route is active: the running route keeps its target until a new route actually starts (Go on the
  route choice, or confirm on the iPhone); an unconfirmed destination never replaces it. ("navigating" in
  `destinationInfo` only when the running route is this request's.)
- Servers that never answer: the online area lookup is skipped when the admin pack is present (or, without it,
  when the offline pack has a place of exactly that name); offline town checks use the admin polygons; an exact
  offline match waits 4 s for the cross-check (rule, not arrival order) → resolves in ~4 s.
- Nominatim (1 request/s) only for a request's first search; later searches use Photon + offline (no slot waits).
- Shared directions: a failed route sets the request's error (`routing_failed`), not only a toast.
- Typed Go (`navigateTo`) goes through the same pipeline (one line "Name, Town" is split; a typed street address
  is also the street fallback). Dash Home / Work keep the old direct search.

### Measured (2026-12-27, PC, `tools/search/bench`, record → replay; rider QC / Cebu / Davao per case)

`node tools/search/bench/run.js --label wire1 --repeat 2 --pack ../work-geocode/ph3,../work-poi/landmarks` (record:
1 909 cached + 363 polite live requests) and the same with `--net replay --repeat 1` (`wire1-replay`, 0 misses, identical
outcomes). Tuning used the dev split only (runs dev1–dev6); holdout was run once at the end and not tuned on (one
change suggested by a holdout failure was reverted). Baseline = QA's old-API run (`results/baseline`).

| | split | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single silent | correct % | silent-wrong % | unneeded warn % | p50 / p90 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| baseline | dev (167) | 44 | 27 | 33 | **43** | 6 | 0 | 0 | 10 | 46.4 | 31.7 | 38 | 746 / 3 252 |
| baseline | holdout (92) | 17 | 13 | 25 | **25** | 2 | 0 | 0 | 5 | 36.6 | 32.6 | 43.3 | 696 / 3 350 |
| wire1-replay | dev (167) | 63 | 57 | 10 | **0** | 0 | 23 | 14 | 0 | 78.4 | **0** | 47.5 | 1 621 / 3 378 |
| wire1-replay | holdout (92) | 33 | 29 | 11 | **0** | 0 | 9 | 10 | 0 | 75.6 | **0** | 46.8 | 1 746 / 2 995 |

Precision / coverage (position cases; precision = right among single answers, coverage = single answers / cases;
a choice is not a single answer):

| | split | precision | coverage | VERIFIED (silent) precision | VERIFIED answers | needs_choice correct |
|---|---|---|---|---|---|---|
| baseline | dev | 48.3 % | 96.1 % | 50.6 % | 87 | 0 / 14 |
| baseline | holdout | 37.5 % | 97.6 % | 40.5 % | 42 | 0 / 10 |
| wire1 | dev | 92.3 % | 85.0 % | **100 %** | 63 | 14 / 14 |
| wire1 | holdout | 84.9 % | 89.0 % | **100 %** | 33 | 10 / 10 |

Consistency (2 repetitions, record run): 100 %. Routed 203 / 203, route end median 83 m from the truth. "Unneeded
warnings" include the 30 area / barangay cases, which are NEEDS_CONFIRMATION by design (area_result).

61 Google share links (`share_eval.js`, live, Photon reachable again; rider QC): OK 3, OK-flagged 28, WRONG-flagged 12,
**WRONG-silent 0**, NONE 10, no truth 8; states needs_confirmation 34, needs_choice 12, unresolved 8, error 2,
confirmed 5; Google's pin among the candidates in 35; resolve median 1.1 s, p90 2.4 s. (Most of these links are
Overture-only motorcycle shops named with a town: one source, town-level agreement → confirmation.)

Remaining non-OK cases (wire1), by cause — none silent:
- **Chain + street, no house number** (b024 b025 b030 b033 b039 b042 b043 b050 b069 b070 b085 b086 b087 b088 b089 b090
  b091): a street names no branch and most branch records have no street field; several branches → choice, or the
  only one on that street with a warning (position error of the right branch or another branch: flagged).
- **Several records / institutions of one name, no independent evidence for one of them** (b107 b116 b123 b128 b141
  b148 b171 b193 b211 b232 b238 b241 b245 b247; b176 Major / Minor seminary; b242 "Pio Chapel"): choice, the truth
  is in the list in most.
- **"… motorcycle parking" inputs** (b151–b156): parking features are not searchable by name; the place's name match
  is flagged (unmatched_words) or a choice.
- **Address only** (b164 b165 b166): the business is in no data; same-address listings / the street are 0.9–1.9 km
  off (approximate_address).
- **Overture position error of a single record** (b113 a different "Tagaytay Medical Center", b167 18 km, b169 12 km,
  b178 680 m, b195 3 km, b200 another salon): single_source / position_conflict, flagged.
- **Areas**: b015 the barangay is "San Pedro" in COD-AB (sitio name "Cutud" dropped), 6 km from Wikidata's point;
  b246 "Rizal Monument" matched an OSM quarter "Rizal Monument Area" (Baguio, alt name) — holdout, left as is;
  b258 two "San Agustin" villages in Biñan → choice.

Latency: p50 1.6–1.7 s, p90 3.0–3.4 s with replayed (recorded) server times — slightly above the 1.5 / 3 s target;
~1 s is the two OSM servers, ~0.3 s the landmark position checks (≤ 4 per request), ~0.17 s the landmark name
lookup. Not measured on the iPhone (JavaScriptCore without JIT: expect slower offline parts).

## 7. Wave 3: review fixes (`../work-review/REVIEW.md`)

| # | fix (Kotlin) | test |
|---|---|---|
| 1 | `PersonalPlaces.match`: a name / alias that is a bare chain name ("Jollibee") gives at most a WEAK match; `ShareResolver`: a strong match whose saved position is outside the request's stated towns (admin polygons), or whose saved address lacks the shared street, is not taken (nor offered) | share_flow #1 ×3, ConfidenceTest.wave3ReviewFixes |
| 2 | `chooseCandidate` / `setManualPin` / `chooseEntrance` / `setArrival` call `pointChanged`: the dash route choice is cleared, `requestGen` bumped (pending route / arrival-check answers for the old point dropped); when the rider had confirmed, the new point is re-routed at once (from the last fix, else where the request's last route started) | share_flow #2, "setManualPin after confirming" |
| 3 | landmarks of the requested name are searched only around the found records (top 3) and the stated towns, never around the rider | (no landmark pack in the node fixtures; code path) |
| 4 | the 30 s wait for a fix calls the caller's timeout: Home / Work (`state error`, `gps_unavailable`) and picked suggestions (`gps_unavailable`) | lifecycle "30 s without a fix…" |
| 5 | `ShortLinks.redact` also removes coordinate pairs in path segments (`/maps/place/<lat,lon>`, `/maps/search/<lat>,+<lon>`, `/maps/dir/…`), `q=loc:…` and `%2C` forms; `ShortLinks.redactText` for logged search text | share_flow #5 |
| 7 | `MapLinks.parseGoogle`: with `ftid` / `cid` / a `!1s0x…` place id, coordinates in `?q=` or `/maps/place/` are Google's business position: dropped; the share is searched by its name, no name → `missing_info`. Genuine pins (`/maps/search/lat,lon`, `?q=lat,lon` without ids) unchanged | share_flow #7 ×4, ConfidenceTest |
| 9 | `chooseCandidate` for the selected candidate is a no-op | share_flow #9 |
| 10 | short link result: see the contract below; "" → `missing_info` "Couldn't open the shared link: type the place name or address." (not retried) | lifecycle "short link to a non-Maps page…" |
| 11 | `PhoneNav.setStreaming(on)` (`streaming`, default true): only frames streamed to the dash steer the map detail; a frame > 500 ms after the previous one is not counted either | share_flow #11 |
| 13 | landmark merge keeps every evidence field (`DestCandidate.withSources`); the host test uses the landmark's outline (`containsPoint`: inside or ≤ 150 m of the outline, 250 m of a point) | ConfidenceTest.wave3ReviewFixes |

**`NavHost.resolve(url, cb)` contract (Swift `ShortLinkResolver` must implement the same):** `cb(null)` = network
failure (no answer, timeout, offline) → `network_unavailable`, retried by the queue; `cb("")` = the link was opened
but does not lead to a Google Maps place (consent page, another site, HTTP 4xx such as an expired link) →
`missing_info`, not retried; `cb(url)` = the Maps target URL. Swift should also call `setStreaming(false)` while it
only pumps keep-alive frames and `setStreaming(true)` while streaming to the dash (without it, frames > 500 ms apart
are ignored anyway).

Latency: position checks and the landmark name lookup now run for the top 3 candidates (was 4 / 6 + rider).

## 8. Wave 4: QA accuracy defects (adversarial set `tools/search/adv`, strict scoring)

| # | general cause fixed | test |
|---|---|---|
| 1 | a share naming two places ("X\nY" where Y is a place of its own, not an address; "X or Y"; a second share pasted after the link) is searched for the first and **never VERIFIED** (reason names the other); a chain + its location line ("Jollibee\nSM Megamall") is not two places | share_flow ×3 |
| 2 | area candidates carry the area's own name; the "barangay + sitio" rule is not applied when the dropped word says what the place is (basilica, church, mall…); a well-known informal district the admin pack has only elsewhere is looked up online too; a record whose own name states a town it lies outside of is dropped / suspect; aliases come only from the data (landmark `alt_name` / `short_name` match = exact name; `PhAddress` / `ShareCheck` alias tables for request words) | lifecycle_adv (area labels) |
| 3 | a branch word that is an area ("BGC") prefers records lying in it; exact names beat longer ones ("UST Hospital" has a word of its own; outlet words only ignored for chains); a candidate outside the **explicitly stated** town is never selected or offered (nothing left → the address, then the stated barangay / town as an approximate area); a PositionCheck proposal only from a landmark the record IS, never one it is "in" | lifecycle_adv (block/lot) |
| 4 | share-sheet filler / emoji / non-map links with no searchable word → `missing_info` | share_flow ×3 |
| 5 | **position independence**: with the nationwide index the offline search runs without the rider (ranked from the named town, else text only); Photon / Nominatim get no rider bias (only around a named town); the street fallback and same-address search use the stated town; the area-choice cut is by name, then ordered by the rider. The rider only orders a choice list | share_flow (same set QC / Davao / no GPS), lifecycle_adv (5 places × 4 positions) |
| 6 | `initializing`: no connection and the offline packs not (completely) on the phone → error `initializing`, the request resumes by itself when `OfflinePlaces.available()` turns true (checked every 2 s in `frame`) | lifecycle_adv ×2 |
| 7 | `tools/search/bench/score.js`: a choice without the truth = **CHOICE-MISSING** (own column); a chain's choice counts only if it holds the truth or a record carrying the chain's name | — |
| – | specificity: tenants / departments drop out only where the exact name is confirmed (2 upstreams or an outline) or share its upstream; a one-word request ("Ateneo") keeps far records of that family as choices; PositionCheck `duplicate_branch` ignored (decide() weighs duplicates); named-branch chains get the landmark lookup | ConfidenceTest |

259-case benchmark, strict scoring (re-scored with the new score.js; replay):

| run | split | OK | OK flag | WRONG flag | WRONG silent | NONE | choice (unneeded, truth in) | **choice missing truth** | choice OK | correct % | p50 / p90 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|
| baseline | dev | 44 | 27 | 33 | 43 (+10 single silent) | 6 | 0 | 0 | 0/14 | 46.4 | 746 / 3 252 |
| wave 3 | dev | 65 | 56 | 10 | 0 | 0 | 10 | 14 | 12/14 | 79.1 | 1 541 / 3 656 |
| **wave 4** | dev | 69 | 42 | 12 | **0** | 2 | 20 | **10** | 12/14 | 72.5 | **1 008 / 2 198** |
| baseline | holdout | 17 | 13 | 25 | 25 (+5) | 2 | 0 | 0 | 0/10 | 36.6 | 696 / 3 350 |
| wave 3 | holdout | 33 | 29 | 11 | 0 | 0 | 8 | 2 | 9/10 | 75.6 | 1 662 / 2 999 |
| **wave 4** | holdout | 38 | 18 | 4 | **1** | 1 | 18 | 3 | 9/10 | 68.3 | 1 190 / 2 158 |

More choices (truth in the list) than wave 3: candidate sets no longer cut around the rider, so copies far away
stay visible; fewer OK-flagged. Holdout (run once, not tuned on): b178 "La Consolacion University Philippines" now
VERIFIED 637 m from Wikidata's point (university tolerance 400 m; wave 3 had it flagged). Remaining CHOICE-MISSING:
duplicate-name areas ("San Isidro", "Villahermosa", "Cogon": more places than the 20 offered), "SM Southmall",
"… motorcycle parking" inputs, several churches of one name, "Colegio de San Lorenzo", Orchard Golf.

Adversarial set (88 cases, `score_adv.js`, record): before (4703258) — WRONG-silent 0, CHOICE-no-truth 6, CHOICE 2,
WRONG-choice 2, WRONG-flagged 8; after — **WRONG-silent 0, CHOICE-no-truth 1** (Divisoria), WRONG-flagged 3,
inconsistent 0; groups good: similar names 16/18, rider variants 13/14, block/lot 4/4, malformed 9/9, two places 3/3.
lifecycle_adv_test 23/23 (initializing, position independence: were 5 failures).
