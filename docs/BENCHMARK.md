# Destination benchmark and lifecycle tests

Independent QA for the destination accuracy rework. Everything here drives the real `phonejs/navcore.js` the
way the iPhone does (JavaScriptCore-like VM, `NavHost` bridge), with the real Overture places pack. Baseline =
commit `31733d9` (branch `acc/qa` before any rework), navcore.js sha256 prefix `039900feee3b`, measured
2026-12-27 on the Windows PC (not on the iPhone).

## One command per suite

```sh
./gradlew :navcore:syncPhoneJs --no-daemon -q                    # build navcore.js
node tools/search/share_flow_test.js                               # 19 share cases, fake network (CI)
node tools/search/lifecycle_test.js --json out.json                # 17 lifecycle cases, fake network + fake clock
node tools/search/bench/run.js --label <name>                      # 259-case benchmark, record/replay HTTP cache
node tools/search/bench/compare.js tools/search/bench/results/baseline-record/results.json tools/search/bench/results/<name>/results.json
node tools/search/share_eval.js . ../ovt/ph tools/search/share_links.tsv url out.json   # 61 Google links (oracle), live
```

`run.js` picks the API itself: the contract API (`submitRequest` / `destinationInfo` / `confirmDestination`,
docs/DESTINATION_MODEL.md) when navcore.js exports it, else the old one (`navigateShared` / `navigateTo`).
`--api old|new` forces one. Options: `--net record|replay|live`, `--repeat N` (default 2), `--only REGEX`
(id / category / region / input), `--split dev|holdout`, `--limit N`, `--fast-replay`, `--pack DIR`
(default `<repo>/../ovt/ph`), `--cache FILE` (default `<repo>/../work-qa/bench-cache/http-cache.json` when that
folder exists, else `tools/search/bench/cache/`, git-ignored). Output: `tools/search/bench/results/<label>/`
`results.json` (every attempt, with the resolver log) and `report.md`. `score.js cases.json results.json
report.md` re-scores a saved run.

### Record / replay

- `record` (default): a cached URL is replayed, a new one is fetched for real and stored. Only answers with
  HTTP 2xx–4xx (not 429) are stored: a network failure is never replayed as "not found". Live requests are
  spaced per host (Nominatim ≥ 1.1 s, Photon ≥ 1 s), plus 1 s between cases that went live.
- `replay`: cache only. A miss is answered as "no connection" and counted (`net_stats.misses`, by host).
- Replayed answers arrive after their recorded latency (request deadlines behave as recorded);
  `--fast-replay` = 5 ms (fast, most deterministic, but timing behaviour is no longer realistic).
- Each attempt starts with the app clock moved 31 s ahead (fake `Date` inside the VM), so the app's own
  Nominatim 1-request-per-second skip and its 30 s "server down" back-off do not leak from one case into the
  next. Without this, replayed runs (faster than live ones) saw different sources: 251/259 identical outcomes
  between two replays, 235/259 between record and replay (first harness version, before this fix).
- A new navcore that sends different queries gets cache misses for those, so run it in `record` mode once
  (polite live traffic only for the new URLs), then `replay` for repeatable numbers.

## Datasets and licences

### 61 Google share links (`tools/search/share_links.tsv`)
Public `maps.app.goo.gl` links resolved once by the owner. Google's pin in the link (`!3d!4d`) is used ONLY as
the oracle in tools/, never by the app (docs/SEARCH.md). Correct = within 250 m.

### Expanded benchmark (`tools/search/bench/cases.json`, 259 cases)
Built reproducibly (fixed seed 20261227) by:

```sh
node tools/search/bench/fetch_wikidata.js ../work-qa/data/wd                     # Wikidata SPARQL, 3 s between queries
python -I tools/search/bench/extract_osm.py ../data/osm/philippines-latest.osm.pbf ../work-qa/data/osm_extract.json
node tools/search/bench/build_dataset.js ../work-qa/data/wd ../work-qa/data/osm_extract.json
```

| truth source | cases | licence | what it tests |
|---|---|---|---|
| Wikidata P625 coordinates (query.wikidata.org, 2026-12-27) | 151 | CC0 1.0 (Wikidata structured data) | position accuracy (independent of OSM/Overture for the app's purposes; see caveats) |
| OpenStreetMap (Geofabrik `philippines-latest.osm.pbf`, 2026-12-27) | 94 | ODbL 1.0, © OpenStreetMap contributors | **circular** for an OSM-based app: search / branch / town logic only, not position accuracy; scored separately |
| none (chains without a branch) | 14 | – | must come back `needs_choice`; any single answer is wrong |
| OSM polygons matched to Wikidata items by their `wikidata=` tag | attached to 70 Wikidata cases (+14 OSM cases carry their own outline) | ODbL | property containment only ("inside the mall / campus outline") |

Not used, and why: **DOH National Health Facility Registry** (nhfr.doh.gov.ph): no bulk download and no
licence statement found (checked 2026-12-27); **DepEd school locations**: no openly licensed bulk file
verified; **healthsites.io**: OSM-derived (circular); **Google** anything (licence; the 61-link oracle is the
only exception, kept in tools/). Nothing was hand-typed: no coordinate in `cases.json` comes from anywhere
but the two files above. Rider start positions are not truth: Quezon City (14.676, 121.0437, the owner's
area) for Luzon cases, Cebu City (10.2935, 123.9019) and Davao City (7.0644, 125.6079) for those regions.

Per case: `id`, `input` (as the app receives it), `input_style` (`share_text` = "Name\nTown/Address" like a
Google share without its link, `share_name_only`, `typed`, `typed_area`), `api` (share → `navigateShared`,
typed → `navigateTo`; the contract API gets `source` share/typed), `category`, `subcategory`, `region`,
`expect` (`exact` | `area` | `needs_choice`), `truth` {lat, lon or `any_of`, source, source_id (Q-id /
OSM id), licence, tolerance_m, polygon}, `rider`, `split`.

Categories (n): school/university 32, tourist (landmarks, churches, airports, stadiums, museums) 33, chain
(restaurants, pharmacies, banks, shops of a chain: with street + town 16, with no branch 14) 30, barangay 22, mall 22, hospital 20,
independent restaurant 14, small business 14, district/area (municipalities) 12, divided highway 10,
duplicate name 10, fuel 10, residential address 10, subdivision 8, motorcycle parking 6, walled (gated
villages, heuristic: OSM residential area named "… Village") 6.
Regions: Metro Manila 48, QC 37, Cavite 31, Bulacan 30, Cebu 23, Laguna 21, Davao 20, Pampanga 19,
Nueva Ecija 16, Rizal 14. Input styles: share_text 114, share_name_only 66, typed 37, typed_area 42. Split: dev 167 / holdout 92 (35.5 %, stratified by category, fixed seed). Tune on
dev only; holdout is reported separately in every report.

Tolerances (m): shop / restaurant / fuel / address / divided-highway 75, church 150, motorcycle parking 150,
school 250, hospital 250, mall 300, university 400, tourist 400, subdivision / walled 400 (or inside the OSM
outline), barangay 1500 (Wikidata point is a centroid), municipality 3000 (or inside its OSM outline), airport
1500. A destination inside the attached polygon counts as within tolerance.

Caveats: Wikidata coordinates are sometimes imported from Wikipedia, whose editors may have taken them from
any map; a few items describe a whole institution with several campuses (the coordinate is then one campus).
Spot checks of failures (Ali Mall, San Beda, NAIA, Glorietta, Quirino Memorial) showed the Wikidata point right
and the app wrong. Duplicate-name cases are labels shared by Wikidata items > 5 km apart.

## Metrics (score.js)

Per attempt, exact/area cases: **OK** (within tolerance, no warning), **OK-flagged** (within tolerance, but
warned = unnecessary warning), **WRONG-flagged** (outside, warned), **WRONG-silent** (outside, no warning: the
dangerous one), **NONE** (no destination), **CHOICE** (asked the rider to choose although the input names one
place). needs_choice cases: **CHOICE-OK** (state `needs_choice`), **SINGLE-flagged** (one answer with a warning /
did-you-mean list: the old API's best), **SINGLE-silent**, **NONE**. Old API: "warned" = the resolver logged
NOT SURE / APPROXIMATE / words not in its name / lookup failed, or `destinationInfo().verified == false`;
contract API: classification ≠ VERIFIED.

Aggregates per group (all, dev/holdout, truth source, category, region): correct % (OK + OK-flagged over
position cases), silent-wrong % (WRONG-silent + SINGLE-silent over all), unnecessary-warning % (OK-flagged over
correct), unresolved %, needs_choice correct %, identity % (≥ half of the distinctive words of the expected
name in the found label), branch % (chain cases within max(tolerance, 250 m)), containment % (inside the
polygon, where one exists), first-attempt success % (OK or CHOICE-OK on attempt 1), consistency % (all
repetitions: same verdict and destination within 30 m), routed (Valhalla route built / destinations),
endpoint median (route end vs truth), endpoint-OK %, latency p50/p90/p95 (request → destination or final
message).

## Baseline: 61 Google share links (share_eval.js, live servers, rider in QC)

Run 4 times (url, text, url, text), polite (1.2 s between links). Raw: `tools/search/bench/results/baseline-61links/`.

| run | OK | OK-flagged | WRONG-flagged | **WRONG-silent** | NONE | NO-TRUTH | routed | latency median / p90 / p95 / max |
|---|---|---|---|---|---|---|---|---|
| url #1 | 21 | 9 | 8 | **5** | 10 | 8 | 51/51 | 1.30 / 2.52 / 2.62 / 3.7 s |
| text #1 | 22 | 7 | 9 | **5** | 11 | 7 | 50/50 | 0.87 / 6.61 / 12.73 / 40.0 s |
| url #2 | 22 | 7 | 9 | **5** | 11 | 7 | 50/50 | 0.84 / 8.26 / 13.06 / 40.0 s |
| text #2 | 22 | 7 | 9 | **5** | 11 | 7 | 50/50 | 0.73 / 8.32 / 11.50 / 40.0 s |

No route failed, no destination snapped > 150 m. The 40.0 s maxima are one case (see below), an artefact
of share_eval waiting for a status message that never comes.

**Reconciling docs/SEARCH.md** (claimed 21 / 9 / 8 / 5 / 10 / 8 = 61, routes 52/52): url #1 reproduces the
verdict counts exactly, with routes **51/51**. "Routed" counts every case that produced a destination,
NO-TRUTH ones included, so routed = 61 − NONE. The 52/52 is from the full run *before* the "6 → 5" fix
(that run had 9 NONE: 61 − 9 = 52); the one link re-run afterwards moved a WRONG-silent to NONE (9 → 10), but
the routes column was not updated. Correct line: 21 / 9 / 8 / 5 / 10 / 8, routes 51/51, median / p90 1.3 /
2.5 s.

**Repeated-search consistency** (same input, same code; same verdict and distance within 30 m):
url #1 vs url #2 **56/61**; text #1 vs text #2 61/61; url #2 vs text #1 61/61 (link-only and "Name\nlink"
give the same results, as SEARCH.md says). The 5 that changed between url #1 and #2 (the first run had fast
servers, p90 2.5 s; later runs had slow ones, p90 6.6–8.3 s):
- Vertis North: OK-flagged 67 m → WRONG-flagged 2.9 km (run 1 matched "Vertis North, Titan Vertis North, North
  Ave", runs 2–4 "Vertis North, Mindanao Avenue"; guess: which sources answered before the deadline decided).
- Don Henrico's, SEC MOTOSUPPLY, Italianni's: different wrong branch each run (chains without branch).
- The Fat Butcher (a Google *directions* link): found in 0.6 s in run 1, NONE in runs 2–4. Log: "request timed
  out", "Nominatim skipped (1 request/s)", "no match". Root cause guess: Photon timed out and the app's own
  Nominatim limiter *skipped* (instead of delayed) the only other online search, so a slow network became
  "not found". Also: `navigateDirections` reports the failure with `fail()` (toast) but never `say()`, so
  `status` stays "navigation stopped" — share_eval then waits its full 40 s.

## Baseline: expanded benchmark (old API, `31733d9`)

Five runs of the same code (navcore.js `039900feee3b`) over the same 259 cases, 2 attempts each:

| run | network | OK | OK-flag | WRONG-flag | **WRONG-silent** | NONE | single+flag | single silent | correct % | consistent % | routed | p50 / p90 / p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| live record #2 (00:47Z) | live, Photon reachable (cache hits for repeats) | 69 | 41 | 53 | **66** | 6 | 9 | 15 | 46.8 | 86.1 | 253/253 | 792 / 4818 / 9345 |
| **reference `results/baseline/`** | replay of that cache, recorded latency | 61 | 40 | 58 | **68** | 8 | 9 | 15 | 43.0 | 88.8 | 241/251 | 697 / 3350 / 4649 |
| live record #3 (01:57Z) `results/photon-down-record/` | live, **Photon unreachable** | 68 | 41 | 52 | **68** | 6 | 9 | 15 | 46.4 | 85.3 | 253/253 | 8445 / 11595 / 13344 |
| replay, isolated attempts `results/photon-down-replay/` | replay, 325 Photon misses | 68 | 41 | 53 | **68** | 5 | 9 | 15 | 46.4 | 85.7 | – | 700 / 2799 / 4614 |
| fast replay ×2 `results/photon-down-fast-replay/` | replay 5 ms, 325 Photon misses | 66 | 38 | 54 | **71** | 6 | 9 | 15 | 44.3 | 83.8 | – | 117 / 2078 / 2756 |

The live record #2 per-case file was overwritten by run #3 (only its summary above survives, from its console
report); the reference is the replay of the cache it recorded, which is complete except 47 requests that had
failed live. photon.komoot.io stopped accepting connections from this PC between run #2 and #3 (TCP timeouts;
still down at 02:10Z; cause unknown — possibly our traffic, so run.js now spaces Photon requests ≥ 1 s).
Nominatim and Valhalla stayed up. The headline numbers barely move with or without Photon (WRONG-silent
66–71 of 259, correct 43–47 %), so the baseline picture is robust. The p50 of run #3 is the 8 s wait for
Photon's deadline on every case.

