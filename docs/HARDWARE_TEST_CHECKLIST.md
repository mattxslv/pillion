# Hardware validation checklist (NMAX Tech MAX, parked)

**Always parked, stand down, engine off or idling.** Each test takes about 5 minutes. Afterwards,
export the Pillion debug log (Settings → share log).

| # | Test | Pass criteria | Record |
|---|---|---|---|
| 1 | Connect (StreetCross force-quit, NAV mode on dash) | Log shows `CCU 006-B3952-xx — dash 480x234` | Exact part number (confirms NMAX = XMAX CCU family) |
| 2 | Mirroring still works (regression) | Unchanged from before this branch | — |
| 3 | Native frame displays | Full-panel UI, nothing cropped, text sharp | Photo of TFT |
| 4 | GPS on dash | Position/heading update about 1 Hz while walking the bike a few metres | — |
| 5 | **Lock phone, 10 min** | Timestamp on TFT keeps advancing | Minutes until first stall; log lines |
| 6 | Pocket + locked, ignition off→on | Session re-establishes by itself | Seconds to reconnect |
| 7 | Native info only (svc 4) | Dash draws its own turn icon/distance/road | Photo; confirms string encoding |
| 8 | Frame rate | `PillionExt: FPS …` / native-mode log | fps, KB/frame, ack ms (calibrates the simulator) |
| 9 | Latency | Film phone + TFT together with a stopwatch on screen | ms |
| 10 | Battery | % drop over 30 min, locked | %/h |

Riding tests (navigation accuracy, rerouting) only after tests 1–8 pass while parked.

## Handlebar switches (parked)

1. NAV TEST > Demo ride > Start; the dash shows the map.
2. Press each switch / dash menu item you have (menu, up/down, zoom, any nav item), one at a time,
   writing down the order.
3. NAV TEST > Share log, and look for `dash -> phone svc=…` lines. Each one says which request a
   switch sent (51/52 zoom, 49 stop, 50 skip, 53/54 home/office, 48 start). If no lines appear, the
   NMAX doesn't forward its switches to the phone, and the in-app buttons are the fallback.
