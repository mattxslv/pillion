# HANDOFF: instructions for the AI assistant continuing this project

You are taking over an ongoing project on a new machine. The owner (Matthew) will ask you to read this file
and set everything up. Follow the sections in order. Keep replies to the owner short and plain; they dislike long
waits and long explanations.

## 1. What this project is

"Waypoint": custom turn-by-turn navigation for a Yamaha NMAX Tech MAX motorcycle dash (480x234 TFT), from an
iPhone app. Fork of the open-source app Pillion. The phone draws the dash picture itself (no screen mirroring
needed) and sends it over Bluetooth.

- Repo: `https://github.com/mattxslv/pillion`, branch `feature/nmax-native-navigation`.
- `navcore/` = Kotlin Multiplatform "navigation script", compiled to `phonejs/navcore.js`. It runs inside the
  iPhone app (JavaScriptCore) and does search, routing, guidance and draws the dash picture. The app downloads
  the latest `phonejs/navcore.js` from GitHub, so script changes reach the phone WITHOUT reinstalling.
- `iosApp/` = the SwiftUI iPhone app (shell: Bluetooth, GPS, screens). Swift changes need a new IPA.
- `phonejs/home.html` = browser copy of the NEW phone home screen (the design being worked on now).
- `phonejs/sim.html` = older dash-only simulator.

## 2. Set up this machine (do this first)

Needs: Git, Python 3. Optional: a JDK 17+ (only to rebuild `navcore.js` from Kotlin), Node.js (tests/tools),
GitHub CLI `gh` (CI and releases; the owner logs in himself with `gh auth login` if needed).

```
git clone -b feature/nmax-native-navigation https://github.com/mattxslv/pillion.git
cd pillion
git remote rename origin fork          # all pushes go to the remote named "fork" (the owner's fork)
python -I tools/phonejs/serve.py 8765  # keep it running (background)
```

Then open `http://localhost:8765/home.html` in the preview / browser and show it to the owner.
If the clone already exists, `git pull` instead. Check `git remote -v`: pushes must go to
`github.com/mattxslv/pillion` only; never to the original Pillion upstream.

Rebuild the script after Kotlin changes (needs the JDK): `./gradlew :navcore:syncPhoneJs --no-daemon -q`
(on Windows `gradlew.bat`, or `serve-phone-js.cmd` which rebuilds and serves). Tests:
`./gradlew :navcore:jvmTest :navcore:jsTest --no-daemon -q`.

## 3. How the owner works with you

The owner takes screenshots (of the preview `home.html`, or of the installed app) and says what to change. You change `phonejs/home.html`
(or the navcore Kotlin + rebuild), reload the preview, and say in 1-3 lines what changed.

