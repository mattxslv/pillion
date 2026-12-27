# Destination confirmation screen (iPhone)

Status: 2026-12-27, branch `acc/ui`. Swift is compiled only on GitHub CI; nothing here has run on an iPhone yet.
Contract: [DESTINATION_MODEL.md](DESTINATION_MODEL.md). Older overview: [PHONE_SCRIPT.md](PHONE_SCRIPT.md).

The screen opens on its own (full screen) when the app is open and `destinationInfo().state` is `needs_choice`,
`needs_confirmation`, `unresolved` or `error` (once per request and state), from the home card ("Check
destination"), or with the old script when the route choice is shown (`state: choosing`). It answers "is this
the place?" on our own OpenStreetMap map at phone size. No MapKit, no tile servers.

## What the rider sees and can do

- **Map** (top ~55 %): pinch to zoom, drag to pan, zoom +/− and "back to the destination" buttons. The red pin is
  the chosen destination; grey numbered circles are the other results (the same numbers as the list); orange "?"
  markers are where another credible source puts the same place, joined to the pin by a dashed line and labelled
  with the source; the building / site outline is drawn in blue; the arrival point is a green circle ("P" for
  parking) and entrances are numbered squares (the chosen one green); the final part of the route is the blue line,
  dotted from its end to the arrival point; the rider is the blue dot; roads carry their names.
- **Tap** a numbered marker: choose that result (`chooseCandidate`). Tap an entrance: `chooseEntrance`. Tap an
  orange marker: explanation + "Use this position instead" (`setManualPin` at that point).
- **Touch and hold** anywhere, drag, let go: a pin goes there (`setManualPin`). **Move pin** mode: a fixed crosshair
  pin, the map moves under it, "Set pin here".
- **Verification banner** (pill on the map + a block with the reasons in plain words): "Verified destination",
  "Check destination", "Multiple branches found", "Approximate location", "Exact location unavailable". The
  script's `reasons[].text` are shown as they are; a fallback sentence covers a reason without text.
- **Details**: full branch name ("name – branch" when the branch is not in the name), building/mall, street,
  barangay, city, province, distance (when known), route km/min, sources with upstream ("OpenStreetMap ·
  Overture (Meta)"), verification state per result, "inside the mapped building outline", "Your verified place".
  When sources disagree: both markers stay on the map and each `alternatives[].why` is shown with its distance.
- **Actions**: Start navigation (`confirmDestination`; disabled while nothing usable is selected), Choose another
  result (bottom sheet: half height on iOS 16+, full sheet on iOS 15), Change entrance (when > 1 entrance), Move
  pin, Save verified destination / Edit saved place, Change destination (`cancelDestination`, the name goes back in
  the search field), Cancel trip, Close (leaves the request pending).
- **Errors**: one display per contract `ErrorCode`, with the script's `error.message` and an action:

| code | title | action |
|---|---|---|
| `missing_info` | Nothing to search for | Type a destination |
| `not_found` | Place not found | Search again · Place a pin |
| `gps_unavailable` | Waiting for GPS (spinner) | none (starts by itself) |
| `location_denied` | Location access is off | Open Settings |
| `network_unavailable` | No internet connection | Try again (a new request with the same text via `NativeNavSession.enqueueRequest`) · Place a pin |
| `initializing` | Getting the offline places ready (spinner) | none (queued) |
| `ambiguous` | Several places match | Choose the branch |
| `unverified` | Couldn't verify this place | Move pin |
| `routing_failed` | No route to this point | Change entrance · Move pin · Try again |

## Files

| file | what |
|---|---|
| `iosApp/iosApp/NativeNav/DestinationConfirmView.swift` | the screen, candidate list sheet, error card |
| `iosApp/iosApp/NativeNav/ConfirmMapView.swift` | `MapCamera` (projection), UIKit map view with gestures |
| `iosApp/iosApp/NativeNav/DestinationController.swift` | state, polling, actions + fallbacks, render throttling |
| `iosApp/iosApp/NativeNav/DestinationModel.swift` | lenient decoding of `destinationInfo()` (contract and older form) |
| `iosApp/iosApp/NativeNav/PersonalPlacesStore.swift`, `PersonalPlacesView.swift` | personal verified destinations |
| `iosApp/iosApp/NativeNav/DemoDestinations.swift` | DEBUG sample destinations |
| `iosApp/iosApp/NativeNav/ScriptEngine.swift` | `has`, `callIfPresent`, `renderConfirm`, `setPersonalPlaces`, demo hook |
| `navcore/src/jsMain/kotlin/app/pillion/nav/js/ConfirmMap.kt` | the phone map painter (JS) |
| `PhoneNav.kt` | a few-line delegating hook: `confirmFrame`, `confirmDark` (marked `[ui agent]`) |
| `tools/phonejs/confirm_render.js`, `confirm_samples.json` | render confirmFrame to PNG on a PC |
| `tools/dashemu/confirm_screens.sh` | simulator screenshots (CI, advisory) |

## JS functions the app calls

All through `ScriptEngine.has(name)` first; a missing function falls back as listed (older navcore.js).

| function | when | fallback when missing |
|---|---|---|
| `destinationInfo()` | ~1/s while the home or confirm screen shows | (always existed; the older JSON is understood) |
| `confirmFrame(nowMs, w, h, centerLat, centerLon, zoom)` | map pictures | `overviewFrame(nowMs, w, h)`, static, no gestures |
| `confirmDark` (property) | before each picture | ignored |
| `chooseCandidate(reqId, id)` | tap marker / list | `navigateToPlace(name, lat, lon, ...)` |
| `setManualPin(reqId, lat, lon)` | long press, Move pin, orange marker | `navigateToPlace("<name>", lat, lon, ...)` |
| `chooseEntrance(reqId, id)` | entrance tap / dialog | `setArrival(reqId, lat, lon)`, else a message |
| `confirmDestination(reqId, lat, lon)` | Start navigation (rider position or NaN) | `command("start")` |
| `cancelDestination(reqId)` | Change destination / Cancel trip / Not this | `command("stop")` |
| (Swift) `NativeNavSession.enqueueRequest(text, source:)` | Try again | the lifecycle queue calls `submitRequest` or the older flow |
| `command("start")` | Start route (state `confirmed` with a route on the dash) | same |
| `setPersonalPlaces(json)` | every script load + every change | skipped |
| `navcore.app.pillion.nav.js.confirmSetDemoInfo(json)` | DEBUG demo only | skipped |

### confirmFrame details (ConfirmMap.kt)

- Projection: Web Mercator, fractional `zoom`, 256-px tiles in logical px, centre in the middle of the canvas
  (`MapCamera` in Swift uses the same formula; NaN centre = "centre on the destination", the frame reports the one
  it used). The app clamps zoom to 12–19.5.
- Returns JSON: `{ok:1, loading:0|1, data:"offline"|"dash"|"none", zoom, lat, lon, ms, hits:[{k:"cand"|"ent"|"alt"|"arrival", id, x, y}]}`
  (`hits` in picture px, for taps; `alt` ids are indexes into the selected candidate's `alternatives`). `loading:1`
  = map cells still being read; the app asks again after 150 ms.
- Data: the offline map pack cells around the view centre (3 x 3 cells, 5 x 5 below zoom 15), read in slices of
  ~35 ms per call with the network assembly, the per-network caches and the first drawing each in a call of their
  own; when the pack does not cover the view, the network the dash is using; else a "No map here yet" card.
- It reads the destination from `destinationInfo()` itself (so it draws whatever the contract JSON says), plus the
  route being offered / ridden (`preview[previewSel]` or the active route) and the rider position from PhoneNav.

### JSON: what the merged navcore.js emits (checked 2026-12-27, wave 2)

Real samples: `node tools/phonejs/dest_samples.js <out>` (fake network of `tools/search/share_flow_test.js`) dumps
chain → `needs_choice` (+ error `ambiguous`), branch named, area (`kind: area`, `area_result` + `admin_centroid`),
sources disagreeing (`needs_choice` + `position_conflict`, each candidate with the other as `alternatives`),
chosen, manual pin (`selected: "pin"`, `kind: personal`, arrival `manual`), verified (`confirmed`), single source,
not found (`unresolved` + `not_found`), no network (`error` + `network_unavailable`, `classification: null`),
personal (`kind: personal`, `personal: {id, verifiedAt}`, arrival `personal`), missing info.
`DestinationModel.swift` decodes all of them; the extra fields navcore adds are used: `candidates[].category`,
`candidates[].reasons` (shown per result in the list), `confidence.freshness` (ignored). Error messages arrive in
lower case ("couldn't find …") and are shown with a capital first letter.

- State `confirmed` + `route` present = the route choice is on the dash: the button becomes **Start route**
  (`command("start")`, same as Go on the bike); `confirmed` without route = routing in progress.
- `candidates[].property` is `{osm, inside, distanceM}` (PositionCheck's PropertyRef). The **outline is looked
  up in the landmark pack by that OSM ref** inside ConfirmMap (`LandmarkPack.index(...)`, `Landmark.ref`,
  `Landmark.rings`, outer rings), so no contract change is needed. Optional, if the confidence agent prefers to send
  it: `candidates[].property.outline: [[lat, lon], ...]` (outer ring) or `property.rings: [[[lat, lon], ...], ...]`
  — ConfirmMap draws those first. Without the pack and without an outline, the smallest OSM building / site polygon
  of the loaded map under the point is drawn dashed (only when `property` is present).
- `_demoRoute: [[lat, lon], ...]`: only in the DEBUG demo JSON (stands in for the route line).
- Older scripts: `label`, `how`, `verified`, `km`, `min`, `routes` (navcore still emits them).

### Personal places JSON (`setPersonalPlaces`)

The same format as navcore's `PersonalPlace` (`search/PersonalPlaces.kt`): Swift writes what JS reads. File:
Application Support/personal/places.json.

```json
[{"id":"UUID","name":"Office","aliases":["Work"],"lat":14.6567,"lon":121.0302,
  "arrival":{"lat":14.6564,"lon":121.0295,"note":"Gate on South Road"},
  "verifiedAt":"2026-12-27","address":"North Avenue, Quezon City","category":"office",
  "motoEntrance":{"lat":14.6576,"lon":121.0306,"note":"basement ramp"},
  "pickup":{"lat":14.6565,"lon":121.0301,"note":""},"notes":"..."}]
```

navcore reads `id, name, aliases, lat, lon, arrival{lat,lon}, verifiedAt, address, category`; `motoEntrance`,
`pickup`, `notes` and the points' `note` are app-only (ignored by the script). What the script receives has
`arrival` = the arrival point, else the motorcycle parking entrance. Optional keys are omitted when not set;
decoding is lenient. Stored outside the maps folder, so map / places pack updates and "Delete map" never touch it;
nothing is learned automatically from GPS stops.

## Request status on the home screen (NativeNavSession, lifecycle agent)

- `pendingRequests` / `requestPhase`: "Destination saved — waiting for the map or a connection" (with Retry =
  `drainRequests(force: true)`) or "Looking up your destination…".
- The destination card says **"Saved — open to confirm"** (`needs_confirmation`) / "Saved — open to choose the
  branch" (`needs_choice`); the check screen opens by itself once per request and state while the app is open.
- `requestError` (code, Swift message, script detail): its own card with an icon per code and the matching action
  (Open Settings, Try again, Open the map), dismissable; not repeated when the destination card already shows the
  same request's error. `locationNote`: a standing note with Open Settings.
- "Try again" on the check screen goes through `enqueueRequest` (the durable queue), not straight to the script.

## Attribution

- Settings › About › **Data licences and credits** (`DataLicencesView.swift`): OSM (ODbL, copyright link, fix the
  map), Overture with every per-source line and the full Foursquare NOTICE, Wikidata (CC0), boundaries (NAMRIA and
  PSA via OCHA COD-AB, CC BY 3.0 IGO; PSGC), Valhalla/FOSSGIS, Nominatim (OSMF), Photon (komoot), Overpass, Esri
  (satellite only), licence links.
- Confirmation map: "© OpenStreetMap contributors" drawn in its bottom-right corner (ConfirmMap) and the text under
  the details. Suggestions list: `placesAttribution`, or a fixed "Places © Overture Maps Foundation · Search ©
  OpenStreetMap contributors (Nominatim, Photon)" when the script gives none.
- **Dash (proposal, not implemented: needs PhoneNav + NativeNavSession, other owners).** Least intrusive: the
  existing toast for the first 5 s after each dash connection. Exact hook:
  1. `PhoneNav.kt`: `fun showCredit() { renderer?.showToast("© OpenStreetMap contributors", 5000, DashRenderer.ToastKind.INFO) }`
     (if Esri tiles are on: "© OpenStreetMap · Imagery © Esri").
  2. `NativeNavSession.sessionLoop`, right after `try handshake()` succeeds:
     `engine.queue.async { self.engine.callIfPresent("showCredit", []) }` (`callIfPresent` exists in ScriptEngine
     and is a no-op with older scripts).
  OSMF's guideline accepts a credit shown at start that fades after ~5 s. Alternative: a permanent 8-px corner text
  next to the existing "© Esri" in `DashRenderer` (~l.1519).

## Performance (the engine queue is shared with the dash)

- Pictures only while the screen is on screen and the app is active (not in the background, not locked); one in
  flight, newer requests coalesced; at least 100 ms apart (≤ 10/s) and at least 2.5 x the last picture's cost apart;
  during a gesture the last picture is moved / scaled (Core Animation transform), and replaced by the next one.
- Size: the view in points x min(screen scale, 2), capped at 2.2 Mpx (390 x 560 pt → 780 x 1120 px).
- Measured on the PC with the real merged samples (`node --jitless`, closer to the phone's JIT-less
  JavaScriptCore; the phone is slower still): script part of a picture 3–18 ms (5 000–29 000 draw numbers); with
  JIT 0.6–7.8 ms. Reading a new area: 400–680 ms in total spread over 8–12 calls, longest single call 79–176 ms (the
  9-cell network assembly with buildings, the same kind of cost the dash pays per area). Zoomed out (< 15) the map
  reads 5 x 5 cells **roads only** (with buildings it was a 250 ms call even with JIT). CoreGraphics rasterising at 2x
  is not measured. The app logs `SLOW confirm map` above 150 ms and shows the last picture's timings in Settings ›
  Advanced. **Phone numbers are not measured.**
- Each picture uses its own map data (a second, small offline network around the destination); the dash's camera and
  data are untouched.

## DEBUG demo and screenshots

- App: launch argument `-WaypointDemoConfirm [conflict|branches|sources|area|verified|error|notfound]` (DEBUG builds) shows the screen with
  a sample destination on the bundled script (no ride, no network). In the simulator the map is the bundled road
  fixture (no offline pack), so it shows roads only.
- CI: the `sim-e2e` job runs `tools/dashemu/confirm_screens.sh` after the end-to-end test (advisory,
  `continue-on-error`) and uploads `confirm-screen-shots` (light/dark PNGs).
- PC: `node tools/phonejs/confirm_render.js phonejs tools/phonejs/confirm_samples.json <out> --pack <dir>` renders
  the map pictures with real offline-pack cells (range requests on the `mapdata` branch, cached) in headless
  Edge/Chrome. The sample names are invented; the building outline is OSM way 5131460; the route lines are
  hand-drawn.

## MapLibre Native + local PMTiles (evaluated, not adopted)

| | in-house renderer (chosen) | MapLibre Native iOS + PMTiles |
|---|---|---|
| Licence | ours; OSM data ODbL | BSD-2-Clause (MapLibre Native); data still ODbL; styles/fonts need their own licences (e.g. OpenMapTiles schema styles, Noto fonts) |
| App size | 0 (already in navcore.js) | an XCFramework of several MB per architecture (estimate, not measured here) |
| Map data | the offline pack the dash already uses (one download) | a second pack: vector tiles built from the same PBF (Planetiler or tilemaker), plus glyph PBFs and sprites bundled for offline use; Luzon at z0–14 would be hundreds of MB (estimate) |
| PMTiles | n/a | supported only in recent MapLibre Native releases (`pmtiles://`); check the version before relying on it |
| Rendering | CPU, our style = the dash's colours, hot-reloadable with the script | GPU (Metal), smooth 60 fps gestures, rotation, labels with collision; foreground only (fine for this screen) |
| Effort | done (this branch) | SPM dependency + Xcode build changes, a tile-building pipeline and its hosting, an offline style, annotations for pins/candidates/entrances, a second download in Settings: several days |

The in-house renderer is suitable: north-up, phone resolution, exact projection for touches, the same data the dash
uses, no new download, no new dependency. MapLibre is the better choice only if smooth 60 fps rotation / 3D, or label
quality beyond what is drawn here, becomes a requirement; the swap would be local to `ConfirmMapView` (the
controller, model, actions and personal places stay).

## Unverified / open

- Nothing has run on an iPhone or in the simulator yet (Windows host); Swift compiles only on CI.
- Phone render cost, gesture smoothness and memory are estimates.
- The outline lookup needs the landmark pack on the phone; with the fake-network samples (no pack) no outline is drawn.
- The dash's "Check destination on iPhone" belongs to the confidence agent's JS; the app does not draw on the dash.
