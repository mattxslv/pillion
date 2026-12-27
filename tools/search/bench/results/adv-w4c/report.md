# Destination benchmark: adv-w4c

2026-12-27T05:50:00.943Z · api **new** · net record · repeat 1 · navcore.js sha256 468c0fdd1bcd · git 4703258 · HTTP {"hits":264,"misses":0,"live":7,"liveFail":0}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 88 | 31 | 19 | 4 | 1 | 8 | 20 | 1 | 4 | 0 | 0 | 59.5 | 1.1 | 38 | 100 | 91.9 | – | – | 45/55 | 149 | 998 | 1870 | 2547 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| adv | 88 | 31 | 19 | 4 | 1 | 8 | 20 | 1 | 4 | 0 | 0 | 59.5 | 1.1 | 38 | 100 | 91.9 | – | – | 45/55 | 149 | 998 | 1870 | 2547 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| areas | 6 | 0 | 4 | 0 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 66.7 | 0 | 100 | – | – | – | – | 4/4 | 95 | 948 | 2149 | 2149 |
| block/lot | 4 | 0 | 4 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | – | – | 4/4 | 2229 | 2547 | 2966 | 2966 |
| far region | 13 | 6 | 2 | 1 | 0 | 0 | 4 | 0 | 0 | 0 | 0 | 61.5 | 0 | 25 | – | 88.9 | – | – | 6/9 | 318 | 1135 | 2786 | 2915 |
| malformed | 9 | 1 | 0 | 0 | 0 | 7 | 0 | 0 | 1 | 0 | 0 | 12.5 | 0 | 0 | 100 | 0 | – | – | 1/1 | 37 | 62 | 1226 | 1226 |
| rider variants | 14 | 11 | 2 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 92.9 | 0 | 15.4 | – | 100 | – | – | 6/13 | 162 | 1157 | 1864 | 2173 |
| same-named towns | 10 | 0 | 4 | 0 | 0 | 0 | 6 | 0 | 0 | 0 | 0 | 40 | 0 | 100 | – | – | – | – | 4/4 | 154 | 484 | 908 | 908 |
| similar names | 18 | 10 | 1 | 0 | 1 | 0 | 3 | 0 | 3 | 0 | 0 | 73.3 | 5.6 | 9.1 | 100 | 90.9 | – | – | 12/12 | 149 | 1132 | 1969 | 2757 |
| two places | 3 | 0 | 0 | 2 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 2/2 | NaN | 1542 | 1722 | 1722 |
| typos | 11 | 3 | 2 | 1 | 0 | 0 | 5 | 0 | 0 | 0 | 0 | 45.5 | 0 | 40 | – | 100 | – | – | 6/6 | 111 | 982 | 1333 | 1569 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| no GPS | 13 | 8 | 2 | 0 | 0 | 0 | 2 | 0 | 1 | 0 | 0 | 83.3 | 0 | 20 | 100 | 100 | – | – | 0/10 | – | 929 | 1864 | 2915 |
| rider Cebu | 6 | 5 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 16.7 | – | 100 | – | – | 6/6 | 162 | 1338 | 2173 | 2173 |
| rider QC | 69 | 18 | 16 | 4 | 1 | 8 | 18 | 1 | 3 | 0 | 0 | 51.5 | 1.4 | 47.1 | 100 | 85.7 | – | – | 39/39 | 149 | 982 | 1870 | 2547 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| a08 | adv | reasoned | similar names | rider QC | SM Center | CHOICE |  |  | asked to choose although the input names one place |
| a12 | adv | wikidata | similar names | rider QC | St. Luke's Medical Center / Taguig | OK-flagged | 44 | St. Luke's Medical Center Global City | correct, but warned (unnecessary warning) |
| a13 | adv | wikidata | similar names | rider QC | St. Luke's BGC | CHOICE |  |  | asked to choose although the input names one place |
| a15 | adv | wikidata | similar names | rider QC | UST | CHOICE |  |  | asked to choose although the input names one place |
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
| a36 | adv | wikidata | typos | rider QC | Makati Med | CHOICE |  |  | asked to choose although the input names one place |
| a37 | adv | wikidata | typos | rider QC | PGH | CHOICE |  |  | asked to choose although the input names one place |
| a39 | adv | wikidata | typos | rider QC | MOA | CHOICE |  |  | asked to choose although the input names one place |
| a40 | adv | wikidata | areas | rider QC | Cubao | OK-flagged | 546 | Cubao | correct, but warned (unnecessary warning) |
| a41 | adv | wikidata | areas | rider QC | Divisoria | CHOICE-MISSING |  |  |  |
| a42 | adv | wikidata | areas | rider QC | Ortigas Center | CHOICE |  |  | asked to choose although the input names one place |
| a43 | adv | wikidata | areas | rider QC | BGC | OK-flagged | 0 | BGC | correct, but warned (unnecessary warning) |
| a44 | adv | wikidata | areas | rider QC | Binondo | OK-flagged | 9 | Binondo | correct, but warned (unnecessary warning) |
| a45 | adv | wikidata | areas | rider QC | Eastwood | OK-flagged | 15 | Eastwood | correct, but warned (unnecessary warning) |
| a47 | adv | wikidata | far region | no GPS | Magellans Cross Cebu | OK-flagged | 89 | McDonalds Magellans Cross | correct, but warned (unnecessary warning) |
| a48 | adv | wikidata | far region | rider QC | Santo Niño Basilica / Cebu City | CHOICE |  |  | asked to choose although the input names one place |
| a51 | adv | wikidata | far region | rider QC | Abreeza Mall Davao | CHOICE |  |  | asked to choose although the input names one place |
| a52 | adv | wikidata | far region | rider QC | Fort San Pedro | CHOICE |  |  | asked to choose although the input names one place |
| a56 | adv | wikidata | far region | rider QC | SPMC Davao | WRONG-flagged | 372 | Happy Cup SPMC Davao City | typed search: different place matched: "Happy Cup SPMC Davao City" |
| a57 | adv | wikidata | far region | rider QC | SM Seaside | OK-flagged | 266 | SM SEASIDE CEBU | correct, but warned (unnecessary warning) |
| a58 | adv | wikidata | far region | no GPS | Cebu Doctors Hospital | CHOICE |  |  | asked to choose although the input names one place |
| a59 | adv | wikidata | block/lot | rider QC | Blk 5 Lot 12 Phase 2, Brgy. Salitran, Dasmariñas, Cavite | OK-flagged | 2262 | ≈ Salitran Elementary School, 61 Salitran Rd, Dasm | correct, but warned (unnecessary warning) |
| a60 | adv | wikidata | block/lot | rider QC | Blk 3 Lot 7 Phase 1, Brgy. Balibago, Santa Rosa, Laguna | OK-flagged | 2984 | ≈ Balibago Sta.Rosa, Sta.rosa, Santa Rosa | correct, but warned (unnecessary warning) |
| a61 | adv | wikidata | block/lot | rider QC | Lot 4 Block 2, Camella Homes, San Jose del Monte, Bulacan | OK-flagged | 15 | ≈ City of San Jose del Monte | correct, but warned (unnecessary warning) |
| a62 | adv | wikidata | block/lot | rider QC | Blk 8 Lot 22 Phase 4 Brgy. Batasan Hills QC | OK-flagged | 137 | ≈ Cafe Blanca Milk Tea - Batasan Hills QC., Hills  | correct, but warned (unnecessary warning) |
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
| a75 | adv | wikidata | rider variants | rider Cebu | SM Seaside | OK-flagged | 266 | SM SEASIDE CEBU | correct, but warned (unnecessary warning) |
| a76 | adv | wikidata | rider variants | no GPS | SM Seaside | OK-flagged | 266 | SM SEASIDE CEBU | correct, but warned (unnecessary warning) |
| a83 | adv | wikidata | rider variants | no GPS | Abreeza Mall Davao | CHOICE |  |  | asked to choose although the input names one place |

### Inconsistent across repetitions (0)

