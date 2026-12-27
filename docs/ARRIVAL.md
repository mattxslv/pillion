# Arrival: where the motorcycle actually stops

Code: `navcore/src/commonMain/.../route/Arrival.kt` (pure logic, tested in `commonTest/ArrivalTest.kt`),
Valhalla request / `/locate` in `jsMain/.../js/Online.kt` (`routes`, `locateEdge`, `checkArrival`), dash warning in
`PhoneNav.warnSnap`, JSON bridge for harnesses `jsMain/.../js/ArrivalJs.kt`. Harnesses: `tools/route/`.
Contract: the `arrival` object of `docs/DESTINATION_MODEL.md`.

## Ranking (`Arrival.plan`)

Input: place point, optional property outline, optional mapped features (`ArrivalFeature(lat, lon, type, tags, label,
id, road)`, type `entrance | parking_entrance | parking | gate | service_road_end | driveway`, raw OSM tags), optional
personal arrival, optional rider pin. Features count when inside the outline or ≤ 40 m from it (no outline: ≤ 80 m from
the place, confidence × 0.9).

| rank | type | from | base confidence |
|---|---|---|---|
| 0 | `manual` | the rider's own pin for this request (`setArrival`): an explicit choice overrides the rest | 0.9 |
| 1 | `personal` | personal verified arrival (unverified: 0.75) | 0.95 |
| 2 | `moto_parking_entrance` | `amenity=motorcycle_parking`, parking with `motorcycle=yes/designated/permissive` | 0.85 |
| 2 | `parking_entrance` | `amenity=parking_entrance` (0.8), other `amenity=parking` area / node (0.7) | 0.8 / 0.7 |
| 3 | `vehicle_entrance` | passable gate with allowing access tags, `barrier=entrance`, entrance with vehicle tags | 0.75 |
| 4 | `driveway` | a drivable way (service / driveway / street) crossing the outline, at the crossing | 0.65 |
| 5 | `roadside` | road beside a pedestrian main entrance (0.65), else beside the place (0.6; centre of a property > 20 000 m²: 0.45) | |

