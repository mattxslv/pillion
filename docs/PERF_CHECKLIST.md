# Frame-rate work — progress checklist

Goal: more frames per second on the NMAX TFT over Bluetooth (measured on the bike: ~27 ms + ~21 ms per KB
per frame, i.e. ~50 KB/s; 12 KB frames = 3–4 fps). Nothing below is verified on the bike unless marked.

## Done (local, measured on the PC)

- [x] **Script render time** (navcore.js in JavaScriptCore, no JIT on the phone): view-frustum culling instead of a
      one-diagonal circle, spatial grid for shapes/roads, one projection per point (cached for the two road
      passes), flat node array, polyline thinning. `node --jitless tools/perf/bench.cjs` with the Luzon pack,
      30 km/h: **3D 48 → 24 ms, 2D 30 → 10 ms per frame**; numbers per frame 3D 101k → 57k, 2D 51k → 21k.
- [x] **Draw list as Float64Array** (`NavHost.submitTyped`): no NSNumber boxing on the Swift side; falls back to
      plain arrays for older app builds. Needs the new IPA to take effect.
- [x] **JPEG size control**: busy frames re-encoded straight away (up to 4 tries) down to quality 0.18 until they
      fit the target; quality climbs back on quiet frames. Target selectable: 4.5 / 6.5 / 9 KB.
- [x] **No CPU duty limit** ("Use all phone power", default on): the old loop slept so drawing used ≤ 60 % of the
      time and capped 20 fps; with slow renders that alone held the PC test dash at ~4 fps.
- [x] **Latency compensation** (default on): the app measures frame-drawn → IMAGE_ACK (≈ when the dash shows it)
      and the script dead-reckons the rider that far ahead (capped 700 ms, only while moving with a heading).
- [x] **Instrumentation**: every 10 s a `perf …` log line and panel line (acked fps, KB/frame, KB/s, render / jpeg /
      ack ms, shown-after latency, quality, replaced stale frames, timeouts, pipeline depth); optional per-frame
      lines ("Per-frame timing in the log").
- [x] **Experimental pipelining** (off by default): up to 2 image frames in flight before waiting for an ACK; falls
      back to stop-and-wait for the session after the first missing ACK. UNVERIFIED on the NMAX.
- [x] **Railway dashes clipped to the screen** (the biggest single cost, found with `HIST=1 tools/perf/bench.cjs`):
      every 8 px dash is one draw command and they were generated along the whole line out to the far radius.
      Draw numbers per frame 3D 57k → 24k, 2D 21k → 9k.
- [x] **Grid queries use the screen's ground footprint** (rotated rectangle / trapezoid, nothing behind the rider)
      instead of a one-diagonal square; cheap centre/radius pre-test before the exact view test; buildings tested
      for on-screen size (with perspective) before anything else. Script time 2D 10 → 5.9 ms, 3D 24 → 18 ms.
- [x] **3D far radius** 4 → 2.3 diagonals with a haze band under the horizon (hides the cut, removes the busiest
      JPEG strip); far roads drawn without edges and thinned by perspective; 600 buildings in 3D.
- [x] **Turn prediction**: rate of turn from the last two fixes, dead-reckoning follows the bend (position and
      heading) instead of lurching sideways at every fix (the "stutter when the map turns").
- [x] **No frozen frame when the rider enters the next map cell** (the "stutters like hell": the PC test dash logged
      `FREEZE: 2.0 s` at every cell change). The new area's renderer indices (boxes, draw order, grids, label
      chains) are now built a slice per frame (`DashRenderer.prepare`), the old map stays on screen until ready,
      read slices capped at 35 ms and never in the same frame as the network build. Longest script frame on a
      60 km/h PC ride: **486 → 83 ms** (`SLOW=70 WARM=0 node --jitless tools/perf/bench.cjs 800 60`).
- [x] Even frame pacing option (8 / 10 / 12 fps) in the app, JPEG quality floor per preset (0.25 / 0.32 / 0.40),
      smoothed speed and slower easing of GPS-noise-sized errors.