Their preferences (learned the hard way):
- Look and feel like Google Maps; symmetric buttons; no "…" truncation (let text wrap); no wasted space.
- Every action must visibly confirm itself (toast with Undo, chip updates, map moves). Never a silent button.
- The dash preview must show exactly what the real bike shows (app defaults: full-screen layout, strip mode
  "Auto" => the trip text goes in the dash's own bottom bar and NOT as a pill in our picture).
- Don't spam preview screenshots/automation; they sometimes decline them. Reload and let them look.
- Be honest about what is verified (tested in the browser / on the bike) and what is not.

## 4. Working rules

- Commit identity (no global git identity): `git -c user.name="NMAX nav dev (local)" -c user.email="nmax-nav@localhost" commit ...`
  End commit messages with `Co-Authored-By: <your model name> <noreply@anthropic.com>` (or your tool's
  attribution line).
- Push: `git push fork HEAD:feature/nmax-native-navigation`. No force-push, no history rewrite.
- A push triggers CI (the IPA build) and cancels the running one; CI takes 25-60 min.
- Edits with backslashes / quotes: shell heredocs mangle them. Write small Python edit scripts to a file
  (outside the repo) or use the editor tool.
- Map styles: edit `tools/mapstyle/make_style.py`, then
  `python -I tools/mapstyle/make_style.py <liberty.json> phonejs` (liberty.json = download of
  `https://tiles.openfreemap.org/styles/liberty`).

## 5. Hard constraints (from the owner; do not break)

- Do not modify the motorcycle's firmware, ECU, smart key, ABS or electronics. Keep the original screen
  mirroring working.
- (Lifted by the owner 2026-12-28, personal use: shared Google/Apple links may use the place position in the
  link, so the pin lands exactly where Google Maps shows it.) Still no scraping and no Google tiles.
- No paid APIs, subscriptions, accounts or charges without telling the owner the exact cost and getting their
  explicit OK. Current free services: OpenFreeMap tiles, Photon, Nominatim, Valhalla (public), Overpass,
  Open-Meteo, Esri basemap tiles (dash overview). Keep all attributions (Settings > About, map credit).
  Approved by the owner 2026-12-28 (told the cost: $15 per 1,000 after 1,000 free a month): optional Google Routes
  API (TWO_WHEELER, traffic-aware) with the owner's own key entered in Settings, never in the repo or the IPA;
  Valhalla stays the fallback. The owner knows Google's terms restrict this use and chose to accept the risk.
  Also approved 2026-12-28: Google's phone map (Maps SDK for iOS, free; app minimum iOS 17) as the default phone map
  with the same key, Waypoint's map (MapLibre, then our offline map) when chosen, without a key, or offline
  (PhoneMapChoice in GoogleHomeMap.swift). Quotas on the owner's project: Routes 30/day, web map 300 loads/day.
  Also asked for 2026-12-28: Google traffic colours on the PHONE's route line (TRAFFIC_ON_POLYLINE, no extra cost:
  TWO_WHEELER is already the Enterprise tier, 1,000 free a month; mapOverlay "traffic" -> HomeMap.drawTraffic,
  GoogleHomeMap.drawRoutes, home.html wp-traffic / gRoutes). NOT on the dash: the owner rejected dash traffic colours
  (keep the dash line plain blue) and does not want the dash route overview ("whole route") used either.
  Faster-route check every 5 min while riding a Google route (FasterRoute.kt, PhoneNav.checkFaster; offered as a
  dash toast, double + takes it, double - keeps the current one; also updates the live ETA and the traffic; checks
  stop at 20 Google requests a day, counted in pref "googleDay"). Google map tiles on the dash (Map Tiles API,
  100k free tiles/month, labels would need hiding): explained, NOT started; ask the owner before building.
- Never commit signing certificates, provisioning profiles or secrets.
- Don't claim something works on the bike unless the owner tested it physically.

## 6. Current state (2026-12-28)

The `home.html` design is now ported to the iPhone app (Swift):
- `iosApp/iosApp/NativeNav/HomeModel.swift`: state + actions (search, results, place card, Home/Work/saved,
  picker, trip/route choice, live navigation info, toasts with Undo, weather).
- `HomeMap.swift`: MapLibre Native map (pins, time bubbles, routes under labels, follow camera 3-D/2-D,
  ridden part grey, dropped pin, tap/long-press).
- `HomeViews.swift`: search bar + suggestions, results list, place card, trip card, sheet content, nav overlay,
  picker. `WaypointHome.swift`: the screen, the 3-height sheet, Settings (with Appearance).
- `HomeTour.swift` (Debug only): `-WaypointUITour` walks 22 screens for the CI screenshot tour.
Keep `phonejs/home.html` and the Swift port in sync: design in the browser, then port.

Published IPA: release `waypoint-test-2026-12-21` on the fork (see its notes for the commit). Verified only:
it compiles; the simulator dash end-to-end test passes (24/24 checks); the UI tour runs. NOT verified on the
owner's phone or on the bike yet.

First UI tour (commit 90079a3) found and fixed (ac5db90): the search field kept focus after a search /
Directions so the suggestion box covered every later screen; the suggestion box overflowed up behind the
search bar and its empty hint filled 340 pt; "Set your ho…" truncated on the chip. Check the next tour's
screenshots for the screens the first one could not show (results, place card, route choice, navigation).

