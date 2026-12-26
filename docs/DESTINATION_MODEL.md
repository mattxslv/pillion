# Destination model (contract between the search, verification, arrival, lifecycle and UI layers)

Status: v1 contract, written 2026-12-27 before the accuracy rework. Every layer codes against this; change it
only together with all its users. The JSON below is what `PhoneNav.destinationInfo()` (navcore.js) returns and
what the iPhone app (Swift) reads.

## Pipeline

```
share / typed query
  -> [lifecycle]   PendingRequest {id, text, receivedAt, source}  (App Group queue, Swift)
  -> [parse]       MapLinks / PhAddress  -> Query {name, address parts, admin hints, point?}
  -> [candidates]  personal DB, offline nationwide index, landmark pack, Nominatim, Photon (async, per reqId)
  -> [verify]      PositionCheck (landmark polygons, admin point-in-polygon, suspicious coords)
  -> [classify]    Confidence -> VERIFIED | NEEDS_CONFIRMATION | UNRESOLVED (+ reasons)
  -> [arrival]     Arrival (entrance / parking / driveway / roadside / manual) -> Valhalla route
  -> [confirm]     iPhone confirmation map; nothing routes to a NEEDS_CONFIRMATION destination until the
                   rider confirms (dash shows "Check destination on iPhone")
```

## destinationInfo() JSON

```jsonc
{
  "reqId": "uuid",                 // id of the request this state belongs to; older reqIds never overwrite newer
  "state": "idle|resolving|needs_choice|needs_confirmation|confirmed|navigating|unresolved|error",
  "error": null | { "code": "<ErrorCode>", "message": "rider-facing text" },
  "query": { "raw": "...", "name": "SM City Dasmariñas", "address": "...", "admin": ["Dasmariñas","Cavite"] },
  "classification": "VERIFIED|NEEDS_CONFIRMATION|UNRESOLVED",
  "kind": "business|landmark|area|address|street|coordinate|personal",
  "reasons": [ { "code": "branch_conflict|position_conflict|outside_admin|admin_centroid|no_geometry|area_result|approximate_address|unmatched_words|snap_far|arrival_uncertain|single_source|stale", "text": "plain-language explanation" } ],
  "confidence": {                  // each 0..1, or null when there is no evidence (null is never treated as high)
    "identity": 0.9, "branch": 0.4, "position": 0.7, "address": null, "admin": 1.0,
    "independentSources": 2, "arrival": 0.6
  },
  "candidates": [ {
    "id": "c1", "name": "SM City Dasmariñas", "branch": "Dasmariñas", "building": null,
    "street": "Governor's Drive", "barangay": "Sampaloc I", "city": "Dasmariñas", "province": "Cavite",
    "lat": 14.30, "lon": 120.95, "kind": "business",
    "distanceKm": 21.4,             // from the rider, null without a fix
    "sources": [ { "src": "overture|osm|nominatim|photon|wikidata|personal", "id": "...", "lat": 0, "lon": 0,
                   "upstream": "meta|foursquare|microsoft|alltheplaces|osm" } ],
    "property": { "osm": "relation/8646163", "inside": true, "distanceM": 0 } | null,
    "alternatives": [ { "src": "...", "lat": 0, "lon": 0, "distanceM": 3600, "why": "Overture puts it 3.6 km from the mall outline" } ],
    "classification": "VERIFIED|NEEDS_CONFIRMATION|UNRESOLVED"
  } ],
  "selected": "c1" | null,
  "arrival": null | { "lat": 0, "lon": 0,
    "type": "personal|moto_parking_entrance|parking_entrance|vehicle_entrance|driveway|roadside|manual|place",
    "description": "Parking entrance on Governor's Drive", "snapM": 12, "confidence": 0.8,
    "entrances": [ { "id": "e1", "lat": 0, "lon": 0, "type": "...", "label": "...", "access": "yes" } ] },
  "route": null | { "km": 21.4, "min": 38 },
  "personal": null | { "id": "p1", "verifiedAt": "2026-12-27" }
}
```

`ErrorCode`: `missing_info` (the share had no usable name, address or point), `not_found`, `gps_unavailable`
(the destination is known but there is no position to route from), `location_denied`, `network_unavailable`,
`initializing` (offline index not ready yet; the request stays queued), `ambiguous` (several branches, choice
needed), `unverified`, `routing_failed`. The generic "no location" text is never used.

## JS API (PhoneNav, @JsExport) used by the app

| call | effect |
|---|---|
| `submitRequest(reqId, text, lat, lon, accuracyM, source)` | start resolving; lat/lon may be NaN (search works without a fix) |
| `destinationInfo()` | the JSON above |
| `chooseCandidate(reqId, candidateId)` | rider picked a branch/result |
| `setManualPin(reqId, lat, lon)` | rider placed/moved the pin -> kind `personal`/`manual`, re-run arrival |
| `chooseEntrance(reqId, entranceId)` / `setArrival(reqId, lat, lon)` | arrival point |
| `confirmDestination(reqId, lat, lon)` | rider confirmed; route now (from lat/lon, or wait for a fix: state stays `confirmed` with error `gps_unavailable` until a fix arrives) |
| `cancelDestination(reqId)` | back to idle |
| `setPersonalPlaces(json)` / `personalPlaces()` | personal verified DB (stored by Swift, outside the map/POI packs) |
| `overviewFrame(nowMs, w, h)` and `confirmFrame(nowMs, w, h, centerLat, centerLon, zoom)` | phone-resolution map ops for the confirmation screen |

## Rules

- A request is idempotent by `reqId`; identical text + identical conditions give identical results (stable
  sort keys, no dependence on network answer order — wait for all sources or their deadlines).
- A network failure is never cached as "not found".
- Proximity may ORDER candidates; it never picks a branch when the query does not name one.
- A better GPS fix never changes a destination the rider selected.
- Sources sharing an upstream (Nominatim, Photon, offline OSM = osm; Overture-Foursquare and Foursquare) count once.
