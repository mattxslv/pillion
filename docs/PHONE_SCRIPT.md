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
- **Live GPS**: navcore.js with real GPS; it navigates the test route if you're near it. Routing
  to any destination is the next feature.

The preview in the panel shows exactly what is (or would be) sent to the dash.
