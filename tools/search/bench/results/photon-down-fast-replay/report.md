# Destination benchmark: fast1

2026-12-27T02:14:43.781Z · api **old** · net replay (fast replay) · repeat 2 · navcore.js sha256 039900feee3b · git 31733d9 · HTTP {"hits":1461,"misses":333,"live":0,"liveFail":0,"missHosts":{"photon.komoot.io":325,"valhalla1.openstreetmap.de":7,"nominatim.openstreetmap.org":1}}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 259 | 66 | 38 | 54 | 71 | 6 | 0 | 0 | 9 | 15 | 44.3 | 33.2 | 36.5 | 0 | 90.7 | 43.9 | 83.8 | 246/253 | 800 | 117 | 2078 | 2756 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dev | 167 | 48 | 26 | 32 | 44 | 3 | 0 | 0 | 4 | 10 | 48.4 | 32.3 | 35.1 | 0 | 91.2 | 53.8 | 84.4 | 159/164 | 711 | 127 | 2078 | 2731 |
| holdout | 92 | 18 | 12 | 22 | 27 | 3 | 0 | 0 | 5 | 5 | 36.6 | 34.8 | 40 | 0 | 89.7 | 26.7 | 82.6 | 87/89 | 1333 | 112 | 1208 | 3185 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| none | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 4 | 4 | – | 50 | – | 0 | – | – | 62.5 | 8/8 | – | 64 | 543 | 543 |
| osm | 61 | 14 | 6 | 19 | 20 | 2 | 0 | 0 | 0 | 0 | 32.8 | 32.8 | 30 | – | 80 | 37.5 | 73.8 | 55/59 | 1946 | 156 | 2726 | 3395 |
| wikidata | 98 | 34 | 20 | 13 | 24 | 1 | 0 | 0 | 0 | 6 | 58.7 | 30.6 | 37 | 0 | 98.6 | 56.8 | 92.9 | 96/97 | 451 | 111 | 634 | 2716 |

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| none | 6 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 5 | 1 | – | 16.7 | – | 0 | – | – | 100 | 6/6 | – | 111 | 1208 | 1208 |
| osm | 33 | 7 | 3 | 10 | 12 | 1 | 0 | 0 | 0 | 0 | 30.3 | 36.4 | 30 | – | 73.9 | 0 | 69.7 | 30/32 | 1030 | 115 | 3185 | 6813 |
| wikidata | 53 | 11 | 9 | 12 | 15 | 2 | 0 | 0 | 0 | 4 | 40.8 | 35.8 | 45 | 0 | 100 | 32 | 88.7 | 51/51 | 3457 | 112 | 538 | 2684 |

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| barangay | 22 | 10 | 0 | 0 | 12 | 0 | 0 | 0 | 0 | 0 | 45.5 | 54.5 | 0 | – | – | 33.3 | 100 | 22/22 | 3457 | 67 | 570 | 1778 |
| chain restaurant | 30 | 1 | 4 | 7 | 4 | 0 | 0 | 0 | 9 | 5 | 31.3 | 30 | 80 | 0 | 87.5 | – | 83.3 | 30/30 | 2031 | 159 | 5118 | 6869 |
| district/area | 12 | 4 | 0 | 0 | 8 | 0 | 0 | 0 | 0 | 0 | 33.3 | 66.7 | 0 | – | – | 33.3 | 100 | 12/12 | 49204 | 117 | 495 | 756 |
| divided highway | 10 | 3 | 1 | 4 | 2 | 0 | 0 | 0 | 0 | 0 | 40 | 20 | 25 | – | 80 | – | 50 | 9/10 | 421 | 270 | 2683 | 2683 |
| duplicate name | 10 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 10 | – | 100 | – | 0 | – | – | 100 | 10/10 | – | 64 | 88 | 88 |
| fuel | 10 | 0 | 1 | 4 | 5 | 0 | 0 | 0 | 0 | 0 | 10 | 50 | 100 | – | 90 | – | 80 | 10/10 | 56464 | 125 | 5113 | 5113 |
| hospital | 20 | 6 | 10 | 1 | 2 | 1 | 0 | 0 | 0 | 0 | 80 | 10 | 62.5 | – | 100 | 80 | 95 | 19/19 | 47 | 148 | 2704 | 2731 |
| independent restaurant | 14 | 3 | 2 | 7 | 2 | 0 | 0 | 0 | 0 | 0 | 35.7 | 14.3 | 40 | – | 57.1 | – | 35.7 | 10/14 | 198 | 553 | 3185 | 6813 |
| mall | 22 | 5 | 9 | 5 | 3 | 0 | 0 | 0 | 0 | 0 | 63.6 | 13.6 | 64.3 | – | 100 | 62.5 | 81.8 | 22/22 | 233 | 140 | 253 | 394 |
| motorcycle parking | 6 | 0 | 0 | 0 | 4 | 2 | 0 | 0 | 0 | 0 | 0 | 66.7 | – | – | 75 | – | 100 | 4/4 | 9433 | 115 | 144 | 144 |
| residential address | 10 | 3 | 0 | 0 | 7 | 0 | 0 | 0 | 0 | 0 | 30 | 70 | 0 | – | – | – | 100 | 10/10 | 1187 | 128 | 522 | 522 |
| school/university | 32 | 9 | 6 | 7 | 9 | 1 | 0 | 0 | 0 | 0 | 46.9 | 28.1 | 40 | – | 96.8 | 45.5 | 87.5 | 31/31 | 536 | 115 | 2684 | 2718 |
| small business | 14 | 6 | 1 | 6 | 1 | 0 | 0 | 0 | 0 | 0 | 50 | 7.1 | 14.3 | – | 78.6 | – | 57.1 | 13/14 | 267 | 142 | 2712 | 4806 |
| subdivision | 8 | 3 | 0 | 0 | 4 | 1 | 0 | 0 | 0 | 0 | 37.5 | 50 | 0 | – | – | 14.3 | 100 | 7/7 | 1837 | 81 | 619 | 619 |
| tourist | 33 | 11 | 4 | 12 | 5 | 1 | 0 | 0 | 0 | 0 | 45.5 | 15.2 | 26.7 | – | 100 | 28.6 | 87.9 | 31/32 | 1106 | 126 | 523 | 5167 |
| walled | 6 | 2 | 0 | 1 | 3 | 0 | 0 | 0 | 0 | 0 | 33.3 | 50 | 0 | – | – | 33.3 | 66.7 | 6/6 | 7036 | 158 | 508 | 508 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Bulacan | 30 | 12 | 0 | 10 | 6 | 0 | 0 | 0 | 0 | 2 | 42.9 | 26.7 | 0 | 0 | 89.5 | 50 | 83.3 | 28/30 | 649 | 111 | 2718 | 2972 |
| Cavite | 31 | 7 | 6 | 5 | 12 | 0 | 0 | 0 | 0 | 1 | 43.3 | 41.9 | 46.2 | 0 | 95.5 | 33.3 | 87.1 | 29/31 | 1837 | 143 | 2709 | 5167 |
| Cebu | 23 | 6 | 3 | 1 | 8 | 1 | 0 | 0 | 1 | 3 | 47.4 | 47.8 | 33.3 | 0 | 76.9 | – | 82.6 | 22/22 | 1303 | 110 | 2712 | 5113 |
| Davao | 20 | 4 | 4 | 6 | 5 | 0 | 0 | 0 | 1 | 0 | 42.1 | 25 | 50 | 0 | 86.7 | 50 | 80 | 20/20 | 586 | 111 | 2719 | 2726 |
| Laguna | 21 | 6 | 5 | 3 | 6 | 0 | 0 | 0 | 0 | 1 | 55 | 33.3 | 45.5 | 0 | 92.3 | 37.5 | 90.5 | 20/21 | 254 | 104 | 2684 | 2707 |
| Metro Manila | 48 | 16 | 9 | 9 | 10 | 2 | 0 | 0 | 0 | 2 | 54.3 | 25 | 36 | 0 | 91.9 | 56 | 87.5 | 46/46 | 267 | 112 | 509 | 619 |
| Nueva Ecija | 16 | 1 | 3 | 3 | 7 | 2 | 0 | 0 | 0 | 0 | 25 | 43.8 | 75 | – | 80 | 25 | 68.8 | 13/14 | 88919 | 495 | 3204 | 4806 |
| Pampanga | 19 | 2 | 0 | 6 | 10 | 1 | 0 | 0 | 0 | 0 | 10.5 | 52.6 | 0 | – | 91.7 | 0 | 63.2 | 17/18 | 57634 | 128 | 2756 | 6438 |
| QC | 37 | 5 | 6 | 8 | 5 | 0 | 0 | 0 | 7 | 6 | 45.8 | 29.7 | 54.5 | 0 | 95 | 33.3 | 91.9 | 37/37 | 536 | 147 | 604 | 2652 |
| Rizal | 14 | 7 | 2 | 3 | 2 | 0 | 0 | 0 | 0 | 0 | 64.3 | 14.3 | 22.2 | – | 100 | 100 | 85.7 | 14/14 | 236 | 112 | 282 | 2683 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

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
| b067 | holdout | osm | divided highway | Cavite | Hancom SPI Trading / Aguinaldo Highway, Imus | WRONG-silent | 13203 | found: Hancom SPI Trading, E. Aguinaldo Hwy 2, Imu | share resolver: same-name place in another town (13.2 km; town in the input not enforced) |
| b068 | dev | osm | divided highway | Pampanga | PNB Guagua / MacArthur Highway, Guagua | WRONG-flagged | 56349 | APPROXIMATE (street only): MacArthur Gardens, 172  | fell back to a street/area match (approximate address) |
| b069 | holdout | osm | divided highway | QC | Rapide / Commonwealth Avenue, Quezon City | WRONG-flagged | 421 | found: Rapide Commonwealth / Quezon City, Chanca B | share resolver: name matches, 421 m off (tolerance 75 m; source position / entrance vs centroid) |
| b070 | dev | osm | divided highway | Metro Manila | Security Bank / EDSA, Makati | OK-flagged | 16 | found: Security Bank ATM EDSA Magallanes, EDSA cor | correct, but warned (unnecessary warning) |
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
| b087 | dev | osm | fuel | Cavite | Petron / Tagaytay-Nasugbu Road, Tagaytay | WRONG-flagged | 9845 | found: Petron Treats, Tagaytay - Nasugbu Hwy, Taga | share resolver: same-name place in another town (9.8 km; town in the input not enforced) |
| b088 | dev | osm | fuel | Pampanga | Phoenix / Jose Abad Santos Avenue, Guagua | WRONG-flagged | 56458 | found: Phoenix, 1106 Mindanao Ave Ext, Quezon City | share resolver: same-name place in another town (56.5 km; town in the input not enforced) |
| b089 | holdout | osm | fuel | Davao | Shell / MacArthur Highway, Davao City | WRONG-silent | 766990 | found: area shell (OpenStreetMap place) | area centre used |
| b090 | holdout | osm | fuel | Bulacan | Shell / MacArthur Highway, Malolos | WRONG-silent | 528821 | found: area shell (OpenStreetMap place) | area centre used |
| b091 | holdout | osm | fuel | Nueva Ecija | Shell / Maharlika Highway, Cabanatuan | WRONG-silent | 602050 | found: area shell (OpenStreetMap place) | area centre used |
| b092 | dev | osm | fuel | Metro Manila | Shell / National Road, Muntinlupa | WRONG-silent | 487643 | found: area shell (OpenStreetMap place) | area centre used |
| b093 | dev | osm | fuel | Cebu | Total / Cebu North Road, Mandaue | WRONG-silent | 4220 | found: Total Bulk Corporation in Cebu, G. Ouano St | share resolver: name matches, 4.2 km off (other branch, or source position error) |
| b094 | dev | osm | fuel | Laguna | Total / Maharlika Highway, Calamba | OK-flagged | 2 | found: Total, Maharlika Highway, Calamba (OpenStre | correct, but warned (unnecessary warning) |
| b095 | holdout | wikidata | hospital | Metro Manila | Asian Hospital and Medical Center | OK-flagged | 41 | found: Asian Hospital and Medical Center, 2205 Civ | correct, but warned (unnecessary warning) |
| b096 | dev | wikidata | hospital | Cebu | Cebu South Medical Center / Talisay | OK-flagged | 13 | found: Cebu South Medical Center, San Isidro Road, | correct, but warned (unnecessary warning) |
| b097 | dev | wikidata | hospital | Davao | Davao Doctors Hospital / Davao City | OK-flagged | 30 | found: Davao Doctors Hospital, E. Quirino 118, Dav | correct, but warned (unnecessary warning) |
| b098 | holdout | wikidata | hospital | Nueva Ecija | Dr. Paulino J. Garcia Memorial Research and Medical Center | OK-flagged | 64 | found: Dr. Paulino J. Garcia Memorial Research and | correct, but warned (unnecessary warning) |
| b102 | dev | wikidata | hospital | QC | Lung Center of the Philippines / Quezon City | OK-flagged | 116 | found: Lung Center of the Philippines, Quezon Ave, | correct, but warned (unnecessary warning) |
| b106 | holdout | wikidata | hospital | Pampanga | ofw hospital san fernando | WRONG-silent | 69923 | Accredited OFW Medical Clinics & Hospital | typed search: same-name place in another town (69.9 km; town in the input not enforced) |
| b107 | dev | wikidata | hospital | Metro Manila | Our Lady of Lourdes Hospital | OK-flagged | 26 | found: Our Lady of Lourdes Hospital, 46 P. Sanchez | correct, but warned (unnecessary warning) |
| b108 | holdout | wikidata | hospital | QC | Quezon Institute / Quezon City | WRONG-flagged | 4758 | found: Central Institute of Technology of Quezon C | share resolver: name matches, 4.8 km off (other branch, or source position error) |
| b109 | dev | wikidata | hospital | QC | Quirino Memorial Medical Center | OK-flagged | 65 | found: Quirino Memorial Medical Center, JP Rizal S | correct, but warned (unnecessary warning) |
| b110 | dev | wikidata | hospital | Metro Manila | Research Institute for Tropical Medicine | OK-flagged | 41 | found: Research Institute for Tropical Medicine, 9 | correct, but warned (unnecessary warning) |
| b111 | holdout | wikidata | hospital | Cavite | San Jose Hospital & Trauma Center / Cavite City | OK-flagged | 1 | found: San Jose Hospital and Medical Center Inc. - | correct, but warned (unnecessary warning) |
| b112 | holdout | wikidata | hospital | QC | st. luke's medical center - quezon city | WRONG-silent | 3304 | St. Luke's Medical Center | typed search: name matches, 3.3 km off (other branch, or source position error) |
| b113 | dev | wikidata | hospital | Cavite | Tagaytay Hospital and Medical Center | OK-flagged | 17 | found: Unihealth Tagaytay Hospital and Medical Cen | correct, but warned (unnecessary warning) |
| b114 | dev | wikidata | hospital | Nueva Ecija | Talavera General Hospital | NONE |  |  | match rejected by the place-word (town) check |
| b115 | holdout | osm | independent restaurant | Laguna | Cafe Lago / Dagatan Boulevard, San Pablo | WRONG-flagged | 5627 | APPROXIMATE (street only): Sampaloc Lake, Dagatan  | fell back to a street/area match (approximate address) |
| b116 | holdout | osm | independent restaurant | Davao | Coffee at Yellow Hauz / V. Mapa Street, Davao City | OK-flagged | 0 | found: Coffee at Yellow Hauz, V. Mapa Street, Dava | correct, but warned (unnecessary warning) |
| b117 | dev | osm | independent restaurant | Cavite | Dongalo's Best Tapsilog / General Evangelista Street, Bacoor | WRONG-silent | 4398 | found: Dongalo's Best Tapsilog, 6 General Castañed | share resolver: name matches, 4.4 km off (other branch, or source position error) |
| b118 | holdout | osm | independent restaurant | Bulacan | Filipino Restaurant / Bancal Extension, Meycauayan | WRONG-flagged | 196 | APPROXIMATE (street only): Bancal Extension Elemen | fell back to a street/area match (approximate address) |
| b119 | dev | osm | independent restaurant | Rizal | J&J Cafe / B2 L10 J&E Drive, Antipolo | WRONG-flagged | 8477 | found: Cafe Frnco., simeon drive, grand heights rd | share resolver: same-name place in another town (8.5 km; town in the input not enforced) |
| b120 | holdout | osm | independent restaurant | Cavite | Jumborger / General Trias Drive, Rosario | WRONG-flagged | 34030 | APPROXIMATE (street only): Villaggio Enclaves Gene | fell back to a street/area match (approximate address) |
| b122 | dev | osm | independent restaurant | Cebu | Mad Gorilla / Kwikspar Snack & Bar Salinas Drive, Cebu City | OK-flagged | 11 | APPROXIMATE (street only): Kwikspar Snack Bar, Sal | correct, but warned (unnecessary warning) |
| b123 | dev | osm | independent restaurant | Pampanga | NAV'S / 393 Santo Niño Street, Angeles | WRONG-silent | 79353 | found: Nav Modern Thai Cuisine, 5/F, SM Mega Fashi | share resolver: same-name place in another town (79.4 km; town in the input not enforced) |
| b124 | dev | osm | independent restaurant | Nueva Ecija | NE Bakeshop / Daang Maharlika, Cabanatuan | WRONG-flagged | 61113 | APPROXIMATE (street only): Petron Baliuag, 3 Daang | fell back to a street/area match (approximate address) |
| b125 | dev | osm | independent restaurant | Davao | Pritong Manok / Quimpo Boulevard, Davao City | WRONG-flagged | 2568 | APPROXIMATE (street only): Teatime Quimpo Boulevar | fell back to a street/area match (approximate address) |
| b126 | dev | osm | independent restaurant | Bulacan | retrEAT / MacArthur Highway, Meycauayan | WRONG-flagged | 11836 | found: Santa Rafaela Maria Retreat House, 680, Cas | share resolver: same-name place in another town (11.8 km; town in the input not enforced) |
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
| b198 | holdout | wikidata | school/university | Nueva Ecija | Wesleyan University Philippines | WRONG-silent | 88923 | found: Wesleyan University Of The Philippines, Que | share resolver: same-name place in another town (88.9 km; town in the input not enforced) |
| b200 | dev | osm | small business | Laguna | F Salon / National Highway 1, San Pedro | WRONG-flagged | 588 | found: Vonfrance SALON / San Pedro, National Hwy,  | share resolver: name matches, 588 m off (tolerance 75 m; source position / entrance vs centroid) |
| b201 | holdout | osm | small business | Metro Manila | Irene Convenience Store / Gloria Diaz Street, Las Piñas | WRONG-flagged | 269 | APPROXIMATE (street only): JONGCO TMJ ORTHO DENTAL | fell back to a street/area match (approximate address) |
| b203 | holdout | osm | small business | QC | Lawson / Ortigas Avenue, Quezon City | OK-flagged | 15 | found: LAWSON, Eton Cyberpod Corinthian Ortigas av | correct, but warned (unnecessary warning) |
| b205 | dev | osm | small business | Nueva Ecija | Mega Center / Gen Tinio, Cabanatuan | WRONG-flagged | 96392 | APPROXIMATE (street only): Minalungao River, Gener | fell back to a street/area match (approximate address) |
| b206 | dev | osm | small business | Pampanga | O! Save / Jake Gonzales Boulevard, Angeles | WRONG-flagged | 70912 | found: O! Save, Tandang Sora Ave, Quezon City (Ove | share resolver: same-name place in another town (70.9 km; town in the input not enforced) |
| b207 | dev | osm | small business | Davao | Octagon / J. P. Laurel Avenue, Davao City | WRONG-silent | 3113 | found: Octagon Computer Superstore, Gaisano Mall o | share resolver: name matches, 3.1 km off (other branch, or source position error) |
| b210 | holdout | osm | small business | Cavite | SDB Construction & Supply / Santa Rosa-Tagaytay Road, Silang | WRONG-flagged | 39573 | found: SDB Industrial Supply and Services, J. P. R | share resolver: same-name place in another town (39.6 km; town in the input not enforced) |
| b212 | dev | osm | small business | Cebu | V&G Barbershop / V & G Access Road, Consolacion | WRONG-flagged | 11120 | APPROXIMATE (street only): Prime Basics Fashion Ac | fell back to a street/area match (approximate address) |
| b213 | dev | osm | subdivision | Cebu | 22A Pearl Street, Goldenville Subdivision, Cebu City | NONE |  |  | unresolved: no place found for "22A Pearl Street, Goldenvil…" |
| b216 | holdout | osm | subdivision | Nueva Ecija | Primavera Homes, Cabanatuan | WRONG-silent | 83872 | 11 Rosal Street Extension | typed search: different place matched: "11 Rosal Street Extension" |
| b218 | holdout | osm | subdivision | Bulacan | Royal Estate II, Malolos | WRONG-silent | 650 | Clubhouse | typed search: different place matched: "Clubhouse" |
| b219 | dev | osm | subdivision | Laguna | United San Pedro Subdivision, San Pedro | WRONG-silent | 35110 | San Pedro Resettlement Area Cooperative | typed search: same-name place in another town (35.1 km; town in the input not enforced) |
| b220 | dev | osm | subdivision | Pampanga | Villa Angela Subdivision, Angeles | WRONG-silent | 63747 | Block 9 Lot 2 Angeles Village Pinalagad | typed search: different place matched: "Block 9 Lot 2 Angeles Village Pinalagad" |
| b221 | holdout | wikidata | tourist | Cavite | Aguinaldo Shrine / Kawit | WRONG-flagged | 15994 | found: Aguinaldo Shrine, Kawit, Cavite, Makati (Ov | share resolver: same-name place in another town (16.0 km; town in the input not enforced) |
| b225 | dev | wikidata | tourist | Metro Manila | Casa Manila | WRONG-flagged | 12340 | found: Casa Bente Auto Care Center, Himlayan Rd, Q | share resolver: same-name place in another town (12.3 km; town in the input not enforced) |
| b226 | dev | wikidata | tourist | Metro Manila | Cathedral of Praise | WRONG-flagged | 17245 | found: Cathedral of Praise North Campus, 2nd Floor | share resolver: same-name place in another town (17.2 km; town in the input not enforced) |
| b228 | dev | wikidata | tourist | Cavite | Diocesan Shrine of Our Lady of Solitude of Porta Vaga, San R | OK-flagged | 11 | found: Diocesan Shrine of Our Lady of Solitude of  | correct, but warned (unnecessary warning) |
| b230 | holdout | wikidata | tourist | Pampanga | Gomez Legacy Park | NONE |  |  | no match; Nominatim skipped by its own 1 req/s limiter |
| b231 | dev | wikidata | tourist | Cavite | heavenly garden memorial park cavite | WRONG-silent | 1555 | Heavenly Garden Memorial Park- Trece Martirez Cavi | typed search: name matches, 1.6 km off (other branch, or source position error) |
| b232 | holdout | wikidata | tourist | QC | iglesia ni cristo chapel, capitol quezon city | WRONG-silent | 7689 | Iglesia Ni Cristo - Lokal Ng Capitol District Offi | typed search: same-name place in another town (7.7 km; town in the input not enforced) |
| b233 | dev | wikidata | tourist | Cavite | krause park cavite | WRONG-silent | 17985 | Manila Memorial Park Dasmarinas Cavite | typed search: same-name place in another town (18.0 km; town in the input not enforced) |
| b235 | holdout | wikidata | tourist | Bulacan | National Shrine of the Divine Mercy / Marilao | WRONG-flagged | 219 | found: National Shrine and Parish of the Divine Me | share resolver: name matches, 219 m off (tolerance 150 m; source position / entrance vs centroid) |
| b236 | dev | wikidata | tourist | Nueva Ecija | National Shrine of Virgen La Divina Pastora | OK-flagged | 32 | found: National Shrine of Virgen La Divina Pastora | correct, but warned (unnecessary warning) |
| b237 | holdout | wikidata | tourist | Metro Manila | Ninoy Aquino International Airport | WRONG-flagged | 13861 | found: Ninoy Aquino International Airport Terminal | share resolver: same-name place in another town (13.9 km; town in the input not enforced) |
| b238 | dev | wikidata | tourist | Bulacan | Our Lady of Mount Carmel Parish Church | WRONG-flagged | 23172 | found: Our Lady of Mount Carmel Parish Church, Rd  | share resolver: same-name place in another town (23.2 km; town in the input not enforced) |
| b240 | dev | wikidata | tourist | Bulacan | Philippine Arena | WRONG-flagged | 13759 | found: Cuidad de Victoria Philippine Arena, NLEX,  | share resolver: same-name place in another town (13.8 km; town in the input not enforced) |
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

### Inconsistent across repetitions (42)

- b029 Chowking: SINGLE-silent → SINGLE-flagged
- b045 Petron: SINGLE-silent → SINGLE-flagged
- b046 Puregold: SINGLE-silent → SINGLE-flagged
- b048 Shakey's / President Diosdado Macapagal Boulevard, Parañaque: WRONG-flagged → OK
- b050 Shell Select / Natalio Bacalso Avenue, Talisay: WRONG-silent → WRONG-flagged
- b066 Feshko Mango / MacArthur Highway, Davao City: WRONG-flagged → OK
- b067 Hancom SPI Trading / Aguinaldo Highway, Imus: WRONG-silent → OK-flagged
- b068 PNB Guagua / MacArthur Highway, Guagua: WRONG-flagged → OK
- b073 Super Metro / Manuel Luis Quezon National Highway, Lapu-lapu: WRONG-silent → OK
- b074 Yankee Candle / MacArthur Highway, Malolos: WRONG-flagged → WRONG-silent
- b088 Phoenix / Jose Abad Santos Avenue, Guagua: WRONG-flagged → OK-flagged
- b093 Total / Cebu North Road, Mandaue: WRONG-silent → OK-flagged
- b114 Talavera General Hospital: NONE → OK-flagged
- b115 Cafe Lago / Dagatan Boulevard, San Pablo: WRONG-flagged → OK
- b117 Dongalo's Best Tapsilog / General Evangelista Street, Bacoor: WRONG-silent → OK-flagged
- b118 Filipino Restaurant / Bancal Extension, Meycauayan: WRONG-flagged → OK
- b119 J&J Cafe / B2 L10 J&E Drive, Antipolo: WRONG-flagged → OK-flagged
- b120 Jumborger / General Trias Drive, Rosario: WRONG-flagged → OK
- b123 NAV'S / 393 Santo Niño Street, Angeles: WRONG-silent → OK
- b124 NE Bakeshop / Daang Maharlika, Cabanatuan: WRONG-flagged → OK-flagged
- b125 Pritong Manok / Quimpo Boulevard, Davao City: WRONG-flagged → OK-flagged
- b126 retrEAT / MacArthur Highway, Meycauayan: WRONG-flagged → OK
- b139 Glorietta: WRONG-flagged → OK
- b142 Lucky Chinatown: WRONG-flagged → OK-flagged
- b143 NE Pacific Mall: WRONG-silent → WRONG-flagged
- b144 Power Plant Mall: WRONG-flagged → OK
- b168 Araullo University: NONE → OK
- b169 Baliuag University: WRONG-flagged → OK-flagged
- b184 Pampanga High School: WRONG-flagged → OK-flagged
- b198 Wesleyan University Philippines: WRONG-silent → WRONG-flagged
- b200 F Salon / National Highway 1, San Pedro: WRONG-flagged → WRONG-flagged
- b201 Irene Convenience Store / Gloria Diaz Street, Las Piñas: WRONG-flagged → OK
- b206 O! Save / Jake Gonzales Boulevard, Angeles: WRONG-flagged → OK
- b207 Octagon / J. P. Laurel Avenue, Davao City: WRONG-silent → OK-flagged
- b210 SDB Construction & Supply / Santa Rosa-Tagaytay Road, Silang: WRONG-flagged → OK
- b212 V&G Barbershop / V & G Access Road, Consolacion: WRONG-flagged → OK
- b226 Cathedral of Praise: WRONG-flagged → OK-flagged
- b230 Gomez Legacy Park: NONE → OK
- b240 Philippine Arena: WRONG-flagged → OK-flagged
- b251 Taytay Church: WRONG-flagged → OK
- b255 New Washington Village / Davao City: WRONG-flagged → OK-flagged
- b259 Trinidad Village / Angeles: WRONG-silent → OK

Note: photon.komoot.io unreachable from this PC during/after the 01:20Z record run: 325 Photon requests missing
