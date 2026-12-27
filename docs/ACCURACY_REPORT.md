# Destination accuracy rework: final report (2026-12-27)

Code: branch `feature/nmax-native-navigation`, rework from `36cbcd8` to `6172889`. Detail lives in the per-area docs
(linked below). Here, **verified** means it was run and measured, and the sections say on what. **Nothing on this page has been
tested on the real iPhone or the NMAX** (see §13).

## 1. What changed

| Area | Change | Doc |
|---|---|---|
| Share lifecycle | The share extension writes a durable App Group request file atomically. It no longer opens the app with the unsupported responder-chain URL call. Each request has a unique id; requests are deduped and the newest wins (`submitRequest`). Search no longer waits for GPS. A background pump drives the script without the dash. A network failure is retried and never cached as "not found". Short links: only Google short-link redirects are read, never page bodies, and coordinates are redacted from logs. | SHARE_LIFECYCLE.md, GOOGLE_SHARE_REVIEW.md |
| Errors | The generic "no location" error is gone. Distinct codes: missing_info, not_found, gps_unavailable, location_denied, network_unavailable, initializing, ambiguous, unverified, routing_failed. | DESTINATION_MODEL.md |
| Offline geocoding | A nationwide name index that is independent of the rider's position. A PH address parser (block/lot, barangay, district, city, province). COD-AB plus OSM admin polygons with point-in-polygon checks. | GEOCODING.md |
| POI accuracy | OSM landmark pack with outlines (malls, hospitals, schools, campuses). Wikidata evidence. Position check: is the record inside or at its property, or is it a suspect copy. | POI_ACCURACY.md |
| Confidence | Each candidate is classed VERIFIED / NEEDS_CONFIRMATION / UNRESOLVED from evidence dimensions, with upstream provenance counted once. Chains always need a branch choice. Areas are labelled as areas. The candidate set never depends on the rider; position only orders a choice list. | CONFIDENCE.md |
| Confirmation UI | Interactive OSM confirmation map on the iPhone, with no MapKit. Branch list, sources, conflicts, manual pin, entrance choice. Personal verified places DB. Data-licence screen. | CONFIRM_SCREEN.md |
| Arrival | Motorcycle arrival point: vehicle entrance, parking or roadside. Valhalla location options (display point, bridge/tunnel/ramp exclusion). 25/75/150 m snap tiers. | ARRIVAL.md |
| Performance | Search runs in slices of about 40 ms on the shared JS queue (Work.kt), plus a `NavHost.later` host timer so the dash keeps drawing. | PERF_CHECKLIST.md |
| Licensing | Full licence texts in the packs. OSM credit on the dash's first frame. Data-licence screen in the app. | DATA_SOURCES.md, THIRD-PARTY-NOTICES.md |
| Benchmark | 259 cases (167 dev / 92 holdout; Wikidata CC0 and OSM truth) with record/replay. 88-case adversarial set. Lifecycle tests. Slice profiler. | BENCHMARK.md, QA_REPORT.md |

## 2. Root causes of the original failures

- **First share fails with "no location".** These were found in code; the fixes were tested on the PC, not on the device.
  - The script only advanced while dash frames were drawn, so a background share got no GPS fixes and no timeouts.
  - Search waited for GPS.
  - `navshare.txt` was deleted before the script loaded.
  - The share extension used the unsupported URL open.
  - There was no permission check.
- **The same share lands somewhere else.**
  - The rider's position filtered the offline tiles and biased Photon/Nominatim, and the nearest branch won.
  - Share text arrived in a nondeterministic order.
  - The Nominatim 1 req/s guard returned an empty result, which was read as "not found".
- **Wrong businesses.** Example: "SM Dasmariñas 3.6 km" was really SEC Motosupply, an Overture record with a position error. Name matching was loose, and there was no polygon or admin check.
- **Dash freezes during a search** (found by QA in this rework). One slice took up to 121 s jitless. Causes:
  - Admin polygon parsing used Kotlin `Long` arithmetic, which is very slow in JS.
  - The city-block cache thrashed.
  - The "7-Eleven" digit scan split 160k lines.
  - Landmark names were re-split for every nearby landmark.

