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