- [x] Auto map detail by measured fps (alleys/footpaths, then buildings) — from the previous round.
- [x] 3D trims (2026-12-20 evening): view radius 1+0.8·tilt diagonals, minor roads / buildings only within the near
      radius, 220 buildings min 3 px in 3D. PC bench 3D p50 ≈ 12.6 ms (2D ≈ 6.3 ms); fake dash ≈ 11–13 fps in 3D,
      15 fps in 2D, 0 FREEZE.
- [x] Demo Start far from the loaded map: the new area is read in 120 ms slices and the first cell shown at once
      (`mapFar`), instead of sips sized for a map that is not on screen.
- [x] **Blank-map frames in the demo (fixed 2026-12-20 21:20).** Real GPS fixes kept moving `lastPos` to the phone's
      place while the demo rode EDSA; the offline map loader restarted on every flip (buildings never finished
      loading after Start) and, with the fast partial swap, one frame in ~10 showed no map at all. Live fixes are
      now ignored while a demo runs. Reproduce / check: `DROP=1 DEMO=1 TILT=1 DT=90 node --jitless
      tools/perf/bench.cjs 400 120` prints every frame whose draw count collapses (none now).
- [x] Script build stamp: `syncPhoneJs` appends `NAVCORE_BUILD`; the first frame toasts "Script <date time>" so a
      stale cached script on the phone is obvious.
- [ ] CI `sim-e2e` gate failed on run 50627921679 (59df001) with one 5 s frame where *draw* took 4.4 s on the
      simulator runner (script 381 ms); the `ipa` job passed. Looks like a slow runner, not the script — re-check
      on the next run before chasing it.

- [x] **Late evening 2026-12-20 (commits up to the "Google street names" one):** Google light palette (main roads
      95ACC7, streets B1C0CF, ground F8F7F7), puck per theme, Then tab, one route colour, rings of service roads /
      footpaths hidden everywhere (`ringWay`), no edge line on service roads, bridge edge no longer black, 3D near
      range sized to the top of the screen, street names stay while on the map, at most 3 label searches per frame,
      Google-style short names (St / Ave / Rd ...), one-way arrows fixed to the road. PC bench: 2D p50 ~5 ms, 3D
      ~16-17 ms. Tools: `../tmp-scripts/dumpframe.cjs` (+ `raster.py`) renders one frame over the offline pack
      (LIVE=1 LAT LON COURSE for free ride, TILT, ZOOMIN, STRIP); `dumpseq.cjs` writes consecutive frames.
- [ ] **Bike 2026-12-21 (after the frame-size cap):** black flashes still seen, strip still only the triangle,
      arrow wiggles on straight roads. Changes (unverified on the bike): app skips any frame that is all black
      and logs `BLACK FRAME skipped (...)` (none logged = the flash comes from the dash, not our frames), logs
      every +/- button hide/show; strip mode now defaults to Auto (Blank sends only a space); host calls (strip,
      ETA, bug report) no longer call `nav.state()`, which advanced the smoothed rider and made the map lurch
      once a second; free ride locks position and heading to the road every frame; GPS turn rates under
      6 deg/s are treated as straight. PC (`../tmp-scripts/wiggle.cjs`, noisy GPS on a straight road): heading
      spread 2.6 deg -> 0.2 deg, largest frame-to-frame swing 8 deg -> 1 deg.
- [ ] **Bike 2026-12-21 22:33 (Waypoint build, bug report):** 0 black frames from the phone, 0 ACK timeouts,
      ~10 fps at ~9 KB, yet flashes still seen (fewer than with ~12 KB frames) -> the dash, likely frame size.
      Cap now 8 KB (log line once per 10 s). Strip: the dash UI source (Navigation.ewu, NaviCurrentRoad.
      SetItemBounds) switches the bar to left alignment for good after one too-wide text; the script now sends
      30 x "W" right before the real text (start, after a 3 s gap, every 10 s) so the triangle sits at the far
      left in free ride too. Auto start at launch (remembered mode, Live GPS default; toggle in NAV TEST) +
      Always location + significant-change monitoring for relaunch. Standstill heading: compass corrected by
      the offset learned while riding (> 4 m/s), else the last GPS course. All unverified on the bike.
- [x] **Sharper at the same size (2026-12-21):** `../tmp-scripts/qbudget.sh` (12 views, 3D, day + night; highest
      PIL JPEG quality that fits 8 KB). Base 20.9. Service roads were the cost: removed 27.5, 70 % faded 25.8
      (kept, looks the same), footpaths / buildings / small-road edges ~0. Faded alleys in lite >= 2.
