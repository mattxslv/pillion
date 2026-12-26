# Hot-reloadable navigation on the iPhone (no rebuild)

The iPhone app runs **`navcore.js`**, the same Kotlin navigation engine used by the Windows simulator
compiled to JavaScript, inside JavaScriptCore. It draws through a tiny CoreGraphics host (CPU-only,
so it works while the app is in the background). Updating navigation logic or the screen design is
therefore a script reload, not an Xcode build.

```
navcore (Kotlin) ──► JVM: Windows simulator (navsim)
                 └─► JS : phonejs/navcore.js ──► iPhone JavaScriptCore ──► CoreGraphics ──► JPEG ──► dash
```

## What needs a GitHub (Xcode) build vs a reload

| Change | How it reaches the phone |
|---|---|
| Guidance, rerouting, map drawing, turn icons, layout, themes (`navcore/src/commonMain`) | **Reload script**: seconds |
| Map/route data (`navcore/fixtures`) | **Reload script** |
| Swift: Bluetooth link, location, permissions, NAV TEST screen | GitHub build (~5–15 min with caches) |

## Workflow

**Instant (PC on the same Wi-Fi as the phone):**
1. Run `serve-phone-js.cmd`. It rebuilds `navcore.js` and prints addresses like `http://192.168.x.x:8765/`.
2. In the app, open NAV TEST, put that address in Script URL, then tap **Reload script**.
3. After each code change, re-run `serve-phone-js.cmd` (or `gradlew :navcore:syncPhoneJs` while it
   keeps serving) and tap **Reload script**.

**From anywhere:** commit and push `phonejs/` to the fork, then in the app tap **Use GitHub** and
**Reload script**.

The app caches the last script, so it still works offline. A copy bundled at build time is the
final fallback.

## Modes (NAV TEST screen)

- **Test frame**: fixed Swift PoC frame (clock, GPS, lock state). Use it for the locked-phone test.
- **Demo ride**: navcore.js rides the Quezon City test route on simulated GPS. "Wrong turn" forces a reroute.
- **Live GPS**: navcore.js with real GPS.

## Destination (any place)

Type a place, address or `lat,lon` in **Destination**, then tap **Go**. In Live GPS it guides you
for real. In Demo/Test it simulates the ride from where you are, which is useful parked.

The flow runs entirely in navcore.js (`navcore/src/jsMain/.../Online.kt`), so it is hot-reloadable:
1. **Search** (details, licences and test results: [SEARCH.md](SEARCH.md)): suggestions appear as you
   type, from the **offline places pack** (Overture Maps Places, ~390 000 Metro Manila places, downloaded
   with the offline map) and, after a short pause, **Photon** (free OSM search). **Go** without picking a
   suggestion takes the best match from the offline pack, then **Nominatim** (free OSM service, max
   1 request/s, no autocomplete), then Photon. A result whose own name matches wins; otherwise the
   matching street/area is used (approximate). Google and Apple data are not used (their terms forbid
   showing it on our own map); shared Google/Apple links give the place name and address to search.
2. **Valhalla** route, `costing=motorcycle`: free FOSSGIS public server, fair use.
3. **Overpass** roads within 300 m of the route, used to draw the map and for instant offline
   reroutes. Several free mirrors are tried in order.

Off route: an instant reroute over the corridor map, then refined with a new online route (at most
one every 8 s). All three are free, key-less community services (no paid APIs, no cost). They need
mobile data; without it, guidance continues on the last route. For heavy use, self-host Valhalla
and Overpass.

The preview in the panel shows exactly what is (or would be) sent to the dash.

## Map views and controls

- **Full-screen map** is the default; the classic left panel is a toggle.
- **Map only**: Live GPS mode shows just the map following you until you set a destination;
  "Map only" (app button, key M) drops the current route.
- **3D look ahead**: a tilted camera that shows much more of the road ahead (key T / view cycle).
- **Zoom +/-** in 3 steps either way. One more step out gives **Route overview**, the rest of the
  route ahead, north-up. **Zoom +** returns to the riding view.
- **Satellite**: Esri World Imagery tiles under translucent roads and labels, with "Imagery © Esri"
  shown. There's no key and no cost, but the tiles fall under Esri's terms of use, so keep it to personal
  test use. Satellite frames compress worse: expect roughly 25–40 KB per dash frame instead of
  roughly 8 KB, so the frame rate over Bluetooth may drop. This is not yet measured on the bike.