## 3. Before and after (259-case benchmark, replay, strict scoring)

| run | split | OK | OK flagged | wrong flagged | **wrong silent** | none | choice missing truth | correct % | p50 / p90 |
|---|---|---|---|---|---|---|---|---|---|
| baseline (`36cbcd8`) | dev 167 | 44 | 27 | 33 | **43** | 6 | – | 46.4 | 0.75 / 3.25 s |
| baseline | holdout 92 | 17 | 13 | 25 | **25** | 2 | – | 36.6 | – |
| final (`6172889`, host timer) | dev 167 | 69 | 42 | 12 | **0** | 2 | 10 | 72.5 | 0.83 / 1.63 s |
| final | holdout 92 | 38 | 18 | 4 | **1** (b178, disputed) | 1 | 3 | 68.3 | 1.03 / 1.71 s |

- The baseline had no CHOICE-MISSING category. Scoring was stricter from wave 4 on, so the baseline's silent-wrong count is understated, if anything.
- Final, other figures:
  - 38 unneeded choices (dev 20, holdout 18).
  - Choice lists that contained the right place: 21 of 23.
  - Every repeated run gave the same answer (259/259).
  - All 184 routable cases routed.
- The merge of the performance work, and the timer, change no outcome: 259/259 identical to `results/wave4-replay`. Files: `tools/search/bench/results/{baseline,wave4-replay,merged-replay,merged-timer-replay}`.
- Adversarial set, 88 cases: 0 silently wrong and 0 inconsistent, identical to wave 4 (`results/adv-final`). Failures:
  - 3 wrong, flagged for confirmation;
  - 1 choice list without the right place;
  - 1 wrongly asks for a choice (Abreeza Mall Davao);
  - 1 gives no destination (Meet at Trinoma or SM North EDSA). The adversarial scorer counts this as a pass, since nothing wrong is offered.
- **The 61 real share links** (live, wave 2, Google pin used only as an oracle): wrong-silent 0, OK 3, OK flagged 28, wrong flagged 12, none 10, median 1.1 s. **Not re-run on the final build**, because it needs live network and Google short links.

**Targets.**

| target | result |
|---|---|
| 0 silently wrong | met on dev and on the adversarial set. 1 on holdout: b178, where the truth is disputed (§4). |
| 0 automatic ambiguous branch picks | met |
| 100% determinism | met |
| 100% lifecycle ingestion | met (lifecycle tests 19/19 and 23/23) |
| median ≤ 1.5 s, p90 ≤ 3 s | met on the PC |
| **≥ 95% correct on resolvable unambiguous cases** | **not met: 72.5% dev / 68.3% holdout** |

The remaining errors are almost all data limits (§4–5). Each one is flagged for confirmation, never auto-routed. Reaching 95% would need better open data, or a paid geocoder, which is not approved.

## 4. Every remaining incorrect destination (final build, first attempt)

All of these show the confirmation screen; none routes automatically except b178.

