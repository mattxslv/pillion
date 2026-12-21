# Handoff — Waypoint (fork of Pillion)

Last updated: 2026-12-21. Branch: `feature/nmax-native-navigation` (all work lives here; `main` = upstream Pillion).

## Objective
Make the app our own: rebrand Pillion as **Waypoint** (name + Google-style look), keep its internals
(NaviLite dash protocol, native NMAX navigation in `navcore`/`navsim`). Personal, non-commercial
(PolyForm NC — keep the "Copyright 2026 the Pillion authors" notice and the Pillion credit).

## Done
- `1b89bc6` Rebrand as Waypoint with a Google-style look (pushed):
  - User-facing name "Waypoint" on Android, iOS, share ("Waypoint Nav") and broadcast ("Waypoint Mirror") extensions.
  - IDs: Android `app.waypoint`; iOS `app.waypoint`, `.broadcast`, `.navshare`; app group `group.app.waypoint`; URL scheme `waypointnav`.
  - Source/update links → `mattxslv/pillion`. Settings credit "Based on Pillion by @alexandrevega".
  - Google Material palette in `ui/Theme.kt`, pill buttons, outlined 24dp cards, new Home top bar + bike chip.
  - New icon (white pin + nav arrow on #1A73E8). Sources: `art/icon.svg` (full) and `art/icon-foreground.svg` (Android adaptive foreground).
  - `Pillion.ipa` → `Waypoint.ipa` (build script, workflows, docs).
- Android emulator: AVD `waypoint` (Pixel 7, API 36 google_apis x86_64) + `./run-emulator.sh`
  (starts emulator if needed, `installDebug`, opens the app).

## Intentionally not renamed
Kotlin packages `app.pillion.*`, log tags (`Pillion`, `PillionExt:`), Xcode target names, navsim window
titles, GitHub repo name (the app fetches `navcore.js` and map data from `mattxslv/pillion` URLs).

## Test results
- `./gradlew :androidApp:assembleDebug :composeApp:testAndroidHostTest` — pass (2026-12-21). APK: package `app.waypoint`, label "Waypoint".
- iOS: cannot build on Linux. Check the latest CI "iOS native-nav IPA" run on this branch (was still queued at checkpoint):
  `gh run list --repo mattxslv/pillion --limit 3`
- Emulator (2026-12-21): onboarding, bike selection, Home and Settings checked in light theme; look correct. Dark theme not checked yet.

## Known risks / open issues
- New app ID = separate install; old Pillion settings don't carry over; Sideloadly treats it as a new app.
- `androidApp/src/main/assets/adi-registration.properties` is upstream's Google developer-verification
  token for `app.pillion`; it does not cover `app.waypoint`. adb/emulator installs unaffected; sideloading
  on certified devices may need our own registration later.
- The iOS-only SwiftUI "NAV TEST" panel (`iosApp/iosApp/NativeNav/NativeNavPanel.swift`) was not restyled.
- Still open from before (docs/PERF_CHECKLIST.md): bike black flashes (frame cap in `44fb4f8` not yet bike-tested),
  map jumping every ~0.4 s, CI `sim-e2e` 4.4 s draw frame.

## Settings audit (2026-12-21, pre-existing upstream behaviour, not fixed)
- Image quality / Max frame rate: apply to screen mirroring only, but are not saved (reset to 40 / 15 on app restart).
- iOS clamps fps to 5..30, so slider values 1-4 fall back to 15.
- Virtual Display (Android only) ignores the quality slider (fixed 40).
- Native NMAX navigation (NAV TEST) ignores both sliders; it has its own JPEG sizing in `NativeNavSession.swift`.
- Safety: tag `pre-waypoint` = last commit before the rebrand. SDL app name kept as "Pillion" (sent to the dash).

## Next steps
1. `./run-emulator.sh`, check dark theme (Settings › Appearance › Dark) and tweak `ui/Theme.kt` / screens as wanted.
2. Check the iOS IPA CI run; fix any Swift/plist build errors.
3. Next bike ride: confirm black flashes are gone; grab a log.

## Setup on another machine
`git clone https://github.com/mattxslv/pillion && cd pillion && git checkout feature/nmax-native-navigation`,
`echo "sdk.dir=$HOME/Android/Sdk" > local.properties`. Emulator: install `emulator` +
`system-images;android-36;google_apis;x86_64` with sdkmanager, then
`avdmanager create avd -n waypoint -k 'system-images;android-36;google_apis;x86_64' -d pixel_7`.