Ties: mapped entrance before a parking area centre, then distance to the place point, then id (deterministic,
independent of input order and of the rider's position).

Rejected (with the reason kept in `ArrivalPlan.rejected`): the most specific of `motorcycle > motor_vehicle > vehicle >
access` = `no/private/delivery/permit/agricultural/forestry/emergency/military/staff`; foot-only ways
(`highway=footway/path/pedestrian/steps/cycleway/...` without a vehicle tag, `access=no`+`foot=yes`);
`service=emergency_access/loading/delivery`; `entrance=service/emergency/exit/staircase/fire_exit`; labels saying
delivery / loading / receiving / staff / employees / emergency / exit only; barriers that block motorcycles (bollard,
turnstile, chain, jersey barrier, ...) unless `motorcycle=yes`; any other barrier (gate, lift gate, swing gate, toll booth,
height restrictor) without access tags (`barrier=entrance` is a gap and passes).

## Valhalla server and options (verified 2026-12-27)

Server: `https://valhalla1.openstreetmap.de/` (FOSSGIS), `/status`: `version 3.9.3-478164b`, tiles modified
1798324238 (2026-12-26), actions route, locate, sources_to_targets, optimized_route, isochrone, trace_route,
trace_attributes, height, transit_available, expansion, centroid, status, tile. Probe: `tools/route/valhalla_probe.js`
(35 requests) plus targeted `/locate` checks at a bridge, tunnel and ramp of EDSA found with `trace_attributes`.

| option | verified effect |
|---|---|
| `display_lat/lon` | **works**: same input point, display point east -> `side_of_street` right (maneuver 5), west -> left (6) |
| `preferred_side` | **works**: `opposite` changed the route (2.86 -> 3.69 km, arrival left); with a display point on the far side `same` made a 3.74 km route arriving on the right instead of 2.81 km arriving on the left. Invalid values are silently ignored (no 400) |
| `search_filter.exclude_bridge` | **works**: point beside the EDSA bridge at 14.6125,121.0542: plain -> bridge edge 9.4 m; filter -> EDSA at grade 10 m |
| `search_filter.exclude_tunnel` | **works**: EDSA tunnel 14.6200,121.0508: plain -> tunnel 3.5 m; filter -> primary at grade 14 m. In the benchmark SEC Silang moved off an underground parking aisle |
| `search_filter.exclude_ramp` | **works**: ramp point 14.5964,121.0594: plain -> ramp 0 m; filter -> EDSA 4.7 m (alone it may pick a bridge: always sent with the other two) |
| `search_filter.min_road_class` | works (`primary` moved the end to EDSA); `max_road_class` accepted, no visible change at the test point; bogus class silently ignored |
| `search_filter.exclude_closures` | accepted, no visible change (no closure there) |
| `radius` | works but harmful: 100 m let Valhalla choose any edge within 100 m by cost (route changed). Not used |
| `node_snap_tolerance` | works (30 m moved the end 8 m to a node). Not used |
| `street_side_tolerance`, `street_side_max_distance`, `minimum_reachability`, `rank_candidates`, `heading` on the destination | accepted, no visible change at the test point |
| `type` (`break/through/bogus`) on the destination | accepted, no effect on the last location (it matters for via points: `through` already used for shared stops) |
| unknown keys | ignored (HTTP 200) |
| `/locate` (`verbose`) | **works**: per candidate edge `distance`, `correlated_lat/lon`, `side_of_street`, `edge_info.names`, `edge.classification` (classification, use, link, surface), per-mode `edge.access` (incl. `motorcycle`), `bridge`, `tunnel`, `toll`, `destination_only`, `access_restriction` |

Motorcycle costing (unchanged): `use_highways 0.3, use_tolls 0`. QC -> Malolos: motorcycle route 36.9 km with 0 toll /
0 highway maneuvers, auto 36.7 km over NLEX (4 toll, 3 highway maneuvers); `use_highways 0` gives 37.1 km, also 0. So
`use_tolls 0` is what keeps the NMAX (155 cc, below the 400 cc expressway limit) off the expressways; Valhalla's
motorcycle costing does not ban motorways by itself. `Arrival.check` additionally flags a route that ends on a
motorway / motorway-or-trunk ramp or on a road `/locate` reports as closed to motorcycles.

What the app sends now: roadside arrivals add `display_lat/lon` (= the place) and
`search_filter {exclude_tunnel, exclude_bridge, exclude_ramp}`; entrances / parking / personal / manual points are sent
plain. If the server answers HTTP 400 the old plain request is retried. `preferred_side:"same"` is available
(`Online.preferSameSide`) but **off**: on 20 benchmark shops it changed the arrival side once (left arrivals 2 -> 1) for
0 km median / 1.0 km max extra, too little measured gain for possible detours.

## Route check (`Arrival.check`, `Online.checkArrival`, `PhoneNav.warnSnap`)

Snap is measured from the **selected arrival point** (not the centre of a property). One extra `/locate` request per new
destination (not on reroutes) gives the edge the route ended on.

| snap | tier | effect |
|---|---|---|
| < 25 m | OK | no warning |
| 25-75 m | INSPECT | confidence × 0.8, logged |
| 75-150 m | CONFIRM | confidence ≤ 0.45, reason `snap_far`, needs confirmation, dash "Destination N m off the road: check the pin" |
| ≥ 150 m | MANUAL | confidence ≤ 0.2, reason `snap_far`, needs confirmation, dash "…: set the arrival on the iPhone" |

Edge rules: road closed to motorcycles or motorway / expressway ramp -> CONFIRM, needs confirmation
(`arrival_uncertain`); roadside arrival on a bridge / flyover / tunnel -> INSPECT, confidence ≤ 0.4; U-turn ≤ 300 m before
the end (far carriageway of a divided road) -> INSPECT, × 0.75; destination on the left × 0.95; roadside arrival on a
destination-only service road / driveway / parking aisle × 0.9 only (Valhalla marks 8/8 driveways and 5/5 parking aisles
in the set destination-only; as a warning it fired on 11 of 50 well-snapped shops).

## Measurements (`tools/route/arrival_eval.js`, 2026-12-27, rider in Quezon City, 312 Valhalla requests, cached)

Inputs: 50 share-link destinations as the app resolves them (`tools/route/resolve_shares.js`: real navcore.js, offline
pack, Nominatim, Photon; Google's pin only kept as oracle) and 25 big Metro Manila properties from the OSM extract
(`tools/route/osm_properties.py`: 274 malls / hospitals / universities / colleges / retail ≥ 20 000 m², 273 with features;
the 25 = round-robin over kinds, largest first, with at least one vehicle-relevant feature), routed to the property
centre (old) and to `Arrival.plan`'s choice (new).

| set | | snap median / p75 / p90 / max | ≥ 25 m | ≥ 75 m | ≥ 150 m | tiers | ends on bridge/tunnel |
|---|---|---|---|---|---|---|---|
| 50 shares | old (plain point) | 9 / 15 / 22 / 64 m | 3 | 0 | 0 | OK 45, INSPECT 5 | 1 (underground parking aisle) |
| 50 shares | new (display point + filter) | 9 / 15 / 22 / 64 m | 3 | 0 | 0 | OK 46, INSPECT 4 | 0 |
| 25 properties | old (centre) | 30 / 46 / 86 / 98 m | 13 | 3 | 0 | OK 11, INSPECT 11, CONFIRM 3 | 1 (TriNoma tunnel road) |
| 25 properties | new (arrival) | 4 / 7 / 16 / 40 m | 1 | 0 | 0 | OK 21, INSPECT 4 | 0 |

Properties, new arrivals: 11 motorcycle parking, 11 parking entrance, 3 vehicle entrance; the route ends inside the
outline 22/25 (old 25/25; entrances sit on the boundary, so some routes stop just outside); enters within 30 m of an
accepted feature 15/25 (old 19/25); enters near a rejected feature only (≤ 30 m, no accepted one ≤ 30 m) 4/25 (old 3/25:
Valhalla's own access handling decides the path, the arrival only picks the target); U-turn ≤ 300 m before the end 3
(old 1, turning into a gate from the far carriageway); total route km 328.7 vs 327.5. Most common rejections in the 25:
access=private 342, foot only 148, access=no 72, gate without access tags 44, bollard 20, lift gate without access 16,
motor_vehicle=no 16, entrance=exit 13.

Calibration: shop destinations (point already at the business) snap p90 22 m, so 25 m keeps ~90 % OK; no chosen arrival
of either set exceeded 64 m, while property centres reach 86-98 m: 75 m separates "centre of a big property" from
normal snaps, and 150 m (never reached here; the old 250 m warning never fired either) stays the manual-review limit.
The tiers were kept at the brief's 25 / 75 / 150 m.

## Hook for the destination pipeline (confidence agent's ArrivalPlanner)

```kotlin
val plan = Arrival.plan(ArrivalInput(place = LatLng(c.lat, c.lon), placeName = c.name, street = c.street,
    property = rings /* outer rings, may be empty */, features = landmarkPackEntrances.map { ArrivalFeature(...) },
    personal = personalArrivalOrNull, manual = riderSetArrivalOrNull))
Online.routes(from, plan.chosen.point, heading, 2, arrival = plan.chosen) { routes, msg ->
    Online.checkArrival(routes[0], plan.chosen) { chk ->
        // destinationInfo().arrival = JSON.parse(Arrival.toJson(plan, chk, routes[0].snapM))
        // chk.reasons -> destinationInfo().reasons ; chk.needsConfirmation -> NEEDS_CONFIRMATION ;
        // chk.confidence -> confidence.arrival
    }
}
```

## Unverified / limits

- Nothing was ridden; whether the chosen entrances are open, signed, or usable on the real bike is unknown.
- OSM entrance data is only as good as the mapping; many mall gates have no access tags and are rejected by rule.
- `preferred_side`, `display_lat/lon` were verified at single test points; the side Valhalla reports was not checked
  against reality.
- The PH 400 cc expressway rule is enforced only through `use_tolls 0` and OSM access tags in Valhalla's data.