| case | input | off by | cause |
|---|---|---|---|
| b178 | La Consolacion University Philippines | 637 m, VERIFIED | **Disputed truth.** The app's point is inside OSM way 300409601 (amenity=university, same name). The Wikidata point (Q6461963) is about 600 m north, outside that outline. Counted as wrong anyway. |
| b015 | San Pedro Cutud, San Fernando (typed) | 6.1 km | Same-named place in another town; the town in the input was not enforced for this typed search. |
| b033 | Jollibee, Quezon Avenue QC | 1.5 km | Name matches; another branch, or the source position is off. |
| b042 | Mercury Drug, Aguinaldo Hwy Imus | 2.0 km | Name matches ("Mercury Drug - Imus Aguinaldo Hiway"); another branch, or the source position is off. |
| b043 | Mercury Drug, Maharlika Hwy Cabanatuan | 256 m | Name matches; the source position differs from the truth (tolerance 75 m). |
| b069 | Rapide Commonwealth QC | 421 m | Name matches; the source position differs (tolerance 75 m). |
| b070 | Security Bank EDSA Makati | 5.7 km | Found "Security Bank - Mandaluyong Edsa", a same-named place in another town; town not enforced. |
| b087 | Petron, Tagaytay-Nasugbu Rd | 11.8 km | Same-named station in another town; town not enforced. |
| b151 | Bonifacio High Street motorcycle parking (typed) | 1.0 km | Found "One Bonifacio High Street Parking", a different facility. |
| b164 / b165 / b166 | house-number addresses in Angeles / San Pablo / Mandaluyong | 0.8–1.9 km | Fell back to a street or area match, labelled "≈" (approximate); the house numbers are not in the open data. |
| b193 | Siena College of Taytay | 797 m | Found "Siena College of Taytay (Official)": name matches, position 797 m from the Wikidata point (tolerance 400 m). |
| b195 | Unciano Colleges and General Hospital | 3.0 km | Name matches; another branch, or the source position is off. |
| b246 | Rizal Monument (Laguna) | 254 km | Found "Rizal Monument Area" in another region; the town in the input was not enforced. |
| b254 | Lancaster Village 2 East, Imus | 418 m | Name matches; the subdivision point is 418 m from the truth (tolerance 400 m). |
| b257 | Sagiptahanan Village, SJDM | 989 m | Fell back to an approximate "≈" street/area match. |

These causes are the benchmark scorer's diagnoses (report.md, "Failures"). Recurring fix candidates:
- enforce a town stated in the input for typed and short queries (b015, b070, b087, b246);
- a per-chain branch street index (b033, b042).

Adversarial wrong-flagged (from QA_REPORT.md and CONFIDENCE.md §6):
- Divisoria: the Manila district is missing from the admin pack; the informal-district lookup was added.
- St. Luke's BGC: flagged; it picks a doctor's record in QC.
- An address in Las Piñas resolves 3.4 km off.
- SPMC Davao: resolves to a tenant 372 m away.

## 5. Every remaining unresolved destination

| case | input | cause |
|---|---|---|
| b152 | FEATI University motorcycle parking | No source had a strict name match; reported as not_found (never a guess). |
| b154 | Navotas Polytechnic College motorcycle parking | No source had a strict name match. |
| b244 | President Diosdado P. Macapagal Library and Museum | No source had a strict name match; a loose match is not offered on purpose. |

These choice lists don't contain the right place, so the rider would have to search again:
- **Duplicate names:** b075 Cogon, b081 San Isidro, b084 Villahermosa. Several same-named areas are offered, but not the truth (cause not diagnosed per case).
- **Motorcycle parking:** b153 Medical Center Manila, b155 Robinsons Place Manila, b156 Robinsons Town Mall Malabon.
- **Malls and schools:** b148 SM Southmall, b171 Colegio de San Lorenzo.
- **Subdivisions:** b215 Orchard Residential Estate, b258 San Agustin Village.
- **Churches and parks:** b238 Mount Carmel Parish, b242 Pio Chapel, b249 Santo Rosario Memorial Park.

All are listed with per-case logs in `tools/search/bench/results/merged-timer-replay/report.md`, under "Failures".

## 6. Build and test results (actual)

| check | result |
|---|---|
| `./gradlew :navcore:jvmTest :navcore:jsTest` | pass (`018921b`) |
| `node tools/search/share_flow_test.js` | 60 / 60 |
| `node tools/search/lifecycle_test.js` | 19 / 19 |
| `node tools/search/lifecycle_adv_test.js` | 23 / 23 |
| replay bench vs wave 4 | outcomes identical 259 / 259 (with and without the host timer) |
| adversarial | identical to wave 4; WRONG-silent 0 |
| jitless slice scan (`perf_slices.js`, PC) | per-case longest slice p50 42 ms, p90 59 ms, max 104 ms (b171, one position check); 1/259 over 100 ms. Before: max 121.7 s, 241/259 over 100 ms. |
| same, with the host timer (`--host-timer`) | p50 42 ms, p90 57 ms, max 110 ms (b171); 1/259 over 100 ms |
| CI `88e6885` (iOS IPA, simulator e2e) | both jobs succeeded: share-queue Swift test, pacer test, confirmation screenshots. The `6172889` run is in §15. |

