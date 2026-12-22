# NMAX native navigation — architecture assessment

Branch `feature/nmax-native-navigation`. Status legend: **[confirmed]** = read in code/docs or
reproduced in tests · **[estimate]** = derived, not measured · **[unverified]** = needs the bike/iPhone.

## 1. What Pillion is (audit, upstream commit `3f31464`)

| Area | Finding |
|---|---|
| Languages / build | Kotlin Multiplatform (Gradle 9.6, Kotlin 2.3, AGP 9) + Swift (XcodeGen `iosApp/project.yml`). **[confirmed]** |
| Modules | `composeApp` (shared Compose UI, protocol, `MirrorEngine`; android + iOS targets), `androidApp`, `iosApp` (SwiftUI host + `PillionBroadcast` ReplayKit extension). |
| Protocol | NaviLite: `nAl@` framing, CRC-32/MPEG-2, XOR-0x0A echo auth, setup burst, `IMAGE_FRAME_UPDATE` JPEG + `IMAGE_ACK` pacing. Kotlin `protocol/` + byte-identical Swift copy `iosApp/Shared/NaviLite.swift`. Well documented in `docs/PROTOCOL.md`. **[confirmed]** |
| iOS transport | **ExternalAccessory (MFi iAP2)**, protocol `com.garmin.navilite.data` (`EAConn.swift`). Not CoreBluetooth, and not RFCOMM (iOS doesn't expose RFCOMM to apps). Android uses RFCOMM SPP UUID `0x7220`. **[confirmed]** |
| iOS mirroring | Lives entirely in the broadcast extension: ReplayKit buffer → CoreImage (Metal) letterbox → JPEG → `EAConn`. 2-frame ACK window, adaptive quality→detail controller, 5 s dead-link watchdog, reconnect loop. **[confirmed]** |
| Resolution | Picked from the CCU part number in `SEC_DATA`: `006-B3952-*` (XMAX/NMAX scooter CCU) → **480×234**; others 480×240. A wrong size makes the dash show "Connection Error". The XMAX vector is in the tests; **the NMAX Tech MAX part number itself is [unverified]**. Your successful mirroring at 480×234 points the same way. |
| Why mirroring looks bad on the NMAX | A 19.5:9 phone screen gets letterboxed into 480×234, so the content is about 1/4 of the panel width (cropped/blurry). It's capped at about 15 fps by JPEG size over iAP2 (Pillion's own notes: about 14–15 fps at q≈0.4), and the adaptive controller softens busy maps. **[confirmed from code]** |
| Emulator | Swift `TCPConn` targets a `receiver.py` TCP dash on :7220, but **that emulator isn't in the repo**. No desktop simulator existed. |
| Tests | 34 JVM unit tests (`:composeApp:testAndroidHostTest`), all passing on Windows. No iOS tests. |
| License | **PolyForm Noncommercial 1.0.0**: fine for personal use; this fork must stay non-commercial. |
| Dependencies | Compose MP, coroutines, libadb-android, BouncyCastle, Conscrypt, SmartDeviceLink. No navigation/map SDKs. |

### Native dash guidance already exists in the protocol

`docs/PROTOCOL.md` documents services the CCU draws **natively**, with no JPEG:
`NEXT_TURN_DIST_UPDATE (4)` (turn-icon ordinal, distance, unit, road), `CUR_ROAD_NAME (3)`,
`ETA (1)`, `NAV_STATUS (2)`. StreetCross sends **service 4 to the `006-B3952` (NMAX/XMAX) model**.
These frames are about 30 bytes each, so they're the most robust way to show guidance when the
phone is locked or the link is weak. String encoding (UInt8 length prefix) is inferred from the
captured SPEED_LIMIT payload, and **whether the NMAX shows service 4 while images also stream is
[unverified]**.

## 2. Locked-phone feasibility (the key question)

You can't get there by mirroring. ReplayKit only captures while the screen is on, and a locked
screen captures nothing. Native mode therefore has to run in the **main app**, not the extension.

The supported iOS path combines three mechanisms:

1. **`location` background mode** with `CLLocationManager.allowsBackgroundLocationUpdates = true`
   (BestForNavigation, `.automotiveNavigation`/`.otherNavigation`). This is the same mechanism every
   turn-by-turn app uses. The process stays running while locked as long as location updates flow.
2. **`external-accessory` background mode**, which Pillion's Info.plist **already declares** (for
   SDL). It lets an app keep talking to an MFi accessory session in the background. The dash
   answers every image with an ACK, so the session has regular traffic.
3. **CPU-only rendering.** iOS forbids GPU/Metal work in the background, so Pillion's
   CoreImage/Metal path would fail there. The new renderer draws through the `DashCanvas`
   interface. That's Java2D in the simulator and is meant to be CoreGraphics + ImageIO JPEG on iOS,
   which are both CPU-only. MapKit views/snapshots are not relied on.

| Risk | Status | Mitigation |
|---|---|---|
| iOS suspends the app despite the background modes | **[unverified]**: it's the main thing to test on the bike | Smallest PoC first (§5). Fallback: native-info-only frames (svc 1–4) at 1–2 Hz. |
| Background CPU limit (iOS kills apps that sustain high CPU in the background) | **[estimate]**: 480×234 render + JPEG ≈ 2 ms/frame on desktop. Likely low on A-series. | Adaptive fps; skip unchanged frames (already in `PhoneSender`). |
| EASession drops on lock / bike restart | **[unverified]** | Reconnect loop (same as Pillion), plus `EAAccessoryDidConnect` notifications to relaunch the session. |
| Only one app can own the accessory | **[confirmed]** | Close StreetCross; Pillion mirroring and native mode are mutually exclusive at runtime. |
| Battery drain from GPS + BT + render | **[unverified]** | Measure in the parked test; lower fps/zoom when riding straight. |

