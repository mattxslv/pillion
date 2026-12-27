# QA report, round 3: destination search rebuild (2026-12-27)

Independent QA of `acc3/qa` at 72317cd (fully integrated code; `phonejs/navcore.js` sha256 `467aa409c05e`, verified
identical to a fresh `jsBrowserDistribution` build of the sources, modulo CRLF and the build stamp). PC only (Windows,
Node 24); nothing here was run on the iPhone. Packs: `../work-geocode/ph3` (places format 3 + index + admin) and
`../work-poi/landmarks`.

## 1. Claims re-run

| claim | command | measured | verdict |
|---|---|---|---|
| unit tests green | `./gradlew :navcore:jsTest --no-daemon -q` | exit 0, 122 tests, 0 failures | confirmed |
| share flow green | `node tools/search/share_flow_test.js` | 41 passed, 0 failed | confirmed |
| lifecycle 17/17 | `node tools/search/lifecycle_test.js` | 17 passed | confirmed, but it uses a toy format-1 pack, not ph3 / landmarks |
| 259-case bench: 0 WRONG-silent, deterministic | `node tools/search/bench/run.js --net replay --repeat 2 --pack ../work-geocode/ph3,../work-poi/landmarks` | OK 96, OK-flag 86, WRONG-flag 21, **WRONG-silent 0**, NONE 0, choice (unneeded) 32, choice OK 24/24; dev 78.4 % / holdout 75.6 % correct; consistency 100 % (2 reps); 2272 hits, 0 misses | numbers reproduced exactly |
| 61 share links: 0 WRONG-silent | `share_eval.js` (live) | not re-run (live servers; out of budget) | unverified by QA |

### Scoring leniency found (`tools/search/bench/score.js`)
- **`choiceHasTruth` is computed in `judge()` but never used.** A `needs_choice` answer on a case naming one place is
  neutral "CHOICE" even when the right place is NOT in the list. In the 259-case run that is **13 of the 32** choices
  (b034 b043 b085 b148 b153 b155 b156 b171 b193 b238 b242 b244 b258), e.g. "SM Southmall / Las Piñas" offers 3 places,
  none the mall. These are failures, not neutral outcomes. (`tools/search/adv/score_adv.js` scores them `CHOICE-no-truth`.)
- Chain cases (`expect: needs_choice`) are CHOICE-OK regardless of the list's content.
- "Flagged" = anything not VERIFIED. That is consistent with the contract (only VERIFIED routes without the confirm
  screen), but 86/182 correct answers (47 %) carry a warning: warning fatigue makes WRONG-flagged (21) riskier than
  the table suggests. b246 "Rizal Monument" goes to Baguio, 254 km away, flagged only `area_result, admin_centroid`.
- Holdout: no case ids / place names are hard-coded in navcore (grep), but `docs/BENCHMARK.md` lists every holdout
  failure with its cause, so the holdout is not blind. Dev/holdout gap is small (78.4 vs 75.6 %). The adversarial
  set below is the real out-of-sample check.

## 2. Adversarial destination set (new, 88 cases)

`tools/search/adv/` : `fetch_truth.js` (Wikidata wbsearchentities/wbgetentities, P625 + P17=Q928, CC0), `wd_truth.json`
(raw answers), `build_adv.js` -> `adv_cases.json` (truth coordinates copied programmatically by Q-id; no hand-typed or
Google coordinates), `score_adv.js` (strict scorer), `adv_results.md` (per-case table). Cases without a Wikidata point
carry a reasoned expectation (`not_verified`, `needs_choice`, `no_dest`, `within` the named town).
Run: `node tools/search/bench/run.js --cases tools/search/adv/adv_cases.json --pack ../work-geocode/ph3,../work-poi/landmarks --cache ../work-qa3/adv-cache.json --net replay --repeat 2`
then `node tools/search/adv/score_adv.js tools/search/adv/adv_cases.json <results.json>`.
Recorded once live (243 polite requests, Nominatim ≥ 1.1 s spacing; Photon reachable), replay identical, 100 %
consistent over 2 repetitions.