**Determinism.** Fast replay, two runs: **259/259 identical** first-attempt outcomes (the harness is
deterministic). Replay with recorded latency vs fast replay: 252/259 (deadline races). Within one run, the
SECOND identical request differs from the first in 11–16 % of cases (consistency column) with the very same
network answers: the app's own state changes between attempts. Root cause seen in the logs: on the first
attempt a share issues a place-word lookup and a name search to Nominatim within 1 s and the app's
1-request-per-second limiter **skips** the second ("Nominatim skipped (1 request/s)"); on the repeat the
place lookup is cached, nothing is skipped, and the result changes (mostly WRONG-flagged → OK). The same
mechanism explains the Fat Butcher link above.

### Reference baseline tables (`results/baseline/report.md`)

#### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 259 | 61 | 40 | 58 | 68 | 8 | 0 | 0 | 9 | 15 | 43 | 32 | 39.6 | 0 | 90.1 | 41.3 | 88.8 | 241/251 | 800 | 697 | 3350 | 4649 |

#### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dev | 167 | 44 | 27 | 33 | 43 | 6 | 0 | 0 | 4 | 10 | 46.4 | 31.7 | 38 | 0 | 90.2 | 50 | 89.2 | 155/161 | 738 | 746 | 3252 | 4575 |
| holdout | 92 | 17 | 13 | 25 | 25 | 2 | 0 | 0 | 5 | 5 | 36.6 | 32.6 | 43.3 | 0 | 89.8 | 26.7 | 88 | 86/90 | 1339 | 696 | 3350 | 4684 |

#### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| none | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 4 | 4 | – | 50 | – | 0 | – | – | 75 | 8/8 | – | 1022 | 3048 | 3048 |
| osm | 61 | 13 | 7 | 20 | 18 | 3 | 0 | 0 | 0 | 0 | 32.8 | 29.5 | 35 | – | 77.8 | 28.6 | 86.9 | 52/58 | 1849 | 859 | 4426 | 4749 |
| wikidata | 98 | 31 | 20 | 13 | 25 | 3 | 0 | 0 | 0 | 6 | 55.4 | 31.6 | 39.2 | 0 | 98.5 | 53.5 | 91.8 | 95/95 | 536 | 697 | 3034 | 4575 |

#### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| none | 6 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 5 | 1 | – | 16.7 | – | 0 | – | – | 83.3 | 6/6 | – | 761 | 4068 | 4068 |
| osm | 33 | 6 | 5 | 10 | 11 | 1 | 0 | 0 | 0 | 0 | 33.3 | 33.3 | 45.5 | – | 73.9 | 0 | 75.8 | 30/32 | 1030 | 604 | 4609 | 10524 |
| wikidata | 53 | 11 | 8 | 15 | 14 | 1 | 0 | 0 | 0 | 4 | 38.8 | 34 | 42.1 | 0 | 100 | 32 | 96.2 | 50/52 | 4747 | 652 | 1875 | 4649 |

#### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| barangay | 22 | 10 | 0 | 0 | 12 | 0 | 0 | 0 | 0 | 0 | 45.5 | 54.5 | 0 | – | – | 33.3 | 100 | 22/22 | 3457 | 140 | 967 | 4499 |
| chain restaurant | 30 | 1 | 4 | 7 | 4 | 0 | 0 | 0 | 9 | 5 | 31.3 | 30 | 80 | 0 | 87.5 | – | 83.3 | 30/30 | 2031 | 1095 | 9244 | 10595 |
| district/area | 12 | 4 | 0 | 0 | 8 | 0 | 0 | 0 | 0 | 0 | 33.3 | 66.7 | 0 | – | – | 33.3 | 100 | 12/12 | 49204 | 218 | 760 | 1543 |
| divided highway | 10 | 2 | 3 | 4 | 1 | 0 | 0 | 0 | 0 | 0 | 50 | 10 | 60 | – | 80 | – | 50 | 9/10 | 421 | 981 | 4562 | 4562 |
| duplicate name | 10 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 10 | – | 100 | – | 0 | – | – | 100 | 10/10 | – | 760 | 2020 | 2020 |
| fuel | 10 | 0 | 0 | 5 | 5 | 0 | 0 | 0 | 0 | 0 | 0 | 50 | – | – | 70 | – | 90 | 8/10 | 487949 | 273 | 5816 | 5816 |
| hospital | 20 | 2 | 8 | 4 | 3 | 3 | 0 | 0 | 0 | 0 | 50 | 15 | 80 | – | 100 | 66.7 | 95 | 15/17 | 48 | 263 | 4563 | 4684 |
| independent restaurant | 14 | 6 | 3 | 5 | 0 | 0 | 0 | 0 | 0 | 0 | 64.3 | 0 | 33.3 | – | 71.4 | – | 64.3 | 14/14 | 16 | 1950 | 4483 | 10524 |
| mall | 22 | 5 | 9 | 5 | 3 | 0 | 0 | 0 | 0 | 0 | 63.6 | 13.6 | 64.3 | – | 100 | 62.5 | 81.8 | 22/22 | 233 | 907 | 1968 | 2184 |
| motorcycle parking | 6 | 0 | 0 | 0 | 4 | 2 | 0 | 0 | 0 | 0 | 0 | 66.7 | – | – | 75 | – | 100 | 4/4 | 9433 | 200 | 634 | 634 |
| residential address | 10 | 3 | 0 | 0 | 7 | 0 | 0 | 0 | 0 | 0 | 30 | 70 | 0 | – | – | – | 100 | 10/10 | 1187 | 238 | 1409 | 1409 |
| school/university | 32 | 9 | 6 | 8 | 8 | 1 | 0 | 0 | 0 | 0 | 46.9 | 25 | 40 | – | 96.8 | 45.5 | 93.8 | 31/31 | 536 | 822 | 4609 | 4689 |
| small business | 14 | 3 | 2 | 8 | 1 | 0 | 0 | 0 | 0 | 0 | 35.7 | 7.1 | 40 | – | 71.4 | – | 85.7 | 9/14 | 587 | 691 | 918 | 1412 |
| subdivision | 8 | 2 | 0 | 0 | 4 | 2 | 0 | 0 | 0 | 0 | 25 | 50 | 0 | – | – | 0 | 100 | 6/6 | 35110 | 134 | 933 | 933 |
| tourist | 33 | 12 | 5 | 11 | 5 | 0 | 0 | 0 | 0 | 0 | 51.5 | 15.2 | 29.4 | – | 100 | 28.6 | 90.9 | 33/33 | 586 | 687 | 1967 | 8773 |
| walled | 6 | 2 | 0 | 1 | 3 | 0 | 0 | 0 | 0 | 0 | 33.3 | 50 | 0 | – | – | 33.3 | 83.3 | 6/6 | 7036 | 883 | 3056 | 3056 |

#### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Bulacan | 30 | 13 | 1 | 8 | 6 | 0 | 0 | 0 | 0 | 2 | 50 | 26.7 | 7.1 | 0 | 89.5 | 50 | 93.3 | 29/30 | 451 | 697 | 4426 | 4689 |
| Cavite | 31 | 5 | 8 | 5 | 11 | 1 | 0 | 0 | 0 | 1 | 43.3 | 38.7 | 61.5 | 0 | 90.9 | 27.3 | 100 | 29/30 | 1582 | 760 | 4609 | 8773 |
| Cebu | 23 | 5 | 3 | 3 | 7 | 1 | 0 | 0 | 1 | 3 | 42.1 | 43.5 | 37.5 | 0 | 76.9 | – | 87 | 19/22 | 886 | 459 | 1912 | 2020 |
| Davao | 20 | 4 | 4 | 6 | 5 | 0 | 0 | 0 | 1 | 0 | 42.1 | 25 | 50 | 0 | 86.7 | 50 | 75 | 20/20 | 586 | 446 | 4483 | 4749 |
| Laguna | 21 | 6 | 5 | 3 | 6 | 0 | 0 | 0 | 0 | 1 | 55 | 33.3 | 45.5 | 0 | 92.3 | 37.5 | 90.5 | 19/21 | 587 | 761 | 3350 | 4609 |
| Metro Manila | 48 | 14 | 9 | 10 | 11 | 2 | 0 | 0 | 0 | 2 | 50 | 27.1 | 39.1 | 0 | 91.9 | 52 | 85.4 | 45/46 | 271 | 697 | 2075 | 3056 |
| Nueva Ecija | 16 | 0 | 2 | 5 | 6 | 3 | 0 | 0 | 0 | 0 | 12.5 | 37.5 | 100 | – | 88.9 | 0 | 87.5 | 12/13 | 90526 | 802 | 4563 | 5531 |
| Pampanga | 19 | 3 | 0 | 6 | 9 | 1 | 0 | 0 | 0 | 0 | 15.8 | 47.4 | 0 | – | 91.7 | 0 | 89.5 | 18/18 | 57634 | 273 | 4993 | 9810 |
| QC | 37 | 5 | 5 | 9 | 5 | 0 | 0 | 0 | 7 | 6 | 41.7 | 29.7 | 50 | 0 | 95 | 33.3 | 91.9 | 37/37 | 711 | 907 | 3048 | 4575 |
| Rizal | 14 | 6 | 3 | 3 | 2 | 0 | 0 | 0 | 0 | 0 | 64.3 | 14.3 | 33.3 | – | 90.9 | 100 | 78.6 | 13/14 | 236 | 824 | 2011 | 4562 |

### What fails, by cause (reference baseline, first attempt; 198 non-OK of 259)

