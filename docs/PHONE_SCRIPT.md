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
1. **Nominatim** search: free OSM service, max 1 request/s, identifying User-Agent.
2. **Valhalla** route, `costing=motorcycle`: free FOSSGIS public server, fair use.
3. **Overpass** roads within 300 m of the route, used to draw the map and for instant offline
   reroutes. Several free mirrors are tried in order.

Off route: an instant reroute over the corridor map, then refined with a new online route (at most
one every 8 s). All three are free, key-less community services (no paid APIs, no cost). They need
mobile data; without it, guidance continues on the last route. For heavy use, self-host Valhalla
and Overpass.

The preview in the panel shows exactly what is (or would be) sent to the dash.
