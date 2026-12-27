# Destination benchmark: acc5-probe2

2026-12-27T10:18:47.288Z · api **new** · net replay · repeat 1 · navcore.js sha256 478195b8c878 · git 4db49ac · HTTP {"hits":21,"misses":3,"live":0,"liveFail":0,"missHosts":{"nominatim.openstreetmap.org":1,"photon.komoot.io":1,"valhalla1.openstreetmap.de":1}}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 5 | 1 | 1 | 2 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 40 | 0 | 50 | – | 100 | 100 | – | 3/4 | 1030 | 1244 | 2921 | 2921 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dev | 3 | 1 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 33.3 | 0 | 0 | – | 100 | – | – | 2/2 | 11789 | 1244 | 2921 | 2921 |
| holdout | 2 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 50 | 0 | 100 | – | 100 | 100 | – | 1/2 | 1030 | 1639 | 1639 | 1639 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| osm | 2 | 0 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 11789 | 2921 | 2921 | 2921 |
| wikidata | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | 100 | – | – | 1/1 | 111 | 520 | 520 | 520 |

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| osm | 2 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 50 | 0 | 100 | – | 100 | 100 | – | 1/2 | 1030 | 1639 | 1639 | 1639 |

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| divided highway | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 0/0 | – | 2921 | 2921 | 2921 |
| fuel | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 11789 | 1244 | 1244 | 1244 |
| motorcycle parking | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 1030 | 1639 | 1639 | 1639 |
| tourist | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | 100 | – | – | 1/1 | 111 | 520 | 520 | 520 |
| walled | 1 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | 100 | – | 0/1 | – | 141 | 141 | 141 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Bulacan | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | 100 | – | – | 1/1 | 111 | 520 | 520 | 520 |
| Cavite | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 11789 | 1244 | 1244 | 1244 |
| Laguna | 1 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | 100 | – | 0/1 | – | 141 | 141 | 141 |
| Metro Manila | 2 | 0 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 1030 | 2921 | 2921 | 2921 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| b070 | dev | osm | divided highway | Metro Manila | Security Bank / EDSA, Makati | CHOICE |  |  | asked to choose although the input names one place |
| b087 | dev | osm | fuel | Cavite | Petron / Tagaytay-Nasugbu Road, Tagaytay | WRONG-flagged | 11791 | Petron | share resolver: same-name place in another town (11.8 km; town in the input not enforced) |
| b151 | holdout | osm | motorcycle parking | Metro Manila | Bonifacio High Street motorcycle parking | WRONG-flagged | 1034 | One Bonifacio High Street Parking | typed search: name matches, 1.0 km off (other branch, or source position error) |
| b258 | holdout | osm | walled | Laguna | San Agustin Village / Biñan | OK-flagged | 113 | San Agustin Village | correct, but warned (unnecessary warning) |

### Inconsistent across repetitions (0)

