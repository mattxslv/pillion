# Destination benchmark: acc5-moto

2026-12-27T10:20:26.901Z · api **new** · net replay · repeat 1 · navcore.js sha256 f6d85afbb86b · git 4db49ac · HTTP {"hits":30,"misses":11,"live":0,"liveFail":0,"missHosts":{"nominatim.openstreetmap.org":4,"photon.komoot.io":4,"valhalla1.openstreetmap.de":3}}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 10 | 5 | 0 | 0 | 4 | 0 | 0 | 1 | 0 | 0 | 0 | 50 | 40 | 0 | – | 66.7 | 0 | – | 6/9 | 140 | 823 | 1669 | 1669 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dev | 6 | 3 | 0 | 0 | 2 | 0 | 0 | 1 | 0 | 0 | 0 | 50 | 33.3 | 0 | – | 100 | 0 | – | 3/5 | 140 | 710 | 1669 | 1669 |
| holdout | 4 | 2 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 50 | 50 | 0 | – | 0 | – | – | 3/4 | 60 | 1086 | 1572 | 1572 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| osm | 5 | 2 | 0 | 0 | 2 | 0 | 0 | 1 | 0 | 0 | 0 | 40 | 40 | 0 | – | 100 | – | – | 2/4 | 425 | 318 | 979 | 979 |
| wikidata | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | 100 | 0 | – | 1/1 | 140 | 1669 | 1669 | 1669 |

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| osm | 4 | 2 | 0 | 0 | 2 | 0 | 0 | 0 | 0 | 0 | 0 | 50 | 50 | 0 | – | 0 | – | – | 3/4 | 60 | 1086 | 1572 | 1572 |

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| mall | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | 100 | 0 | – | 1/1 | 140 | 1669 | 1669 | 1669 |
| motorcycle parking | 6 | 1 | 0 | 0 | 4 | 0 | 0 | 1 | 0 | 0 | 0 | 16.7 | 66.7 | 0 | – | 60 | – | – | 2/5 | 900 | 710 | 1572 | 1572 |
| residential address | 3 | 3 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | – | – | – | 3/3 | 17 | 823 | 1086 | 1086 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Bulacan | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | – | – | – | 1/1 | 60 | 1086 | 1086 | 1086 |
| Cavite | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | – | – | – | 1/1 | 12 | 823 | 823 | 823 |
| Metro Manila | 7 | 2 | 0 | 0 | 4 | 0 | 0 | 1 | 0 | 0 | 0 | 28.6 | 57.1 | 0 | – | 66.7 | 0 | – | 3/6 | 425 | 710 | 1669 | 1669 |
| QC | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | – | – | – | 1/1 | 17 | 318 | 318 | 318 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| b151 | holdout | osm | motorcycle parking | Metro Manila | Bonifacio High Street motorcycle parking | WRONG-silent | 789 | Bonifacio High Street | typed search: different place matched: "Bonifacio High Street" |
| b152 | holdout | osm | motorcycle parking | Metro Manila | FEATI University motorcycle parking | WRONG-silent | 307 | FEATI University | typed search: different place matched: "FEATI University" |
| b153 | dev | osm | motorcycle parking | Metro Manila | Medical Center Manila motorcycle parking | CHOICE-MISSING |  |  |  |
| b155 | dev | osm | motorcycle parking | Metro Manila | Robinsons Place Manila motorcycle parking | WRONG-silent | 298 | Robinsons Place Manila | typed search: name matches, 298 m off (tolerance 150 m; source position / entrance vs centroid) |
| b156 | dev | osm | motorcycle parking | Metro Manila | Robinsons Town Mall Malabon motorcycle parking | WRONG-silent | 442 | Robinsons Town Mall Malabon | typed search: name matches, 442 m off (tolerance 150 m; source position / entrance vs centroid) |

### Inconsistent across repetitions (0)

