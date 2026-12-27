# HANDOFF: instructions for the AI assistant continuing this project

You are taking over an ongoing project on a new machine. The owner (Matthew) will ask you to read this file
and set everything up. Follow the sections in order. Keep replies to him short and plain; he dislikes long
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

He takes screenshots of the preview (`home.html`) and says what to change. You change `phonejs/home.html`
(or the navcore Kotlin + rebuild), reload the preview, and say in 1-3 lines what changed.

His preferences (learned the hard way):
- Look and feel like Google Maps; symmetric buttons; no "…" truncation (let text wrap); no wasted space.
- Every action must visibly confirm itself (toast with Undo, chip updates, map moves). Never a silent button.
- The dash preview must show exactly what the real bike shows (app defaults: full-screen layout, strip mode
  "Auto" => the trip text goes in the dash's own bottom bar and NOT as a pill in our picture).
- Don't spam preview screenshots/automation; he sometimes declines them. Reload and let him look.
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
- No Google Maps / Google Places / Apple MapKit data or coordinates shown on our OSM-based maps; no scraping.
- No paid APIs, subscriptions, accounts or charges without telling the owner the exact cost and getting his
  explicit OK. Current free services: OpenFreeMap tiles, Photon, Nominatim, Valhalla (public), Overpass,
  Open-Meteo, Esri basemap tiles (dash overview). Keep all attributions (Settings > About, map credit).
- Never commit signing certificates, provisioning profiles or secrets.
- Don't claim something works on the bike unless the owner tested it physically.

## 6. Current state (2026-12-27 evening)

Installed on his phone: IPA from commit 22816bb (release `waypoint-test-2026-12-21` on the fork):
MapLibre full-screen home map, share from Google Maps without App Group, Settings feedback. Script fixes since
then arrive automatically.

Designed in `phonejs/home.html` but NOT yet in the iPhone app (this is the main open task):
- Search bar with live + typo-tolerant suggestions (navcore `suggestOnline` / `typoRetry`); results as
  category pins with names (canvas icons) + a compact list; a single result opens the place card.
- Place card (tap a map label, or long-press anywhere): Directions / Home / Work / Save / Copy, toast + Undo.
- Home / Work / Add picker: search, "Use my current location", "Choose on the map" (reverse geocoding: Photon).
- Bottom sheet: 3 heights following the finger; greeting + weather pill (Open-Meteo); Home/Work/saved chips;
  Nearby categories; Recent.
- Trip card: big time, "to X · arrive hh:mm", equal route-choice buttons (navcore `chooseRoute`,
  `mapOverlay().info`), Start; time bubbles on each route on the map; routes drawn under map labels.
- Navigation view after Start: 3-D heading-up / 2-D north-up follow camera interpolated every frame,
  Google-style green turn card + "Then" box, speed square, street bubble at the turn, ridden part grey,
  Re-centre (navcore `navInfo()`).
- Settings: the app's sections + new "Appearance" (Automatic / Light / Dark).

Already live in the script (no reinstall needed): typo retry, chooseRoute, mapOverlay info, navInfo,
dashStripText, the dash keeps the live map while the route is chosen on the phone (`routeChoiceOnDash`),
no "Check destination on iPhone" card during that choice.

## 7. Next steps

1. Keep refining `home.html` with the owner until he is happy.
2. Port the design to Swift in one go: `iosApp/iosApp/NativeNav/WaypointHome.swift` (home screen, sheet,
   settings), `HomeMap.swift` (MapLibre Native: pins, bubbles, follow camera, ridden part), using the same
   navcore functions. You cannot compile Swift on Windows: push and let CI build
   (`.github/workflows/ios-nativenav-ipa.yml`, job "ipa"). If a job is "cancelled" with 0 steps, the macOS
   runner was not available: `gh run rerun <id> --failed`.
3. Publish: `gh run download <id> -n waypoint-nativenav-ipa`, check the IPA has no .mobileprovision/.p12,
   `gh release upload waypoint-test-2026-12-21 Waypoint.ipa --clobber`, update the release notes. The owner
   installs it with Sideloadly.
4. Bike test with the owner: `docs/ACCURACY_REPORT.md` section 13, plus the new screens.

Background docs: `docs/ACCURACY_REPORT.md` (search accuracy work), `docs/SHARE_LIFECYCLE.md`,
`docs/DESTINATION_MODEL.md`, `docs/SEARCH.md`, `docs/DESK_TEST.md`.
