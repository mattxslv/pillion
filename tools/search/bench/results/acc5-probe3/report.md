# Destination benchmark: acc5-probe3

2026-12-27T10:35:42.309Z · api **new** · net replay · repeat 1 · navcore.js sha256 68462f0a8457 · git 4db49ac · HTTP {"hits":23,"misses":3,"live":0,"liveFail":0,"missHosts":{"nominatim.openstreetmap.org":1,"photon.komoot.io":1,"valhalla1.openstreetmap.de":1}}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 6 | 1 | 1 | 1 | 1 | 0 | 1 | 1 | 0 | 0 | 0 | 33.3 | 16.7 | 50 | – | 100 | 100 | – | 3/4 | 705 | 1654 | 2922 | 2922 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dev | 3 | 1 | 0 | 0 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 33.3 | 0 | 0 | – | 100 | – | – | 1/1 | 111 | 774 | 2922 | 2922 |
| holdout | 3 | 0 | 1 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 33.3 | 33.3 | 100 | – | 100 | 100 | – | 2/3 | 1030 | 1654 | 1868 | 1868 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| osm | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 0/0 | – | 2922 | 2922 | 2922 |
| wikidata | 2 | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 50 | 0 | 0 | – | 100 | – | – | 1/1 | 111 | 774 | 774 | 774 |

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| osm | 2 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 50 | 0 | 100 | – | 100 | 100 | – | 1/2 | 1030 | 1654 | 1654 | 1654 |
| wikidata | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | – | – | 100 | – | – | 1/1 | 705 | 1868 | 1868 | 1868 |

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| divided highway | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 0/0 | – | 2922 | 2922 | 2922 |
| mall | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 0/0 | – | 774 | 774 | 774 |
| motorcycle parking | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 1030 | 1654 | 1654 | 1654 |
| school/university | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | – | – | 100 | – | – | 1/1 | 705 | 1868 | 1868 | 1868 |
| tourist | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | 100 | – | – | 1/1 | 111 | 393 | 393 | 393 |
| walled | 1 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | 100 | – | 0/1 | – | 395 | 395 | 395 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Bulacan | 2 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 50 | 50 | 0 | – | 100 | – | – | 2/2 | 705 | 1868 | 1868 | 1868 |
| Laguna | 1 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | 100 | – | 0/1 | – | 395 | 395 | 395 |
| Metro Manila | 3 | 0 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 1030 | 1654 | 2922 | 2922 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| b070 | dev | osm | divided highway | Metro Manila | Security Bank / EDSA, Makati | CHOICE |  |  | asked to choose although the input names one place |
| b148 | dev | wikidata | mall | Metro Manila | SM Southmall / Las Piñas | CHOICE-MISSING |  |  |  |
| b151 | holdout | osm | motorcycle parking | Metro Manila | Bonifacio High Street motorcycle parking | WRONG-flagged | 1034 | One Bonifacio High Street Parking | typed search: name matches, 1.0 km off (other branch, or source position error) |
| b178 | holdout | wikidata | school/university | Bulacan | La Consolacion University Philippines | WRONG-silent | 637 | La Consolacion University Philippines | share resolver: name matches, 637 m off (tolerance 400 m; source position / entrance vs centroid) |
| b258 | holdout | osm | walled | Laguna | San Agustin Village / Biñan | OK-flagged | 113 | San Agustin Village | correct, but warned (unnecessary warning) |

### Inconsistent across repetitions (0)

