# NMAX dashboard simulator (Windows)

Test the native-navigation pipeline without the bike or iPhone:

GPS sim → guidance engine → TFT renderer → JPEG → simulated Bluetooth → simulated Yamaha CCU → decoded image.

## Requirements

- JDK 17+ on `PATH` (tested with Microsoft OpenJDK 21). Gradle is downloaded automatically.
- Android SDK: the root build includes Pillion's Android modules, so Gradle needs `local.properties`
  with `sdk.dir=...` (e.g. `sdk.dir=C:/Users/<you>/AppData/Local/Android/Sdk`). It's gitignored.

## Launch

```bat
run-simulator.cmd
run-simulator.cmd --scale 3 --theme night
run-simulator.cmd --link congested --fps 20
run-simulator.cmd --headless --duration 120 --out navsim-out
run-simulator.cmd --tcp-dash 7220
run-simulator.cmd --help
```

- `--headless` writes PNGs and `stats.csv`.
- `--tcp-dash` turns the simulator into a dash that a Pillion Debug build can stream to over TCP.

On Linux/Git Bash use `./run-simulator.sh` with the same flags. The first run takes a minute while
dependencies download.

## Window

- **Top left:** the simulated TFT at integer scale (nearest-neighbour, pixel-accurate). This is the
  JPEG the dash decoded *after* the simulated link, so compression and frame drops are visible.
- **Bottom left:** the phone-side render at 1:1 (480×234).
- **Right:** live diagnostics, dash native-info state, keys, and the event log.

| Key | Action |
|---|---|
| Space | pause/resume the bike |
| G | GPS signal loss on/off (watch dead reckoning, then the "GPS signal lost" banner) |
| D | wrong turn at the next junction with a real side road → off-route → automatic reroute |
| C | cut/restore the Bluetooth link → reconnect |
| L | cycle link profile: typical / congested / lossy / ideal |
| F | cycle fps cap 10/15/20/30/60 |
| Q / A | raise/lower max JPEG quality |
| I | images on/off (native svc 1–4 guidance only) |
| T | day/night theme |
| S | screenshot (`navsim-out/screenshots/phone-*.png` + `dash-*.png`) |
| + / − | simulation speed (navigation clock only; the transport stays real-time) |
| R | restart the route |

## What's simulated vs real

| Real (reused) | Simulated |
|---|---|
| Pillion's `NaviLiteCodec`, CRC, `Auth` | Bluetooth link (bandwidth/latency/jitter/loss), with **estimated** presets |
| Handshake, setup burst, IMAGE/ACK flow, 2-frame window, adaptive quality (ported logic) | Dash decode time (55 ms, estimate) and the 480×234 size check |
| Quezon City OSM roads, Valhalla motorcycle route | GPS (1 Hz, 2 m noise) |

FPS numbers are simulator results, not dash measurements. Desktop rendering runs at about 60 fps.
The dash-shown fps is limited by the link model (about 13–14 fps on `typical`). Java's JPEG
quality scale differs from iOS CoreImage, so byte sizes are indicative only.

## Tests

```bat
gradlew.bat :navcore:jvmTest :navsim:test
```

Pillion's own suite is `gradlew.bat :composeApp:testAndroidHostTest`.

## Refreshing fixtures

`tools/fixtures/build_fixtures.py` converts an Overpass JSON + Valhalla route JSON into
`navcore/fixtures/*.txt`. Commands are in the script header. Data © OpenStreetMap contributors (ODbL).
