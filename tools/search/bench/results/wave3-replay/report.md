# Destination benchmark: wave3-replay

2026-12-27T05:17:11.387Z · api **new** · net replay · repeat 1 · navcore.js sha256 6a3e3ef370f6 · git 72317cd · HTTP {"hits":1238,"misses":0,"live":0,"liveFail":0}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 259 | 98 | 85 | 21 | 0 | 0 | 31 | 24 | 0 | 0 | 77.9 | 0 | 46.4 | 100 | 98.6 | 88.5 | – | 204/204 | 90 | 1584 | 3312 | 4296 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dev | 167 | 65 | 56 | 10 | 0 | 0 | 22 | 14 | 0 | 0 | 79.1 | 0 | 46.3 | 100 | 100 | 92.2 | – | 131/131 | 69 | 1541 | 3656 | 4316 |
| holdout | 92 | 33 | 29 | 11 | 0 | 0 | 9 | 10 | 0 | 0 | 75.6 | 0 | 46.8 | 100 | 96.2 | 81.5 | – | 73/73 | 99 | 1662 | 2999 | 4187 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| none | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 8 | 0 | 0 | – | 0 | – | 100 | – | – | – | 0/0 | – | 1235 | 1513 | 1513 |
| osm | 61 | 26 | 16 | 7 | 0 | 0 | 12 | 0 | 0 | 0 | 68.9 | 0 | 38.1 | – | 100 | 77.8 | – | 49/49 | 23 | 1617 | 3742 | 6319 |
| wikidata | 98 | 39 | 40 | 3 | 0 | 0 | 10 | 6 | 0 | 0 | 85.9 | 0 | 50.6 | 100 | 100 | 95.2 | – | 82/82 | 106 | 1572 | 3656 | 4296 |

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| none | 6 | 0 | 0 | 0 | 0 | 0 | 0 | 6 | 0 | 0 | – | 0 | – | 100 | – | – | – | 0/0 | – | 1000 | 2748 | 2748 |
| osm | 33 | 12 | 8 | 7 | 0 | 0 | 6 | 0 | 0 | 0 | 60.6 | 0 | 40 | – | 89.5 | 75 | – | 27/27 | 39 | 1987 | 4213 | 8494 |
| wikidata | 53 | 21 | 21 | 4 | 0 | 0 | 3 | 4 | 0 | 0 | 85.7 | 0 | 50 | 100 | 100 | 82.6 | – | 46/46 | 126 | 1590 | 2588 | 2973 |

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| barangay | 22 | 0 | 21 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 95.5 | 0 | 100 | – | – | 77.8 | – | 22/22 | 356 | 142 | 681 | 698 |
| chain restaurant | 30 | 1 | 6 | 3 | 0 | 0 | 6 | 14 | 0 | 0 | 43.8 | 0 | 85.7 | 100 | 100 | – | – | 10/10 | 37 | 1492 | 9122 | 10426 |
| district/area | 12 | 0 | 12 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | 100 | – | 12/12 | 328 | 187 | 333 | 680 |
| divided highway | 10 | 5 | 3 | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 80 | 0 | 37.5 | – | 100 | – | – | 10/10 | 40 | 2213 | 4213 | 4213 |
| duplicate name | 10 | 0 | 0 | 0 | 0 | 0 | 0 | 10 | 0 | 0 | – | 0 | – | 100 | – | – | – | 0/0 | – | 64 | 474 | 474 |
| fuel | 10 | 0 | 3 | 3 | 0 | 0 | 4 | 0 | 0 | 0 | 30 | 0 | 100 | – | 100 | – | – | 6/6 | 3096 | 1731 | 2999 | 2999 |
| hospital | 20 | 16 | 2 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 90 | 0 | 11.1 | – | 100 | 100 | – | 19/19 | 56 | 2270 | 4296 | 5603 |
| independent restaurant | 14 | 7 | 4 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 78.6 | 0 | 36.4 | – | 100 | – | – | 11/11 | 13 | 2174 | 4316 | 5943 |
| mall | 22 | 17 | 3 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 90.9 | 0 | 15 | – | 100 | 85.7 | – | 20/20 | 139 | 1797 | 3086 | 3908 |
| motorcycle parking | 6 | 0 | 1 | 2 | 0 | 0 | 3 | 0 | 0 | 0 | 16.7 | 0 | 100 | – | 33.3 | – | – | 3/3 | 266 | 1977 | 3167 | 3167 |
| residential address | 10 | 7 | 0 | 3 | 0 | 0 | 0 | 0 | 0 | 0 | 70 | 0 | 0 | – | – | – | – | 10/10 | 60 | 1541 | 3096 | 3096 |
| school/university | 32 | 14 | 11 | 4 | 0 | 0 | 3 | 0 | 0 | 0 | 78.1 | 0 | 44 | – | 100 | 91.7 | – | 29/29 | 58 | 1988 | 3480 | 3826 |
| small business | 14 | 10 | 2 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 85.7 | 0 | 16.7 | – | 100 | – | – | 13/13 | 20 | 1883 | 3232 | 7669 |
| subdivision | 8 | 6 | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 25 | – | – | 75 | – | 8/8 | 97 | 1934 | 6319 | 6319 |
| tourist | 33 | 13 | 12 | 1 | 0 | 0 | 7 | 0 | 0 | 0 | 75.8 | 0 | 48 | – | 100 | 90.9 | – | 26/26 | 99 | 1915 | 3312 | 3937 |
| walled | 6 | 2 | 3 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 83.3 | 0 | 60 | – | – | 80 | – | 5/5 | 95 | 1838 | 3284 | 3284 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Bulacan | 30 | 12 | 11 | 3 | 0 | 0 | 2 | 2 | 0 | 0 | 82.1 | 0 | 47.8 | 100 | 100 | 100 | – | 26/26 | 60 | 1541 | 3312 | 3656 |
| Cavite | 31 | 10 | 16 | 2 | 0 | 0 | 2 | 1 | 0 | 0 | 86.7 | 0 | 61.5 | 100 | 100 | 75 | – | 28/28 | 106 | 1906 | 3818 | 4316 |
| Cebu | 23 | 8 | 8 | 0 | 0 | 0 | 3 | 4 | 0 | 0 | 84.2 | 0 | 50 | 100 | 100 | 100 | – | 16/16 | 39 | 957 | 5603 | 8494 |
| Davao | 20 | 10 | 3 | 3 | 0 | 0 | 3 | 1 | 0 | 0 | 68.4 | 0 | 23.1 | 100 | 100 | 100 | – | 16/16 | 114 | 1239 | 2389 | 2449 |
| Laguna | 21 | 7 | 8 | 3 | 0 | 0 | 2 | 1 | 0 | 0 | 75 | 0 | 53.3 | 100 | 100 | 85.7 | – | 18/18 | 140 | 2064 | 8945 | 10426 |
| Metro Manila | 48 | 18 | 16 | 5 | 0 | 0 | 7 | 2 | 0 | 0 | 73.9 | 0 | 47.1 | 100 | 93.8 | 81.8 | – | 39/39 | 107 | 1977 | 3698 | 3937 |
| Nueva Ecija | 16 | 6 | 8 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 87.5 | 0 | 57.1 | – | 100 | 100 | – | 14/14 | 97 | 1557 | 2999 | 3116 |
| Pampanga | 19 | 8 | 5 | 2 | 0 | 0 | 4 | 0 | 0 | 0 | 68.4 | 0 | 38.5 | – | 100 | 100 | – | 15/15 | 70 | 1510 | 2231 | 2357 |
| QC | 37 | 13 | 5 | 2 | 0 | 0 | 4 | 13 | 0 | 0 | 75 | 0 | 27.8 | 100 | 100 | 90.9 | – | 20/20 | 90 | 1653 | 3086 | 3908 |
| Rizal | 14 | 6 | 5 | 1 | 0 | 0 | 2 | 0 | 0 | 0 | 78.6 | 0 | 45.5 | – | 100 | 100 | – | 12/12 | 62 | 1617 | 2999 | 3480 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| b001 | dev | wikidata | barangay | QC | Bagong Lipunan ng Crame, Quezon City | OK-flagged | 111 | Bagong Lipunan ng Crame | correct, but warned (unnecessary warning) |
| b002 | dev | wikidata | barangay | Cavite | Barangay 2, Carmona | OK-flagged | 85 | Barangay 2 | correct, but warned (unnecessary warning) |
| b003 | dev | wikidata | barangay | Cavite | Barangay 3, Carmona | OK-flagged | 256 | Barangay 3 | correct, but warned (unnecessary warning) |
| b004 | holdout | wikidata | barangay | Rizal | Batingan, Binangonan | OK-flagged | 249 | Batingan | correct, but warned (unnecessary warning) |
| b005 | dev | wikidata | barangay | Laguna | Bitin, Bay | OK-flagged | 1183 | Bitin | correct, but warned (unnecessary warning) |
| b006 | dev | wikidata | barangay | Davao | Catalunan Grande, Davao City | OK-flagged | 1378 | Catalunan Grande | correct, but warned (unnecessary warning) |
| b007 | holdout | wikidata | barangay | Cavite | Halayhay, Tanza | OK-flagged | 351 | Halayhay | correct, but warned (unnecessary warning) |
| b008 | holdout | wikidata | barangay | Nueva Ecija | Ilog Baliwag, Quezon | OK-flagged | 291 | Ilog Baliwag | correct, but warned (unnecessary warning) |
| b009 | dev | wikidata | barangay | Bulacan | Liciada, Bustos | OK-flagged | 725 | Liciada | correct, but warned (unnecessary warning) |
| b010 | dev | wikidata | barangay | Bulacan | Look 1st, Malolos | OK-flagged | 541 | Look 1st | correct, but warned (unnecessary warning) |
| b011 | holdout | wikidata | barangay | Rizal | Macamot, Binangonan | OK-flagged | 242 | Macamot | correct, but warned (unnecessary warning) |
| b012 | dev | wikidata | barangay | Davao | Malagos, Davao City | OK-flagged | 288 | Malagos | correct, but warned (unnecessary warning) |
| b013 | dev | wikidata | barangay | Bulacan | Panducot, Calumpit | OK-flagged | 1321 | Panducot | correct, but warned (unnecessary warning) |
| b014 | holdout | wikidata | barangay | Nueva Ecija | San Isidro, Lupao | OK-flagged | 1225 | San Isidro | correct, but warned (unnecessary warning) |
| b015 | dev | wikidata | barangay | Pampanga | San Pedro Cutud, San Fernando | WRONG-flagged | 6061 | San Pedro Cutud | typed search: same-name place in another town (6.1 km; town in the input not enforced) |
| b016 | dev | wikidata | barangay | Pampanga | San Roque, Magalang | OK-flagged | 154 | San Roque | correct, but warned (unnecessary warning) |
| b017 | holdout | wikidata | barangay | Metro Manila | San Roque, Pateros | OK-flagged | 308 | San Roque | correct, but warned (unnecessary warning) |
| b018 | dev | wikidata | barangay | Laguna | Soro-Soro, Biñan | OK-flagged | 290 | Soro-Soro | correct, but warned (unnecessary warning) |
| b019 | dev | wikidata | barangay | Metro Manila | Tabacalera, Pateros | OK-flagged | 33 | Tabacalera | correct, but warned (unnecessary warning) |
| b020 | holdout | wikidata | barangay | Cebu | Tapilon, Daanbantayan | OK-flagged | 795 | Tapilon | correct, but warned (unnecessary warning) |
| b021 | dev | wikidata | barangay | Cebu | Tominjao, Daanbantayan | OK-flagged | 1355 | Tominjao | correct, but warned (unnecessary warning) |
| b022 | holdout | wikidata | barangay | QC | U.P. Campus, Quezon City | OK-flagged | 432 | U.P. Campus | correct, but warned (unnecessary warning) |
| b024 | holdout | osm | chain restaurant | Davao | 7-Eleven / MacArthur Highway, Davao City | WRONG-flagged | 7123 | 7-Eleven | share resolver: same-name place in another town (7.1 km; town in the input not enforced) |
| b025 | dev | osm | chain restaurant | Cavite | 7-Eleven / Tirona Highway, Bacoor | CHOICE |  |  | asked to choose although the input names one place |
| b026 | dev | osm | chain restaurant | Bulacan | Alfamart / Lawa Road, Meycauayan | OK-flagged | 4 | Alfamart Lawa II Meycauayan | correct, but warned (unnecessary warning) |
| b027 | dev | osm | chain restaurant | Bulacan | Alfamart / Sikatuna, Malolos | OK-flagged | 0 | Alfamart | correct, but warned (unnecessary warning) |
| b030 | dev | osm | chain restaurant | Rizal | Dali / Velasquez Street, Taytay | WRONG-flagged | 984 | Dali | share resolver: name matches, 984 m off (tolerance 75 m; source position / entrance vs centroid) |
| b033 | dev | osm | chain restaurant | QC | Jollibee / Quezon Avenue, Quezon City | WRONG-flagged | 1485 | Jollibee | share resolver: name matches, 1.5 km off (other branch, or source position error) |
| b034 | dev | osm | chain restaurant | Davao | Jollibee / Quimpo Boulevard, Davao City | CHOICE |  |  | asked to choose although the input names one place |
| b037 | dev | osm | chain restaurant | Metro Manila | McDonald's / General A. Luna Street, Taguig | OK-flagged | 0 | McDonald's | correct, but warned (unnecessary warning) |
| b038 | dev | osm | chain restaurant | Pampanga | McDonald's / MacArthur Highway, Angeles | OK-flagged | 3 | McDonald's | correct, but warned (unnecessary warning) |
| b039 | dev | osm | chain restaurant | Cebu | McDonald's / Natalio Bacalso Avenue, Talisay | CHOICE |  |  | asked to choose although the input names one place |
| b042 | dev | osm | chain restaurant | Cavite | Mercury Drug / Aguinaldo Highway, Imus | CHOICE |  |  | asked to choose although the input names one place |
| b043 | dev | osm | chain restaurant | Nueva Ecija | Mercury Drug / Maharlika Highway, Cabanatuan | CHOICE |  |  | asked to choose although the input names one place |
| b047 | holdout | osm | chain restaurant | Laguna | Puregold / Cipriano B. Colago Avenue, San Pablo | OK-flagged | 16 | Puregold San Pablo | correct, but warned (unnecessary warning) |
| b048 | holdout | osm | chain restaurant | Metro Manila | Shakey's / President Diosdado Macapagal Boulevard, Parañaque | OK-flagged | 3 | Shakey's | correct, but warned (unnecessary warning) |
| b050 | holdout | osm | chain restaurant | Cebu | Shell Select / Natalio Bacalso Avenue, Talisay | CHOICE |  |  | asked to choose although the input names one place |
| b053 | holdout | wikidata | district/area | Cebu | Argao, Cebu | OK-flagged | 962 | Argao | correct, but warned (unnecessary warning) |
| b054 | dev | wikidata | district/area | Cebu | Badian, Cebu | OK-flagged | 345 | Badian | correct, but warned (unnecessary warning) |
| b055 | dev | wikidata | district/area | Nueva Ecija | Bongabon, Nueva Ecija | OK-flagged | 121 | Bongabon | correct, but warned (unnecessary warning) |
| b056 | dev | wikidata | district/area | Cavite | Kawit, Cavite | OK-flagged | 1274 | Kawit | correct, but warned (unnecessary warning) |
| b057 | dev | wikidata | district/area | Pampanga | Masantol, Pampanga | OK-flagged | 1461 | Masantol | correct, but warned (unnecessary warning) |
| b058 | dev | wikidata | district/area | Cavite | Mendez, Cavite | OK-flagged | 180 | Mendez | correct, but warned (unnecessary warning) |
| b059 | holdout | wikidata | district/area | Laguna | Paete, Laguna | OK-flagged | 340 | Paete | correct, but warned (unnecessary warning) |
| b060 | holdout | wikidata | district/area | Bulacan | Plaridel, Bulacan | OK-flagged | 325 | Plaridel | correct, but warned (unnecessary warning) |
| b061 | dev | wikidata | district/area | Metro Manila | Quezon City, Metro Manila | OK-flagged | 169 | Quezon City | correct, but warned (unnecessary warning) |
| b062 | dev | wikidata | district/area | Bulacan | San Ildefonso, Bulacan | OK-flagged | 245 | San Ildefonso | correct, but warned (unnecessary warning) |
| b063 | dev | wikidata | district/area | Metro Manila | San Juan, Metro Manila | OK-flagged | 49 | San Juan | correct, but warned (unnecessary warning) |
| b064 | holdout | wikidata | district/area | Laguna | Siniloan, Laguna | OK-flagged | 809 | Siniloan | correct, but warned (unnecessary warning) |
| b067 | holdout | osm | divided highway | Cavite | Hancom SPI Trading / Aguinaldo Highway, Imus | OK-flagged | 0 | Hancom SPI Trading | correct, but warned (unnecessary warning) |
| b068 | dev | osm | divided highway | Pampanga | PNB Guagua / MacArthur Highway, Guagua | OK-flagged | 10 | PNB Pampanga-Guagua | correct, but warned (unnecessary warning) |
| b069 | holdout | osm | divided highway | QC | Rapide / Commonwealth Avenue, Quezon City | WRONG-flagged | 421 | Rapide Commonwealth / Quezon City | share resolver: name matches, 421 m off (tolerance 75 m; source position / entrance vs centroid) |
| b070 | dev | osm | divided highway | Metro Manila | Security Bank / EDSA, Makati | WRONG-flagged | 2506 | Security Bank - Makati Avenue-Zuellig | share resolver: name matches, 2.5 km off (other branch, or source position error) |
| b073 | dev | osm | divided highway | Cebu | Super Metro / Manuel Luis Quezon National Highway, Lapu-lapu | OK-flagged | 18 | Super Metro | correct, but warned (unnecessary warning) |
| b085 | dev | osm | fuel | QC | Petron / Dapitan Street, Quezon City | CHOICE |  |  | asked to choose although the input names one place |
| b086 | holdout | osm | fuel | Rizal | Petron / Pascual Oliveros Street, Antipolo | CHOICE |  |  | asked to choose although the input names one place |
| b087 | dev | osm | fuel | Cavite | Petron / Tagaytay-Nasugbu Road, Tagaytay | WRONG-flagged | 11779 | Petron | share resolver: same-name place in another town (11.8 km; town in the input not enforced) |
| b088 | dev | osm | fuel | Pampanga | Phoenix / Jose Abad Santos Avenue, Guagua | CHOICE |  |  | asked to choose although the input names one place |
| b089 | holdout | osm | fuel | Davao | Shell / MacArthur Highway, Davao City | WRONG-flagged | 4275 | Shell | share resolver: name matches, 4.3 km off (other branch, or source position error) |
| b090 | holdout | osm | fuel | Bulacan | Shell / MacArthur Highway, Malolos | WRONG-flagged | 3014 | Shell | share resolver: name matches, 3.0 km off (other branch, or source position error) |
| b091 | holdout | osm | fuel | Nueva Ecija | Shell / Maharlika Highway, Cabanatuan | CHOICE |  |  | asked to choose although the input names one place |
| b092 | dev | osm | fuel | Metro Manila | Shell / National Road, Muntinlupa | OK-flagged | 13 | Shell | correct, but warned (unnecessary warning) |
| b093 | dev | osm | fuel | Cebu | Total / Cebu North Road, Mandaue | OK-flagged | 2 | Total | correct, but warned (unnecessary warning) |
| b094 | dev | osm | fuel | Laguna | Total / Maharlika Highway, Calamba | OK-flagged | 2 | Total | correct, but warned (unnecessary warning) |
| b107 | dev | wikidata | hospital | Metro Manila | Our Lady of Lourdes Hospital | CHOICE |  |  | asked to choose although the input names one place |
| b111 | holdout | wikidata | hospital | Cavite | San Jose Hospital & Trauma Center / Cavite City | OK-flagged | 1 | San Jose Hospital and Medical Center Inc. - GMA, C | correct, but warned (unnecessary warning) |
| b112 | holdout | wikidata | hospital | QC | st. luke's medical center - quezon city | OK-flagged | 34 | St. Luke's Medical Center Quezon City | correct, but warned (unnecessary warning) |
| b113 | dev | wikidata | hospital | Cavite | Tagaytay Hospital and Medical Center | WRONG-flagged | 11920 | Tagaytay Medical Center | share resolver: same-name place in another town (11.9 km; town in the input not enforced) |
| b116 | holdout | osm | independent restaurant | Davao | Coffee at Yellow Hauz / V. Mapa Street, Davao City | CHOICE |  |  | asked to choose although the input names one place |
| b117 | dev | osm | independent restaurant | Cavite | Dongalo's Best Tapsilog / General Evangelista Street, Bacoor | OK-flagged | 1 | Dongalo's Best Tapsilog | correct, but warned (unnecessary warning) |
| b123 | dev | osm | independent restaurant | Pampanga | NAV'S / 393 Santo Niño Street, Angeles | CHOICE |  |  | asked to choose although the input names one place |
| b124 | dev | osm | independent restaurant | Nueva Ecija | NE Bakeshop / Daang Maharlika, Cabanatuan | OK-flagged | 0 | NE Bakeshop | correct, but warned (unnecessary warning) |
| b125 | dev | osm | independent restaurant | Davao | Pritong Manok / Quimpo Boulevard, Davao City | OK-flagged | 0 | Pritong Manok | correct, but warned (unnecessary warning) |
| b127 | holdout | osm | independent restaurant | Metro Manila | Sizzlin' Steak / Dela Rosa Street, Makati | OK-flagged | 0 | Sizzlin' Steak | correct, but warned (unnecessary warning) |
| b128 | dev | osm | independent restaurant | QC | Tiong Bahru / Eastwood Avenue, Quezon City | CHOICE |  |  | asked to choose although the input names one place |
| b136 | dev | wikidata | mall | Metro Manila | Forum Robinsons / Mandaluyong | OK-flagged | 256 | Forum Robinsons | correct, but warned (unnecessary warning) |
| b139 | holdout | wikidata | mall | Metro Manila | Glorietta | OK-flagged | 243 | glorietta | correct, but warned (unnecessary warning) |
| b140 | holdout | wikidata | mall | Metro Manila | greenbelt (ayala center) | CHOICE |  |  | asked to choose although the input names one place |
| b143 | dev | wikidata | mall | Nueva Ecija | NE Pacific Mall | OK-flagged | 281 | NE Pacific Mall | correct, but warned (unnecessary warning) |
| b148 | dev | wikidata | mall | Metro Manila | SM Southmall / Las Piñas | CHOICE |  |  | asked to choose although the input names one place |
| b151 | holdout | osm | motorcycle parking | Metro Manila | Bonifacio High Street motorcycle parking | WRONG-flagged | 10601 | Bonifacio High Street, Taguig City | typed search: different place matched: "Bonifacio High Street, Taguig City" |
| b152 | holdout | osm | motorcycle parking | Metro Manila | FEATI University motorcycle parking | WRONG-flagged | 307 | FEATI University | typed search: different place matched: "FEATI University" |
| b153 | dev | osm | motorcycle parking | Metro Manila | Medical Center Manila motorcycle parking | CHOICE |  |  | asked to choose although the input names one place |
| b154 | dev | osm | motorcycle parking | Metro Manila | Navotas Polytechnic College motorcycle parking | OK-flagged | 115 | Navotas Polytechnic College | correct, but warned (unnecessary warning) |
| b155 | dev | osm | motorcycle parking | Metro Manila | Robinsons Place Manila motorcycle parking | CHOICE |  |  | asked to choose although the input names one place |
| b156 | dev | osm | motorcycle parking | Metro Manila | Robinsons Town Mall Malabon motorcycle parking | CHOICE |  |  | asked to choose although the input names one place |
| b164 | dev | osm | residential address | Pampanga | 4132 8th Street, Angeles | WRONG-flagged | 1906 | ≈ Angeles Adventist Elementary School, Inc., Angel | fell back to a street/area match (approximate address) |
| b165 | dev | osm | residential address | Laguna | 73 Second Street, San Pablo | WRONG-flagged | 896 | ≈ 711 Rizal Avenue San Pablo City, Rizal ave. Corn | fell back to a street/area match (approximate address) |
| b166 | holdout | osm | residential address | Metro Manila | 858 Balagtas Street, Mandaluyong | WRONG-flagged | 1187 | ≈ ACE Medical Center Mandaluyong, 145 Haig, Mandal | fell back to a street/area match (approximate address) |
| b167 | holdout | wikidata | school/university | Davao | A.L. Navarro National High School | WRONG-flagged | 18222 | A.L. Navarro National High School | share resolver: same-name place in another town (18.2 km; town in the input not enforced) |
| b168 | holdout | wikidata | school/university | Nueva Ecija | Araullo University | OK-flagged | 30 | Araullo University | correct, but warned (unnecessary warning) |
| b169 | holdout | wikidata | school/university | Bulacan | Baliuag University | WRONG-flagged | 12288 | Baliuag University | share resolver: same-name place in another town (12.3 km; town in the input not enforced) |
| b171 | dev | wikidata | school/university | QC | Colegio de San Lorenzo / Quezon City | CHOICE |  |  | asked to choose although the input names one place |
| b174 | dev | wikidata | school/university | Cebu | Divino Amore Academy / Talisay | OK-flagged | 14 | Divino Amore Academy | correct, but warned (unnecessary warning) |
| b176 | dev | wikidata | school/university | Cebu | holy rosary seminary | CHOICE |  |  | asked to choose although the input names one place |
| b177 | dev | wikidata | school/university | Cavite | La Belle Montessori School / Silang | OK-flagged | 21 | La Belle Montessori School | correct, but warned (unnecessary warning) |
| b178 | holdout | wikidata | school/university | Bulacan | La Consolacion University Philippines | WRONG-flagged | 680 | La Consolacion University Philippines | share resolver: name matches, 680 m off (tolerance 400 m; source position / entrance vs centroid) |
| b180 | dev | wikidata | school/university | Laguna | Laguna State Polytechnic University / Santa Cruz | OK-flagged | 44 | Laguna State Polytechnic University | correct, but warned (unnecessary warning) |
| b182 | dev | wikidata | school/university | Cavite | Montessori dei San Lorenzo | OK-flagged | 19 | Montessori Dei San Lorenzo | correct, but warned (unnecessary warning) |
| b185 | dev | wikidata | school/university | Cavite | Polytechnic University of the Philippines, Maragondon | OK-flagged | 76 | Polytechnic University of the Philippines | correct, but warned (unnecessary warning) |
| b186 | dev | wikidata | school/university | Bulacan | Polytechnic University of the Philippines, Pulilan | OK-flagged | 7 | Polytechnic University of the Philippines | correct, but warned (unnecessary warning) |
| b190 | holdout | wikidata | school/university | Rizal | San Mateo National High School | OK-flagged | 57 | San Mateo National High School | correct, but warned (unnecessary warning) |
| b191 | holdout | wikidata | school/university | Laguna | Santisimo Rosario National High School | OK-flagged | 43 | Santisimo Rosario Integrated High School | correct, but warned (unnecessary warning) |
| b193 | dev | wikidata | school/university | Rizal | Siena College of Taytay / Rizal | CHOICE |  |  | asked to choose although the input names one place |
| b194 | dev | wikidata | school/university | Cavite | Technological University of the Philippines-Cavite Campus | OK-flagged | 64 | Technological University of the Philippines Cavite | correct, but warned (unnecessary warning) |
| b195 | dev | wikidata | school/university | Metro Manila | Unciano Colleges and General Hospital | WRONG-flagged | 3029 | Unciano Colleges and General Hospital | share resolver: name matches, 3.0 km off (other branch, or source position error) |
| b198 | holdout | wikidata | school/university | Nueva Ecija | Wesleyan University Philippines | OK-flagged | 75 | Wesleyan University-Philippines | correct, but warned (unnecessary warning) |
| b200 | dev | osm | small business | Laguna | F Salon / National Highway 1, San Pedro | WRONG-flagged | 588 | Vonfrance SALON / San Pedro | share resolver: name matches, 588 m off (tolerance 75 m; source position / entrance vs centroid) |
| b203 | holdout | osm | small business | QC | Lawson / Ortigas Avenue, Quezon City | OK-flagged | 15 | LAWSON | correct, but warned (unnecessary warning) |
| b208 | dev | osm | small business | Bulacan | Pandayan Bookshop / El Camino Real Street, Meycauayan | OK-flagged | 2 | Pandayan Bookshop | correct, but warned (unnecessary warning) |
| b211 | holdout | osm | small business | Davao | Toyozu / T. Monteverde Avenue, Davao City | CHOICE |  |  | asked to choose although the input names one place |
| b216 | holdout | osm | subdivision | Nueva Ecija | Primavera Homes, Cabanatuan | OK-flagged | 88 | Primavera Homes | correct, but warned (unnecessary warning) |
| b217 | holdout | osm | subdivision | QC | Primehomes Capitol Hills, Quezon City | OK-flagged | 90 | Primehomes Capitol Hills in Quezon City | correct, but warned (unnecessary warning) |
| b221 | holdout | wikidata | tourist | Cavite | Aguinaldo Shrine / Kawit | OK-flagged | 10 | Aguinaldo Shrine | correct, but warned (unnecessary warning) |
| b223 | dev | wikidata | tourist | Cebu | Archdiocesan Shrine of Santa Teresa de Avila / Talisay | OK-flagged | 8 | Archdiocesan Shrine of Santa Teresa de Avila | correct, but warned (unnecessary warning) |
| b224 | dev | wikidata | tourist | Metro Manila | Bantayog ng mga Bayani / Quezon City | OK-flagged | 28 | Bantayog ng mga Bayani | correct, but warned (unnecessary warning) |
| b225 | dev | wikidata | tourist | Metro Manila | Casa Manila | OK-flagged | 11 | Casa Manila | correct, but warned (unnecessary warning) |
| b226 | dev | wikidata | tourist | Metro Manila | Cathedral of Praise | OK-flagged | 20 | Cathedral of Praise | correct, but warned (unnecessary warning) |
| b228 | dev | wikidata | tourist | Cavite | Diocesan Shrine of Our Lady of Solitude of Porta Vaga, San R | OK-flagged | 11 | Diocesan Shrine of Our Lady of Solitude of Porta V | correct, but warned (unnecessary warning) |
| b232 | holdout | wikidata | tourist | QC | iglesia ni cristo chapel, capitol quezon city | CHOICE |  |  | asked to choose although the input names one place |
| b233 | dev | wikidata | tourist | Cavite | krause park cavite | OK-flagged | 96 | Krause Park Subd. | correct, but warned (unnecessary warning) |
| b234 | dev | wikidata | tourist | Bulacan | Mariano Ponce Museum | OK-flagged | 9 | Mariano Ponce Museum | correct, but warned (unnecessary warning) |
| b238 | dev | wikidata | tourist | Bulacan | Our Lady of Mount Carmel Parish Church | CHOICE |  |  | asked to choose although the input names one place |
| b241 | dev | wikidata | tourist | Bulacan | Philippine Stadium / Ciudad de Victoria | CHOICE |  |  | asked to choose although the input names one place |
| b242 | dev | wikidata | tourist | Pampanga | Pio Chapel | CHOICE |  |  | asked to choose although the input names one place |
| b244 | dev | wikidata | tourist | Pampanga | President Diosdado P. Macapagal Library and Museum | CHOICE |  |  | asked to choose although the input names one place |
| b245 | holdout | wikidata | tourist | Metro Manila | rizal memorial stadium manila | CHOICE |  |  | asked to choose although the input names one place |
| b246 | holdout | wikidata | tourist | Laguna | Rizal Monument | WRONG-flagged | 253904 | Rizal Monument | share resolver: same-name place in another town (253.9 km; town in the input not enforced) |
| b247 | dev | wikidata | tourist | Laguna | San Pedro Memorial Park | CHOICE |  |  | asked to choose although the input names one place |
| b249 | holdout | wikidata | tourist | Rizal | santo rosario memorial park rizal | OK-flagged | 88 | Santo Rosario Memorial Park | correct, but warned (unnecessary warning) |
| b251 | dev | wikidata | tourist | Rizal | Taytay Church | OK-flagged | 34 | Taytay Church | correct, but warned (unnecessary warning) |
| b252 | dev | wikidata | tourist | Metro Manila | University of Makati Stadium / Taguig | OK-flagged | 2 | University of Makati Stadium | correct, but warned (unnecessary warning) |
| b253 | dev | wikidata | tourist | Metro Manila | UST Museum of Arts and Sciences | OK-flagged | 259 | UST Museum of Arts and Sciences | correct, but warned (unnecessary warning) |
| b254 | dev | osm | walled | Cavite | Lancaster Village 2 - East / Imus | OK-flagged | 199 | Lancaster Village 2 | correct, but warned (unnecessary warning) |
| b257 | dev | osm | walled | Bulacan | Sagiptahanan Village / San Jose Del Monte | OK-flagged | 104 | Sagip Tahanan Village | correct, but warned (unnecessary warning) |
| b258 | holdout | osm | walled | Laguna | San Agustin Village / Biñan | CHOICE |  |  | asked to choose although the input names one place |
| b259 | holdout | osm | walled | Pampanga | Trinidad Village / Angeles | OK-flagged | 108 | Trinidad Village | correct, but warned (unnecessary warning) |

### Inconsistent across repetitions (0)

