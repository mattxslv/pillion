# Reliability round, 2026-12-22

What was wrong, the evidence, what changed, how it is tested, and what still needs the real NMAX / iPhone.
Nothing here was tested on the bike yet.

## 1. Shared places went to the wrong place

**Reproduced** with 38 public Google Maps share links (`tools/search/share_links.tsv`, run through the real
`navcore.js` by `tools/search/share_eval.js`; Google's own pin in the link is used only as the test oracle):
**20 of 38 went to a wrong place without any warning** (QC branch for "SEC Motosupply Davao", 980 km;
"Security Bank" for "SEC Valenzuela"; nearest branch for Fairview, Lipa, Silang, Pangasinan…).

**Root causes**
1. Typing rules applied to shares: one word could be missing when a name had 3+ words — the missing word was
   the branch's town; and words matched as prefixes ("sec" → "Security").
2. Google's dropped-pin links (`/maps/search/<lat>,+<lon>`) were not recognised: the words "Dropped pin" were
   searched (the rider's "the pin is wrong").
3. No check that a match lies in the town the share names.
4. The dash label showed the shared name even when a different place was found.
5. A slower answer to an older share could replace a newer one.

**Fix**: see [SEARCH.md](SEARCH.md#shared-places-google-maps--share--waypoint) (strict share matching,
place-word check, dropped pins, areas, "not sure" / "≈ address" markings, newest request wins, deadlines).

**Tests**
- `ShareMatchTest` (11) + existing `SearchTest` (21): pass.
- `tools/search/share_flow_test.js` (13 cases, fake network, in CI): 13 pass; the code before the fix fails 5.
- Real links: wrong-without-warning 20 → 4 (see SEARCH.md for the run): 3 open-data entries whose position
  is wrong (only another data source can fix those) and one shared area (0.87 km from Google's area point).
- Search server down (Photon unreachable during the final run): town checks fall back to Nominatim; with
  neither, a known town word refuses the match ("couldn't check the town … (no connection)").

**Limits** (legal, not technical): Google's position of a place may not be used with our OpenStreetMap map
(Google Maps Platform Terms §3.2.3(e); Places / Resolution API results are Google content too), so a shop
that is in neither Overture nor OpenStreetMap can't be found exactly; the app now says so ("couldn't find X
in <town>") or offers the street address marked "≈", instead of guessing.

### Round 2 (2026-12-22 night): coverage and precision

- **Coverage** was the main cause of "not found": the pack only held Metro Manila. It is now the whole
  Philippines in tiles (SEARCH.md). Branches in Davao, Lipa, Pangasinan, Silang, Noveleta, General Trias
  resolve within 1–93 m.
- **Defects found by the new links and fixed**: a token matched inside a word ("Café Eight" → "Cafe Phil
  Loyola H-eight-s", 25 km, no warning); short place forms (BGC, QC, SJDM) could not be checked; an
  adjacent town was accepted by the radius check (SJDM / Marilao → the place's own bounds now); after "not in
  Davao" the bare brand was tried and found another branch; the share-sheet wording ("Check out X on Google
  Maps") was searched as part of the name.
- **New safety nets**: "not sure" when another source puts the same brand elsewhere; "Did you mean?" list in
  the app; address fallback through same-address neighbours; "destination N m off the road" warning.
- **Benchmark**: see SEARCH.md (61 real links, two share formats, routes built for every resolved case).
- **CI on Intel Mac runners** (2026-12-22 night): GitHub never handed out arm64 macOS runners, so both jobs
  run on `macos-15-intel`. The simulator build now picks the x86_64 Kotlin/Native framework from Xcode's
  `ARCHS`. The Intel simulator draws and JPEG-encodes 5-10x slower than the arm runner or the phone (1.5 fps,
  first frame 20 s after connecting, one 2 s UI block during start-up), so `checks.py` with `SLOW_RUNNER=1`
  only detects hangs there (30 s without frames while the app's heartbeat goes on; a 6.7 s stall with
  1-2.5 s JPEG encodes was seen 20 s after launch) and ignores a UI block in the first 30 s; smoothness is
  judged on arm runners and on the bike; the step is advisory (`continue-on-error`) there because the
  emulator's time-scripted switch presses land too early when the host pauses the simulator for 20 s
  (run 51178549835: "double +" before the route choice appeared). The three runs that reached the checks
  on Intel passed everything except such timing: pacing (0 early frames), reconnect after restart, share
  while closed, dropped pin, plus code, Auto strip text; frame pacing is judged by the app's own
  "early" counter (the Python emulator's receive times stall when it saves a frame). The strip check now
  expects the Auto text (default since the 2026-12-21 bike test). The app's start-up on the phone was not
  affected (bike 2026-12-22: first frame within seconds); the Intel numbers say nothing about the phone.

## 2. Dash flicker

**Evidence**: bike videos (IMG_0010, IMG_0013): the map area goes black for 33–67 ms, the dash's own strip
and buttons stay. Rider tests: no flicker at 5 and 8 fps, flicker at Max / 10 / 12 fps, at every frame size.
→ The dash blanks when pictures come faster than about 8 per second.

**Software defect found**: the "even pacing" schedule caught up after a late frame (less than one period
late) by sending the next frame at once — two pictures closer than 1/fps. Reproduced in
`tools/swift/pacer/main.swift` (the old schedule, jittery link: gaps well under 112 ms at an 8 fps setting).

**Fix**: `iosApp/Shared/FramePacer.swift`: never two pictures closer than 1/fps; default 8 fps; the picker marks
10 / 12 / Max as "flickered". Unchanged frames are still not resent (one per 0.5 s keeps the link alive).

**Instrumentation**: the 10-second `perf` log line now also has the fps cap, the intervals between pictures
(min / avg / max, jitter, number of early pictures) and the unchanged frames skipped; per-frame timing lines
with "Diagnostics" on (render, JPEG, ACK, cycle); SLOW FRAME, BLACK FRAME, IMAGE_ACK timeouts, reconnects.

**Tests**: Swift unit test (CI, `swiftc`), sim-e2e check "no two pictures < 110 ms apart" (dash emulator).
**Not verified**: that the flicker is gone on the bike at 8 fps with this build (the rider saw none at 8 fps
with the previous build; the pacer only removes the catch-up bursts).

## 3. "Turn right" while going straight

**Evidence**: 8 Valhalla motorcycle routes across Metro Manila (turn audit, 2026-12-22): "Turn right" at 10°,
"Make a sharp right" at 3°, "Turn left" where the route drifts right, "Bear right" at 5–16°, mostly at
flyover / service-road splits. The dash drew 90° / 135° arrows there.

**Fix**: `straightenTurns` (Route.kt): a turn whose real direction change is under 25° (12° for "bear"),
measured on the route over 30 / 80 / 150 m, becomes "Keep left/right" (fork arrow); real turns and slip lanes
that curve later are unchanged. **Tests**: `TurnSanityTest` (6; 3 fail without the fix).

**Not verified**: the rider's own case (no log of it). If it happens again, "Share log" right after shows the
maneuver and the GPS track.

## 4. Runs by itself, saves battery, no Dynamic Island pill

**Defect found**: with the bike not connected the app kept navigation GPS + compass on and drew the map
5 times a second, also in the background, all day (auto start is on by default).

**Fix** (NativeNavSession): power modes. RIDING (dash connected, or app on screen, or dash seen in the last
2 min): navigation GPS, compass, frames. IDLE (background, no dash for 2 min): coarse cell / Wi-Fi location
only (keeps the app alive and lets iOS wake it), no compass, nothing drawn; the dash is looked for every 3 s.
Launched by iOS in the background (location wake-up) → no previews drawn. Location pill: off by default
(needs "Always" location access; with "While Using" iOS shows it anyway); setting to turn it back on.

**What iOS allows, honestly**: iOS does not launch an app because a Bluetooth accessory connected. The app is
brought back by (a) staying alive in IDLE (coarse location), (b) iOS's significant-location-change wake-ups
after it was ended (needs "Always"), (c) opening it. A swiped-away app may stay closed until (b) happens.
**Not verified** on the phone: IDLE battery use, that IDLE keeps the app alive for hours, wake-up timing.

## 5. Other checks

- Share while the app is closed: sim-e2e ends the app, drops a dropped-pin share, relaunches: share must
  arrive, dash must reconnect, the pin's coordinates must be used (CI).
- Full JVM suite: GeoTest, NavInfoPayloads, NavigationSession, Rings, RoadToken, RouteAndRouter, Search,
  ShareMatch, SimPipeline, Sun, TileUsageSim, TurnSanity: all pass.

## 6. Share lifecycle (2026-12-27)

First share failing with "no location", second share landing elsewhere: root causes, the durable request
queue (App Group, one file per request, newest wins, retries) and the physical-iPhone checklist are in
[SHARE_LIFECYCLE.md](SHARE_LIFECYCLE.md).

## Needs the real NMAX / iPhone

Flicker at 8 fps with this build; IDLE battery and background survival; auto start when the bike connects
with the app in the background; the location pill gone with "Always" access; shares from the real Google
Maps app (share-sheet text format); the strict matching on everyday searches.
