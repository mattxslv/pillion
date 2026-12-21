<p align="center">
  <img src="art/icon.png" alt="Waypoint logo" width="150" height="150">
</p>

<h1 align="center">Waypoint</h1>

<p align="center">
  <img src="https://img.shields.io/badge/status-alpha-orange" alt="alpha">
  <img src="https://img.shields.io/badge/platform-Android-3DDC84" alt="Android">
  <img src="https://img.shields.io/badge/iOS-experimental-A2AAAD?logo=apple&logoColor=white" alt="iOS experimental">
  <img src="https://img.shields.io/badge/license-PolyForm%20NC-blue" alt="PolyForm Noncommercial">
</p>

> **Based on [Pillion](https://github.com/alexandrevega/pillion)** by Alexandre Vega and contributors.
> Waypoint keeps Pillion's dash connection (the NaviLite protocol work) and adds native turn-by-turn
> navigation for the Yamaha NMAX dash, its own map renderer, a ride simulator, and a new look.
> Personal, non-commercial project under the same [PolyForm Noncommercial](LICENSE.md) license.

> **🚧 Alpha.** Rough and changing. **iOS is experimental** and runs via sideload; see
> [docs/IOS-SIDELOAD.md](docs/IOS-SIDELOAD.md).

**Navigation and screen mirroring on a Yamaha motorcycle TFT dash over Bluetooth**, instead of being
limited to Garmin StreetCross.

Waypoint is an independent, reverse-engineered implementation of the **NaviLite** protocol (the same
protocol Garmin StreetCross uses to project navigation to the dash), built for interoperability. It
is **not** affiliated with, authorized by, or endorsed by Yamaha or Garmin.

See **[docs/COMPATIBILITY.md](docs/COMPATIBILITY.md)** for confirmed bikes.

## Install (Android)

1. Download the latest APK from [**Releases**](../../releases).
2. Sideload it (enable "install unknown apps" for your browser/file manager).
3. Pair your phone to the bike's Bluetooth as you normally would.
4. On the bike, **select the navigation screen** on the TFT.
5. Open **Waypoint**, grant the screen-capture prompt, and tap **Start**. Then open Waze/Maps in
   **landscape**.

> Note: only run **one** projection app at a time — close Garmin StreetCross / Yamaha MyRide first,
> or they'll fight Waypoint for the connection.

## Updates

Waypoint checks **[GitHub Releases](../../releases)** once on launch and shows an in-app **"Update
available"** banner (with the changelog) when a newer build exists — tap **Get** to download the new
APK. Each release also lists what changed; see **[CHANGELOG.md](CHANGELOG.md)**.

## How it works

Waypoint speaks **NaviLite** over Bluetooth Classic RFCOMM (SPP UUID `0x7220`): a small framed
protocol with a CRC-32/MPEG-2 checksum, a trivial de-obfuscate-and-echo handshake, and a JPEG image
channel. Your screen is captured, scaled to 480×240, JPEG-encoded, and streamed frame-by-frame.

The full wire spec is documented in **[docs/PROTOCOL.md](docs/PROTOCOL.md)**.

## Build from source

A Kotlin Multiplatform + Compose Multiplatform project; the shared code is in `composeApp` and the Android app in `androidApp`.
Requires the Android SDK + JDK 17 (or just Android Studio).

```bash
git clone https://github.com/mattxslv/pillion.git
cd pillion
./gradlew :androidApp:assembleDebug   # -> androidApp/build/outputs/apk/debug/
./gradlew :composeApp:testAndroidHostTest   # protocol unit tests (CRC + auth vectors)
```

Or open the project in Android Studio and Run. The shared protocol/engine lives in
`composeApp/src/commonMain` (also driving the iOS app in `composeApp/src/iosMain` + `iosApp/`);
Android specifics are in `composeApp/src/androidMain`. For the iOS build see
[docs/IOS-SIDELOAD.md](docs/IOS-SIDELOAD.md).

## License

**[PolyForm Noncommercial 1.0.0](LICENSE.md)** — free to use, modify, and share for **non-commercial**
purposes. Commercial use requires a separate license. This is a hobby / interoperability project.

## Legal / disclaimer

- Independent interoperability project. **Not affiliated with Yamaha or Garmin.** "Yamaha", "Garmin",
  "StreetCross", and "Motorize" are trademarks of their respective owners, used here only descriptively;
  Waypoint is not endorsed by or sponsored by them.
- Contains **no** Garmin/Yamaha code or binaries — only an original, independent implementation of an
  observed protocol and original documentation of it.
- Provided **as-is, with no warranty.** Use at your own risk; you are responsible for safe and lawful
  use. See [LICENSE.md](LICENSE.md) and [SAFETY.md](SAFETY.md).

## Credits

Waypoint is built on [Pillion](https://github.com/alexandrevega/pillion) by
[@alexandrevega](https://github.com/alexandrevega) and contributors, who reverse-engineered the NaviLite
protocol and built the original app. Pillion's community is on [Discord](https://discord.gg/mxNV97QUnB).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Bug reports, bike-compatibility reports, and PRs welcome.