CI: the IPA (`ios-nativenav-ipa.yml`) and the simulator tests + UI tour (`ios-nativenav-sim.yml`) are
separate workflows. Each races two runner pools (macos-15, macos-15-intel; macos-14 is no longer supported);
use whichever finishes first. Artifacts are suffixed with the runner: `waypoint-nativenav-ipa-<os>`,
`ui-tour-<os>`, `sim-e2e-report-<os>`, `confirm-screen-shots-<os>`. Do NOT loop `gh run rerun`: a re-run
joins the same concurrency group and cancels the queued jobs. On 2026-12-28 a re-run got stuck "pending"
and could not be cancelled, so the IPA group was renamed `ios-ipa2-…`. Push a new commit or
`workflow_dispatch` instead.

Product direction (owner, 2026-12-28): Waypoint is a companion to Google Maps, not a replacement. Main flow:
find a place in Google Maps, share it to Waypoint, open Waypoint, and the place is shown as a pin with its card
(Directions / Save / Home / Work), with no auto-save or auto-route; then Drive with guidance on the dash. The
share must ALWAYS land on Google's position. The owner declined hours / Call / reviews ("see it in Google Maps").

Changes 2026-12-28 (all after the published ac5db90 IPA, none verified on the phone yet):
- Share: `MapLinks.kt` uses Google's `!3d<lat>!4d<lon>` (directions `!1d<lon>!2d<lat>`, Apple `ll=`); links with
  no position (`?q=name&ftid=`) still use the open-data name search. Live through the script hot update.
  `WaypointHome.pinSharedIfReady()` turns a confirmed share into a place-card pin (`session.sharePinIds`).
- Map style v2 (`phonejs/map-style2-day/night.json`, from `tools/mapstyle/make_style.py`): Google-like
  coloured POI teardrop pins + labels per category (`wp-poi-<group>` drawn in `HomeMap.didFailToLoadImage`),
  buildings from z15.5, pink heart pins for saved places, Home/Work markers. The old `map-style-*.json` files
  stay for installed builds.
- Saved places: rename + note (`SavedPlaceEditor`). Full-screen search page (`HomeSearchPage`). Sheet has two
  heights. Nav camera: 2-D heading-up by default; two-finger tilt/pinch; rotate allowed.
- Battery: `NativeNavSession` ASLEEP mode. In the background with no dash, no route and no request, it stops all
  location so iOS suspends the app; it wakes via significant-location changes when Settings "Notice the bike
  while the app is closed" is on and Location is Always.

Script (navcore.js) changes need no reinstall: the app hot-updates from the branch on launch.

