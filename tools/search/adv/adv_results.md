cases 88; verdicts {"CHOICE-has-truth":13,"OK":22,"CHOICE-OK":4,"PASS-choice":6,"OK-flagged":16,"WRONG-flagged":8,"PASS-flagged":1,"CHOICE-no-truth":6,"CHOICE":2,"NONE":1,"PASS":5,"WRONG-choice":2,"WRONG-silent":1,"PASS-none":1}; WRONG-silent 1; inconsistent 0

| group | n | good | WRONG-silent |
|---|---|---|---|
| similar names | 18 | 13 | 0 |
| same-named towns | 10 | 7 | 0 |
| typos | 11 | 4 | 0 |
| areas | 6 | 4 | 0 |
| far region | 13 | 7 | 0 |
| block/lot | 4 | 0 | 0 |
| malformed | 9 | 7 | 0 |
| two places | 3 | 2 | 1 |
| rider variants | 14 | 11 | 0 |

| id | input | rider | expect | verdict | dist m | state / class | reasons | error | found | choices | ms |
|---|---|---|---|---|---|---|---|---|---|---|---|
| a01 | SM City North EDSA | rider QC | exact | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,position_conflict,single_source | ambiguous |  | 2 | 3081 |
| a02 | SM North EDSA | rider QC | exact | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,position_conflict,single_source,no_geometry | ambiguous |  | 5 | 1290 |
| a03 | SM Megamall | rider QC | exact | OK | 31 | confirmed / VERIFIED |  |  | SM Megamall |  | 880 |
| a04 | SM City Fairview | rider QC | exact | OK | 38 | confirmed / VERIFIED |  |  | SM City Fairview |  | 1619 |
| a05 | SM Hypermarket | rider QC | needs_choice | CHOICE-OK |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source,unmatched_words | ambiguous |  | 16 | 651 |
| a06 | SM Supermarket | rider QC | needs_choice | CHOICE-OK |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,unmatched_words,single_source | ambiguous |  | 16 | 1216 |
| a07 | SM City Dasmarinas | rider QC | exact | OK | 12 | confirmed / VERIFIED |  |  | SM City Dasmariñas |  | 1568 |
| a08 | SM Center | rider QC | not_verified | PASS-choice |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,no_geometry,unmatched_words,single_source | ambiguous |  | 16 | 888 |
| a09 | Robinsons Place Manila | rider QC | exact | OK | 62 | confirmed / VERIFIED |  |  | Robinsons Place Manila |  | 1639 |
| a10 | Robinsons Galleria Cebu | rider QC | exact | OK | 35 | confirmed / VERIFIED |  |  | Robinsons Galleria Cebu |  | 1167 |
| a11 | Robinsons Galleria\nCebu City | rider QC | exact | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,unmatched_words,single_source | ambiguous |  | 11 | 1132 |
| a12 | St. Luke's Medical Center\nTaguig | rider QC | exact | OK-flagged | 5 | needs_confirmation / NEEDS_CONFIRMATION | branch_conflict,position_conflict,single_source |  | St. Luke's Medical Center |  | 3379 |
| a13 | St. Luke's BGC | rider QC | exact | **WRONG-flagged** | 7996 | needs_confirmation / NEEDS_CONFIRMATION | branch_conflict,branch_conflict,single_source |  | St. Luke's Medical Center |  | 1691 |
| a14 | St. Luke's Medical Center | rider QC | needs_choice | CHOICE-OK |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,no_geometry,single_source,unmatched_words | ambiguous |  | 16 | 823 |
| a15 | UST | rider QC | exact | **WRONG-flagged** | 1554 | needs_confirmation / NEEDS_CONFIRMATION | no_geometry,single_source |  | UST Hospital |  | 1514 |
| a16 | UST Hospital | rider QC | exact | OK-flagged | 10 | needs_confirmation / NEEDS_CONFIRMATION | branch_conflict |  | UST Hospital |  | 1202 |
| a17 | Ateneo de Davao University | rider QC | exact | OK | 115 | confirmed / VERIFIED |  |  | Ateneo de Davao University |  | 807 |
| a18 | Ateneo | rider QC | not_verified | PASS-flagged |  | needs_confirmation / NEEDS_CONFIRMATION | admin_centroid,single_source |  | Ateneo de Manila HS 1977 |  | 1521 |
| a19 | San Fernando, La Union | rider QC | area | OK-flagged | 95 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | San Fernando |  | 156 |
| a20 | San Fernando, Pampanga | rider QC | area | OK-flagged | 1245 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | San Fernando |  | 417 |
| a21 | San Fernando | rider QC | not_verified | PASS-choice |  | needs_choice / NEEDS_CONFIRMATION | area_result | ambiguous |  | 10 | 565 |
| a22 | Santa Rosa, Laguna | rider QC | area | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | area_result | ambiguous |  | 2 | 894 |
| a23 | Santa Rosa, Nueva Ecija | rider QC | area | OK-flagged | 128 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | Santa Rosa |  | 233 |
| a24 | Santa Rosa | rider QC | not_verified | PASS-choice |  | needs_choice / NEEDS_CONFIRMATION | area_result | ambiguous |  | 10 | 924 |
| a25 | San Jose | rider QC | not_verified | PASS-choice |  | needs_choice / NEEDS_CONFIRMATION | area_result | ambiguous |  | 10 | 894 |
| a26 | San Jose, Nueva Ecija | rider QC | area | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | area_result | ambiguous |  | 5 | 203 |
| a27 | San Jose, Batangas | rider QC | area | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | area_result | ambiguous |  | 3 | 546 |
| a28 | San Jose del Monte | rider QC | area | OK-flagged | 15 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | San Jose del Monte |  | 802 |
| a29 | Dasmarinas Cavite | rider QC | area | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source | ambiguous |  | 2 | 2293 |
| a30 | Paranaque | rider QC | area | OK-flagged | 3 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | Paranaque |  | 70 |
| a31 | Las Pinas City | rider QC | area | **WRONG-flagged** | 3440 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | Las Pinas City |  | 78 |
| a32 | brgy batasan hills qc | rider QC | area | OK-flagged | 888 | needs_confirmation / NEEDS_CONFIRMATION | single_source |  | Batasan Hills Quezon City |  | 1909 |
| a33 | Bgy. Batasan Hills, Quezon City | rider QC | area | OK-flagged | 115 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | Bgy. Batasan Hills |  | 61 |
| a34 | quiapo church | rider QC | exact | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source,position_conflict | ambiguous |  | 7 | 2323 |
| a35 | Baclaran church | rider QC | exact | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source | ambiguous |  | 7 | 2244 |
| a36 | Makati Med | rider QC | exact | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,no_geometry,single_source | ambiguous |  | 2 | 1724 |
| a37 | PGH | rider QC | exact | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,no_geometry,single_source | ambiguous |  | 16 | 1665 |
| a38 | trinoma | rider QC | exact | OK | 44 | confirmed / VERIFIED | single_source |  | TriNoma |  | 1239 |
| a39 | MOA | rider QC | exact | **CHOICE-no-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,no_geometry,single_source | ambiguous |  | 4 | 1795 |
| a40 | Cubao | rider QC | area | OK-flagged | 546 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | Cubao |  | 58 |
| a41 | Divisoria | rider QC | area | **CHOICE-no-truth** |  | needs_choice / NEEDS_CONFIRMATION | area_result | ambiguous |  | 2 | 62 |
| a42 | Ortigas Center | rider QC | area | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source | ambiguous |  | 3 | 2363 |
| a43 | BGC | rider QC | area | OK-flagged | 0 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | BGC |  | 61 |
| a44 | Binondo | rider QC | area | OK-flagged | 9 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | Binondo |  | 62 |
| a45 | Eastwood | rider QC | area | OK-flagged | 15 | needs_confirmation / NEEDS_CONFIRMATION | area_result,admin_centroid |  | Eastwood |  | 994 |
| a46 | Magellan's Cross | rider QC | exact | OK | 6 | confirmed / VERIFIED | no_geometry |  | Magellan's Cross |  | 1817 |
| a47 | Magellans Cross Cebu | no GPS | exact | OK-flagged | 89 | needs_confirmation / NEEDS_CONFIRMATION | single_source |  | McDonalds Magellans Cross |  | 987 |
| a48 | Santo Niño Basilica\nCebu City | rider QC | exact | **CHOICE-no-truth** |  | needs_choice / NEEDS_CONFIRMATION | area_result | ambiguous |  | 6 | 76 |
| a49 | SM City Cebu | rider QC | exact | OK-flagged | 38 | needs_confirmation / NEEDS_CONFIRMATION | position_conflict |  | SM City Cebu·· |  | 1320 |
| a50 | Ayala Center Cebu | no GPS | exact | OK | 6 | confirmed / VERIFIED |  | gps_unavailable | ayala center cebu |  | 1433 |
| a51 | Abreeza Mall Davao | rider QC | exact | **WRONG-flagged** | 19315 | needs_confirmation / NEEDS_CONFIRMATION | no_geometry,single_source |  | Abreeza Mall Davao City |  | 1275 |
| a52 | Fort San Pedro | rider QC | not_verified | PASS-choice |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source | ambiguous |  | 3 | 4534 |
| a53 | Fort San Pedro, Cebu City | no GPS | exact | OK | 19 | confirmed / VERIFIED |  | gps_unavailable | Fort San Pedro |  | 3091 |
| a54 | Mactan airport | rider QC | exact | **CHOICE-no-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,no_geometry,single_source,position_conflict | ambiguous |  | 2 | 2108 |
| a55 | SM Lanang | rider Cebu | exact | OK | 28 | confirmed / VERIFIED | single_source |  | SM LANANG |  | 749 |
| a56 | SPMC Davao | rider QC | exact | **WRONG-flagged** | 372 | needs_confirmation / NEEDS_CONFIRMATION | single_source |  | Happy Cup SPMC Davao City |  | 1475 |
| a57 | SM Seaside | rider QC | exact | **CHOICE-no-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,unmatched_words,no_geometry,single_source,admin_centroid | ambiguous |  | 9 | 1996 |
| a58 | Cebu Doctors Hospital | no GPS | exact | **CHOICE-has-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source,no_geometry | ambiguous |  | 12 | 1030 |
| a59 | Blk 5 Lot 12 Phase 2, Brgy. Salitran, Dasmariñas,  | rider QC | within | **CHOICE** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,outside_admin,unmatched_words,single_source | ambiguous |  | 3 | 2517 |
| a60 | Blk 3 Lot 7 Phase 1, Brgy. Balibago, Santa Rosa, L | rider QC | within | **WRONG-flagged** | 48473 | needs_confirmation / NEEDS_CONFIRMATION | outside_admin,unmatched_words,single_source |  | Blk 7 Lot 43 Phase 1 Greenbreeze Subd |  | 2414 |
| a61 | Lot 4 Block 2, Camella Homes, San Jose del Monte,  | rider QC | within | **CHOICE** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,outside_admin,unmatched_words,single_source | ambiguous |  | 5 | 2592 |
| a62 | Blk 8 Lot 22 Phase 4 Brgy. Batasan Hills QC | rider QC | within | **NONE** |  | unresolved / UNRESOLVED |  | not_found |  |  | 2057 |
| a63 |  | rider QC | no_dest | PASS |  | error /  |  | missing_info |  |  | 63 |
| a64 | https://maps.app.goo.gl/ | rider QC | no_dest | PASS |  | error /  |  | missing_info |  |  | 62 |
| a65 | Check out this place on Google Maps | rider QC | no_dest | **WRONG-choice** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source,admin_centroid | ambiguous |  | 3 | 1227 |
| a66 | 👍👍 | rider QC | no_dest | PASS |  | unresolved / UNRESOLVED |  | not_found |  |  | 738 |
| a67 | https://example.com/foo?q=1 | rider QC | no_dest | **WRONG-choice** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source | ambiguous |  | 7 | 1311 |
| a68 | \n\n   \n | rider QC | no_dest | PASS |  | error /  |  | missing_info |  |  | 64 |
| a69 | asdfghjkl qwertyuiop | rider QC | no_dest | PASS |  | unresolved / UNRESOLVED |  | not_found |  |  | 667 |
| a70 | SM Megamall\nRobinsons Galleria | rider QC | not_verified | **WRONG-silent** |  | confirmed / VERIFIED | single_source |  | SM Megamall |  | 3209 |
| a71 | Meet at Trinoma or SM North EDSA | rider QC | not_verified | PASS-none |  | unresolved / UNRESOLVED |  | not_found |  |  | 498 |
| a72 | Magellan's Cross\nCebu City\nhttps://maps.app.goo. | rider QC | not_verified | PASS-choice |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,outside_admin,single_source,admin_centroid,no_geometry | ambiguous |  | 3 | 2751 |
| a73 | Jollibee | no GPS | needs_choice | CHOICE-OK |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,single_source | ambiguous |  | 16 | 602 |
| a74 | 14.5995, 120.9842 | rider QC | exact | OK | 0 | confirmed / VERIFIED |  |  | Dropped pin |  | 226 |
| a75 | SM Seaside | rider Cebu | exact | OK | 266 | confirmed / VERIFIED |  |  | SM SEASIDE CEBU |  | 1614 |
| a76 | SM Seaside | no GPS | exact | OK-flagged | 266 | needs_confirmation / NEEDS_CONFIRMATION | position_conflict,branch_conflict |  | SM SEASIDE CEBU |  | 684 |
| a77 | Mactan airport | rider Cebu | exact | **WRONG-flagged** | 9702 | needs_confirmation / NEEDS_CONFIRMATION | position_conflict,single_source |  | Mactan Airport, Cebu City |  | 1695 |
| a78 | Mactan airport | no GPS | exact | **CHOICE-no-truth** |  | needs_choice / NEEDS_CONFIRMATION | branch_conflict,no_geometry,single_source,position_conflict | ambiguous |  | 2 | 1276 |
| a79 | Magellan's Cross | rider Cebu | exact | OK | 6 | confirmed / VERIFIED | no_geometry |  | Magellan's Cross |  | 1727 |
| a80 | Magellan's Cross | no GPS | exact | OK | 6 | confirmed / VERIFIED | no_geometry | gps_unavailable | Magellan's Cross |  | 1587 |
| a81 | SM Lanang | rider QC | exact | OK | 28 | confirmed / VERIFIED | single_source |  | SM LANANG |  | 1224 |
| a82 | SM Lanang | no GPS | exact | OK | 28 | confirmed / VERIFIED | single_source | gps_unavailable | SM LANANG |  | 511 |
| a83 | Abreeza Mall Davao | no GPS | exact | **WRONG-flagged** | 19315 | needs_confirmation / NEEDS_CONFIRMATION | no_geometry,single_source |  | Abreeza Mall Davao City |  | 867 |
| a84 | Robinsons Galleria Cebu | rider Cebu | exact | OK | 35 | confirmed / VERIFIED |  |  | Robinsons Galleria Cebu |  | 1066 |
| a85 | Robinsons Galleria Cebu | no GPS | exact | OK | 35 | confirmed / VERIFIED |  | gps_unavailable | Robinsons Galleria Cebu |  | 920 |
| a86 | Ateneo de Davao University | no GPS | exact | OK | 115 | confirmed / VERIFIED |  | gps_unavailable | Ateneo de Davao University |  | 992 |
| a87 | SM Megamall | rider Cebu | exact | OK | 31 | confirmed / VERIFIED |  |  | SM Megamall |  | 2060 |
| a88 | SM Megamall | no GPS | exact | OK | 31 | confirmed / VERIFIED |  | gps_unavailable | SM Megamall |  | 1669 |