- [ ] **Search 2026-12-22 (offline places pack):** on the iPhone, check the pack load time on the first
      letter (PC: 0.5 s; it pauses dash frames once) and memory (~50 MB while loaded, freed after 10 idle
      minutes), suggestion speed while typing (PC: 3-100 ms), and that picking a suggestion starts the
      route. Results and licences: docs/SEARCH.md.
- [ ] Map jumps forward about every 0.4 s in the rider's 23:00 video (whole picture moves at once): a skipped
      or late frame on the phone side, not map data. Look at the app's frame pacing / `replaced` count.

## Not done / ideas

- [x] **JPEG-light map style** (`DashRenderer.lite`, used by the Fast / Balanced presets; Sharp keeps the full OSM
      look): road edges blended 45 % towards the fill, buildings 45 % towards the background. Browser JPEG at
      quality 0.3, six Metro Manila spots: **3D 9.9 → 7.6 KB (−23 %), 2D 8.0 → 6.0 KB (−25 %)**. Footpaths fainter too.
- [ ] Half-resolution base map with full-resolution overlays (blurrier roads; only if the above is not enough).
- [ ] Custom JPEG encoder (quantisation tables / optimised Huffman): ImageIO exposes only quality; a Swift baseline
      encoder would be ~400 lines and gains maybe 5–10 %. Not started.
- [ ] Capability negotiation / content type 11 (`NAVI_IMAGE_FOR_THROUGHPUT_MODE`): only a name in the StreetCross
      service table; no payload or behaviour known. Not implemented.

## Parked-bike test (phone locked, dash in NAV mode)

1. Install the new IPA. NAV TEST › Performance: Balanced 6.5 KB, full power ON, latency compensation ON,
   pipelining OFF. Start, ride the demo or live map for 1 min. Note the `perf` line (fps, KB/frame, ack ms).
2. Frame size Fast 4.5 KB: fps should rise; judge readability of street names.
3. Pipelining "2 frames": watch the log for "pipelining: the dash did not keep up" (= not supported) or a lower
   `ack` time and higher fps (= works). If the dash freezes or shows Connection Error, switch it off; the app
   reconnects by itself.
4. Latency compensation on vs off while riding slowly: the arrow should sit on the junction when the frame
   shows, not 1–2 m behind.
5. Send a bug report (NAV TEST › Report bug) so the perf lines and frames can be read on the PC.

## Destination search on the dash thread (2026-12-27)

Search runs in the same JavaScriptCore context / serial queue as the dash renderer (no JIT in an app's JSContext).
Measure with `node --jitless tools/search/perf_slices.js` (every script entry is timed; target: no slice > 100 ms).
- Heavy search work goes through `navcore/.../js/Work.kt`: jobs run a step at a time from `PhoneNav.frame` (40 ms
  per dash frame, 600 ms when no frame came for 0.7 s) and right after `submitRequest` / network callbacks. Steps:
  places tiles read block by block (`OfflinePlaces.SearchJob`), tile searches in 700-line steps (`PlaceIndex.Search`),
  landmark tiles parsed 400 lines per step (`LandmarkTile.Parser`, `LandmarkPack.prepare`), admin tables built in
  pieces (`AdminAreas.warmStep`), one cluster / candidate / position check per slice (`ShareResolver`). Jobs only
  warm caches or compute the same thing later: results never depend on the slicing (replay bench identical).
- Never use Kotlin `Long`, `toDoubleOrNull`, `split(Regex)` or hash sets in per-line loops on the JS side: they are
  10–100x slower without JIT. `search/Fast.kt` + `js/JsFast.kt` give engine-native equivalents with identical results.
- Proposed app change (not built): `NavHost.later(ms, cb)` (ScriptEngine: `queue.asyncAfter(deadline: .now() +
  .milliseconds(ms)) { cb.call(withArguments: []) }`, holding cb like `fetch` does). `Work.kt` already uses it when
  present, so slices also run between dash frames (search finishes ~2-3x sooner with the dash on). The bigger
  alternative is a second JSContext on its own queue for search only (needs the packs loaded twice, ~40 MB, and the
  resolver's result handed across queues).