### Session 2026-12-28 (Linux laptop, Arch) — all pushed, Swift only compiled in CI, nothing phone/bike-tested
- Linux setup: sideload with **iloader** (Plume Impactor's Apple sign-in is broken: 503). Bundle id on the phone is
  `app.waypoint.GKP47A7AWL`. Preview: `python -I tools/phonejs/serve.py 8765`; home.html live-reloads on file changes.
- Commit as the owner (`git config user.name` = mattxslv), no Co-Authored-By. Style / preview-only commits end with
  `[skip ci]` so they do not cancel a running IPA build.
- home.html was made 1:1 with the Swift home screen (markers, two-height sheet, chips, place card + editor, search
  page, trip/nav). Keep both in sync.
- Share extension opens Waypoint via the responder-chain openURL (owner OK, personal use); fallback text if iOS blocks.
- Map style (make_style.py): Google-like day colours sampled from screenshots; motorway/trunk/primary/secondary
  `#8AA4C0`; commercial landuse layer; POIs: priority kinds (food, shop, bank, fuel, health, lodging, worship, fun)
  in `*_major` layers placed first and earlier; others from 16/17; no nameless POIs; round pins with white ring.
- Dash auto zoom (DashRenderer.followMpp): Mapbox-style look-ahead + frame the next turn; not tuned on the bike.
- Route options: avoid tolls / expressways (default on; Valhalla use_tolls 0 / use_highways 0.3); chips on the route
  choice + Settings; `PhoneNav.setRouteOptions` re-fetches the choice. Public Valhalla ignores hard exclusions.
- Search (Enter): `PhoneNav.searchPlaces` = Photon in an 8 km box, every typed word must match, else normal search.
- Weather: drizzle codes are "Light drizzle", "Raining now" only with >= 0.3 mm current precipitation.
- Place card: one row Directions / Save-Edit / Copy (Home/Work removed); ✕ leaves the map where it is.

Session checkpoint 2026-12-28 ~15:30 (owner left to road-test):
- Shares from Google Maps never reached the app on the owner's Sideloadly install: it renames the app to
  `app.waypoint.GKP47A7AWL` and the App Group to `group.app.waypoint.GKP47A7AWL` without `ALTAppGroups`, and the
  named-pasteboard fallback (ShareInbox) did not work either (phone syslog: extension ran, app logged no request).
  Fixes: AppGroup.renamedGroup (998d528) and the share text in `waypointnav://share?t=` when there is no App Group
  (122f336). Both untested on the phone. Published: release `waypoint-test-2026-12-21` now holds the 122f336
  IPA (CI run 52248943392, tag `road-test-122f336`, checked: no .mobileprovision/.p12, no Google key).
- Phone traffic colours (Swift part in HomeMap.swift / GoogleHomeMap.swift) were pushed with [skip ci] so the
  122f336 build was not restarted: the Swift side is NOT compiled yet and not in any IPA. Next push without
  [skip ci] builds it. The navcore side (dash traffic removed, overlay "traffic") is live via the script update.
- Reading the phone over USB works here (Linux): `pymobiledevice3 apps list -t User`,
  `pymobiledevice3 apps pull app.waypoint.GKP47A7AWL /Library <dir>` (prefs plist), and
  `idevicesyslog --no-colors -p iosApp -p PillionNavShare` (app lines: `iosApp[pid] <Notice>:`).
- Google key: the owner's personal project `waypoint-nav-ef53c8`; the key is in the owner's Settings and in their
  Cloud console (APIs & Services > Credentials). Never commit it.

### Ride tests (2026-12-28 evening): test guidance changes without riding
- `node tools/phonejs/ridetest.js` (about 12 s, offline): simulated rides through `phonejs/navcore.js` with GPS fed
  through `PhoneNav.onLocation` like the phone (1 fix/s moving, a fix every 4 to 9 s standing still, noise, drift under
  flyovers, a tunnel). Scenarios (`phonejs/ridetest.js` SCENARIOS): clean, red lights, flyovers + tunnel, very noisy
  GPS, stop-and-go traffic, U-turn slot (generated next to EDSA), wrong turn. Checks: no false "Recalculating", no false
  reroute, arrival time steady (no up-down), back to the live map within 12 s of arriving, wrong turn reroutes.
  `--only lights,flyover`, `--log`. Exit code 1 on a failure. Run it after every navcore change, before pushing.
- Watch them: `http://localhost:8765/ride-test.html` (dash picture + the dash's own black bar, ride map, arrival-time
  chart, checks; 1x real time to Max, "Run all scenarios").
- CI: `.github/workflows/ride-tests.yml` (Linux, separate from the IPA builds). Note `[skip ci]` skips it too.
- Hook: `PhoneNav.startTestRide(routeText, durationS)` + `offlineOnly` (reroutes from the offline map only).
- Proof it catches the real bugs: the 847cb6b guidance code fails 6 checks (6 false reroutes under flyovers, arrival
  time jumping 9 min, up-down at lights and in traffic, a "Recalculating" flash at the U-turn); the current code passes 26/26.
- Fixed with it: "Recalculating" now only for a real departure (>= 3 fixes and >= 6 s off), arrival time holds at a
  red light (up to 2 min) and has 40 s hysteresis (it flickered 20:22 / 20:23 on a minute boundary).
- Not covered yet: Google routes / live traffic refresh (needs the network), the phone UI (Swift).

## 7. Next steps

0. Resume here (2026-12-28 evening): ask the owner how the road test went (share from Google Maps on 122f336,
   faster-route toast "Press + twice" on the dash). Then push a commit without [skip ci] (or dispatch the IPA
   workflow on the branch) to compile the phone traffic Swift code; fix any compile errors; publish.
   Google map tiles on the dash (Map Tiles API) is NOT started and needs the owner's explicit OK (paid past free tier).
1. Owner installs the latest IPA (Sideloadly) and reports bugs with screenshots; fix in Swift (and in
   `home.html` if it is a design change), push, wait for CI, publish.
2. Look at every `ui-tour-*` screenshot after each Swift change (`gh run download <id> -n ui-tour-<os>`).
3. Publish: `gh run download <id> -n waypoint-nativenav-ipa-<os>`, check the IPA has no
   .mobileprovision/.p12, `gh release upload waypoint-test-2026-12-21 Waypoint.ipa --clobber`, update the
   release notes honestly (what was simulator-tested vs untested).
4. Bike test with the owner: `docs/ACCURACY_REPORT.md` section 13, plus the new screens and live navigation.
5. Optional, faster builds: a Codemagic free account (owner must create it; ~500 macOS min/month).

Background docs: `docs/ACCURACY_REPORT.md` (search accuracy work), `docs/SHARE_LIFECYCLE.md`,
`docs/DESTINATION_MODEL.md`, `docs/SEARCH.md`, `docs/DESK_TEST.md`.

## No waiting on builds (2026-12-28)
- Owner rule: do not wait for or watch IPA builds. Test in the simulators (`node tools/phonejs/ridetest.js`,
  `sharetest.js`, `downloadtest.js`, `ride-test.html`), push, and move on.
- `ios-nativenav-ipa.yml` now checks the IPA (no .mobileprovision/.p12/.cer/.pem, no `AIza…` Google key) and
  publishes it to release `waypoint-test-2026-12-21` by itself, with notes naming the commit. No manual upload.
- Put logic in navcore (hot-updated, testable in Node); keep Swift a thin display of script values so most
  fixes never need a build.

## Web screens: one build, then no builds (2026-12-28)
- The app's screens are now `phonejs/home.html` in a WKWebView (`WebShell.swift`, root `AppScreens`). The app
  downloads home.html, appbridge.js, host.js and the map styles from the branch at launch (cache `webui/`, bundled
  copy as fallback) and serves them as `waypoint://app/...`. A new page version reloads when no trip is on screen.
- The page drives the app's own ScriptEngine (the one that draws the dash, so guidance keeps going with the phone
  locked) through `phonejs/appbridge.js`: `prompt('wp', json)` answered synchronously by `WebShellHost.handle`
  (ops get/set/call on PhoneNav, pref, webpref, native: settings, places, routeopts, start/stop). Engine calls time
  out after 2 s ("script busy") so the screen never freezes while the script downloads.
