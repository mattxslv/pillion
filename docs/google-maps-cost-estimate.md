# Google Maps Platform: cost and feasibility estimate for the NMAX navigation app

Research only (19 Dec 2026). No billing was enabled and no Google API was called. Prices and terms were read from
Google's official pages on 19 Dec 2026. Google can change them without notice, so check again before you sign up.

Exchange rate used: **US$1 = ₱64.15**. This is the BSP reference rate around 18 Dec 2026, taken from
[taxcalculator.com.ph's BSP rate copy](https://taxcalculator.com.ph/exchange-rates/usd-to-php); the
[BSP bulletin of 11 Dec](https://www.bsp.gov.ph/Lists/RERB/Attachments/2416/11Dec2026.pdf) gives ₱64.05.

---

## 1. Current implementation findings

| Item | What the code does today | Where |
|---|---|---|
| Viewport | 480 × 234 px. The map fills it, or sits beside the left card. | `DashRenderer.render` |
| Tile size | 256 × 256 raster tiles, URL template `{z}/{x}/{y}` | `DashCanvas.tile`, `DashRenderer.drawTiles` |
| Zoom choice | Auto zoom is 0.8–2.5 m/px, depending on speed and the distance to the next turn, times 1.4^(±zoom steps). The sharp layer `zMax = ceil(log2(156543·cos(lat)/mpp))` lands on **z17–z18** in Manila. A **coarse layer 3 levels lower (z14–z15)** is drawn under it so the screen never has holes while tiles load. | `autoMpp`, `drawTiles` |
| Rotation / tilt | The map is heading-up. Tiles are found with a quadtree over the rotated (and, in 3D, tilted) view, so rotation needs no extra margin. The 3D look-ahead view shows ~4× more ground ahead, which means more tiles. | `drawTiles`, `updateCamera` |
| Tile cache | Decoded tiles are kept in memory: **200 tiles, oldest dropped first**. Each tile is requested once while it loads, with at most 8 downloads at a time. Requests use `URLSession.shared` with `.returnCacheDataElseLoad`, so iOS's on-disk HTTP cache answers repeats. | `ScriptEngine.swift` `tileImage` |
| Prefetching | None. Only tiles the current frame needs are requested. | — |
| Failed tiles | A non-200 answer isn't cached, so the tile is **requested again on the next frame** (no back-off). | `ScriptEngine.swift` |
| GPS | Core Location `BestForNavigation`, ~1 fix/s while moving and every ~3–4 s when still. The camera eases between fixes. | `NativeNavSession.swift` |
| Frame rate | Up to 15 fps, with rendering held to ≈50 % duty. 4–15 fps measured, depending on the link. | `NativeNavSession.swift` |
| Tile reuse across frames | **Yes.** Every frame draws from the in-memory cache, so fps does not create tile requests; only *new ground* does. | — |
| Where tiles are used today | Satellite view (Esri World Imagery) and the zoomed-out grey base map (Esri Canvas). The normal map is drawn from OpenStreetMap road data (Overpass). | `DashRenderer` |

**15 fps does not mean 15 tile requests per second.** Measured below: about 0.5–1 new tile per second at city
speeds.

---

## 2. Tile-request estimation method

### 2.1 Local simulation (no network)

`navcore/src/jvmTest/kotlin/app/pillion/nav/TileUsageSimTest.kt` rides the real 4.38 km Quezon City test route.
The route is Valhalla/OSM data and the GPS simulator stops at turns and accelerates realistically. The ride uses
the **real renderer and camera** at the dash frame rate and a tile layer drawn every frame. The test records each
tile URL the renderer asks for and models the app's cache (200 tiles, oldest out, one request per tile).

Run it with `./gradlew :navcore:jvmTest --tests app.pillion.nav.TileUsageSimTest`. Results go to
`navcore/build/tile-usage-sim.txt`.

| Run | Minutes | Frames | Unique tiles | Requests with the 200-tile cache | **Tiles per km** | Max tiles in one frame | Zoom mix |
|---|---|---|---|---|---|---|---|
| 2D, 25 km/h city | 10.5 | 7,626 | 186 | 186 | **42** | 19 | z14:5 z15:11 z17:58 z18:112 |
| 2D, 40 km/h | 6.9 | 5,001 | 197 | 197 | **45** | 18 | z14:7 z15:11 z17:66 z18:113 |
| 2D, 60 km/h | 5.3 | 3,813 | 223 | 224 | **51** | 18 | z14:7 z15:11 z16:26 z17:70 z18:109 |
| 3D tilt, 40 km/h | 6.9 | 5,001 | 327 | 339 | **77** | 27 | z14:7 z15:16 z16:50 z17:115 z18:139 |
| 2D, 40 km/h, 15 fps | 6.9 | 6,294 | 198 | 198 | **45** | 19 | same as 12 fps |

What the simulation shows:

- **Cost scales with distance ridden, not with time or fps.** 12 fps and 15 fps gave the same count. A stopped
  bike (traffic, red lights) requests almost nothing.
- The 200-tile cache is big enough: within one ride, requests ≈ unique tiles (one wasted re-download in 2D at
  60 km/h, 12 in 3D).
- About 8 % of tiles are the coarse z14–15 layer. Dropping it would save ~8 % but shows blank patches while loading.
- **3D tilt costs ~1.7× more** than 2D.

### 2.2 From tiles per km to tiles per riding hour

| Case | Average speed over the ride (stops included) | Tiles / km | Extra | **Tiles / riding hour** |
|---|---|---|---|---|
| Best | 15 km/h (Metro Manila traffic) | 40 | −50 %: the same commute every day, with the iOS HTTP cache reusing tiles that are still valid under Google's `max-age` | **≈300** |
| Expected | 22 km/h | 45 | +20 % for zoom presses, detours/reroutes, the app restarting mid-ride | **≈1,190** |
| Worst | 35 km/h (open roads) | 77 (3D tilt always on) | +50 % for frequent zooming, restarts, a cold cache every ride, failed-tile retries | **≈4,040** |

Assumptions:
- **No cross-day reuse in "expected" or "worst".** Google's `Cache-Control max-age` for 2D tiles isn't published,
  and the client must obey it, so we can't count on it.
- **One tile = one billable event**, as listed on the pricing page.
- `createSession` billing isn't stated in the docs (unknown; one call per ~2 weeks, so negligible either way).

---

## 3. Riding scenarios

| Scenario | Riding | Hours / month |
|---|---|---|
| Light | 30 min/day × 10 days | 5 |
| Regular commuting | 1 h/day × 22 days | 22 |
| Heavy | 2 h/day × 26 days | 52 |
| Extended | 4 h/day × 30 days | 120 |

## 4. Expected monthly 2D tile requests

Free allowance for **Map Tiles API, 2D Map Tiles (Essentials): 100,000 per month**, then **US$0.60 per 1,000** up to 1 M.

| Scenario | Best | Expected | Worst |
|---|---|---|---|
| Light | 1,500 | 5,940 | 20,212 |
| Regular | 6,600 | 26,136 | 88,935 |
| Heavy | 15,600 | 61,776 | **210,210** |
| Extended | 36,000 | **142,560** | **485,100** |

Bold = over the 100,000 free tiles.

---

## 5. Routing and destination search

**Routes API (Compute Routes)**
- Free each month: Essentials 10,000, Pro 5,000, Enterprise 1,000.
- Price after that: US$5, US$10 and US$15 per 1,000 respectively.
- `TRAFFIC_AWARE` / `TRAFFIC_AWARE_OPTIMAL` make a request **Pro**. **Two-wheeler routing makes it Enterprise.**
  So a motorcycle route with traffic is Enterprise: 1,000 free per month, then US$15 per 1,000.

**Places API (New)**
- Autocomplete requests: 10,000 free, then US$2.83 per 1,000. Autocomplete session usage is free (unlimited).
- Place Details Essentials: 10,000 free.
- Text Search Pro: 5,000 free, then US$32 per 1,000.
- Text Search Essentials (IDs only): free.
- Geocoding: 10,000 free.

**Usage model**
- About 2 rides per riding day.
- Each ride: 1 route request (alternatives come back in the same response) plus reroutes. Expected 2 reroutes,
  worst 10.
- Each ride: 1–5 destination searches (autocomplete keystrokes plus one details call).

| Scenario | Rides | Route requests (worst) | Searches (worst) | Cost |
|---|---|---|---|---|
| Light | 20 | 220 | 100 + autocomplete | US$0 |
| Regular | 44 | 484 | 220 + autocomplete | US$0 |
| Heavy | 52 | 572 | 260 + autocomplete | US$0 |
| Extended | 60 | 660 | 300 + autocomplete | US$0 (Enterprise routes still under 1,000) |

Even in the worst case, routing and search stay inside their own free allowances. Each SKU has its own allowance;
they aren't pooled.

---

## 6. Total monthly cost (tiles + routes + search)

| Scenario | Best | Expected | Worst |
|---|---|---|---|
| Light | US$0 / ₱0 | US$0 / ₱0 | US$0 / ₱0 |
| Regular | US$0 / ₱0 | US$0 / ₱0 | US$0 / ₱0 |
| Heavy | US$0 / ₱0 | US$0 / ₱0 | **US$66.13 / ₱4,242** |
| Extended | US$0 / ₱0 | **US$25.54 / ₱1,638** | **US$231.06 / ₱14,822** |

A billing account with a payment method is still needed to get an API key; Google bills a card at the end of
the month. **Budget alerts do not stop spending.** A **per-day quota** on the Map Tiles API is a real hard cap:
Google says "To put a hard cap on usage of an API, lower its per-day quota", and requests fail for the rest of the
day once it's reached. A cap of **3,000 tiles/day** (≈93,000/month) keeps the bill at US$0, but on a very long
riding day the map would stop loading new areas.

## 7. Official pricing and terms links

- Pricing: https://developers.google.com/maps/billing-and-pricing/pricing
- Cost control and quotas: https://developers.google.com/maps/billing-and-pricing/manage-costs
- Map Tiles API policies: https://developers.google.com/maps/documentation/tile/policies
- Map Tiles session tokens: https://developers.google.com/maps/documentation/tile/session_tokens
- Routes API SKUs: https://developers.google.com/maps/documentation/routes/usage-and-billing
- Platform Terms of Service (last modified 26 Aug 2026): https://cloud.google.com/maps-platform/terms
- Service Specific Terms (last modified 16 Dec 2026): https://cloud.google.com/maps-platform/terms/maps-service-terms

---

## 8. Licensing risks (the real blocker)

Personal or non-commercial use gets **no exemption**. The terms apply to any "entity or person".

| Question | Verdict | Basis |
|---|---|---|
| Show Google tiles on the **NMAX TFT** | **Likely prohibited** | §3.2.3(f) *No Use in Embedded Vehicle Systems*: "Customer will not use the Google Maps Core Services in connection with any Customer Application **or device embedded in a vehicle**." The NMAX TFT is a display embedded in a vehicle. The phone is the app, but the tiles end up on the embedded dash. The only exception in the service terms is Large Vehicle Routing (trucks). |
| Render tiles into JPEG and send them over Bluetooth | Ambiguous at best | Allowed only as "visualization" (policies). Re-encoding and sending to another device isn't addressed. Combined with the row above, it points to a vehicle-embedded display. |
| Personal motorcycle navigation app | Restricted | §3.2.3(d): no "real-time navigation functionality substantially similar to" Google Maps, and no substitute for the Google Maps app. §3.2.1(c)(i) bans "High Risk Activities". §13: the services are "for planning purposes only". |
| Temporary tile caching | Allowed only as HTTP says | The client "must respect the `max-age` … `stale-while-revalidate` … `must-revalidate`" and `private`. No pre-fetching, no storing, no offline use, no bulk download. **Today's code (`.returnCacheDataElseLoad`) ignores max-age and would need changing.** |
| Navigation overlays (our route line, arrow, cards) | Probably allowed if everything else is Google | Your own overlays on a Google map are normal use. But §3.2.3(e) bans using Google with or *near* a non-Google map in the same app. Our OSM road drawing, Esri satellite/base tiles and Overpass roads would all have to go from the Google build. Routes and Places content (service terms 15.2, 20.2) may never be shown on a non-Google map. |
| Heading-up rotation and 3D tilt | Not addressed | The policies have no rule on transforming tiles. "Don't create content based on Google Maps Content" is about tracing or deriving data, not rotation. Low risk, but not explicitly allowed. |
| Attribution | Required and costly in space | Google Maps logo 16–19 dp tall with clear space, plus the full data-attribution string (usually bottom right), on a 480×234 frame. |
| API key in a sideloaded app | Security risk | The key ships inside the IPA. Restrict it to the iOS bundle ID and to the Map Tiles, Routes and Places APIs, and never commit it to git. |

## 9. Ways to keep costs down (all within Google's rules)

1. **Stay 2D.** The 3D look-ahead view costs ~1.7× more tiles.
2. **One tile layer.** Drop the coarse z14–15 layer (−8 %), or fetch it only at higher speeds.
3. **Fewer zoom levels.** Clamp auto zoom so the sharp layer stays on z17 (round mpp to a tile level), instead of
   switching between z17 and z18.
4. **Viewport-only fetching.** This already happens; keep it, with no prefetch along the route (prefetch is
   prohibited anyway).
5. **Obey HTTP caching instead of ignoring it.** Use `.useProtocolCachePolicy` and ETag revalidation (a 304 may be
   cheaper; Google doesn't say). Keep the in-memory 200-tile cache within the tiles' max-age.
6. **Back off on errors.** Today a failed tile is re-requested every frame. Add exponential back-off so outages
   can't run up requests.
7. **Use `scale=1`, no `highDpi`.** The dash is low-resolution; 2×/4× tiles look the same and are bigger.
8. **Set a per-day quota** (hard cap) plus a budget alert.
9. **Routes:** one request per destination (with alternatives), reroute online only after the offline reroute
   (already in the app) disagrees, and skip `TRAFFIC_AWARE` unless you want it (two-wheeler already makes it
   Enterprise).

## 10. Is Google Maps practical for this project?

- **Financially: yes, for one rider.** Light to heavy riding stays inside the free 100,000 tiles in the expected
  case. Only 4 h/day every day, or the worst-case habits (3D always on, long fast rides), go over, at roughly
  US$25–230 / ₱1,600–14,800 a month. A per-day quota can hold it to US$0.
- **Legally: not really.** Showing Google tiles on the NMAX's built-in dash runs straight into §3.2.3(f), the ban
  on devices embedded in a vehicle. It also fits awkwardly with §3.2.3(d) (real-time navigation like Google Maps)
  and §3.2.3(e) (no mixing with our OSM/Esri maps). Personal use doesn't exempt it. This is our reading of the
  terms, not legal advice, but the plain text is against this exact use.
- **Recommendation:** keep a non-Google map whose licence allows this use (OpenStreetMap-based tiles or
  self-hosted vector tiles), and keep Google out of the dash image.