- **Route choice**: after Go (or Home/Office), up to 3 routes are shown on the dash with their times.
  Zoom +/- switches between them; it starts by itself after 10 s, or immediately on **Start**.
- **Street names** along the roads, the current road in a chip, and the current road on the dash's
  own strip (NaviLite svc 3, "Road name on the dash strip").

| Bike request (NaviLite svc) | Action |
|---|---|
| 51 zoom in / 52 zoom out | zoom (switch route in route choice) |
| 51 twice within 0.45 s (double +) | satellite; if already satellite, toggle 3D. In route choice: start |
| 52 twice within 0.45 s (double −) | plain map; if already map, toggle 3D. In route choice: cancel |
| 50 skip next waypoint | cycle view: 2D map → 3D map → 3D satellite → satellite |
| 48 start route from list | start the chosen route |
| 49 stop route | stop navigation / cancel route choice |
| 53 go home / 54 go office | navigate to Home / Office (set in NAV TEST) |

The service ids come from Pillion's protocol notes. **Which of them the NMAX's handlebar switches
actually send is not verified.** The app logs every request the dash sends
(`dash -> phone svc=…`), so a parked test with the switches shows the mapping. Every action is also a
button in NAV TEST and in the browser simulator (`sim.html`, keys + - O S Enter Esc H W).

### With only zoom +/-, middle and back

The NMAX's left switch has zoom +, zoom −, a middle button and back. Zoom +/− are expected to reach the
phone (svc 51/52). The middle and back buttons most likely drive the dash's own menus rather than the
phone, which is unverified, so everything also works with zoom alone:

- **+ / −**: zoom; keep pressing − for the route overview.
- **Double +**: satellite; press again for 3D on/off. In route choice it starts the route.
- **Double −**: plain map; press again for 3D on/off. In route choice it cancels.
- In route choice, **+ / −** switch between the routes.
- If the dash's navigation menu offers Stop / Home / Office / Skip, those also work (49/53/54/50).

## Share from Google Maps

In Google Maps, open a place, tap **Share**, then **Pillion Nav**. The app needn't be open: the
"Pillion Nav" share extension hands the place to the running app through the App Group (and a Darwin
notification), or starts the app with `pillionnav://share?t=…`. navcore.js follows the
`maps.app.goo.gl` link and reads the exact coordinates (`!3d…!4d…`), falling back to searching the shared
name and address. The route choice then appears on the dash; double + on the bike starts it.

- iOS: `iosApp/NavShare/` (extension), `NativeNavSession.handleShared`, `ScriptEngine` `NavHost.resolve`.
- The extension is a new App ID for Sideloadly, registered on first install only.
- Simulator: paste the shared text into "Share from Google Maps". `tools/phonejs/serve.py` (used by
  `serve-phone-js.cmd`) follows the short link, because browsers can't.

## Destination overview on the phone (2026-12-27)

The dash's route overview is too small to check a destination on, so the app draws one at phone size with the
same renderer (no MapKit: Apple's map data may not be mixed with other maps). `PhoneNav.overviewFrame(nowMs,
w, h)` draws the route choice (all options, the chosen one highlighted) or the whole active route, north-up,
with the destination pin, into the host canvas using a SEPARATE `DashRenderer` instance, so the dash's camera,
zoom and overview state are untouched; `destinationInfo()` returns `{state: choosing | navigating | none,
label, how, verified, km, min, routes}`. `ScriptEngine.renderOverview` rasterises the vector ops at the screen
scale (480 x 540 logical px). `NativeNavSession.pollDestination()` runs only while the home screen is on
screen (every 2.5 s). When a destination is found while the app is open, `DestinationSheet` asks "Is this the
place?" with Start route / Not this place / Cancel; nothing moves until Start (or the bike's double +), which
is the existing route-choice gate. With the app closed the behaviour is unchanged (route choice on the dash,
double + starts); the card appears on the home screen when the app is next opened. "Not this place" ends the
choice / route, puts the name back in the search field and lists the other candidates.

**Since 2026-12-27 (branch acc/ui):** the sheet is replaced by the interactive confirmation screen (pinch / pan,
numbered results, entrances, manual pin, verification banner, personal verified destinations), drawn by
`PhoneNav.confirmFrame` (ConfirmMap.kt). It falls back to this overview with older scripts. See
[CONFIRM_SCREEN.md](CONFIRM_SCREEN.md).
