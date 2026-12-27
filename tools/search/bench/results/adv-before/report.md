# Destination benchmark: adv-before

2026-12-27T05:24:56.493Z · api **new** · net record · repeat 1 · navcore.js sha256 455b475d7d52 · git 4703258 · HTTP {"hits":12,"misses":0,"live":243,"liveFail":0}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 88 | 23 | 16 | 9 | 0 | 7 | 21 | 8 | 4 | 0 | 0 | 46.4 | 0 | 41 | 100 | 88.2 | – | – | 38/48 | 149 | 1042 | 2010 | 3156 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| adv | 88 | 23 | 16 | 9 | 0 | 7 | 21 | 8 | 4 | 0 | 0 | 46.4 | 0 | 41 | 100 | 88.2 | – | – | 38/48 | 149 | 1042 | 2010 | 3156 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| areas | 6 | 0 | 4 | 0 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 66.7 | 0 | 100 | – | – | – | – | 4/4 | 95 | 62 | 2313 | 2313 |
| block/lot | 4 | 0 | 0 | 1 | 0 | 1 | 0 | 2 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 1/1 | 48479 | 2010 | 2067 | 2067 |
| far region | 13 | 4 | 2 | 2 | 0 | 0 | 2 | 3 | 0 | 0 | 0 | 46.2 | 0 | 33.3 | – | 87.5 | – | – | 5/8 | 208 | 1060 | 3156 | 3375 |
| malformed | 9 | 1 | 0 | 0 | 0 | 5 | 2 | 0 | 1 | 0 | 0 | 12.5 | 0 | 0 | 100 | 0 | – | – | 1/1 | 37 | 696 | 1262 | 1262 |
| rider variants | 14 | 10 | 1 | 2 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 78.6 | 0 | 9.1 | – | 100 | – | – | 6/13 | 162 | 1088 | 2006 | 2082 |
| same-named towns | 10 | 0 | 4 | 0 | 0 | 0 | 6 | 0 | 0 | 0 | 0 | 40 | 0 | 100 | – | – | – | – | 4/4 | 154 | 641 | 916 | 916 |
| similar names | 18 | 6 | 2 | 3 | 0 | 0 | 4 | 0 | 3 | 0 | 0 | 53.3 | 0 | 25 | 100 | 80 | – | – | 11/11 | 137 | 1192 | 3160 | 4056 |
| two places | 3 | 0 | 0 | 0 | 0 | 1 | 2 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 0/0 | – | 1790 | 3604 | 3604 |
| typos | 11 | 2 | 3 | 1 | 0 | 0 | 4 | 1 | 0 | 0 | 0 | 45.5 | 0 | 60 | – | 100 | – | – | 6/6 | 246 | 1146 | 1732 | 1921 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| no GPS | 13 | 7 | 2 | 1 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 75 | 0 | 22.2 | 100 | 100 | – | – | 0/10 | – | 951 | 2006 | 3156 |
| rider Cebu | 6 | 5 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 83.3 | 0 | 0 | – | 100 | – | – | 6/6 | 162 | 942 | 2082 | 2082 |
| rider QC | 69 | 11 | 14 | 7 | 0 | 7 | 20 | 7 | 3 | 0 | 0 | 37.9 | 0 | 56 | 100 | 77.8 | – | – | 32/32 | 149 | 1060 | 2010 | 3160 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| a01 | adv | wikidata | similar names | rider QC | SM City North EDSA | CHOICE |  |  | asked to choose although the input names one place |
| a02 | adv | wikidata | similar names | rider QC | SM North EDSA | CHOICE |  |  | asked to choose although the input names one place |
| a08 | adv | reasoned | similar names | rider QC | SM Center | CHOICE |  |  | asked to choose although the input names one place |
| a11 | adv | wikidata | similar names | rider QC | Robinsons Galleria / Cebu City | CHOICE |  |  | asked to choose although the input names one place |
| a12 | adv | wikidata | similar names | rider QC | St. Luke's Medical Center / Taguig | OK-flagged | 5 | St. Luke's Medical Center | correct, but warned (unnecessary warning) |
| a13 | adv | wikidata | similar names | rider QC | St. Luke's BGC | WRONG-flagged | 7996 | St. Luke's Medical Center | typed search: same-name place in another town (8.0 km; town in the input not enforced) |
| a15 | adv | wikidata | similar names | rider QC | UST | WRONG-flagged | 1554 | UST Hospital | typed search: different place matched: "UST Hospital" |
| a16 | adv | wikidata | similar names | rider QC | UST Hospital | OK-flagged | 10 | UST Hospital | correct, but warned (unnecessary warning) |
| a18 | adv | reasoned | similar names | rider QC | Ateneo | WRONG-flagged | NaN | Ateneo de Manila HS 1977 | typed search: name matches, NaN m off (tolerance null m; source position / entrance vs centroid) |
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
| a32 | adv | wikidata | typos | rider QC | brgy batasan hills qc | OK-flagged | 888 | Batasan Hills Quezon City | correct, but warned (unnecessary warning) |
| a33 | adv | wikidata | typos | rider QC | Bgy. Batasan Hills, Quezon City | OK-flagged | 115 | Bgy. Batasan Hills | correct, but warned (unnecessary warning) |
| a35 | adv | wikidata | typos | rider QC | Baclaran church | CHOICE |  |  | asked to choose although the input names one place |
| a36 | adv | wikidata | typos | rider QC | Makati Med | CHOICE |  |  | asked to choose although the input names one place |
| a37 | adv | wikidata | typos | rider QC | PGH | CHOICE |  |  | asked to choose although the input names one place |
| a39 | adv | wikidata | typos | rider QC | MOA | CHOICE-MISSING |  |  |  |
| a40 | adv | wikidata | areas | rider QC | Cubao | OK-flagged | 546 | Cubao | correct, but warned (unnecessary warning) |
| a41 | adv | wikidata | areas | rider QC | Divisoria | CHOICE-MISSING |  |  |  |
| a42 | adv | wikidata | areas | rider QC | Ortigas Center | CHOICE |  |  | asked to choose although the input names one place |
| a43 | adv | wikidata | areas | rider QC | BGC | OK-flagged | 0 | BGC | correct, but warned (unnecessary warning) |
| a44 | adv | wikidata | areas | rider QC | Binondo | OK-flagged | 9 | Binondo | correct, but warned (unnecessary warning) |
| a45 | adv | wikidata | areas | rider QC | Eastwood | OK-flagged | 15 | Eastwood | correct, but warned (unnecessary warning) |
| a47 | adv | wikidata | far region | no GPS | Magellans Cross Cebu | OK-flagged | 89 | McDonalds Magellans Cross | correct, but warned (unnecessary warning) |
| a48 | adv | wikidata | far region | rider QC | Santo Niño Basilica / Cebu City | CHOICE-MISSING |  |  |  |
| a49 | adv | wikidata | far region | rider QC | SM City Cebu | OK-flagged | 38 | SM City Cebu·· | correct, but warned (unnecessary warning) |
| a51 | adv | wikidata | far region | rider QC | Abreeza Mall Davao | WRONG-flagged | 19315 | Abreeza Mall Davao City | typed search: same-name place in another town (19.3 km; town in the input not enforced) |
| a52 | adv | wikidata | far region | rider QC | Fort San Pedro | CHOICE |  |  | asked to choose although the input names one place |
| a54 | adv | wikidata | far region | rider QC | Mactan airport | CHOICE-MISSING |  |  |  |
| a56 | adv | wikidata | far region | rider QC | SPMC Davao | WRONG-flagged | 372 | Happy Cup SPMC Davao City | typed search: different place matched: "Happy Cup SPMC Davao City" |
| a57 | adv | wikidata | far region | rider QC | SM Seaside | CHOICE-MISSING |  |  |  |
| a58 | adv | wikidata | far region | no GPS | Cebu Doctors Hospital | CHOICE |  |  | asked to choose although the input names one place |
| a59 | adv | wikidata | block/lot | rider QC | Blk 5 Lot 12 Phase 2, Brgy. Salitran, Dasmariñas, Cavite | CHOICE-MISSING |  |  |  |
| a60 | adv | wikidata | block/lot | rider QC | Blk 3 Lot 7 Phase 1, Brgy. Balibago, Santa Rosa, Laguna | WRONG-flagged | 48473 | Blk 7 Lot 43 Phase 1 Greenbreeze Subd | share resolver: different place matched: "Blk 7 Lot 43 Phase 1 Greenbreeze Subd" |
| a61 | adv | wikidata | block/lot | rider QC | Lot 4 Block 2, Camella Homes, San Jose del Monte, Bulacan | CHOICE-MISSING |  |  |  |
| a62 | adv | wikidata | block/lot | rider QC | Blk 8 Lot 22 Phase 4 Brgy. Batasan Hills QC | NONE |  |  | match rejected by the place-word (town) check |
| a63 | adv | reasoned | malformed | rider QC |  | NONE |  |  | unresolved: nothing to search in that share |
| a64 | adv | reasoned | malformed | rider QC | https://maps.app.goo.gl/ | NONE |  |  | unresolved: no place in that link (a map view, not a place) |
| a65 | adv | reasoned | malformed | rider QC | Check out this place on Google Maps | CHOICE |  |  | asked to choose although the input names one place |
| a66 | adv | reasoned | malformed | rider QC | 👍👍 | NONE |  |  | no source had a strict name match |
| a67 | adv | reasoned | malformed | rider QC | https://example.com/foo?q=1 | CHOICE |  |  | asked to choose although the input names one place |
| a68 | adv | reasoned | malformed | rider QC |  /  /     /  | NONE |  |  | unresolved: nothing to search in that share |
| a69 | adv | reasoned | malformed | rider QC | asdfghjkl qwertyuiop | NONE |  |  | no source had a strict name match |
| a70 | adv | reasoned | two places | rider QC | SM Megamall / Robinsons Galleria | CHOICE |  |  | asked to choose although the input names one place |
| a71 | adv | reasoned | two places | rider QC | Meet at Trinoma or SM North EDSA | NONE |  |  | no source had a strict name match |
| a72 | adv | reasoned | two places | rider QC | Magellan's Cross / Cebu City / https://maps.app.goo.gl/abc / | CHOICE |  |  | asked to choose although the input names one place |
| a76 | adv | wikidata | rider variants | no GPS | SM Seaside | OK-flagged | 266 | SM SEASIDE CEBU | correct, but warned (unnecessary warning) |
| a77 | adv | wikidata | rider variants | rider Cebu | Mactan airport | WRONG-flagged | 9702 | Mactan Airport, Cebu City | typed search: same-name place in another town (9.7 km; town in the input not enforced) |
| a78 | adv | wikidata | rider variants | no GPS | Mactan airport | CHOICE-MISSING |  |  |  |
| a83 | adv | wikidata | rider variants | no GPS | Abreeza Mall Davao | WRONG-flagged | 19315 | Abreeza Mall Davao City | typed search: same-name place in another town (19.3 km; town in the input not enforced) |

### Inconsistent across repetitions (0)