**Bottom line:** locked-screen operation looks *plausible through supported APIs*. It isn't proven.
It can't be verified in the simulator, and I'm not claiming it works.

## 3. Navigation provider evaluation

| Option | iOS | Motorcycle | Traffic | Cost | License / ToS | Offline | Notes |
|---|---|---|---|---|---|---|---|
| **Apple MapKit `MKDirections`** | native | no (car/walk) | yes (ETA) | free (throttled) | Apple ToS; drawing Apple routes on a custom map is a grey area **[unverified]** | no | Best free source of traffic-aware ETA. |
| **Google Maps Platform (Routes API)** | REST | `TWO_WHEELER` only in some countries; **PH support [unverified]** | yes | paid after free credit | ToS forbids showing Google routes on non-Google maps | no | Closest to "Google Maps", but the ToS conflicts with custom TFT rendering. Not recommended. |
| **Valhalla** (OSM) | REST / self-host | **yes (`motorcycle` costing)** | no (historical only) | free (self-host) / FOSSGIS demo for dev | MIT; data ODbL (attribution) | yes (tiles on device, heavy) | **Used for the test fixture.** Recommended primary router. |
| OSRM | REST | no standard profile | no | free self-host | BSD | yes | Fast but car-only out of the box. |
| GraphHopper | REST / self-host | via custom model | paid tier | free OSS / paid API | Apache | yes | Viable alternative. |
| MapLibre Native | renderer | n/a | n/a | free | BSD | yes | GPU-based, so it can't render in the background on iOS. Fine for the in-app (foreground) map. |

**Recommendation:**
- Routing: Valhalla `motorcycle` costing behind the `RouteProvider` interface. Use the public demo
  for development only, then self-host (e.g. on the Arch laptop or a small VPS) or use a paid host.
  Any paid option needs your approval first.
- ETA: optionally blend in MapKit's traffic ETA.
- Map: our own CPU vector renderer drawing OSM roads fetched for the route corridor.

Third-party routes won't exactly match Google Maps routes or its motorcycle mode.

## 4. What was built (this branch)

```
navcore/   (Kotlin Multiplatform: jvm + iOS targets, no platform deps in commonMain)
  geo/       LatLng, local projection, Polyline (snap / along / slice)
  route/     Route + Maneuver (types map to NaviLite turn-icon ordinals), Valhalla fixture parser,
             GraphRouter (offline A*, one-ways, roundabouts; for sim rerouting only)
  map/       RoadNetwork (OSM fixture graph)
  guidance/  NavigationSession: route matching, next maneuver, ETA, off-route + wrong-way
             detection, automatic reroute, GPS-loss dead reckoning, arrival
  sim/       GpsSimulator: speed profile, noise, pause, signal loss, real wrong turns
  render/    DashCanvas (CPU drawing interface), DashRenderer (TFT layout), TurnIcons, themes
  link/      NavInfoPayloads (svc 1/2/3/4), SimDash (dash-side protocol model), LinkModel (BT
             bandwidth/latency/jitter/loss/corruption), PhoneSender (port of the iOS pushLoop),
             SimPipeline (session lifecycle + reconnect), metrics
  fixtures/  Quezon City OSM roads + Valhalla motorcycle route (ODbL)
navsim/    Swing/Java2D desktop simulator (see docs/SIMULATOR.md)
```

Design decisions:
- **Reuse, don't fork, the codec.** `navcore` compiles composeApp's
  `protocol/{NaviLiteCodec,Auth,Crc32Mpeg2,ServiceType}.kt` directly via `srcDir`. *Tech debt:*
  before composeApp depends on navcore, move `protocol/` into navcore so the classes aren't
  duplicated.
- **Production code untouched.** Mirroring (Android + iOS) and `EAConn`/RFCOMM are unchanged. The
  mock transport lives only in `navcore/link` + `navsim`.
- **Deterministic time.** The engine, simulator and transport advance only via explicit clocks, so
  rides and link faults replay identically.
- **Two output channels.** JPEG map frames (rich) plus native guidance frames (tiny, robust). Press
  `I` in the simulator to see the native-only fallback.

## 5. Next steps

1. **iOS PoC (needs a Mac or a macOS CI runner to build; can't be done on Windows).** Add a
   "Native nav" mode in the main app: `CLLocationManager` (background) → `navcore` (Kotlin/Native
   framework) → CoreGraphics `DashCanvas` → `CGImageDestination` JPEG → existing `EAConn`. It
   should send a frame with position, heading and a timestamp, and log every send/ACK/failure to the
   App Group debug log. Lock the phone and check whether frames keep flowing.
2. Corridor map data: fetch OSM roads along the route (Overpass, or Valhalla `trace_attributes`)
   and cache them.
3. Destination search: offline Overture places pack + Nominatim/Photon (see SEARCH.md). Not MapKit `MKLocalSearch`: Apple's terms (DPLA Attachment 6 §2.4) allow Apple map data only on an Apple map.
4. Calibrate the `LinkProfile` estimates from real `PillionExt: FPS …` log lines.
5. Hardware checklist: `docs/HARDWARE_TEST_CHECKLIST.md`.

## 6. Blockers needing you

- **macOS build host** for the iOS work. Options: your own Mac, a cloud Mac, or GitHub Actions
  macOS runners on *your* fork. Pushing to a fork needs your go-ahead.
- **Physical test** of the PoC, parked, with the phone locked.
- Approval before using any paid routing/hosting.
