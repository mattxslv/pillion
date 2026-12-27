# Destination benchmark: adv-w4a

2026-12-27T05:35:49.602Z · api **new** · net record · repeat 1 · navcore.js sha256 3761405dc4cb · git 4703258 · HTTP {"hits":129,"misses":0,"live":87,"liveFail":0}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 88 | 12 | 16 | 4 | 1 | 9 | 41 | 1 | 4 | 0 | 0 | 33.3 | 1.1 | 57.1 | 100 | 81.3 | – | – | 28/33 | 111 | 972 | 2008 | 2555 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| adv | 88 | 12 | 16 | 4 | 1 | 9 | 41 | 1 | 4 | 0 | 0 | 33.3 | 1.1 | 57.1 | 100 | 81.3 | – | – | 28/33 | 111 | 972 | 2008 | 2555 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| areas | 6 | 0 | 4 | 0 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 66.7 | 0 | 100 | – | – | – | – | 4/4 | 95 | 63 | 2077 | 2077 |
| block/lot | 4 | 0 | 3 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 75 | 0 | 100 | – | – | – | – | 3/3 | 2229 | 2429 | 3069 | 3069 |
| far region | 13 | 3 | 1 | 1 | 0 | 0 | 8 | 0 | 0 | 0 | 0 | 30.8 | 0 | 25 | – | 80 | – | – | 2/5 | 374 | 1141 | 2779 | 2918 |
| malformed | 9 | 1 | 0 | 0 | 0 | 7 | 0 | 0 | 1 | 0 | 0 | 12.5 | 0 | 0 | 100 | 0 | – | – | 1/1 | 37 | 63 | 1217 | 1217 |
| rider variants | 14 | 4 | 0 | 0 | 0 | 0 | 10 | 0 | 0 | 0 | 0 | 28.6 | 0 | 0 | – | 100 | – | – | 2/4 | 78 | 1196 | 1962 | 2297 |
| same-named towns | 10 | 0 | 4 | 0 | 0 | 0 | 6 | 0 | 0 | 0 | 0 | 40 | 0 | 100 | – | – | – | – | 4/4 | 154 | 597 | 935 | 935 |
| similar names | 18 | 3 | 2 | 0 | 1 | 0 | 9 | 0 | 3 | 0 | 0 | 33.3 | 5.6 | 40 | 100 | 80 | – | – | 6/6 | 157 | 1203 | 2008 | 2599 |
| two places | 3 | 0 | 0 | 2 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 2/2 | NaN | 1474 | 1779 | 1779 |
| typos | 11 | 1 | 2 | 1 | 0 | 0 | 7 | 0 | 0 | 0 | 0 | 27.3 | 0 | 66.7 | – | 100 | – | – | 4/4 | 111 | 858 | 1259 | 1418 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| no GPS | 13 | 4 | 1 | 0 | 0 | 0 | 7 | 0 | 1 | 0 | 0 | 41.7 | 0 | 20 | 100 | 100 | – | – | 0/5 | – | 961 | 1962 | 2918 |
| rider Cebu | 6 | 2 | 0 | 0 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 33.3 | 0 | 0 | – | 100 | – | – | 2/2 | 78 | 1426 | 2297 | 2297 |
| rider QC | 69 | 6 | 15 | 4 | 1 | 9 | 30 | 1 | 3 | 0 | 0 | 31.8 | 1.4 | 71.4 | 100 | 66.7 | – | – | 26/26 | 149 | 932 | 2008 | 2555 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| a01 | adv | wikidata | similar names | rider QC | SM City North EDSA | CHOICE |  |  | asked to choose although the input names one place |
| a02 | adv | wikidata | similar names | rider QC | SM North EDSA | CHOICE |  |  | asked to choose although the input names one place |
| a04 | adv | wikidata | similar names | rider QC | SM City Fairview | CHOICE |  |  | asked to choose although the input names one place |
| a08 | adv | reasoned | similar names | rider QC | SM Center | CHOICE |  |  | asked to choose although the input names one place |
| a10 | adv | wikidata | similar names | rider QC | Robinsons Galleria Cebu | CHOICE |  |  | asked to choose although the input names one place |
| a11 | adv | wikidata | similar names | rider QC | Robinsons Galleria / Cebu City | CHOICE |  |  | asked to choose although the input names one place |
| a12 | adv | wikidata | similar names | rider QC | St. Luke's Medical Center / Taguig | OK-flagged | 44 | St. Luke's Medical Center Global City | correct, but warned (unnecessary warning) |
| a13 | adv | wikidata | similar names | rider QC | St. Luke's BGC | CHOICE |  |  | asked to choose although the input names one place |
| a15 | adv | wikidata | similar names | rider QC | UST | OK-flagged | 210 | UST Central Seminary | correct, but warned (unnecessary warning) |
| a16 | adv | wikidata | similar names | rider QC | UST Hospital | CHOICE |  |  | asked to choose although the input names one place |
| a17 | adv | wikidata | similar names | rider QC | Ateneo de Davao University | CHOICE |  |  | asked to choose although the input names one place |
| a18 | adv | reasoned | similar names | rider QC | Ateneo | WRONG-silent | NaN | Ateneo | typed search: name matches, NaN m off (tolerance null m; source position / entrance vs centroid) |
| a19 | adv | wikidata | same-named towns | rider QC | San Fernando, La Union | OK-flagged | 95 | San Fernando | correct, but warned (unnecessary warning) |
| a20 | adv | wikidata | same-named towns | rider QC | San Fernando, Pampanga | OK-flagged | 1245 | San Fernando | correct, but warned (unnecessary warning) |
| a21 | adv | wikidata | same-named towns | rider QC | San Fernando | CHOICE |  |  | asked to choose although the input names one place |
| a22 | adv | wikidata | same-named towns | rider QC | Santa Rosa, Laguna | CHOICE |  |  | asked to choose although the input names one place |
| a23 | adv | wikidata | same-named towns | rider QC | Santa Rosa, Nueva Ecija | OK-flagged | 128 | Santa Rosa | correct, but warned (unnecessary warning) |
| a24 | adv | wikidata | same-named towns | rider QC | Santa Rosa | CHOICE |  |  | asked to choose although the input names one place |
| a25 | adv | wikidata | same-named towns | rider QC | San Jose | CHOICE |  |  | asked to choose although the input names one place |
| a26 | adv | wikidata | same-named towns | rider QC | San Jose, Nueva Ecija | CHOICE |  |  | asked to choose although the input names one place |
| a27 | adv | wikidata | same-named towns | rider QC | San Jose, Batangas | CHOICE |  |  | asked to choose although the input names one place |
| a28 | adv | wikidata | same-named towns | rider QC | San Jose del Monte | OK-flagged | 15 | San Jose del Monte | correct, but warned (unnecessary warning) |
| a29 | adv | wikidata | typos | rider QC | Dasmarinas Cavite | CHOICE |  |  | asked to choose although the input names one place |
| a30 | adv | wikidata | typos | rider QC | Paranaque | OK-flagged | 3 | Paranaque | correct, but warned (unnecessary warning) |
| a31 | adv | wikidata | typos | rider QC | Las Pinas City | WRONG-flagged | 3440 | Las Pinas City | typed search: name matches, 3.4 km off (other branch, or source position error) |
| a32 | adv | wikidata | typos | rider QC | brgy batasan hills qc | CHOICE |  |  | asked to choose although the input names one place |
| a33 | adv | wikidata | typos | rider QC | Bgy. Batasan Hills, Quezon City | OK-flagged | 115 | Bgy. Batasan Hills | correct, but warned (unnecessary warning) |
| a35 | adv | wikidata | typos | rider QC | Baclaran church | CHOICE |  |  | asked to choose although the input names one place |
| a36 | adv | wikidata | typos | rider QC | Makati Med | CHOICE |  |  | asked to choose although the input names one place |
| a37 | adv | wikidata | typos | rider QC | PGH | CHOICE |  |  | asked to choose although the input names one place |
| a38 | adv | wikidata | typos | rider QC | trinoma | CHOICE |  |  | asked to choose although the input names one place |
| a39 | adv | wikidata | typos | rider QC | MOA | CHOICE |  |  | asked to choose although the input names one place |
| a40 | adv | wikidata | areas | rider QC | Cubao | OK-flagged | 546 | Cubao | correct, but warned (unnecessary warning) |
| a41 | adv | wikidata | areas | rider QC | Divisoria | CHOICE-MISSING |  |  |  |
| a42 | adv | wikidata | areas | rider QC | Ortigas Center | CHOICE |  |  | asked to choose although the input names one place |
| a43 | adv | wikidata | areas | rider QC | BGC | OK-flagged | 0 | BGC | correct, but warned (unnecessary warning) |
| a44 | adv | wikidata | areas | rider QC | Binondo | OK-flagged | 9 | Binondo | correct, but warned (unnecessary warning) |
| a45 | adv | wikidata | areas | rider QC | Eastwood | OK-flagged | 15 | Eastwood | correct, but warned (unnecessary warning) |
| a47 | adv | wikidata | far region | no GPS | Magellans Cross Cebu | OK-flagged | 89 | McDonalds Magellans Cross | correct, but warned (unnecessary warning) |
| a48 | adv | wikidata | far region | rider QC | Santo Niño Basilica / Cebu City | CHOICE |  |  | asked to choose although the input names one place |
| a49 | adv | wikidata | far region | rider QC | SM City Cebu | CHOICE |  |  | asked to choose although the input names one place |
| a51 | adv | wikidata | far region | rider QC | Abreeza Mall Davao | CHOICE |  |  | asked to choose although the input names one place |
| a52 | adv | wikidata | far region | rider QC | Fort San Pedro | CHOICE |  |  | asked to choose although the input names one place |
| a54 | adv | wikidata | far region | rider QC | Mactan airport | CHOICE |  |  | asked to choose although the input names one place |
| a55 | adv | wikidata | far region | rider Cebu | SM Lanang | CHOICE |  |  | asked to choose although the input names one place |
| a56 | adv | wikidata | far region | rider QC | SPMC Davao | WRONG-flagged | 372 | Happy Cup SPMC Davao City | typed search: different place matched: "Happy Cup SPMC Davao City" |
| a57 | adv | wikidata | far region | rider QC | SM Seaside | CHOICE |  |  | asked to choose although the input names one place |
| a58 | adv | wikidata | far region | no GPS | Cebu Doctors Hospital | CHOICE |  |  | asked to choose although the input names one place |
| a59 | adv | wikidata | block/lot | rider QC | Blk 5 Lot 12 Phase 2, Brgy. Salitran, Dasmariñas, Cavite | OK-flagged | 2262 | ≈ Salitran Elementary School, 61 Salitran Rd, Dasm | correct, but warned (unnecessary warning) |
| a60 | adv | wikidata | block/lot | rider QC | Blk 3 Lot 7 Phase 1, Brgy. Balibago, Santa Rosa, Laguna | OK-flagged | 2984 | ≈ Balibago Sta.Rosa, Sta.rosa, Santa Rosa | correct, but warned (unnecessary warning) |
| a61 | adv | wikidata | block/lot | rider QC | Lot 4 Block 2, Camella Homes, San Jose del Monte, Bulacan | OK-flagged | 15 | ≈ City of San Jose del Monte | correct, but warned (unnecessary warning) |
| a62 | adv | wikidata | block/lot | rider QC | Blk 8 Lot 22 Phase 4 Brgy. Batasan Hills QC | NONE |  |  | no source had a strict name match |
| a63 | adv | reasoned | malformed | rider QC |  | NONE |  |  | unresolved: nothing to search in that share |
| a64 | adv | reasoned | malformed | rider QC | https://maps.app.goo.gl/ | NONE |  |  | unresolved: no place in that link (a map view, not a place) |
| a65 | adv | reasoned | malformed | rider QC | Check out this place on Google Maps | NONE |  |  | unresolved: no place name in that share: type the place name or address |
| a66 | adv | reasoned | malformed | rider QC | 👍👍 | NONE |  |  | unresolved: no place name in that share: type the place name or address |
| a67 | adv | reasoned | malformed | rider QC | https://example.com/foo?q=1 | NONE |  |  | unresolved: no place in that link (a map view, not a place) |
| a68 | adv | reasoned | malformed | rider QC |  /  /     /  | NONE |  |  | unresolved: nothing to search in that share |
| a69 | adv | reasoned | malformed | rider QC | asdfghjkl qwertyuiop | NONE |  |  | no source had a strict name match |
| a70 | adv | reasoned | two places | rider QC | SM Megamall / Robinsons Galleria | WRONG-flagged | NaN | SM Megamall | share resolver: name matches, NaN m off (tolerance null m; source position / entrance vs centroid) |
| a71 | adv | reasoned | two places | rider QC | Meet at Trinoma or SM North EDSA | NONE |  |  | no source had a strict name match |
| a72 | adv | reasoned | two places | rider QC | Magellan's Cross / Cebu City / https://maps.app.goo.gl/abc / | WRONG-flagged | NaN | Magellan's Cross | share resolver: name matches, NaN m off (tolerance null m; source position / entrance vs centroid) |
| a75 | adv | wikidata | rider variants | rider Cebu | SM Seaside | CHOICE |  |  | asked to choose although the input names one place |
| a76 | adv | wikidata | rider variants | no GPS | SM Seaside | CHOICE |  |  | asked to choose although the input names one place |
| a77 | adv | wikidata | rider variants | rider Cebu | Mactan airport | CHOICE |  |  | asked to choose although the input names one place |
| a78 | adv | wikidata | rider variants | no GPS | Mactan airport | CHOICE |  |  | asked to choose although the input names one place |
| a81 | adv | wikidata | rider variants | rider QC | SM Lanang | CHOICE |  |  | asked to choose although the input names one place |
| a82 | adv | wikidata | rider variants | no GPS | SM Lanang | CHOICE |  |  | asked to choose although the input names one place |
| a83 | adv | wikidata | rider variants | no GPS | Abreeza Mall Davao | CHOICE |  |  | asked to choose although the input names one place |
| a84 | adv | wikidata | rider variants | rider Cebu | Robinsons Galleria Cebu | CHOICE |  |  | asked to choose although the input names one place |
| a85 | adv | wikidata | rider variants | no GPS | Robinsons Galleria Cebu | CHOICE |  |  | asked to choose although the input names one place |
| a86 | adv | wikidata | rider variants | no GPS | Ateneo de Davao University | CHOICE |  |  | asked to choose although the input names one place |

### Inconsistent across repetitions (0)