## 7. Screenshots

- iOS simulator (CI artifact `confirm-screen-shots`, copies in `../shots-ci/`):
  - `confirm-verified-dark.png`
  - `confirm-branches-light.png` (chain, choose a branch)
  - `confirm-conflict-light.png`
  - `confirm-area-light.png`
  - `confirm-sources-light.png`
  - `confirm-error-light.png`
- Node renders of the confirmation map: `../work-ui/shots/final/`.

## 8. Database size and performance

| pack | download | notes |
|---|---|---|
| places (format 3) | 50.1 MB, 282 files | `places-index.bin` (nationwide name index) is 6.4 MB; `admin-areas.bin` (COD-AB + OSM districts) is 8.9 MB |
| landmarks | 10.5 MB, 278 files | OSM outlines, Wikidata ids |
| personal places | local JSON | Application Support/personal/places.json |

Jitless timings (PC): the first nationwide query takes about 310 ms, then 37–47 ms median. Landmark tiles are parsed 400 lines per step.

## 9. Data sources and licences

See DATA_SOURCES.md and THIRD-PARTY-NOTICES.md.

| status | sources |
|---|---|
| Used | OSM (ODbL); Overture (CDLA-P-2.0 / Apache-2.0, Foursquare notice); Wikidata (CC0); COD-AB (CC BY-IGO 3.0); GeoNames dump (CC BY 4.0); Nominatim, Photon and Valhalla (FOSSGIS public servers, under their usage policies) |
| Not used (terms or OSM duplicates) | Google Places/geocoding; Apple MapKit search; HERE; TomTom; Foursquare API; Mapbox; Geoapify; LocationIQ |
| Not used, pending | Esri imagery needs an account, so it needs approval |

Compliance:
- Google links are only resolved to their redirect target (§1).
- A link with ftid/cid/!1s0x is searched by name; its coordinates are ignored.
- No Google coordinates are stored or used as truth in the app.

## 10. API costs

**$0.** There are no paid services, accounts, keys or subscriptions. Free public endpoints are used at personal volume:
- Nominatim, at most 1 req/s and only for a request's first query;
- Photon;
- Valhalla (valhalla1.openstreetmap.de);
- Google short-link redirects.

CI runs on GitHub's free public-repo runners.

## 11. Files changed