| group | n | good | WRONG-silent |
|---|---|---|---|
| similar names (SM City/Center/Hypermarket, Robinsons Place/Galleria, St. Luke's QC/BGC, UST/UST Hospital, Ateneo) | 18 | 13 | 0 |
| same-named towns (San Fernando LU/Pampanga, Santa Rosa, San Jose) | 10 | 7 | 0 |
| typos / Taglish / abbreviations (Dasmarinas, Paranaque, brgy, PGH, MOA) | 11 | 4 | 0 |
| areas (Cubao, Divisoria, Ortigas, BGC, Binondo, Eastwood) | 6 | 4 | 0 |
| Cebu / Davao, rider in QC or no GPS | 13 | 7 | 0 |
| block / lot / phase addresses | 4 | 0 | 0 |
| malformed share texts | 9 | 7 | 0 |
| two places in one share | 3 | 2 | **1** |
| same text, other rider positions | 14 | 11 | 0 |

Position cases (64 with Wikidata truth): correct single answer 38 (59 %), right place in a choice list 13, **choice
without the right place 6**, wrong but flagged 7. Every VERIFIED answer on a position case was right (22/22): the
"no silent wrong" property holds for VERIFIED on named places; precision/coverage is much lower than on the bench.

## 3. Defects

| # | sev | defect | repro | suspicion |
|---|---|---|---|---|
| D1 | **critical (perf)** | Synchronous JS slices of seconds to minutes while resolving. `node --jitless` (proxy for an app JSContext, which has no JIT): longest slice per request p50 **2.4 s**, p90 **8.6 s**, max **93.7 s** (b047); 240/259 requests have a slice > 100 ms, 194 > 1 s, 54 > 5 s. With JIT: p50 0.64 s, p90 1.75 s, max 9.7 s. The dash renderer (6 fps) shares this thread. | `node --jitless tools/search/perf_slices.js --cache ../work-qa3/adv-cache.json` ; profile: `--cpu-prof` with `--navcore navcore/build/dist/js/productionExecutable/navcore.js` (source map) | ~93 % of the time is `AdminAreas.parsePoly` (AdminAreas.kt:100-110: Kotlin `Long` accumulators = emulated boxedLong on JS, plus `split`/`toLong` per point) called from `cityBlock` (:112-128, parses every barangay polygon of a city even when one outline is needed), LRU `CACHE = 32` (:63) thrashed by `Wiring.adminMatch` (Wiring.kt:57-73: `find(..., 40)` areas, `contains`/`distanceM` on each) per candidate inside the Photon/Nominatim callback (ShareResolver.kt:276-297 `finish` -> `enrich`, :519). Also cold `submitRequest` 1.3-3.2 s (places tiles 50-125 ms each + landmark tiles 420-850 ms jitless). Fix direction: Int/Double accumulators, parse polygons lazily per area, cache parsed areas, bbox pre-filter before `contains`, yield between candidates. |
| D2 | high | Rider position decides WHICH result / state, against the contract ("proximity never picks"). "SM Seaside": Cebu rider -> VERIFIED SM Seaside Cebu; no GPS -> needs_confirmation; QC rider -> choice of 9 Manila "seaside / MOA" records, the right one absent. "Mactan airport": Cebu -> one candidate, QC / no GPS -> choice. Offline "Abreeza": 4 candidates from QC / no GPS, 2 from Cebu / Davao. | adv a57/a75/a76, a54/a77/a78; lifecycle_adv "same text … Abreeza" | candidate gathering depends on the rider: offline tiles only within ~28 km of the point (OfflinePlaces.kt REACH_DEG, and `near == null` -> only already-loaded tiles, ~:194) + location-biased online queries |
| D3 | medium | Two places in one share auto-route: "SM Megamall\nRobinsons Galleria" -> **VERIFIED** SM Megamall (only WRONG-silent found). | adv a70 | second line taken as an address and not contradicted (both in Ortigas); no "line is itself a place name" check |
| D4 | medium | Area candidates are labelled with the query text: "Santo Niño Basilica\nCebu City" -> 6 choices all named "Santo Niño Basilica" that are barangay centroids 9-96 km away; the basilica is not offered and "Cebu City" did not restrict them. | adv a48 | area fallback (ShareResolver area path / PhoneNav candidatesJson name) |
| D5 | medium | Block/lot/phase addresses matched on the "Blk/Lot/Phase" tokens: Santa Rosa, Laguna address -> one subdivision 48 km away (reason `outside_admin` present, still proposed as THE destination); Dasmariñas and SJDM addresses -> choices all outside the named town. Expected: barangay/town area (approximate) or unresolved. | adv a59-a62 | PhAddress does not strip block/lot/phase; candidates with `outside_admin` are not dropped |
| D6 | medium | Branch named in the query ignored: "St. Luke's BGC" -> the QC hospital, 8 km off (flagged branch_conflict). "UST" -> a "UST Hospital" record 1.5 km away. | adv a13, a15 | abbreviation/branch words (BGC, UST) not mapped |
| D7 | medium | Junk / mislabelled source records offered as choices: "Mactan Airport Cebu City" located in QC, "SM Seaside City - Ice Skating Rink" in QC, "Abreeza Mall, Davao City" in Iloilo, "Abreeza Mall Davao City" 19 km from the mall chosen as the single candidate. | adv a51, a54, a57; lifecycle_adv Abreeza | PositionCheck does not compare a city named in the candidate's NAME with its position |
| D8 | low-med | Malformed shares give choice lists instead of `missing_info`: "Check out this place on Google Maps" -> 3 "Upon This Rock" churches; "https://example.com/foo?q=1" -> streets named "1". (Empty, whitespace, truncated link, emoji: correct.) | adv a65, a67 | PhoneNav.startRequest share-sheet strip leaves "this place"; MapLinks takes `q=` of any host |
| D9 | low-med | `initializing` (contract error code, Confidence.kt:77) is never emitted; a request made before the packs exist ends `network_unavailable` and does not resume when the packs arrive (a retry with the same reqId works). | lifecycle_adv case 2 | no pack-ready hook in PhoneNav / ShareResolver |
| D10 | low | Unneeded choices for famous unique places: "SM City North EDSA" (choice with an ATM centre), "Robinsons Galleria\nCebu City" (11 tenants), "quiapo church", "Baclaran church", "Makati Med", "Santa Rosa, Laguna", "San Jose, Nueva Ecija". | adv a01 a11 a22 a26 a34-a36 | tenant/POI records sharing the mall name compete with the mall |
| D11 | low (tooling) | `lifecycle_test.js` exercises only a format-1 toy pack, so ph3/index/admin paths (and D1) are invisible to it. | – | add `lifecycle_adv_test.js` to CI |

## 4. Lifecycle / race (new: `tools/search/lifecycle_adv_test.js`, real packs, fake network)

`node tools/search/lifecycle_adv_test.js --json out.json` -> **19 passed, 2 failed** (`adv/lifecycle_adv_results.json`).
Passed: request before packs downloaded (no not_found; same-reqId retry resolves), pack download in progress (half-written
files: no crash, no wrong VERIFIED), three rapid shares + cancel (idle, nothing routes, old ones never revive), confirm
with stale reqId, chooseCandidate for an old reqId / unknown id / confirm during needs_choice, confirm while resolving,
setManualPin then improving GPS fixes (pin stays, route to pin), better fix after confirm (destination unchanged),
network back mid-request, retry after network returns, cancel then late answer, setManualPin for an old reqId, same
text from QC / Cebu / Davao / no GPS for SM Megamall, Quezon Memorial Circle, Magellan's Cross, SM Lanang Premier,
UST, Ayala Center Cebu. Failed: D9 (`initializing` / auto-resume) and D2 (Abreeza candidate set depends on the rider).

## 5. Unverified
- Everything on the real iPhone (JavaScriptCore timing; the jitless numbers are a PC proxy, absolute values will differ).
- The 61-link live benchmark (not re-run).
- Wikidata coordinates can be imprecise for areas (a31 "Las Pinas City" 3.4 km from the Wikidata point is probably a
  centroid difference, counted as WRONG-flagged by the 3 km tolerance).
