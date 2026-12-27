# Destination benchmark: acc5-replay

2026-12-27T10:31:22.772Z · api **new** · net replay · repeat 2 · navcore.js sha256 478195b8c878 · git 4db49ac · HTTP {"hits":1987,"misses":8,"live":0,"liveFail":0,"missHosts":{"valhalla1.openstreetmap.de":4,"nominatim.openstreetmap.org":2,"photon.komoot.io":2}}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 259 | 107 | 61 | 15 | 1 | 3 | 39 | 12 | 21 | 0 | 0 | 71.5 | 0.4 | 36.3 | 87.5 | 100 | 87.7 | 100 | 182/184 | 81 | 948 | 1663 | 1995 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dev | 167 | 69 | 42 | 11 | 0 | 2 | 21 | 10 | 12 | 0 | 0 | 72.5 | 0 | 37.8 | 85.7 | 100 | 87.2 | 100 | 122/122 | 71 | 826 | 1630 | 1931 |
| holdout | 92 | 38 | 19 | 4 | 1 | 1 | 18 | 2 | 9 | 0 | 0 | 69.5 | 1.1 | 33.3 | 90 | 100 | 88.5 | 100 | 60/62 | 94 | 1041 | 1724 | 2205 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| none | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 8 | 0 | 0 | – | 0 | – | 100 | – | – | 100 | 0/0 | – | 970 | 1473 | 1473 |
| osm | 61 | 28 | 7 | 8 | 0 | 1 | 13 | 4 | 0 | 0 | 0 | 57.4 | 0 | 20 | – | 100 | 57.1 | 100 | 43/43 | 22 | 1091 | 1616 | 1882 |
| wikidata | 98 | 41 | 35 | 3 | 0 | 1 | 8 | 6 | 4 | 0 | 0 | 82.6 | 0 | 46.1 | 66.7 | 100 | 92.5 | 100 | 79/79 | 106 | 757 | 1663 | 1995 |

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| none | 6 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 6 | 0 | 0 | – | 0 | – | 100 | – | – | 100 | 0/0 | – | 1076 | 1158 | 1158 |
| osm | 33 | 14 | 5 | 3 | 0 | 1 | 10 | 0 | 0 | 0 | 0 | 57.6 | 0 | 26.3 | – | 100 | 75 | 100 | 21/22 | 21 | 1048 | 1724 | 2205 |
| wikidata | 53 | 24 | 14 | 1 | 1 | 0 | 8 | 2 | 3 | 0 | 0 | 77.6 | 1.9 | 36.8 | 75 | 100 | 90.9 | 100 | 39/40 | 126 | 1012 | 1792 | 2222 |

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| barangay | 22 | 0 | 21 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 95.5 | 0 | 100 | – | – | 77.8 | 100 | 22/22 | 356 | 158 | 676 | 679 |
| chain restaurant | 30 | 0 | 5 | 3 | 0 | 0 | 8 | 0 | 14 | 0 | 0 | 31.3 | 0 | 100 | 100 | 100 | – | 100 | 8/8 | 60 | 1012 | 1724 | 1882 |
| district/area | 12 | 0 | 12 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | 100 | 100 | 12/12 | 328 | 163 | 352 | 656 |
| divided highway | 10 | 8 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 80 | 0 | 0 | – | 100 | – | 100 | 9/9 | 37 | 1103 | 1578 | 1578 |
| duplicate name | 10 | 0 | 0 | 0 | 0 | 0 | 0 | 3 | 7 | 0 | 0 | – | 0 | – | 70 | – | – | 100 | 0/0 | – | 64 | 501 | 501 |
| fuel | 10 | 0 | 3 | 1 | 0 | 0 | 6 | 0 | 0 | 0 | 0 | 30 | 0 | 100 | – | 100 | – | 100 | 4/4 | 22 | 1100 | 2316 | 2316 |
| hospital | 20 | 17 | 2 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 95 | 0 | 10.5 | – | 100 | 100 | 100 | 19/19 | 56 | 1008 | 1568 | 1792 |
| independent restaurant | 14 | 11 | 0 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 0 | 78.6 | 0 | 0 | – | 100 | – | 100 | 11/11 | 13 | 1189 | 2217 | 2391 |
| mall | 22 | 16 | 2 | 0 | 0 | 0 | 3 | 1 | 0 | 0 | 0 | 81.8 | 0 | 11.1 | – | 100 | 85.7 | 100 | 18/18 | 140 | 1011 | 1488 | 1663 |
| motorcycle parking | 6 | 0 | 0 | 1 | 0 | 2 | 0 | 3 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | 100 | 1/1 | 1030 | 1147 | 1648 | 1648 |
| residential address | 10 | 7 | 0 | 3 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 70 | 0 | 0 | – | – | – | 100 | 10/10 | 60 | 1154 | 2104 | 2104 |
| school/university | 32 | 17 | 6 | 2 | 1 | 0 | 5 | 1 | 0 | 0 | 0 | 71.9 | 3.1 | 26.1 | – | 100 | 100 | 100 | 25/26 | 43 | 1157 | 1963 | 2413 |
| small business | 14 | 10 | 1 | 0 | 0 | 0 | 3 | 0 | 0 | 0 | 0 | 78.6 | 0 | 9.1 | – | 100 | – | 100 | 11/11 | 20 | 1084 | 1633 | 1683 |
| subdivision | 8 | 5 | 2 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 87.5 | 0 | 28.6 | – | – | 71.4 | 100 | 7/7 | 90 | 1113 | 1392 | 1392 |
| tourist | 33 | 15 | 6 | 1 | 0 | 1 | 7 | 3 | 0 | 0 | 0 | 63.6 | 0 | 28.6 | – | 100 | 88.9 | 100 | 22/22 | 103 | 1022 | 2034 | 2359 |
| walled | 6 | 1 | 1 | 2 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 33.3 | 0 | 50 | – | – | 50 | 100 | 3/4 | 417 | 855 | 1513 | 1513 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Bulacan | 30 | 13 | 9 | 1 | 1 | 0 | 3 | 1 | 2 | 0 | 0 | 78.6 | 3.3 | 40.9 | 100 | 100 | 85.7 | 100 | 23/24 | 43 | 1091 | 2359 | 2391 |
| Cavite | 31 | 13 | 12 | 3 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 83.3 | 0 | 48 | 100 | 100 | 72.7 | 100 | 28/28 | 101 | 1022 | 1882 | 2298 |
| Cebu | 23 | 8 | 7 | 0 | 0 | 0 | 4 | 2 | 2 | 0 | 0 | 78.9 | 0 | 46.7 | 50 | 100 | 100 | 100 | 15/15 | 37 | 571 | 1189 | 1251 |
| Davao | 20 | 11 | 2 | 0 | 0 | 0 | 6 | 0 | 1 | 0 | 0 | 68.4 | 0 | 15.4 | 100 | 100 | 100 | 100 | 13/13 | 81 | 930 | 1428 | 1614 |
| Laguna | 21 | 8 | 6 | 2 | 0 | 0 | 4 | 1 | 0 | 0 | 0 | 70 | 0 | 42.9 | 0 | 100 | 100 | 100 | 15/16 | 148 | 706 | 1253 | 1931 |
| Metro Manila | 48 | 19 | 9 | 3 | 0 | 2 | 9 | 4 | 2 | 0 | 0 | 60.9 | 0 | 32.1 | 100 | 100 | 84.2 | 100 | 31/31 | 113 | 1048 | 1729 | 1940 |
| Nueva Ecija | 16 | 9 | 4 | 1 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 81.3 | 0 | 30.8 | – | 100 | 100 | 100 | 14/14 | 97 | 835 | 1268 | 1582 |
| Pampanga | 19 | 9 | 3 | 2 | 0 | 1 | 3 | 1 | 0 | 0 | 0 | 63.2 | 0 | 25 | – | 100 | 100 | 100 | 14/14 | 70 | 843 | 1616 | 1630 |
| QC | 37 | 11 | 7 | 2 | 0 | 0 | 3 | 1 | 13 | 0 | 0 | 75 | 0 | 38.9 | 100 | 100 | 81.8 | 100 | 20/20 | 94 | 1011 | 1683 | 2316 |
| Rizal | 14 | 6 | 2 | 1 | 0 | 0 | 4 | 1 | 0 | 0 | 0 | 57.1 | 0 | 25 | – | 100 | 100 | 100 | 9/9 | 56 | 753 | 1345 | 1963 |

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
| b015 | dev | wikidata | barangay | Pampanga | San Pedro Cutud, San Fernando | WRONG-flagged | 6061 | San Pedro | typed search: same-name place in another town (6.1 km; town in the input not enforced) |
| b016 | dev | wikidata | barangay | Pampanga | San Roque, Magalang | OK-flagged | 154 | San Roque | correct, but warned (unnecessary warning) |
| b017 | holdout | wikidata | barangay | Metro Manila | San Roque, Pateros | OK-flagged | 308 | San Roque | correct, but warned (unnecessary warning) |
| b018 | dev | wikidata | barangay | Laguna | Soro-Soro, Biñan | OK-flagged | 290 | Soro-Soro | correct, but warned (unnecessary warning) |
| b019 | dev | wikidata | barangay | Metro Manila | Tabacalera, Pateros | OK-flagged | 33 | Tabacalera | correct, but warned (unnecessary warning) |
| b020 | holdout | wikidata | barangay | Cebu | Tapilon, Daanbantayan | OK-flagged | 795 | Tapilon | correct, but warned (unnecessary warning) |
| b021 | dev | wikidata | barangay | Cebu | Tominjao, Daanbantayan | OK-flagged | 1355 | Tominjao | correct, but warned (unnecessary warning) |
| b022 | holdout | wikidata | barangay | QC | U.P. Campus, Quezon City | OK-flagged | 432 | U.P. Campus | correct, but warned (unnecessary warning) |
| b024 | holdout | osm | chain restaurant | Davao | 7-Eleven / MacArthur Highway, Davao City | CHOICE |  |  | asked to choose although the input names one place |
| b025 | dev | osm | chain restaurant | Cavite | 7-Eleven / Tirona Highway, Bacoor | CHOICE |  |  | asked to choose although the input names one place |
| b026 | dev | osm | chain restaurant | Bulacan | Alfamart / Lawa Road, Meycauayan | OK-flagged | 4 | Alfamart Lawa II Meycauayan | correct, but warned (unnecessary warning) |
| b027 | dev | osm | chain restaurant | Bulacan | Alfamart / Sikatuna, Malolos | OK-flagged | 0 | Alfamart | correct, but warned (unnecessary warning) |
| b030 | dev | osm | chain restaurant | Rizal | Dali / Velasquez Street, Taytay | CHOICE |  |  | asked to choose although the input names one place |
| b033 | dev | osm | chain restaurant | QC | Jollibee / Quezon Avenue, Quezon City | WRONG-flagged | 1485 | Jollibee | share resolver: name matches, 1.5 km off (other branch, or source position error) |
| b034 | dev | osm | chain restaurant | Davao | Jollibee / Quimpo Boulevard, Davao City | CHOICE |  |  | asked to choose although the input names one place |
| b037 | dev | osm | chain restaurant | Metro Manila | McDonald's / General A. Luna Street, Taguig | OK-flagged | 0 | McDonald's | correct, but warned (unnecessary warning) |
| b038 | dev | osm | chain restaurant | Pampanga | McDonald's / MacArthur Highway, Angeles | OK-flagged | 3 | McDonald's | correct, but warned (unnecessary warning) |
| b039 | dev | osm | chain restaurant | Cebu | McDonald's / Natalio Bacalso Avenue, Talisay | CHOICE |  |  | asked to choose although the input names one place |
| b042 | dev | osm | chain restaurant | Cavite | Mercury Drug / Aguinaldo Highway, Imus | WRONG-flagged | 2031 | Mercury Drug - Imus Aguinaldo Hiway | share resolver: name matches, 2.0 km off (other branch, or source position error) |
| b043 | dev | osm | chain restaurant | Nueva Ecija | Mercury Drug / Maharlika Highway, Cabanatuan | WRONG-flagged | 256 | Mercury Drug Cabanatuan Maharlika Mabini | share resolver: name matches, 256 m off (tolerance 75 m; source position / entrance vs centroid) |
| b044 | dev | osm | chain restaurant | Laguna | Mercury Drug / National Highway 1, San Pedro | CHOICE |  |  | asked to choose although the input names one place |
| b047 | holdout | osm | chain restaurant | Laguna | Puregold / Cipriano B. Colago Avenue, San Pablo | CHOICE |  |  | asked to choose although the input names one place |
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
| b069 | holdout | osm | divided highway | QC | Rapide / Commonwealth Avenue, Quezon City | WRONG-flagged | 421 | Rapide Commonwealth / Quezon City | share resolver: name matches, 421 m off (tolerance 75 m; source position / entrance vs centroid) |
| b070 | dev | osm | divided highway | Metro Manila | Security Bank / EDSA, Makati | CHOICE |  |  | asked to choose although the input names one place |
| b075 | holdout | wikidata | duplicate name | Cebu | Cogon | CHOICE-MISSING |  |  |  |
| b081 | dev | wikidata | duplicate name | Laguna | San Isidro | CHOICE-MISSING |  |  |  |
| b084 | dev | wikidata | duplicate name | Cebu | Villahermosa | CHOICE-MISSING |  |  |  |
| b085 | dev | osm | fuel | QC | Petron / Dapitan Street, Quezon City | OK-flagged | 1 | Petron | correct, but warned (unnecessary warning) |
| b086 | holdout | osm | fuel | Rizal | Petron / Pascual Oliveros Street, Antipolo | CHOICE |  |  | asked to choose although the input names one place |
| b087 | dev | osm | fuel | Cavite | Petron / Tagaytay-Nasugbu Road, Tagaytay | WRONG-flagged | 11791 | Petron | share resolver: same-name place in another town (11.8 km; town in the input not enforced) |
| b088 | dev | osm | fuel | Pampanga | Phoenix / Jose Abad Santos Avenue, Guagua | CHOICE |  |  | asked to choose although the input names one place |
| b089 | holdout | osm | fuel | Davao | Shell / MacArthur Highway, Davao City | CHOICE |  |  | asked to choose although the input names one place |
| b090 | holdout | osm | fuel | Bulacan | Shell / MacArthur Highway, Malolos | CHOICE |  |  | asked to choose although the input names one place |
| b091 | holdout | osm | fuel | Nueva Ecija | Shell / Maharlika Highway, Cabanatuan | CHOICE |  |  | asked to choose although the input names one place |
| b092 | dev | osm | fuel | Metro Manila | Shell / National Road, Muntinlupa | CHOICE |  |  | asked to choose although the input names one place |
| b093 | dev | osm | fuel | Cebu | Total / Cebu North Road, Mandaue | OK-flagged | 2 | Total | correct, but warned (unnecessary warning) |
| b094 | dev | osm | fuel | Laguna | Total / Maharlika Highway, Calamba | OK-flagged | 2 | Total | correct, but warned (unnecessary warning) |
| b107 | dev | wikidata | hospital | Metro Manila | Our Lady of Lourdes Hospital | CHOICE |  |  | asked to choose although the input names one place |
| b111 | holdout | wikidata | hospital | Cavite | San Jose Hospital & Trauma Center / Cavite City | OK-flagged | 10 | San Jose Hospital and Medical Center | correct, but warned (unnecessary warning) |
| b112 | holdout | wikidata | hospital | QC | st. luke's medical center - quezon city | OK-flagged | 34 | St. Luke's Medical Center Quezon City | correct, but warned (unnecessary warning) |
| b116 | holdout | osm | independent restaurant | Davao | Coffee at Yellow Hauz / V. Mapa Street, Davao City | CHOICE |  |  | asked to choose although the input names one place |
| b123 | dev | osm | independent restaurant | Pampanga | NAV'S / 393 Santo Niño Street, Angeles | CHOICE |  |  | asked to choose although the input names one place |
| b128 | dev | osm | independent restaurant | QC | Tiong Bahru / Eastwood Avenue, Quezon City | CHOICE |  |  | asked to choose although the input names one place |
| b135 | dev | wikidata | mall | QC | fisher mall quezon city | CHOICE |  |  | asked to choose although the input names one place |
| b136 | dev | wikidata | mall | Metro Manila | Forum Robinsons / Mandaluyong | OK-flagged | 256 | Forum Robinsons | correct, but warned (unnecessary warning) |
| b139 | holdout | wikidata | mall | Metro Manila | Glorietta | CHOICE |  |  | asked to choose although the input names one place |
| b140 | holdout | wikidata | mall | Metro Manila | greenbelt (ayala center) | CHOICE |  |  | asked to choose although the input names one place |
| b145 | dev | wikidata | mall | QC | robinsons galleria quezon city | OK-flagged | 242 | adidas Robinsons Galleria Quezon | correct, but warned (unnecessary warning) |
| b148 | dev | wikidata | mall | Metro Manila | SM Southmall / Las Piñas | CHOICE-MISSING |  |  |  |
| b151 | holdout | osm | motorcycle parking | Metro Manila | Bonifacio High Street motorcycle parking | WRONG-flagged | 1034 | One Bonifacio High Street Parking | typed search: name matches, 1.0 km off (other branch, or source position error) |
| b152 | holdout | osm | motorcycle parking | Metro Manila | FEATI University motorcycle parking | NONE |  |  | no source had a strict name match |
| b153 | dev | osm | motorcycle parking | Metro Manila | Medical Center Manila motorcycle parking | CHOICE-MISSING |  |  |  |
| b154 | dev | osm | motorcycle parking | Metro Manila | Navotas Polytechnic College motorcycle parking | NONE |  |  | no source had a strict name match |
| b155 | dev | osm | motorcycle parking | Metro Manila | Robinsons Place Manila motorcycle parking | CHOICE-MISSING |  |  |  |
| b156 | dev | osm | motorcycle parking | Metro Manila | Robinsons Town Mall Malabon motorcycle parking | CHOICE-MISSING |  |  |  |
| b164 | dev | osm | residential address | Pampanga | 4132 8th Street, Angeles | WRONG-flagged | 1906 | ≈ Angeles Adventist Elementary School, Inc., Angel | fell back to a street/area match (approximate address) |
| b165 | dev | osm | residential address | Laguna | 73 Second Street, San Pablo | WRONG-flagged | 896 | ≈ 711 Rizal Avenue San Pablo City, Rizal ave. Corn | fell back to a street/area match (approximate address) |
| b166 | holdout | osm | residential address | Metro Manila | 858 Balagtas Street, Mandaluyong | WRONG-flagged | 846 | ≈ Mandaluyong, Blk 16-17, Mandaluyong | fell back to a street/area match (approximate address) |
| b167 | holdout | wikidata | school/university | Davao | A.L. Navarro National High School | CHOICE |  |  | asked to choose although the input names one place |
| b169 | holdout | wikidata | school/university | Bulacan | Baliuag University | CHOICE |  |  | asked to choose although the input names one place |
| b171 | dev | wikidata | school/university | QC | Colegio de San Lorenzo / Quezon City | CHOICE-MISSING |  |  |  |
| b174 | dev | wikidata | school/university | Cebu | Divino Amore Academy / Talisay | OK-flagged | 14 | Divino Amore Academy | correct, but warned (unnecessary warning) |
| b176 | dev | wikidata | school/university | Cebu | holy rosary seminary | CHOICE |  |  | asked to choose although the input names one place |
| b177 | dev | wikidata | school/university | Cavite | La Belle Montessori School / Silang | OK-flagged | 21 | La Belle Montessori School | correct, but warned (unnecessary warning) |
| b178 | holdout | wikidata | school/university | Bulacan | La Consolacion University Philippines | WRONG-silent | 644 | La Consolacion University Philippines | share resolver: name matches, 644 m off (tolerance 400 m; source position / entrance vs centroid) |
| b182 | dev | wikidata | school/university | Cavite | Montessori dei San Lorenzo | OK-flagged | 15 | Montessori Dei San Lorenzo Main Building | correct, but warned (unnecessary warning) |
| b185 | dev | wikidata | school/university | Cavite | Polytechnic University of the Philippines, Maragondon | OK-flagged | 76 | Polytechnic University of the Philippines | correct, but warned (unnecessary warning) |
| b186 | dev | wikidata | school/university | Bulacan | Polytechnic University of the Philippines, Pulilan | OK-flagged | 7 | Polytechnic University of the Philippines | correct, but warned (unnecessary warning) |
| b190 | holdout | wikidata | school/university | Rizal | San Mateo National High School | CHOICE |  |  | asked to choose although the input names one place |
| b193 | dev | wikidata | school/university | Rizal | Siena College of Taytay / Rizal | WRONG-flagged | 797 | Siena College of Taytay (Official) | share resolver: name matches, 797 m off (tolerance 400 m; source position / entrance vs centroid) |
| b194 | dev | wikidata | school/university | Cavite | Technological University of the Philippines-Cavite Campus | OK-flagged | 29 | Technological University of the Philippines - Cavi | correct, but warned (unnecessary warning) |
| b195 | dev | wikidata | school/university | Metro Manila | Unciano Colleges and General Hospital | WRONG-flagged | 3029 | Unciano Colleges and General Hospital | share resolver: name matches, 3.0 km off (other branch, or source position error) |
| b198 | holdout | wikidata | school/university | Nueva Ecija | Wesleyan University Philippines | CHOICE |  |  | asked to choose although the input names one place |
| b200 | dev | osm | small business | Laguna | F Salon / National Highway 1, San Pedro | CHOICE |  |  | asked to choose although the input names one place |
| b202 | dev | osm | small business | Cebu | JM Poultry & Livestock Inc. / M. C. Briones Street, Mandaue | CHOICE |  |  | asked to choose although the input names one place |
| b203 | holdout | osm | small business | QC | Lawson / Ortigas Avenue, Quezon City | OK-flagged | 15 | LAWSON | correct, but warned (unnecessary warning) |
| b211 | holdout | osm | small business | Davao | Toyozu / T. Monteverde Avenue, Davao City | CHOICE |  |  | asked to choose although the input names one place |
| b215 | dev | osm | subdivision | Cavite | Orchard Residential Estate Golf and Country Club, Dasmariñas | CHOICE-MISSING |  |  |  |
| b216 | holdout | osm | subdivision | Nueva Ecija | Primavera Homes, Cabanatuan | OK-flagged | 88 | Primavera Homes | correct, but warned (unnecessary warning) |
| b217 | holdout | osm | subdivision | QC | Primehomes Capitol Hills, Quezon City | OK-flagged | 90 | Primehomes Capitol Hills in Quezon City | correct, but warned (unnecessary warning) |
| b223 | dev | wikidata | tourist | Cebu | Archdiocesan Shrine of Santa Teresa de Avila / Talisay | OK-flagged | 8 | Archdiocesan Shrine of Santa Teresa de Avila | correct, but warned (unnecessary warning) |
| b225 | dev | wikidata | tourist | Metro Manila | Casa Manila | CHOICE |  |  | asked to choose although the input names one place |
| b226 | dev | wikidata | tourist | Metro Manila | Cathedral of Praise | CHOICE |  |  | asked to choose although the input names one place |
| b228 | dev | wikidata | tourist | Cavite | Diocesan Shrine of Our Lady of Solitude of Porta Vaga, San R | OK-flagged | 11 | Diocesan Shrine of Our Lady of Solitude of Porta V | correct, but warned (unnecessary warning) |
| b232 | holdout | wikidata | tourist | QC | iglesia ni cristo chapel, capitol quezon city | CHOICE |  |  | asked to choose although the input names one place |
| b233 | dev | wikidata | tourist | Cavite | krause park cavite | OK-flagged | 96 | Krause Park Subd. | correct, but warned (unnecessary warning) |
| b234 | dev | wikidata | tourist | Bulacan | Mariano Ponce Museum | OK-flagged | 9 | Mariano Ponce Museum | correct, but warned (unnecessary warning) |
| b238 | dev | wikidata | tourist | Bulacan | Our Lady of Mount Carmel Parish Church | CHOICE-MISSING |  |  |  |
| b241 | dev | wikidata | tourist | Bulacan | Philippine Stadium / Ciudad de Victoria | CHOICE |  |  | asked to choose although the input names one place |
| b242 | dev | wikidata | tourist | Pampanga | Pio Chapel | CHOICE-MISSING |  |  |  |
| b244 | dev | wikidata | tourist | Pampanga | President Diosdado P. Macapagal Library and Museum | NONE |  |  | no source had a strict name match |
| b245 | holdout | wikidata | tourist | Metro Manila | rizal memorial stadium manila | CHOICE |  |  | asked to choose although the input names one place |
| b246 | holdout | wikidata | tourist | Laguna | Rizal Monument | WRONG-flagged | 253904 | Rizal Monument Area | share resolver: same-name place in another town (253.9 km; town in the input not enforced) |
| b247 | dev | wikidata | tourist | Laguna | San Pedro Memorial Park | CHOICE |  |  | asked to choose although the input names one place |
| b249 | holdout | wikidata | tourist | Rizal | santo rosario memorial park rizal | CHOICE-MISSING |  |  |  |
| b251 | dev | wikidata | tourist | Rizal | Taytay Church | CHOICE |  |  | asked to choose although the input names one place |
| b252 | dev | wikidata | tourist | Metro Manila | University of Makati Stadium / Taguig | OK-flagged | 2 | University of Makati Stadium | correct, but warned (unnecessary warning) |
| b253 | dev | wikidata | tourist | Metro Manila | UST Museum of Arts and Sciences | OK-flagged | 259 | UST Museum of Arts and Sciences | correct, but warned (unnecessary warning) |
| b254 | dev | osm | walled | Cavite | Lancaster Village 2 - East / Imus | WRONG-flagged | 418 | Lancaster Village 2 - East, Imus Cavite | share resolver: name matches, 418 m off (tolerance 400 m; source position / entrance vs centroid) |
| b256 | dev | osm | walled | Metro Manila | Pleasant Village / Muntinlupa | CHOICE |  |  | asked to choose although the input names one place |
| b257 | dev | osm | walled | Bulacan | Sagiptahanan Village / San Jose Del Monte | WRONG-flagged | 989 | ≈ Aki Chá - San Jose Del Monte, Gaya Gaya 587, San | fell back to a street/area match (approximate address) |
| b258 | holdout | osm | walled | Laguna | San Agustin Village / Biñan | OK-flagged | 113 | San Agustin Village | correct, but warned (unnecessary warning) |
| b259 | holdout | osm | walled | Pampanga | Trinidad Village / Angeles | CHOICE |  |  | asked to choose although the input names one place |

### Inconsistent across repetitions (0)