| cause (auto hint from the resolver log, spot-checked) | cases |
|---|---|
| correct, but warned (unnecessary warning) | 40 |
| same-name place in another town, share resolver (town / address in the share text not enforced, or nothing named it in that town so a far copy wins) | 34 |
| same-name place in another town, typed search (`navigateTo` → `Online.search`: no town check at all) | 27 |
| chain or duplicate name without branch: one answer (nearest) instead of asking | 24 |
| name matches, 1–5 km off (other branch, or source position error) | 19 |
| name matches, within 1 km but outside tolerance (entrance vs centroid, source position) | 16 |
| fell back to a street-only "approximate address" | 13 |
| typed search matched a different place (e.g. "100 Dove Street" → "Dotterweich 100", "Silang, Cavite" → a shop named "Silang") | 11 |
| OSM area centre used for a village / subdivision | 6 |
| no result (Nominatim skipped by the app's limiter / no strict match / town check) | 8 |

Spot-checked patterns behind the biggest groups:
- **Misplaced Overture copies near the rider win on proximity.** Ali Mall → an Overture "Ali Mall, Araneta
  Center Cubao" entry placed 384 m from the rider in Fairview (truth at Cubao, 6.4 km); NAIA → "Ninoy Aquino
  International Airport Terminal 3, Quezon City" (13.9 km off); Glorietta → "Glorietta 5 Makati City, EDSA,
  Quezon City" (8.5 km); San Beda → "San Beda University, Mendiola St" placed in QC; Aguinaldo Shrine →
  "Aguinaldo Shrine, Kawit, Cavite, Makati". The entry's own address names the right town, but its point is
  in another; nothing compares the two. 24 of the 150 wrong / single answers lie within 2 km of the QC rider (14 of them
  for inputs that name a place, not a bare chain).
- **Provincial names resolved in Metro Manila**: NE Pacific Mall (Cabanatuan) → a QC copy 90 km away;
  "Phoenix / Jose Abad Santos Avenue, Guagua" → a QC Phoenix station 56 km away; "O! Save / Jake Gonzales
  Boulevard, Angeles" → QC 71 km; municipalities ("Silang, Cavite" 44 km, "Kawit, Cavite" 32 km) through
  typed search; Pampanga correct 15.8 %, Nueva Ecija 12.5 %.
- **Chains without a branch**: all 14 answered with one branch (the old API cannot return a choice; 9 with a
  warning + did-you-mean list, 5 silent). "Shell" and "BDO" alone resolved to an OSM *place* (area) named
  "shell" / "bdo", accepted as verified with no warning.
- **Duplicate names** ("San Roque", "San Isidro" …): 10/10 single silent answers.
- **Residential addresses** (typed): 7/10 silent wrong; house numbers are matched as words in POI names.
- **Unnecessary warnings**: 40 of 101 correct answers carried a "check" warning (40 %).

### Every failure of the reference baseline

Auto hints are generated by `score.js` from the resolver log and distance; they are root-cause guesses.

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| b002 | dev | wikidata | barangay | Cavite | Barangay 2, Carmona | WRONG-silent | 29491 | Carmona Sports Complex | typed search: same-name place in another town (29.5 km; town in the input not enforced) |
| b003 | dev | wikidata | barangay | Cavite | Barangay 3, Carmona | WRONG-silent | 29867 | Crystal | typed search: same-name place in another town (29.9 km; town in the input not enforced) |
| b006 | dev | wikidata | barangay | Davao | Catalunan Grande, Davao City | WRONG-silent | 7565 | Catalunan Grande | typed search: same-name place in another town (7.6 km; town in the input not enforced) |
| b008 | holdout | wikidata | barangay | Nueva Ecija | Ilog Baliwag, Quezon | WRONG-silent | 102394 | Baliwag Lechon Manok | typed search: same-name place in another town (102.4 km; town in the input not enforced) |
| b012 | dev | wikidata | barangay | Davao | Malagos, Davao City | WRONG-silent | 23645 | Malagos Garden Resort | typed search: same-name place in another town (23.6 km; town in the input not enforced) |
| b013 | dev | wikidata | barangay | Bulacan | Panducot, Calumpit | WRONG-silent | 1878 | Panducot | typed search: name matches, 1.9 km off (other branch, or source position error) |
| b014 | holdout | wikidata | barangay | Nueva Ecija | San Isidro, Lupao | WRONG-silent | 129017 | San Isidro Labrador Parish | typed search: same-name place in another town (129.0 km; town in the input not enforced) |
| b015 | dev | wikidata | barangay | Pampanga | San Pedro Cutud, San Fernando | WRONG-silent | 60003 | Pedro Guevara Elem. School - San Fernando | typed search: same-name place in another town (60.0 km; town in the input not enforced) |
| b016 | dev | wikidata | barangay | Pampanga | San Roque, Magalang | WRONG-silent | 76925 | Roque San Pedro 5 | typed search: same-name place in another town (76.9 km; town in the input not enforced) |
| b017 | holdout | wikidata | barangay | Metro Manila | San Roque, Pateros | WRONG-silent | 7440 | San Roque-Pateros | typed search: same-name place in another town (7.4 km; town in the input not enforced) |
| b020 | holdout | wikidata | barangay | Cebu | Tapilon, Daanbantayan | WRONG-silent | 102123 | Tapilon Church | typed search: same-name place in another town (102.1 km; town in the input not enforced) |
| b022 | holdout | wikidata | barangay | QC | U.P. Campus, Quezon City | WRONG-silent | 3457 | Manuel Luis Quezon Diliman Campus | typed search: name matches, 3.5 km off (other branch, or source position error) |
| b023 | holdout | none | chain restaurant | QC | 7-Eleven | SINGLE-flagged |  | found: 7-Eleven, 297 Tandang Sora Ave, Quezon City | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b024 | holdout | osm | chain restaurant | Davao | 7-Eleven / MacArthur Highway, Davao City | WRONG-flagged | 7123 | found: 7-Eleven, MacArthur Highway, Davao City (Op | share resolver: same-name place in another town (7.1 km; town in the input not enforced) |
| b025 | dev | osm | chain restaurant | Cavite | 7-Eleven / Tirona Highway, Bacoor | WRONG-silent | 1946 | found: 7-Eleven, Tirona Highway Dulong Bayan Bacoo | share resolver: name matches, 1.9 km off (other branch, or source position error) |
| b027 | dev | osm | chain restaurant | Bulacan | Alfamart / Sikatuna, Malolos | WRONG-flagged | 35245 | APPROXIMATE (street only): Sikatuna Village, Q.C., | fell back to a street/area match (approximate address) |
| b028 | holdout | none | chain restaurant | QC | BDO | SINGLE-silent |  | found: area bdo (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b029 | dev | none | chain restaurant | QC | Chowking | SINGLE-silent |  | found: Chowking - Visayas Avenue, Visayas Avenue,  | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b030 | dev | osm | chain restaurant | Rizal | Dali / Velasquez Street, Taytay | WRONG-silent | 1002 | found: Dali, Velasquez St., Taytay (Overture Maps) | share resolver: name matches, 1.0 km off (other branch, or source position error) |
| b031 | holdout | none | chain restaurant | QC | Jollibee | SINGLE-flagged |  | found: Jollibee, 248 Visayas Ave, Quezon City (Ove | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b032 | holdout | none | chain restaurant | Cebu | Jollibee | SINGLE-flagged |  | found: Jollibee, General Maxilom Avenue Corner Jak | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b033 | dev | osm | chain restaurant | QC | Jollibee / Quezon Avenue, Quezon City | WRONG-flagged | 2959 | found: Jollibee / Quezon City, Cherry Congressiona | share resolver: name matches, 3.0 km off (other branch, or source position error) |
| b034 | dev | osm | chain restaurant | Davao | Jollibee / Quimpo Boulevard, Davao City | WRONG-flagged | 225 | found: Jollibee, Quimpo Boulevard, Davao City (Ope | share resolver: name matches, 225 m off (tolerance 75 m; source position / entrance vs centroid) |
| b035 | dev | none | chain restaurant | QC | Mang Inasal | SINGLE-flagged |  | found: Mang Inasal, Tandang Sora Ave, Quezon City  | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b036 | dev | none | chain restaurant | QC | McDonald's | SINGLE-flagged |  | found: McDonald's, Mcarthur Highway, Brgy. Lolombo | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b037 | dev | osm | chain restaurant | Metro Manila | McDonald's / General A. Luna Street, Taguig | OK-flagged | 0 | found: McDonald's, General A. Luna Street, Taguig  | correct, but warned (unnecessary warning) |
| b038 | dev | osm | chain restaurant | Pampanga | McDonald's / MacArthur Highway, Angeles | WRONG-silent | 2513 | found: McDonald's, 5 MacArthur Hwy, Angeles City ( | share resolver: name matches, 2.5 km off (other branch, or source position error) |
| b039 | dev | osm | chain restaurant | Cebu | McDonald's / Natalio Bacalso Avenue, Talisay | OK-flagged | 0 | found: McDonald's, Natalio Bacalso Avenue, Talisay | correct, but warned (unnecessary warning) |
| b040 | dev | none | chain restaurant | QC | Mercury Drug | SINGLE-flagged |  | found: Mercury Drug Tandang Sora Avenue - Visayas, | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b041 | dev | none | chain restaurant | Davao | Mercury Drug | SINGLE-flagged |  | found: Mercury Drug, Valrey Building, Bolton Exten | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b042 | dev | osm | chain restaurant | Cavite | Mercury Drug / Aguinaldo Highway, Imus | WRONG-flagged | 2031 | found: Mercury Drug - Imus Aguinaldo Hiway, Emilio | share resolver: name matches, 2.0 km off (other branch, or source position error) |
| b043 | dev | osm | chain restaurant | Nueva Ecija | Mercury Drug / Maharlika Highway, Cabanatuan | WRONG-flagged | 3888 | found: Mercury Drug, Maharlika Highway, Cabanatuan | share resolver: name matches, 3.9 km off (other branch, or source position error) |
| b044 | dev | osm | chain restaurant | Laguna | Mercury Drug / National Highway 1, San Pedro | OK-flagged | 6 | found: Mercury Drug, National Highway 1, San Pedro | correct, but warned (unnecessary warning) |
| b045 | dev | none | chain restaurant | QC | Petron | SINGLE-silent |  | found: Petron Visayas Avenue, RG Petron - Congress | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b046 | dev | none | chain restaurant | QC | Puregold | SINGLE-silent |  | found: Puregold Visayas Avenue, 242 Visayas Ave, Q | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b047 | holdout | osm | chain restaurant | Laguna | Puregold / Cipriano B. Colago Avenue, San Pablo | OK-flagged | 23 | found: Puregold San Pablo, 1A Colago Ave, San Pabl | correct, but warned (unnecessary warning) |
| b048 | holdout | osm | chain restaurant | Metro Manila | Shakey's / President Diosdado Macapagal Boulevard, Parañaque | WRONG-flagged | 8960 | APPROXIMATE (street only): President Diosdado Maca | fell back to a street/area match (approximate address) |
| b049 | dev | none | chain restaurant | QC | Shell | SINGLE-silent |  | found: area shell (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b050 | holdout | osm | chain restaurant | Cebu | Shell Select / Natalio Bacalso Avenue, Talisay | WRONG-silent | 7566 | found: Shell Mobility N.Bacalso, Cebu, Natalio B.  | share resolver: same-name place in another town (7.6 km; town in the input not enforced) |
| b051 | holdout | none | chain restaurant | QC | Starbucks | SINGLE-flagged |  | found: Starbucks, No. 10 Congressional Ave Near co | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b052 | holdout | none | chain restaurant | QC | Watsons | SINGLE-flagged |  | found: Watsons, SM Hypermarket, SM Cherry Congress | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b053 | holdout | wikidata | district/area | Cebu | Argao, Cebu | WRONG-silent | 56230 | Argao Royal Palms | typed search: same-name place in another town (56.2 km; town in the input not enforced) |
| b054 | dev | wikidata | district/area | Cebu | Badian, Cebu | WRONG-silent | 72657 | Badian National High School Kabarkadz | typed search: same-name place in another town (72.7 km; town in the input not enforced) |
| b055 | dev | wikidata | district/area | Nueva Ecija | Bongabon, Nueva Ecija | WRONG-silent | 108865 | Nueva Ecija St. Bago Bantay Q.c | typed search: different place matched: "Nueva Ecija St. Bago Bantay Q.c" |
| b056 | dev | wikidata | district/area | Cavite | Kawit, Cavite | WRONG-silent | 32321 | Island Cove Resort and Hotel | typed search: different place matched: "Island Cove Resort and Hotel" |
| b059 | holdout | wikidata | district/area | Laguna | Paete, Laguna | WRONG-silent | 60934 | Paete  | typed search: same-name place in another town (60.9 km; town in the input not enforced) |
| b060 | holdout | wikidata | district/area | Bulacan | Plaridel, Bulacan | WRONG-silent | 29049 | ST.James Parish Church Plaridel Bulacan | typed search: same-name place in another town (29.0 km; town in the input not enforced) |
| b062 | dev | wikidata | district/area | Bulacan | San Ildefonso, Bulacan | WRONG-silent | 51229 | Calawitan San Ildefonso Bulacan | typed search: same-name place in another town (51.2 km; town in the input not enforced) |
| b064 | holdout | wikidata | district/area | Laguna | Siniloan, Laguna | WRONG-silent | 49205 | Magsaysay Siniloan Laguna | typed search: same-name place in another town (49.2 km; town in the input not enforced) |
| b066 | holdout | osm | divided highway | Davao | Feshko Mango / MacArthur Highway, Davao City | WRONG-flagged | 1341 | APPROXIMATE (street only): UniDav Hospital Careers | fell back to a street/area match (approximate address) |
| b067 | holdout | osm | divided highway | Cavite | Hancom SPI Trading / Aguinaldo Highway, Imus | OK-flagged | 0 | found: Hancom SPI Trading, Aguinaldo Highway, Imus | correct, but warned (unnecessary warning) |
| b068 | dev | osm | divided highway | Pampanga | PNB Guagua / MacArthur Highway, Guagua | WRONG-flagged | 56349 | APPROXIMATE (street only): MacArthur Gardens, 172  | fell back to a street/area match (approximate address) |
| b069 | holdout | osm | divided highway | QC | Rapide / Commonwealth Avenue, Quezon City | WRONG-flagged | 421 | found: Rapide Commonwealth / Quezon City, Chanca B | share resolver: name matches, 421 m off (tolerance 75 m; source position / entrance vs centroid) |
| b070 | dev | osm | divided highway | Metro Manila | Security Bank / EDSA, Makati | OK-flagged | 16 | found: Security Bank ATM EDSA Magallanes, EDSA cor | correct, but warned (unnecessary warning) |
| b072 | holdout | osm | divided highway | Laguna | Sizzles Restaurant and Cafe / 104 National Highway 1, San Pe | OK-flagged | 10 | found: Sizzles Restaurant and Cafe, Brgy, National | correct, but warned (unnecessary warning) |
| b073 | dev | osm | divided highway | Cebu | Super Metro / Manuel Luis Quezon National Highway, Lapu-lapu | WRONG-silent | 6251 | found: Super Metro Colon, Cebu City (Overture Maps | share resolver: same-name place in another town (6.3 km; town in the input not enforced) |
| b074 | dev | osm | divided highway | Bulacan | Yankee Candle / MacArthur Highway, Malolos | WRONG-flagged | 35752 | found: Yankee Candle Vertis North Philippines, M22 | share resolver: same-name place in another town (35.8 km; town in the input not enforced) |
| b075 | holdout | wikidata | duplicate name | Cebu | Cogon | SINGLE-silent | 11375 | found: area cogon (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b076 | dev | wikidata | duplicate name | Metro Manila | Malanday | SINGLE-silent | 303 | found: area malanday (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b077 | dev | wikidata | duplicate name | Cavite | Milagrosa | SINGLE-silent | 322762 | found: area milagrosa (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b078 | holdout | wikidata | duplicate name | Cebu | Nangka | SINGLE-silent | 264201 | found: area nangka (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b079 | holdout | wikidata | duplicate name | Metro Manila | Poblacion | SINGLE-silent | 4478 | found: area poblacion (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b080 | dev | wikidata | duplicate name | QC | San Antonio | SINGLE-silent | 53877 | found: area san antonio (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b081 | dev | wikidata | duplicate name | Laguna | San Isidro | SINGLE-silent | 119755 | found: area san isidro (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b082 | dev | wikidata | duplicate name | Bulacan | San Vicente | SINGLE-silent | 467313 | found: area san vicente (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b083 | holdout | wikidata | duplicate name | Bulacan | Santo Niño | SINGLE-silent | 348426 | found: area santo nino (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b084 | dev | wikidata | duplicate name | Cebu | Villahermosa | SINGLE-silent | 147237 | found: area villahermosa (OpenStreetMap place) | chain/duplicate without branch: one answer picked (nearest) instead of asking |
| b085 | dev | osm | fuel | QC | Petron / Dapitan Street, Quezon City | WRONG-flagged | 10136 | APPROXIMATE (street only): Dakak Beach Resort, Dap | fell back to a street/area match (approximate address) |
| b086 | holdout | osm | fuel | Rizal | Petron / Pascual Oliveros Street, Antipolo | WRONG-flagged | 153 | found: Petron, Pascual Oliveros Street, Antipolo ( | share resolver: name matches, 153 m off (tolerance 75 m; source position / entrance vs centroid) |
| b087 | dev | osm | fuel | Cavite | Petron / Tagaytay-Nasugbu Road, Tagaytay | WRONG-silent | 9845 | found: Petron Treats, Tagaytay - Nasugbu Hwy, Taga | share resolver: same-name place in another town (9.8 km; town in the input not enforced) |
| b088 | dev | osm | fuel | Pampanga | Phoenix / Jose Abad Santos Avenue, Guagua | WRONG-flagged | 56458 | found: Phoenix, 1106 Mindanao Ave Ext, Quezon City | share resolver: same-name place in another town (56.5 km; town in the input not enforced) |
| b089 | holdout | osm | fuel | Davao | Shell / MacArthur Highway, Davao City | WRONG-silent | 766990 | found: area shell (OpenStreetMap place) | area centre used |
| b090 | holdout | osm | fuel | Bulacan | Shell / MacArthur Highway, Malolos | WRONG-silent | 528821 | found: area shell (OpenStreetMap place) | area centre used |
| b091 | holdout | osm | fuel | Nueva Ecija | Shell / Maharlika Highway, Cabanatuan | WRONG-silent | 602050 | found: area shell (OpenStreetMap place) | area centre used |
| b092 | dev | osm | fuel | Metro Manila | Shell / National Road, Muntinlupa | WRONG-silent | 487643 | found: area shell (OpenStreetMap place) | area centre used |
| b093 | dev | osm | fuel | Cebu | Total / Cebu North Road, Mandaue | WRONG-flagged | 9967 | APPROXIMATE (street only): COMELEC Cebu City North | fell back to a street/area match (approximate address) |
| b094 | dev | osm | fuel | Laguna | Total / Maharlika Highway, Calamba | WRONG-flagged | 54222 | APPROXIMATE (street only): Maharlika Taekwondo Ass | fell back to a street/area match (approximate address) |
| b095 | holdout | wikidata | hospital | Metro Manila | Asian Hospital and Medical Center | OK-flagged | 41 | found: Asian Hospital and Medical Center, 2205 Civ | correct, but warned (unnecessary warning) |
| b096 | dev | wikidata | hospital | Cebu | Cebu South Medical Center / Talisay | OK-flagged | 13 | found: Cebu South Medical Center, San Isidro Road, | correct, but warned (unnecessary warning) |
| b097 | dev | wikidata | hospital | Davao | Davao Doctors Hospital / Davao City | OK-flagged | 30 | found: Davao Doctors Hospital, E. Quirino 118, Dav | correct, but warned (unnecessary warning) |
| b098 | holdout | wikidata | hospital | Nueva Ecija | Dr. Paulino J. Garcia Memorial Research and Medical Center | WRONG-flagged | 96966 | found: Dr. Gomez General and Cosmetic Surgery, Qui | share resolver: same-name place in another town (97.0 km; town in the input not enforced) |
| b100 | holdout | wikidata | hospital | Metro Manila | John F. Cotton Corporate Wellness Center / Pasig | WRONG-flagged | 1637 | found: Dexter John C. Ang of EpicTech Incorporated | share resolver: name matches, 1.6 km off (other branch, or source position error) |
| b101 | dev | wikidata | hospital | Pampanga | jose b. lingad memorial regional hospital san fernando | NONE |  |  | no match; Nominatim skipped by its own 1 req/s limiter |
| b102 | dev | wikidata | hospital | QC | Lung Center of the Philippines / Quezon City | OK-flagged | 116 | found: Lung Center of the Philippines, Quezon Ave, | correct, but warned (unnecessary warning) |
| b103 | dev | wikidata | hospital | Metro Manila | Manila Adventist Medical Center | WRONG-silent | 790 | found: Manila Adventist Medical Center & Colleges  | share resolver: name matches, 790 m off (tolerance 250 m; source position / entrance vs centroid) |
| b104 | dev | wikidata | hospital | Nueva Ecija | Mega Drug Abuse Treatment and Rehabilitation Center | NONE |  |  | no match; Nominatim skipped by its own 1 req/s limiter |
| b106 | holdout | wikidata | hospital | Pampanga | ofw hospital san fernando | WRONG-silent | 69923 | Accredited OFW Medical Clinics & Hospital | typed search: same-name place in another town (69.9 km; town in the input not enforced) |
| b107 | dev | wikidata | hospital | Metro Manila | Our Lady of Lourdes Hospital | OK-flagged | 26 | found: Our Lady of Lourdes Hospital, 46 P. Sanchez | correct, but warned (unnecessary warning) |
| b108 | holdout | wikidata | hospital | QC | Quezon Institute / Quezon City | WRONG-flagged | 4758 | found: Central Institute of Technology of Quezon C | share resolver: name matches, 4.8 km off (other branch, or source position error) |
| b109 | dev | wikidata | hospital | QC | Quirino Memorial Medical Center | WRONG-flagged | 9723 | found: Quirino Memorial Medical Center - Departmen | share resolver: same-name place in another town (9.7 km; town in the input not enforced) |
| b110 | dev | wikidata | hospital | Metro Manila | Research Institute for Tropical Medicine | OK-flagged | 41 | found: Research Institute for Tropical Medicine, 9 | correct, but warned (unnecessary warning) |
| b111 | holdout | wikidata | hospital | Cavite | San Jose Hospital & Trauma Center / Cavite City | OK-flagged | 1 | found: San Jose Hospital and Medical Center Inc. - | correct, but warned (unnecessary warning) |
| b112 | holdout | wikidata | hospital | QC | st. luke's medical center - quezon city | WRONG-silent | 3304 | St. Luke's Medical Center | typed search: name matches, 3.3 km off (other branch, or source position error) |
| b113 | dev | wikidata | hospital | Cavite | Tagaytay Hospital and Medical Center | OK-flagged | 17 | found: Unihealth Tagaytay Hospital and Medical Cen | correct, but warned (unnecessary warning) |
| b114 | dev | wikidata | hospital | Nueva Ecija | Talavera General Hospital | NONE |  |  | match rejected by the place-word (town) check |
| b116 | holdout | osm | independent restaurant | Davao | Coffee at Yellow Hauz / V. Mapa Street, Davao City | OK-flagged | 0 | found: Coffee at Yellow Hauz, V. Mapa Street, Dava | correct, but warned (unnecessary warning) |
| b117 | dev | osm | independent restaurant | Cavite | Dongalo's Best Tapsilog / General Evangelista Street, Bacoor | OK-flagged | 1 | found: Dongalo's Best Tapsilog, General Evangelist | correct, but warned (unnecessary warning) |
| b118 | holdout | osm | independent restaurant | Bulacan | Filipino Restaurant / Bancal Extension, Meycauayan | WRONG-flagged | 196 | APPROXIMATE (street only): Bancal Extension Elemen | fell back to a street/area match (approximate address) |
| b119 | dev | osm | independent restaurant | Rizal | J&J Cafe / B2 L10 J&E Drive, Antipolo | WRONG-flagged | 8477 | found: Cafe Frnco., simeon drive, grand heights rd | share resolver: same-name place in another town (8.5 km; town in the input not enforced) |
| b120 | holdout | osm | independent restaurant | Cavite | Jumborger / General Trias Drive, Rosario | WRONG-flagged | 34030 | APPROXIMATE (street only): Villaggio Enclaves Gene | fell back to a street/area match (approximate address) |
| b122 | dev | osm | independent restaurant | Cebu | Mad Gorilla / Kwikspar Snack & Bar Salinas Drive, Cebu City | OK-flagged | 11 | APPROXIMATE (street only): Kwikspar Snack Bar, Sal | correct, but warned (unnecessary warning) |
| b124 | dev | osm | independent restaurant | Nueva Ecija | NE Bakeshop / Daang Maharlika, Cabanatuan | WRONG-flagged | 1462 | found: NE Bakeshop, Circumferential Road, Cabanatu | share resolver: name matches, 1.5 km off (other branch, or source position error) |
| b125 | dev | osm | independent restaurant | Davao | Pritong Manok / Quimpo Boulevard, Davao City | WRONG-flagged | 2568 | APPROXIMATE (street only): Teatime Quimpo Boulevar | fell back to a street/area match (approximate address) |
| b130 | holdout | wikidata | mall | QC | Ali Mall / Quezon City | WRONG-flagged | 6438 | found: Ali Mall, Araneta Center Cubao, Brgy. Socor | share resolver: same-name place in another town (6.4 km; town in the input not enforced) |
| b131 | dev | wikidata | mall | Metro Manila | Ayala Malls Feliz / Pasig | OK-flagged | 166 | found: Frankie's New York Buffalo Wings Ayala Mall | correct, but warned (unnecessary warning) |
| b132 | holdout | wikidata | mall | Metro Manila | Bonifacio High Street | OK-flagged | 108 | found: Bonifacio High Street, 11th Ave, Taguig Cit | correct, but warned (unnecessary warning) |
| b133 | holdout | wikidata | mall | Cavite | CityMall Imus | OK-flagged | 109 | found: NBI Citymall Imus, E. Aguinaldo Hwy 357, Im | correct, but warned (unnecessary warning) |
| b134 | dev | wikidata | mall | QC | Fairview Terraces | OK-flagged | 79 | found: Fairview Terraces, Quirino Highway, Quezon  | correct, but warned (unnecessary warning) |
| b135 | dev | wikidata | mall | QC | fisher mall quezon city | WRONG-silent | 732 | T&J Salon Professionals - Quezon Ave. Fisher Mall | typed search: name matches, 732 m off (tolerance 300 m; source position / entrance vs centroid) |
| b137 | dev | wikidata | mall | Davao | Gaisano Mall of Davao / Davao City | OK-flagged | 101 | found: Gaisano Mall of Davao, J.P. Laurel Ave, Dav | correct, but warned (unnecessary warning) |
| b138 | dev | wikidata | mall | QC | Gateway Mall / Quezon City | WRONG-flagged | 732 | found: Burgoo, Gateway Mall Araneta Center, Quezon | share resolver: name matches, 732 m off (tolerance 300 m; source position / entrance vs centroid) |
| b139 | holdout | wikidata | mall | Metro Manila | Glorietta | WRONG-flagged | 8529 | found: Glorietta 5 Makati City, EDSA, Quezon City  | share resolver: same-name place in another town (8.5 km; town in the input not enforced) |
| b141 | dev | wikidata | mall | Metro Manila | Greenhills Shopping Center / San Juan | OK-flagged | 119 | found: Kiko Milano - SAN JUAN - Greenhills Shoppin | correct, but warned (unnecessary warning) |
| b142 | dev | wikidata | mall | Metro Manila | Lucky Chinatown | WRONG-flagged | 4210 | found: Lucky China Town, Quezon City (Overture Map | share resolver: name matches, 4.2 km off (other branch, or source position error) |
| b143 | dev | wikidata | mall | Nueva Ecija | NE Pacific Mall | WRONG-silent | 90521 | found: NE Pacific Mall, Quezon City (Overture Maps | share resolver: same-name place in another town (90.5 km; town in the input not enforced) |
| b144 | holdout | wikidata | mall | Metro Manila | Power Plant Mall | WRONG-flagged | 8820 | found: Power Plant Mall Rockwell, R. Alvero, Quezo | share resolver: same-name place in another town (8.8 km; town in the input not enforced) |
| b146 | holdout | wikidata | mall | QC | Robinsons Novaliches | OK-flagged | 41 | found: Robinsons Novaliches, Quirino Hwy, Quezon C | correct, but warned (unnecessary warning) |
| b147 | dev | wikidata | mall | Metro Manila | Shangri-La Plaza Mall / Mandaluyong | OK-flagged | 39 | found: Healthway Medical Clinic, Shangri-la Plaza  | correct, but warned (unnecessary warning) |
| b149 | dev | wikidata | mall | Rizal | Sta. Lucia East Grand Mall | OK-flagged | 247 | found: Sta. Lucia East Grand Mall, Felix Avenue, C | correct, but warned (unnecessary warning) |
| b150 | dev | wikidata | mall | Metro Manila | venice grand canal mall taguig | WRONG-silent | 16026 | The Venice Grand Canal Mall  | typed search: same-name place in another town (16.0 km; town in the input not enforced) |
| b151 | holdout | osm | motorcycle parking | Metro Manila | Bonifacio High Street motorcycle parking | WRONG-silent | 1034 | One Bonifacio High Street Parking | typed search: name matches, 1.0 km off (other branch, or source position error) |
| b152 | holdout | osm | motorcycle parking | Metro Manila | FEATI University motorcycle parking | NONE |  |  | unresolved: no place found for "FEATI University motorcycle…" |
| b153 | dev | osm | motorcycle parking | Metro Manila | Medical Center Manila motorcycle parking | WRONG-silent | 9434 | Philippine Childrens Medical Center Steel Parking | typed search: different place matched: "Philippine Childrens Medical Center Steel Parking" |
| b154 | dev | osm | motorcycle parking | Metro Manila | Navotas Polytechnic College motorcycle parking | NONE |  |  | unresolved: no place found for "Navotas Polytechnic College…" |
| b155 | dev | osm | motorcycle parking | Metro Manila | Robinsons Place Manila motorcycle parking | WRONG-silent | 20620 | Robinsons Place Antipolo Open Parking | typed search: same-name place in another town (20.6 km; town in the input not enforced) |
| b156 | dev | osm | motorcycle parking | Metro Manila | Robinsons Town Mall Malabon motorcycle parking | WRONG-silent | 387 | Robinsons Town Mall Malabon - Open Parking | typed search: name matches, 387 m off (tolerance 150 m; source position / entrance vs centroid) |
| b157 | holdout | osm | residential address | Bulacan | 113 MacArthur Highway, Meycauayan | WRONG-silent | 1188 | BDO Meycauayan MacArthur Highway Branch | typed search: name matches, 1.2 km off (other branch, or source position error) |
| b158 | dev | osm | residential address | QC | 14 Malinis Street, Quezon City | WRONG-silent | 6566 | 14 bolivar st phase 8 north fairview quezon city | typed search: different place matched: "14 bolivar st phase 8 north fairview quezon city" |
| b159 | holdout | osm | residential address | Cavite | 16 Ilang-ilang Street, Bacoor | WRONG-silent | 2886 | 3.16 Resort and Venue | typed search: different place matched: "3.16 Resort and Venue" |
| b160 | dev | osm | residential address | Cebu | 227 Osmeña Boulevard, Cebu City | WRONG-silent | 899 | Osmeña Boulevard | typed search: name matches, 899 m off (tolerance 75 m; source position / entrance vs centroid) |
| b163 | dev | osm | residential address | Davao | 410 J. Nidea Street, Davao City | WRONG-silent | 159 | Kilos Davao Wellness and Rehabilitation Clinic | typed search: different place matched: "Kilos Davao Wellness and Rehabilitation Clinic" |
| b164 | dev | osm | residential address | Pampanga | 4132 8th Street, Angeles | WRONG-silent | 77705 | Angeles Builders and Traders Inc. | typed search: different place matched: "Angeles Builders and Traders Inc." |
| b165 | dev | osm | residential address | Laguna | 73 Second Street, San Pablo | WRONG-silent | 1861 | SAN PABLO City House of Antiques | typed search: different place matched: "SAN PABLO City House of Antiques" |
| b167 | holdout | wikidata | school/university | Davao | A.L. Navarro National High School | WRONG-flagged | 18222 | found: A.L. Navarro National High School, Davao Ci | share resolver: same-name place in another town (18.2 km; town in the input not enforced) |
| b168 | holdout | wikidata | school/university | Nueva Ecija | Araullo University | NONE |  |  | no match; Nominatim skipped by its own 1 req/s limiter |
| b169 | holdout | wikidata | school/university | Bulacan | Baliuag University | WRONG-flagged | 17836 | found: Baliuag University, Derecho, Bulacan (Overt | share resolver: same-name place in another town (17.8 km; town in the input not enforced) |
| b170 | dev | wikidata | school/university | QC | CIIT College of Arts and Technology / Quezon City | OK-flagged | 9 | found: CIIT College of Innovation and Integrated T | correct, but warned (unnecessary warning) |
| b171 | dev | wikidata | school/university | QC | Colegio de San Lorenzo / Quezon City | WRONG-flagged | 534 | found: Colegio de San Lorenzo Admissions and Marke | share resolver: name matches, 534 m off (tolerance 400 m; source position / entrance vs centroid) |
| b175 | holdout | wikidata | school/university | Nueva Ecija | General Tinio National High School | OK-flagged | 11 | found: General Tinio National High School, Bonifac | correct, but warned (unnecessary warning) |
| b176 | dev | wikidata | school/university | Cebu | holy rosary seminary | WRONG-silent | 377259 | Chapel Of Our Lady Of The Most Holy Rosary | typed search: same-name place in another town (377.3 km; town in the input not enforced) |
| b177 | dev | wikidata | school/university | Cavite | La Belle Montessori School / Silang | OK-flagged | 21 | found: La Belle Montessori School, Silang (Overtur | correct, but warned (unnecessary warning) |
| b178 | holdout | wikidata | school/university | Bulacan | La Consolacion University Philippines | WRONG-flagged | 680 | found: La Consolacion University Philippines, Pase | share resolver: name matches, 680 m off (tolerance 400 m; source position / entrance vs centroid) |
| b179 | dev | wikidata | school/university | Pampanga | la verdad christian college apalit | WRONG-silent | 42160 | La Verdad Christian College | typed search: same-name place in another town (42.2 km; town in the input not enforced) |
| b184 | dev | wikidata | school/university | Pampanga | Pampanga High School | WRONG-flagged | 12111 | found: Bro. Andrew Gonzalez Technical High School  | share resolver: same-name place in another town (12.1 km; town in the input not enforced) |
| b185 | dev | wikidata | school/university | Cavite | Polytechnic University of the Philippines, Maragondon | WRONG-silent | 19270 | found: Polytechnic University of the Philippines - | share resolver: same-name place in another town (19.3 km; town in the input not enforced) |
| b188 | dev | wikidata | school/university | Metro Manila | San Beda University | WRONG-flagged | 9531 | found: San Beda University, Mendiola St 638, Manil | share resolver: same-name place in another town (9.5 km; town in the input not enforced) |
| b189 | dev | wikidata | school/university | Metro Manila | san isidro catholic school metro manila | WRONG-silent | 14193 | San Isidro Labrador Catholic School | typed search: same-name place in another town (14.2 km; town in the input not enforced) |
| b190 | holdout | wikidata | school/university | Rizal | San Mateo National High School | OK-flagged | 57 | found: San Mateo National High School, GSIS Rd, Sa | correct, but warned (unnecessary warning) |
| b191 | holdout | wikidata | school/university | Laguna | Santisimo Rosario National High School | OK-flagged | 43 | found: Santisimo Rosario Integrated High School, R | correct, but warned (unnecessary warning) |
| b192 | holdout | wikidata | school/university | QC | School of Saint Anthony, Quezon City | WRONG-flagged | 14480 | found: School of Saint Anthony Lagro, Quezon City, | share resolver: same-name place in another town (14.5 km; town in the input not enforced) |
| b193 | dev | wikidata | school/university | Rizal | Siena College of Taytay / Rizal | WRONG-silent | 797 | found: Siena College of Taytay (Official), E. Rodr | share resolver: name matches, 797 m off (tolerance 400 m; source position / entrance vs centroid) |
| b194 | dev | wikidata | school/university | Cavite | Technological University of the Philippines-Cavite Campus | WRONG-silent | 19603 | found: Technological University of the Philippines | share resolver: same-name place in another town (19.6 km; town in the input not enforced) |
| b195 | dev | wikidata | school/university | Metro Manila | Unciano Colleges and General Hospital | WRONG-silent | 3029 | found: Unciano Colleges and General Hospital, V.Ma | share resolver: name matches, 3.0 km off (other branch, or source position error) |
| b196 | dev | wikidata | school/university | Pampanga | university of the assumption san fernando | WRONG-silent | 50536 | Assumption College San Lorenzo Makati | typed search: same-name place in another town (50.5 km; town in the input not enforced) |
| b197 | dev | wikidata | school/university | Davao | University of the Immaculate Conception / Davao City | OK-flagged | 19 | found: University of the Immaculate Conception, 29 | correct, but warned (unnecessary warning) |
| b198 | holdout | wikidata | school/university | Nueva Ecija | Wesleyan University Philippines | WRONG-flagged | 88923 | found: Wesleyan University Of The Philippines, Que | share resolver: same-name place in another town (88.9 km; town in the input not enforced) |
| b200 | dev | osm | small business | Laguna | F Salon / National Highway 1, San Pedro | WRONG-flagged | 588 | found: Vonfrance SALON / San Pedro, National Hwy,  | share resolver: name matches, 588 m off (tolerance 75 m; source position / entrance vs centroid) |
| b201 | holdout | osm | small business | Metro Manila | Irene Convenience Store / Gloria Diaz Street, Las Piñas | WRONG-flagged | 269 | APPROXIMATE (street only): JONGCO TMJ ORTHO DENTAL | fell back to a street/area match (approximate address) |
| b202 | dev | osm | small business | Cebu | JM Poultry & Livestock Inc. / M. C. Briones Street, Mandaue | WRONG-flagged | 681 | found: JM Poultry and Livestock Supply, Retuya Bui | share resolver: name matches, 681 m off (tolerance 75 m; source position / entrance vs centroid) |
| b203 | holdout | osm | small business | QC | Lawson / Ortigas Avenue, Quezon City | OK-flagged | 15 | found: LAWSON, Eton Cyberpod Corinthian Ortigas av | correct, but warned (unnecessary warning) |
| b204 | holdout | osm | small business | Cavite | Master's Purified Drinking Water / Unida Street, Imus | WRONG-flagged | 37909 | APPROXIMATE (street only): Unida Christian Church  | fell back to a street/area match (approximate address) |
| b205 | dev | osm | small business | Nueva Ecija | Mega Center / Gen Tinio, Cabanatuan | WRONG-flagged | 96392 | APPROXIMATE (street only): Minalungao River, Gener | fell back to a street/area match (approximate address) |
| b206 | dev | osm | small business | Pampanga | O! Save / Jake Gonzales Boulevard, Angeles | WRONG-flagged | 70912 | found: O! Save, Tandang Sora Ave, Quezon City (Ove | share resolver: same-name place in another town (70.9 km; town in the input not enforced) |
| b207 | dev | osm | small business | Davao | Octagon / J. P. Laurel Avenue, Davao City | WRONG-silent | 3113 | found: Octagon Computer Superstore, Gaisano Mall o | share resolver: name matches, 3.1 km off (other branch, or source position error) |
| b209 | dev | osm | small business | Rizal | Raquel Sandoval Assorted Biscuits / 151 Marick Drive, Cainta | OK-flagged | 17 | APPROXIMATE (street only): Cheat Day Food Hub, 151 | correct, but warned (unnecessary warning) |
| b210 | holdout | osm | small business | Cavite | SDB Construction & Supply / Santa Rosa-Tagaytay Road, Silang | WRONG-flagged | 39573 | found: SDB Industrial Supply and Services, J. P. R | share resolver: same-name place in another town (39.6 km; town in the input not enforced) |
| b212 | dev | osm | small business | Cebu | V&G Barbershop / V & G Access Road, Consolacion | WRONG-flagged | 773 | found: TUF Barbershop SM Consolacion, Consolacion  | share resolver: name matches, 773 m off (tolerance 75 m; source position / entrance vs centroid) |
| b213 | dev | osm | subdivision | Cebu | 22A Pearl Street, Goldenville Subdivision, Cebu City | NONE |  |  | no match; Nominatim skipped by its own 1 req/s limiter |
| b215 | dev | osm | subdivision | Cavite | Orchard Residential Estate Golf and Country Club, Dasmariñas | NONE |  |  | unresolved: no place found for "Orchard Residential Estate…" |
| b216 | holdout | osm | subdivision | Nueva Ecija | Primavera Homes, Cabanatuan | WRONG-silent | 83872 | 11 Rosal Street Extension | typed search: different place matched: "11 Rosal Street Extension" |
| b218 | holdout | osm | subdivision | Bulacan | Royal Estate II, Malolos | WRONG-silent | 650 | Clubhouse | typed search: different place matched: "Clubhouse" |
| b219 | dev | osm | subdivision | Laguna | United San Pedro Subdivision, San Pedro | WRONG-silent | 35110 | San Pedro Resettlement Area Cooperative | typed search: same-name place in another town (35.1 km; town in the input not enforced) |
| b220 | dev | osm | subdivision | Pampanga | Villa Angela Subdivision, Angeles | WRONG-silent | 63747 | Block 9 Lot 2 Angeles Village Pinalagad | typed search: different place matched: "Block 9 Lot 2 Angeles Village Pinalagad" |
| b221 | holdout | wikidata | tourist | Cavite | Aguinaldo Shrine / Kawit | WRONG-flagged | 15994 | found: Aguinaldo Shrine, Kawit, Cavite, Makati (Ov | share resolver: same-name place in another town (16.0 km; town in the input not enforced) |
| b225 | dev | wikidata | tourist | Metro Manila | Casa Manila | WRONG-flagged | 12340 | found: Casa Bente Auto Care Center, Himlayan Rd, Q | share resolver: same-name place in another town (12.3 km; town in the input not enforced) |
| b226 | dev | wikidata | tourist | Metro Manila | Cathedral of Praise | WRONG-flagged | 17245 | found: Cathedral of Praise North Campus, 2nd Floor | share resolver: same-name place in another town (17.2 km; town in the input not enforced) |
| b228 | dev | wikidata | tourist | Cavite | Diocesan Shrine of Our Lady of Solitude of Porta Vaga, San R | OK-flagged | 11 | found: Diocesan Shrine of Our Lady of Solitude of  | correct, but warned (unnecessary warning) |
| b231 | dev | wikidata | tourist | Cavite | heavenly garden memorial park cavite | WRONG-silent | 1555 | Heavenly Garden Memorial Park- Trece Martirez Cavi | typed search: name matches, 1.6 km off (other branch, or source position error) |
| b232 | holdout | wikidata | tourist | QC | iglesia ni cristo chapel, capitol quezon city | WRONG-silent | 7689 | Iglesia Ni Cristo - Lokal Ng Capitol District Offi | typed search: same-name place in another town (7.7 km; town in the input not enforced) |
| b233 | dev | wikidata | tourist | Cavite | krause park cavite | WRONG-silent | 17985 | Manila Memorial Park Dasmarinas Cavite | typed search: same-name place in another town (18.0 km; town in the input not enforced) |
| b235 | holdout | wikidata | tourist | Bulacan | National Shrine of the Divine Mercy / Marilao | WRONG-flagged | 219 | found: National Shrine and Parish of the Divine Me | share resolver: name matches, 219 m off (tolerance 150 m; source position / entrance vs centroid) |
| b236 | dev | wikidata | tourist | Nueva Ecija | National Shrine of Virgen La Divina Pastora | OK-flagged | 32 | found: National Shrine of Virgen La Divina Pastora | correct, but warned (unnecessary warning) |
| b237 | holdout | wikidata | tourist | Metro Manila | Ninoy Aquino International Airport | WRONG-flagged | 13861 | found: Ninoy Aquino International Airport Terminal | share resolver: same-name place in another town (13.9 km; town in the input not enforced) |
| b238 | dev | wikidata | tourist | Bulacan | Our Lady of Mount Carmel Parish Church | WRONG-flagged | 23172 | found: Our Lady of Mount Carmel Parish Church, Rd  | share resolver: same-name place in another town (23.2 km; town in the input not enforced) |
| b240 | dev | wikidata | tourist | Bulacan | Philippine Arena | OK-flagged | 27 | found: Philippine Arena, Philippine Arena, Bocaue  | correct, but warned (unnecessary warning) |
| b241 | dev | wikidata | tourist | Bulacan | Philippine Stadium / Ciudad de Victoria | WRONG-flagged | 25195 | found: Philippine Sports Stadium, Ciudad de Victor | share resolver: same-name place in another town (25.2 km; town in the input not enforced) |
| b242 | dev | wikidata | tourist | Pampanga | Pio Chapel | WRONG-flagged | 69374 | found: St Padre Pio Chapel, Eastwood City, Quezon  | share resolver: same-name place in another town (69.4 km; town in the input not enforced) |
| b244 | dev | wikidata | tourist | Pampanga | President Diosdado P. Macapagal Library and Museum | WRONG-flagged | 57629 | found: President Diosdado Macapagal Memorial Medic | share resolver: same-name place in another town (57.6 km; town in the input not enforced) |
| b245 | holdout | wikidata | tourist | Metro Manila | rizal memorial stadium manila | WRONG-silent | 11357 | Rizal Memorial Stadium | typed search: same-name place in another town (11.4 km; town in the input not enforced) |
| b246 | holdout | wikidata | tourist | Laguna | Rizal Monument | WRONG-silent | 253904 | found: area rizal monument (OpenStreetMap place) | area centre used |
| b247 | dev | wikidata | tourist | Laguna | San Pedro Memorial Park | OK-flagged | 232 | found: San Pedro Memorial Park, San Pedro (Overtur | correct, but warned (unnecessary warning) |
| b248 | dev | wikidata | tourist | Cavite | Sangley Point Airport / Cavite City | OK-flagged | 1101 | found: Sangley Point Air Base, Cavite City, Cavite | correct, but warned (unnecessary warning) |
| b250 | holdout | wikidata | tourist | Laguna | Splash Island | WRONG-flagged | 43862 | found: Splash Island Sta.Rosa Laguna, Southwoods E | share resolver: same-name place in another town (43.9 km; town in the input not enforced) |
| b251 | dev | wikidata | tourist | Rizal | Taytay Church | WRONG-flagged | 1466 | found: Taytay Church of Christ, Taytay (Overture M | share resolver: name matches, 1.5 km off (other branch, or source position error) |
| b254 | dev | osm | walled | Cavite | Lancaster Village 2 - East / Imus | WRONG-silent | 418 | found: Lancaster Village 2 - East, Imus Cavite, Ha | share resolver: name matches, 418 m off (tolerance 400 m; source position / entrance vs centroid) |
| b255 | dev | osm | walled | Davao | New Washington Village / Davao City | WRONG-flagged | 7023 | found: New Washington village tumoy ,Talomo Davao  | share resolver: same-name place in another town (7.0 km; town in the input not enforced) |
| b258 | holdout | osm | walled | Laguna | San Agustin Village / Biñan | WRONG-silent | 39540 | found: area san agustin village (OpenStreetMap pla | area centre used |
| b259 | holdout | osm | walled | Pampanga | Trinidad Village / Angeles | WRONG-silent | 65802 | found: La Trinidad Village, Quezon City, La Trinid | share resolver: same-name place in another town (65.8 km; town in the input not enforced) |

### Inconsistent between attempt 1 and 2 (reference baseline)

- b032 Jollibee: SINGLE-flagged → SINGLE-flagged
- b045 Petron: SINGLE-silent → SINGLE-flagged
- b046 Puregold: SINGLE-silent → SINGLE-flagged
- b048 Shakey's / President Diosdado Macapagal Boulevard, Parañaque: WRONG-flagged → OK
- b050 Shell Select / Natalio Bacalso Avenue, Talisay: WRONG-silent → WRONG-flagged
- b066 Feshko Mango / MacArthur Highway, Davao City: WRONG-flagged → OK
- b068 PNB Guagua / MacArthur Highway, Guagua: WRONG-flagged → OK
- b072 Sizzles Restaurant and Cafe / 104 National Highway 1, San Pe: OK-flagged → OK
- b073 Super Metro / Manuel Luis Quezon National Highway, Lapu-lapu: WRONG-silent → OK
- b074 Yankee Candle / MacArthur Highway, Malolos: WRONG-flagged → WRONG-silent
- b086 Petron / Pascual Oliveros Street, Antipolo: WRONG-flagged → WRONG-flagged
- b109 Quirino Memorial Medical Center: WRONG-flagged → OK-flagged
- b116 Coffee at Yellow Hauz / V. Mapa Street, Davao City: OK-flagged → WRONG-silent
- b118 Filipino Restaurant / Bancal Extension, Meycauayan: WRONG-flagged → OK
- b119 J&J Cafe / B2 L10 J&E Drive, Antipolo: WRONG-flagged → OK-flagged
- b124 NE Bakeshop / Daang Maharlika, Cabanatuan: WRONG-flagged → OK-flagged
- b125 Pritong Manok / Quimpo Boulevard, Davao City: WRONG-flagged → OK-flagged
- b139 Glorietta: WRONG-flagged → OK
- b142 Lucky Chinatown: WRONG-flagged → OK-flagged
- b143 NE Pacific Mall: WRONG-silent → WRONG-flagged
- b144 Power Plant Mall: WRONG-flagged → OK
- b184 Pampanga High School: WRONG-flagged → OK-flagged
- b197 University of the Immaculate Conception / Davao City: OK-flagged → WRONG-flagged
- b200 F Salon / National Highway 1, San Pedro: WRONG-flagged → WRONG-flagged
- b201 Irene Convenience Store / Gloria Diaz Street, Las Piñas: WRONG-flagged → OK
- b226 Cathedral of Praise: WRONG-flagged → OK-flagged
- b251 Taytay Church: WRONG-flagged → OK
- b252 University of Makati Stadium / Taguig: OK → OK
- b255 New Washington Village / Davao City: WRONG-flagged → OK-flagged

Note: replay (recorded latency) of the cache recorded by the 2026-12-27 00:47Z live run with Photon reachable; first harness version (no per-attempt clock jump); run concurrently with a second replay


## Lifecycle tests (`tools/search/lifecycle_test.js`), baseline

Fake network (per-host ok / down / hang / HTTP 500, per-host delays) and a fake clock inside the VM; a fresh
`PhoneNav` where a cold start matters. Each case has a contract-API body (used when navcore.js exports
`submitRequest`) and, where one exists, an old-API equivalent. Baseline (old API): **10 passed, 6 failed, 1 N/A**
(identical on two runs; `results/lifecycle-baseline.json`). `share_flow_test.js`: 19/19 pass.

| case | baseline | what happened (old API) |
|---|---|---|
| cold start without GPS: resolve now, route after the first fix | PASS | "waiting for GPS…", routed after `onLocation` |
| approximate location (5 km) + chain without branch → needs_choice | **FAIL** | routed to one Jollibee branch (flagged, 2 alternatives) |
| approximate location, unique name → same result as a precise fix | PASS | |
| permission denied (no fix ever): destination kept, error code | **FAIL** | after 30 s "no GPS position (30 s)"; destinationInfo state "none": the found destination is dropped |
| airplane mode, place in the offline pack | PASS | |
| airplane mode, online-only place → network_unavailable | **FAIL** | "no place found for "Kape Online"": a network failure reported as not found |
| airplane mode, short link only | PASS | "couldn't open that link (no internet?)" |
| slow internet (3 s per answer): same destination, < 13 s | PASS | |
| Nominatim HTTP 500 → Photon still finds it | PASS | |
| Photon down → Nominatim still finds it | PASS | |
| servers never answer → offline place within 6 s | **FAIL** | plain-text share (no link) waited ~16 s: the online deadlines (12 s) run before the offline pack is used; the 4 s "offline exact match" shortcut does not apply on this path (share_flow_test's version with a link passes) |
| timeout on an online-only place → network error, then found after reconnect | **FAIL** | first: "no place found" (should be a network error); second attempt found it (the failure was not cached) |
| same request twice, sources answering in opposite order → identical | PASS | |
| same reqId twice is idempotent | N/A | no reqId in the old API |
| three requests 30 ms apart → last wins, no stray routes | PASS | |
| older slow request completes after a newer one → newer stays | PASS | |
| share while a route is active: an ambiguous share must not silently replace it | **FAIL** | "Jollibee" during navigation re-routed to one branch at once |

The contract-API bodies were exercised only against a stub navcore (harness plumbing check), not against a
real implementation: they encode my reading of docs/DESTINATION_MODEL.md (state names, `error.code`,
`confirmDestination` with NaN position → `gps_unavailable`, `needs_choice` for bare chains). The
coordinator should check them against the implemented contract.

## Defects found in the baseline (summary)

1. Proximity picks the branch / copy: chains and duplicate names never ask (24/24 single answers), and
   misplaced Overture copies near the rider win (Ali Mall, NAIA, Glorietta, San Beda …).
2. Typed search (`navigateTo` → `Online.search`) ignores the town: municipalities, barangays and addresses
   typed with their town resolve to same-name POIs tens of km away; house numbers match POI names.
3. The share resolver accepts a same-name place > 5 km from the truth in 34 cases: 17 shares named the town
   / street on their second line (not enforced), 17 gave the name only (a nearer copy won). Pampanga 15.8 %
   and Nueva Ecija 12.5 % correct.
4. The app's Nominatim limiter skips (does not delay) a second request within 1 s: results depend on timing
   and on what was looked up before; repeated identical requests differ in 11–16 % of cases.
5. Network failures are reported as "no place found" (lifecycle; 61-link Fat Butcher).
6. Plain-text shares wait for the 12 s online deadlines before using the offline pack when servers hang.
7. A permission-denied / no-fix share drops the destination after 30 s instead of keeping it.
8. An ambiguous share during navigation replaces the running route without a choice.
9. `navigateDirections` reports failures through a toast only (`fail()` without `say()`): `status` never
   changes.
10. "Shell" / "BDO" alone resolve to an OSM place (area) of that name, as verified.
11. 40 % of correct answers carry an unnecessary "check" warning.