`git diff --stat 36cbcd8 6172889`: 156 files.
- navcore Kotlin (search/, route/Arrival.kt, js/*)
- iOS Swift (share extension, PendingRequests, NativeNavSession, ScriptEngine, confirmation UI, personal places, licences)
- tools: places/, route/, search/bench, search/adv, phonejs/, dashemu/
- workflows
- docs: the ones listed in §1, plus this report

## 12. Remaining limitations

- The **≥95% target is not met** (72.5% / 68.3%). The causes are data: branch records missing or misplaced, PH house numbers absent from OSM, unnamed motorcycle parking, and duplicate place names.
- b178 truth is disputed.
- **Unmeasured on the phone:**
  - Latency and slice times are PC numbers: node with JIT for latency, `--jitless` for slices. iPhone JavaScriptCore without JIT will be slower. The ~40 ms slice budget is time-based, so slices stay short, but the total search time on the phone is unmeasured.
  - The `NavHost.later` timer is new Swift code. It is compiled by CI, but its effect on the phone is untested.
- Typed suggestions and `OfflinePlaces.preload` still run synchronously (faster now, but not sliced).
- The 61 live share links were not re-run on the final build.
- **Licensing follow-ups:**
  - The Nominatim/Valhalla user agent should carry a contact (currently "WaypointNMAX/0.1").
  - `tools/search/share_links.tsv` publishes Google pin coordinates used as an oracle. They should be reduced to short ids and git history checked.
  - Esri imagery is not used without approval.

## 13. Physical iPhone + NMAX test checklist

**Not done yet: none of these have been run on the device.**

1. Install the `waypoint-test-2026-12-21` pre-release IPA (sideload as before). Bluetooth pairing and mirroring to the NMAX must still work as before: start mirroring once **before** testing navigation.
2. Run the 13-point share checklist in SHARE_LIFECYCLE.md "Physical iPhone test checklist":
   - app terminated, backgrounded, and connected to the dash;
   - GPS and no GPS;
   - permission denied and Precise Location off;
   - offline sharing;
   - rapid repeat shares;
   - a shared route and a dropped pin.
3. Confirmation screen: share "Jollibee" (expect a branch list), "SM Megamall" (expect verified) and a barangay name (expect "area"). Pan and zoom the map, set a manual pin, choose an entrance, save as a personal place, and re-share it (expect the personal place to win).
4. **Dash smoothness:** while connected to the dash, share 3 places in a row. The dash must keep drawing with no freeze over about 0.3 s. Note any "SLOW JS" lines in the share debug log.
5. **Time each search** from share to result on the iPhone. The PC target is p50 ≤ 1.5 s and p90 ≤ 3 s.
6. **Ride to 2 or 3 confirmed destinations** (a mall entrance, a campus, a roadside shop). Check the arrival point is on the right road and at the vehicle entrance, and that routing avoids expressways (155 cc).
7. **Arrival-point check:** at each arrival, note the distance from the arrival point to where you actually stopped. The snap tiers are 25/75/150 m.
8. Settings → Data licences opens. The dash shows "© OpenStreetMap contributors" on the first frame.
9. Send the logs (Share debug log), and photos of the dash for anything wrong.

## 14. Verified, simulated and unverified

| what | status |
|---|---|
| Benchmarks, adversarial set, lifecycle tests, unit tests | **verified on the PC** (node/JVM, replayed real network answers) |
| Slice and latency numbers | **simulated**: PC node (`--jitless` for slices, JIT for latency), not iPhone JavaScriptCore |
| iOS build, Swift unit tests (share queue, pacer), confirmation screens | **verified in CI** (iOS simulator, x86_64) |
| Share extension → app on a real iPhone; background behaviour; the dash during a search; arrival on the bike; Bluetooth and mirroring regressions | **unverified**: needs the physical tests in §13 |

## 15. CI for `6172889`

See the release notes of `waypoint-test-2026-12-21` for the CI run that built the published IPA.

## 16. Follow-up round (2026-12-27, after the report)

Search update (navcore.js; the app downloads it, no new IPA needed), bench `results/acc5-replay` vs `merged-timer-replay`: 257/259 identical, **2 fixed, 0 regressed**; adversarial set identical (WRONG-silent 0).
- Words only in the shared street name ("Tagaytay-Nasugbu Road") are no longer required as towns; words of the place name stay required.
- A record accepted only by a place circle (admin polygons inconclusive, e.g. on EDSA) whose own city field names another town is rejected → **b070** Security Bank EDSA Makati: wrong branch → branch choice.
- Areas named like the request but outside the town it states are not offered; the name search runs instead → **b258** San Agustin Village, Biñan: fixed.
- Tried and **reverted**: "<place> motorcycle parking" → search the place (made 4 cases silently wrong: the arrival planner does not reach the moto parking 300–800 m away); moving a record into a same-named OSM outline (ping-ponged between two outlines at b178, fixed nothing).
- Totals now: dev 72.5% correct, WRONG-silent 0; holdout 69.5%, WRONG-silent 1 (b178, disputed).

App (IPA from `4db49ac`): "Remember this place" toggle on Start (personal verified place; on by default after a check / choice / moved pin; never for areas or approximate addresses) and "Report to OpenStreetMap" (anonymous OSM note at the point, opens Safari) on unverified results.
