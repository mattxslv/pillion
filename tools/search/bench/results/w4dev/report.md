# Destination benchmark: w4dev

2026-12-27T05:58:11.370Z · api **new** · net record · repeat 1 · navcore.js sha256 468c0fdd1bcd · git 4703258 · HTTP {"hits":348,"misses":0,"live":333,"liveFail":0}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 167 | 70 | 42 | 12 | 0 | 2 | 19 | 10 | 12 | 0 | 0 | 73.2 | 0 | 37.5 | 85.7 | 100 | 87.5 | – | 124/124 | 71 | 1051 | 2361 | 4292 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dev | 167 | 70 | 42 | 12 | 0 | 2 | 19 | 10 | 12 | 0 | 0 | 73.2 | 0 | 37.5 | 85.7 | 100 | 87.5 | – | 124/124 | 71 | 1051 | 2361 | 4292 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| none | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 8 | 0 | 0 | – | 0 | – | 100 | – | – | – | 0/0 | – | 1095 | 4292 | 4292 |
| osm | 61 | 28 | 7 | 9 | 0 | 1 | 12 | 4 | 0 | 0 | 0 | 57.4 | 0 | 20 | – | 100 | 57.1 | – | 44/44 | 23 | 1336 | 2393 | 6734 |
| wikidata | 98 | 42 | 35 | 3 | 0 | 1 | 7 | 6 | 4 | 0 | 0 | 83.7 | 0 | 45.5 | 66.7 | 100 | 92.7 | – | 80/80 | 106 | 977 | 2206 | 3010 |

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| barangay | 14 | 0 | 13 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 92.9 | 0 | 100 | – | – | 83.3 | – | 14/14 | 535 | 110 | 673 | 995 |
| chain restaurant | 20 | 0 | 4 | 3 | 0 | 0 | 5 | 0 | 8 | 0 | 0 | 33.3 | 0 | 100 | 100 | 100 | – | – | 7/7 | 60 | 1059 | 7595 | 8417 |
| district/area | 8 | 0 | 8 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | 100 | – | 8/8 | 209 | 243 | 1182 | 1182 |
| divided highway | 6 | 5 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 83.3 | 0 | 0 | – | 100 | – | – | 6/6 | 45 | 1324 | 2900 | 2900 |
| duplicate name | 6 | 0 | 0 | 0 | 0 | 0 | 0 | 2 | 4 | 0 | 0 | – | 0 | – | 66.7 | – | – | – | 0/0 | – | 143 | 474 | 474 |
| fuel | 6 | 0 | 3 | 1 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 50 | 0 | 100 | – | 100 | – | – | 4/4 | 22 | 1403 | 2393 | 2393 |
| hospital | 13 | 12 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 92.3 | 0 | 0 | – | 100 | 100 | – | 12/12 | 62 | 1280 | 2067 | 4951 |
| independent restaurant | 9 | 7 | 0 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 77.8 | 0 | 0 | – | 100 | – | – | 7/7 | 13 | 1576 | 2502 | 2502 |
| mall | 14 | 10 | 2 | 0 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 85.7 | 0 | 16.7 | – | 100 | 77.8 | – | 12/12 | 140 | 1468 | 6096 | 11310 |
| motorcycle parking | 4 | 0 | 0 | 0 | 0 | 1 | 0 | 3 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 0/0 | – | 1340 | 1603 | 1603 |
| residential address | 6 | 4 | 0 | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 66.7 | 0 | 0 | – | – | – | – | 6/6 | 81 | 1048 | 2022 | 2022 |
| school/university | 21 | 11 | 6 | 2 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 81 | 0 | 35.3 | – | 100 | 100 | – | 19/19 | 39 | 1098 | 2395 | 2658 |
| small business | 9 | 7 | 0 | 0 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 77.8 | 0 | 0 | – | 100 | – | – | 7/7 | 20 | 1336 | 6734 | 6734 |
| subdivision | 5 | 4 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 80 | 0 | 0 | – | – | 75 | – | 4/4 | 108 | 1526 | 8685 | 8685 |
| tourist | 22 | 9 | 6 | 0 | 0 | 1 | 4 | 2 | 0 | 0 | 0 | 68.2 | 0 | 40 | – | 100 | 100 | – | 15/15 | 68 | 1190 | 1944 | 2616 |
| walled | 4 | 1 | 0 | 2 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 25 | 0 | 0 | – | – | 33.3 | – | 3/3 | 417 | 1659 | 1831 | 1831 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Bulacan | 20 | 8 | 8 | 1 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 84.2 | 0 | 50 | 100 | 100 | 75 | – | 17/17 | 29 | 1065 | 2502 | 2616 |
| Cavite | 21 | 5 | 10 | 3 | 0 | 0 | 1 | 1 | 1 | 0 | 0 | 75 | 0 | 66.7 | 100 | 100 | 77.8 | – | 18/18 | 106 | 1148 | 1953 | 2105 |
| Cebu | 17 | 8 | 5 | 0 | 0 | 0 | 3 | 1 | 0 | 0 | 0 | 81.3 | 0 | 38.5 | 0 | 100 | 100 | – | 13/13 | 35 | 899 | 2205 | 8417 |
| Davao | 12 | 8 | 2 | 0 | 0 | 0 | 1 | 0 | 1 | 0 | 0 | 90.9 | 0 | 20 | 100 | 100 | 100 | – | 10/10 | 114 | 816 | 1498 | 1511 |
| Laguna | 12 | 4 | 3 | 1 | 0 | 0 | 3 | 1 | 0 | 0 | 0 | 63.6 | 0 | 42.9 | 0 | 100 | 100 | – | 8/8 | 203 | 2022 | 7595 | 8685 |
| Metro Manila | 31 | 12 | 7 | 2 | 0 | 1 | 4 | 4 | 1 | 0 | 0 | 63.3 | 0 | 36.8 | 100 | 100 | 85.7 | – | 21/21 | 99 | 1376 | 1944 | 2900 |
| Nueva Ecija | 8 | 6 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 87.5 | 0 | 14.3 | – | 100 | 100 | – | 8/8 | 62 | 871 | 1646 | 1646 |
| Pampanga | 16 | 7 | 3 | 2 | 0 | 1 | 2 | 1 | 0 | 0 | 0 | 62.5 | 0 | 30 | – | 100 | 100 | – | 12/12 | 70 | 880 | 1750 | 1753 |
| QC | 22 | 7 | 3 | 1 | 0 | 0 | 2 | 1 | 8 | 0 | 0 | 71.4 | 0 | 30 | 100 | 100 | 75 | – | 11/11 | 69 | 1192 | 4292 | 4951 |
| Rizal | 8 | 5 | 0 | 1 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 62.5 | 0 | 0 | – | 100 | 100 | – | 6/6 | 56 | 1036 | 2147 | 2147 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| b001 | dev | wikidata | barangay | QC | Bagong Lipunan ng Crame, Quezon City | OK-flagged | 111 | Bagong Lipunan ng Crame | correct, but warned (unnecessary warning) |
| b002 | dev | wikidata | barangay | Cavite | Barangay 2, Carmona | OK-flagged | 85 | Barangay 2 | correct, but warned (unnecessary warning) |
| b003 | dev | wikidata | barangay | Cavite | Barangay 3, Carmona | OK-flagged | 256 | Barangay 3 | correct, but warned (unnecessary warning) |
| b005 | dev | wikidata | barangay | Laguna | Bitin, Bay | OK-flagged | 1183 | Bitin | correct, but warned (unnecessary warning) |
| b006 | dev | wikidata | barangay | Davao | Catalunan Grande, Davao City | OK-flagged | 1378 | Catalunan Grande | correct, but warned (unnecessary warning) |
| b009 | dev | wikidata | barangay | Bulacan | Liciada, Bustos | OK-flagged | 725 | Liciada | correct, but warned (unnecessary warning) |
| b010 | dev | wikidata | barangay | Bulacan | Look 1st, Malolos | OK-flagged | 541 | Look 1st | correct, but warned (unnecessary warning) |
| b012 | dev | wikidata | barangay | Davao | Malagos, Davao City | OK-flagged | 288 | Malagos | correct, but warned (unnecessary warning) |
| b013 | dev | wikidata | barangay | Bulacan | Panducot, Calumpit | OK-flagged | 1321 | Panducot | correct, but warned (unnecessary warning) |
| b015 | dev | wikidata | barangay | Pampanga | San Pedro Cutud, San Fernando | WRONG-flagged | 6061 | San Pedro | typed search: same-name place in another town (6.1 km; town in the input not enforced) |
| b016 | dev | wikidata | barangay | Pampanga | San Roque, Magalang | OK-flagged | 154 | San Roque | correct, but warned (unnecessary warning) |
| b018 | dev | wikidata | barangay | Laguna | Soro-Soro, Biñan | OK-flagged | 290 | Soro-Soro | correct, but warned (unnecessary warning) |
| b019 | dev | wikidata | barangay | Metro Manila | Tabacalera, Pateros | OK-flagged | 33 | Tabacalera | correct, but warned (unnecessary warning) |
| b021 | dev | wikidata | barangay | Cebu | Tominjao, Daanbantayan | OK-flagged | 1355 | Tominjao | correct, but warned (unnecessary warning) |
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
| b054 | dev | wikidata | district/area | Cebu | Badian, Cebu | OK-flagged | 345 | Badian | correct, but warned (unnecessary warning) |
| b055 | dev | wikidata | district/area | Nueva Ecija | Bongabon, Nueva Ecija | OK-flagged | 121 | Bongabon | correct, but warned (unnecessary warning) |
| b056 | dev | wikidata | district/area | Cavite | Kawit, Cavite | OK-flagged | 1274 | Kawit | correct, but warned (unnecessary warning) |
| b057 | dev | wikidata | district/area | Pampanga | Masantol, Pampanga | OK-flagged | 1461 | Masantol | correct, but warned (unnecessary warning) |
| b058 | dev | wikidata | district/area | Cavite | Mendez, Cavite | OK-flagged | 180 | Mendez | correct, but warned (unnecessary warning) |
| b061 | dev | wikidata | district/area | Metro Manila | Quezon City, Metro Manila | OK-flagged | 169 | Quezon City | correct, but warned (unnecessary warning) |
| b062 | dev | wikidata | district/area | Bulacan | San Ildefonso, Bulacan | OK-flagged | 245 | San Ildefonso | correct, but warned (unnecessary warning) |
| b063 | dev | wikidata | district/area | Metro Manila | San Juan, Metro Manila | OK-flagged | 49 | San Juan | correct, but warned (unnecessary warning) |
| b070 | dev | osm | divided highway | Metro Manila | Security Bank / EDSA, Makati | WRONG-flagged | 5688 | Security Bank - Mandaluyong Edsa | share resolver: same-name place in another town (5.7 km; town in the input not enforced) |
| b081 | dev | wikidata | duplicate name | Laguna | San Isidro | CHOICE-MISSING |  |  |  |
| b084 | dev | wikidata | duplicate name | Cebu | Villahermosa | CHOICE-MISSING |  |  |  |
| b085 | dev | osm | fuel | QC | Petron / Dapitan Street, Quezon City | OK-flagged | 1 | Petron | correct, but warned (unnecessary warning) |
| b087 | dev | osm | fuel | Cavite | Petron / Tagaytay-Nasugbu Road, Tagaytay | WRONG-flagged | 11791 | Petron | share resolver: same-name place in another town (11.8 km; town in the input not enforced) |
| b088 | dev | osm | fuel | Pampanga | Phoenix / Jose Abad Santos Avenue, Guagua | CHOICE |  |  | asked to choose although the input names one place |
| b092 | dev | osm | fuel | Metro Manila | Shell / National Road, Muntinlupa | CHOICE |  |  | asked to choose although the input names one place |
| b093 | dev | osm | fuel | Cebu | Total / Cebu North Road, Mandaue | OK-flagged | 2 | Total | correct, but warned (unnecessary warning) |
| b094 | dev | osm | fuel | Laguna | Total / Maharlika Highway, Calamba | OK-flagged | 2 | Total | correct, but warned (unnecessary warning) |
| b107 | dev | wikidata | hospital | Metro Manila | Our Lady of Lourdes Hospital | CHOICE |  |  | asked to choose although the input names one place |
| b123 | dev | osm | independent restaurant | Pampanga | NAV'S / 393 Santo Niño Street, Angeles | CHOICE |  |  | asked to choose although the input names one place |
| b128 | dev | osm | independent restaurant | QC | Tiong Bahru / Eastwood Avenue, Quezon City | CHOICE |  |  | asked to choose although the input names one place |
| b135 | dev | wikidata | mall | QC | fisher mall quezon city | CHOICE |  |  | asked to choose although the input names one place |
| b136 | dev | wikidata | mall | Metro Manila | Forum Robinsons / Mandaluyong | OK-flagged | 256 | Forum Robinsons | correct, but warned (unnecessary warning) |
| b145 | dev | wikidata | mall | QC | robinsons galleria quezon city | OK-flagged | 242 | adidas Robinsons Galleria Quezon | correct, but warned (unnecessary warning) |
| b148 | dev | wikidata | mall | Metro Manila | SM Southmall / Las Piñas | CHOICE-MISSING |  |  |  |
| b153 | dev | osm | motorcycle parking | Metro Manila | Medical Center Manila motorcycle parking | CHOICE-MISSING |  |  |  |
| b154 | dev | osm | motorcycle parking | Metro Manila | Navotas Polytechnic College motorcycle parking | NONE |  |  | no source had a strict name match |
| b155 | dev | osm | motorcycle parking | Metro Manila | Robinsons Place Manila motorcycle parking | CHOICE-MISSING |  |  |  |
| b156 | dev | osm | motorcycle parking | Metro Manila | Robinsons Town Mall Malabon motorcycle parking | CHOICE-MISSING |  |  |  |
| b164 | dev | osm | residential address | Pampanga | 4132 8th Street, Angeles | WRONG-flagged | 1906 | ≈ Angeles Adventist Elementary School, Inc., Angel | fell back to a street/area match (approximate address) |
| b165 | dev | osm | residential address | Laguna | 73 Second Street, San Pablo | WRONG-flagged | 896 | ≈ 711 Rizal Avenue San Pablo City, Rizal ave. Corn | fell back to a street/area match (approximate address) |
| b171 | dev | wikidata | school/university | QC | Colegio de San Lorenzo / Quezon City | CHOICE-MISSING |  |  |  |
| b174 | dev | wikidata | school/university | Cebu | Divino Amore Academy / Talisay | OK-flagged | 14 | Divino Amore Academy | correct, but warned (unnecessary warning) |
| b176 | dev | wikidata | school/university | Cebu | holy rosary seminary | CHOICE |  |  | asked to choose although the input names one place |
| b177 | dev | wikidata | school/university | Cavite | La Belle Montessori School / Silang | OK-flagged | 21 | La Belle Montessori School | correct, but warned (unnecessary warning) |
| b182 | dev | wikidata | school/university | Cavite | Montessori dei San Lorenzo | OK-flagged | 15 | Montessori Dei San Lorenzo Main Building | correct, but warned (unnecessary warning) |
| b185 | dev | wikidata | school/university | Cavite | Polytechnic University of the Philippines, Maragondon | OK-flagged | 76 | Polytechnic University of the Philippines | correct, but warned (unnecessary warning) |
| b186 | dev | wikidata | school/university | Bulacan | Polytechnic University of the Philippines, Pulilan | OK-flagged | 7 | Polytechnic University of the Philippines | correct, but warned (unnecessary warning) |
| b193 | dev | wikidata | school/university | Rizal | Siena College of Taytay / Rizal | WRONG-flagged | 797 | Siena College of Taytay (Official) | share resolver: name matches, 797 m off (tolerance 400 m; source position / entrance vs centroid) |
| b194 | dev | wikidata | school/university | Cavite | Technological University of the Philippines-Cavite Campus | OK-flagged | 29 | Technological University of the Philippines - Cavi | correct, but warned (unnecessary warning) |
| b195 | dev | wikidata | school/university | Metro Manila | Unciano Colleges and General Hospital | WRONG-flagged | 3029 | Unciano Colleges and General Hospital | share resolver: name matches, 3.0 km off (other branch, or source position error) |
| b200 | dev | osm | small business | Laguna | F Salon / National Highway 1, San Pedro | CHOICE |  |  | asked to choose although the input names one place |
| b202 | dev | osm | small business | Cebu | JM Poultry & Livestock Inc. / M. C. Briones Street, Mandaue | CHOICE |  |  | asked to choose although the input names one place |
| b215 | dev | osm | subdivision | Cavite | Orchard Residential Estate Golf and Country Club, Dasmariñas | CHOICE-MISSING |  |  |  |
| b223 | dev | wikidata | tourist | Cebu | Archdiocesan Shrine of Santa Teresa de Avila / Talisay | OK-flagged | 8 | Archdiocesan Shrine of Santa Teresa de Avila | correct, but warned (unnecessary warning) |
| b226 | dev | wikidata | tourist | Metro Manila | Cathedral of Praise | CHOICE |  |  | asked to choose although the input names one place |
| b228 | dev | wikidata | tourist | Cavite | Diocesan Shrine of Our Lady of Solitude of Porta Vaga, San R | OK-flagged | 11 | Diocesan Shrine of Our Lady of Solitude of Porta V | correct, but warned (unnecessary warning) |
| b233 | dev | wikidata | tourist | Cavite | krause park cavite | OK-flagged | 96 | Krause Park Subd. | correct, but warned (unnecessary warning) |
| b234 | dev | wikidata | tourist | Bulacan | Mariano Ponce Museum | OK-flagged | 9 | Mariano Ponce Museum | correct, but warned (unnecessary warning) |
| b238 | dev | wikidata | tourist | Bulacan | Our Lady of Mount Carmel Parish Church | CHOICE-MISSING |  |  |  |
| b241 | dev | wikidata | tourist | Bulacan | Philippine Stadium / Ciudad de Victoria | CHOICE |  |  | asked to choose although the input names one place |
| b242 | dev | wikidata | tourist | Pampanga | Pio Chapel | CHOICE-MISSING |  |  |  |
| b244 | dev | wikidata | tourist | Pampanga | President Diosdado P. Macapagal Library and Museum | NONE |  |  | no source had a strict name match |
| b247 | dev | wikidata | tourist | Laguna | San Pedro Memorial Park | CHOICE |  |  | asked to choose although the input names one place |
| b251 | dev | wikidata | tourist | Rizal | Taytay Church | CHOICE |  |  | asked to choose although the input names one place |
| b252 | dev | wikidata | tourist | Metro Manila | University of Makati Stadium / Taguig | OK-flagged | 2 | University of Makati Stadium | correct, but warned (unnecessary warning) |
| b253 | dev | wikidata | tourist | Metro Manila | UST Museum of Arts and Sciences | OK-flagged | 259 | UST Museum of Arts and Sciences | correct, but warned (unnecessary warning) |
| b254 | dev | osm | walled | Cavite | Lancaster Village 2 - East / Imus | WRONG-flagged | 418 | Lancaster Village 2 - East, Imus Cavite | share resolver: name matches, 418 m off (tolerance 400 m; source position / entrance vs centroid) |
| b256 | dev | osm | walled | Metro Manila | Pleasant Village / Muntinlupa | CHOICE |  |  | asked to choose although the input names one place |
| b257 | dev | osm | walled | Bulacan | Sagiptahanan Village / San Jose Del Monte | WRONG-flagged | 989 | ≈ Aki Chá - San Jose Del Monte, Gaya Gaya 587, San | fell back to a street/area match (approximate address) |

### Inconsistent across repetitions (0)

