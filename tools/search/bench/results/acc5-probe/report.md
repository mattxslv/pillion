# Destination benchmark: acc5-probe

2026-12-27T10:17:54.412Z · api **new** · net replay · repeat 1 · navcore.js sha256 53f1c1f136c7 · git 4db49ac · HTTP {"hits":18,"misses":4,"live":0,"liveFail":0,"missHosts":{"valhalla1.openstreetmap.de":2,"nominatim.openstreetmap.org":1,"photon.komoot.io":1}}

Holdout is scored separately; tune only on dev. `osm` truth is circular for this OSM-based app (search/branch logic only, not position accuracy). `none` = chains with no branch (needs_choice).

### Headline (all cases)

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| all | 6 | 1 | 1 | 1 | 1 | 0 | 1 | 1 | 0 | 0 | 0 | 33.3 | 16.7 | 50 | – | 100 | 100 | – | 2/4 | 11789 | 1061 | 2835 | 2835 |

### Dev vs holdout

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| dev | 4 | 1 | 0 | 1 | 0 | 0 | 1 | 1 | 0 | 0 | 0 | 25 | 0 | 0 | – | 100 | – | – | 2/2 | 11789 | 1287 | 2835 | 2835 |
| holdout | 2 | 0 | 1 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 50 | 50 | 100 | – | 100 | 100 | – | 0/2 | – | 1061 | 1061 | 1061 |

### dev by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| osm | 2 | 0 | 0 | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 11789 | 2835 | 2835 | 2835 |
| wikidata | 2 | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 50 | 0 | 0 | – | 100 | – | – | 1/1 | 111 | 779 | 779 | 779 |

### holdout by truth source

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| osm | 2 | 0 | 1 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 50 | 50 | 100 | – | 100 | 100 | – | 0/2 | – | 1061 | 1061 | 1061 |

### By category

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| divided highway | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 0/0 | – | 2835 | 2835 | 2835 |
| fuel | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 11789 | 1287 | 1287 | 1287 |
| mall | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | – | – | – | – | – | 0/0 | – | 779 | 779 | 779 |
| motorcycle parking | 1 | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | – | – | 100 | – | – | 0/1 | – | 1061 | 1061 | 1061 |
| tourist | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | 100 | – | – | 1/1 | 111 | 538 | 538 | 538 |
| walled | 1 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | 100 | – | 0/1 | – | 142 | 142 | 142 |

### By region

| group | n | OK | OK flag | WRONG flag | **WRONG silent** | NONE | choice (unneeded) | **choice missing truth** | choice OK | single+flag | single silent | correct % | silent-wrong % | unneeded warn % | needs_choice % | identity % | inside polygon % | consistent % | routed | endpoint med m | p50 ms | p90 ms | p95 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Bulacan | 1 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 0 | – | 100 | – | – | 1/1 | 111 | 538 | 538 | 538 |
| Cavite | 1 | 0 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | – | – | 100 | – | – | 1/1 | 11789 | 1287 | 1287 | 1287 |
| Laguna | 1 | 0 | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100 | 0 | 100 | – | – | 100 | – | 0/1 | – | 142 | 142 | 142 |
| Metro Manila | 3 | 0 | 0 | 0 | 1 | 0 | 1 | 1 | 0 | 0 | 0 | 0 | 33.3 | – | – | 100 | – | – | 0/1 | – | 1061 | 2835 | 2835 |

### Failures (first attempt; anything other than OK / CHOICE-OK)

| id | split | src | category | region | input | verdict | dist m | found | cause (auto hint) |
|---|---|---|---|---|---|---|---|---|---|
| b070 | dev | osm | divided highway | Metro Manila | Security Bank / EDSA, Makati | CHOICE |  |  | asked to choose although the input names one place |
| b087 | dev | osm | fuel | Cavite | Petron / Tagaytay-Nasugbu Road, Tagaytay | WRONG-flagged | 11791 | Petron | share resolver: same-name place in another town (11.8 km; town in the input not enforced) |
| b148 | dev | wikidata | mall | Metro Manila | SM Southmall / Las Piñas | CHOICE-MISSING |  |  |  |
| b151 | holdout | osm | motorcycle parking | Metro Manila | Bonifacio High Street motorcycle parking | WRONG-silent | 1034 | One Bonifacio High Street Parking | typed search: name matches, 1.0 km off (other branch, or source position error) |
| b258 | holdout | osm | walled | Laguna | San Agustin Village / Biñan | OK-flagged | 113 | San Agustin Village | correct, but warned (unnecessary warning) |

### Inconsistent across repetitions (0)