- The gear opens the app's own Settings sheet (bike, offline map with progress, key, mirroring). Theme and phone map
  are shared with it (wpTheme = waypoint.appearance, wpPhoneMap = nativenav.phoneMap); Home/Work/saved places are
  the app's (waypoint.saved, nativenav.home/work).
- Settings › Screens: "New screens" off = the built-in SwiftUI screens. CI tours (-WaypointUITour, -autotest) use
  the built-in screens. A page that fails to load switches to them by itself.
- Test without the phone: `home.html?appsim` runs the SAME bridge against a script in the page (fakeNative =
  copy of the Swift side; keep `ScriptEngine.bridgeJS` and appbridge.js identical). `home.html?appsim&test` or
  `node tools/phonejs/apptest.js` (playwright-core; CI ride-tests.yml) walks the main flows: 15 checks.
- MapLibre GL and the Material Symbols font are vendored in phonejs/ (offline). Google's web map needs the Maps
  JavaScript API enabled for the owner's key (owner approved 2026-12-28: free ~10,000 loads/month, then ~$7/1,000).

## Google APIs the owner approved (with the price)

- Routes API: routes, traffic, and the road spot of shares that have no position (daily cap 28).
- Maps JavaScript API (2026-12-28): the phone map in the web screens. Free for about 10,000 loads a month, then about $7 per 1,000.
- Geocoding API (2026-12-28): Google's exact pin for shares that have no position (`Online.googleGeocode`). Free for 10,000 a month, then $5 per 1,000. The app caps it at 100 a day (at most about 3,100 a month), so it stays free. Must be enabled for the key in Google Cloud; without it the app uses the Routes road spot.
