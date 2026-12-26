# Data sources, licences and external providers

Engineering review of every dataset and online service Waypoint uses or might use: licence, cost, whether it
may be stored offline on the phone, what attribution it needs, and whether it fits Waypoint's design (offline
packs plus our own OpenStreetMap renderer on a motorcycle dash). **This is not legal advice.** All pages were
read on **2026-12-27**, unless noted. Terms change, so re-check before any release.

Nothing here was enabled, registered, accepted or paid for. No accounts or API keys were created.

## 1. Summary table

"Offline OK?" means: may we keep the data on the phone (packs, caches) indefinitely?

| Source | Licence / terms | Cost | Offline OK? | Attribution text | Verdict |
|---|---|---|---|---|---|
| OpenStreetMap data (via Geofabrik extract) | ODbL 1.0 | free | yes | "© OpenStreetMap contributors" (link openstreetmap.org/copyright) | **use** (in use). Published packs need an ODbL notice (§2.1) |
| Geofabrik download server | ODbL data; free service | free | yes | "Data © OpenStreetMap contributors" (Geofabrik credit optional) | **use** (in use, CI download) |
| Overture Maps Places | per record: CDLA-Permissive-2.0 (Meta, Microsoft, others), Apache-2.0 (Foursquare), CC0 (AllThePlaces) | free | yes | "Places © Overture Maps Foundation" + per-source lines + Foursquare NOTICE | **use** (in use). Add the Foursquare NOTICE and the CDLA text to the published pack (§2.3) |
| Wikidata | CC0 1.0 (structured data) | free | yes | none required (credit as courtesy) | **use** |
| PSA PSGC (codes and names) | PSA open data, CC BY 4.0 per PSA's open-data classification (PSA pages blocked our fetch; §2.5) | free | yes | "Source: Philippine Statistics Authority (PSGC)" | **use** with credit. Confirm the licence by hand |
| OCHA COD-AB Philippines (HDX `cod-ab-phl`) | CC BY 3.0 IGO (HDX API `license_id: cc-by-igo`) | free | yes | "Boundaries: NAMRIA and PSA, via OCHA (COD-AB), CC BY 3.0 IGO" | **use** with credit (barangay/town polygons) |
| faeldon/philippines-json-maps | repo MIT; data CC BY 3.0 IGO (COD-AB) | free | yes | MIT notice + the COD-AB line above | **use** with both notices |
| GeoNames | CC BY 4.0; web services 10,000 credits/day, 1,000/hour per `username` | free | yes (dump) | "GeoNames (geonames.org), CC BY 4.0" | **use** the dump only if needed. The web service needs an account (not allowed) |
| DOH NHFR (health facilities) | no licence found; no bulk download found | free to view | unknown | n/a | **don't use** until a licensed bulk file exists (do not scrape the site) |
| DepEd school masterlist (data.gov.ph) | data.gov.ph "Open" (default: free, credit the agency) | free | yes | "Source: Department of Education, via data.gov.ph" | **needs approval / low value**: address only, no coordinates |
| Nominatim (nominatim.openstreetmap.org) | OSMF usage policy, ODbL results | free | cache yes (results are ODbL) | "© OpenStreetMap contributors" | **use** within policy (in use) |
| Photon (photon.komoot.io) | "be fair, heavy use throttled"; OSM data ODbL | free | cache yes (results are ODbL) | "© OpenStreetMap contributors" | **use** lightly (in use) |
| Valhalla (valhalla1.openstreetmap.de, FOSSGIS) | FOSSGIS terms: 1 req/s, identifying UA, no heavy use | free | routes may be kept | "Routing: Valhalla, FOSSGIS, © OpenStreetMap contributors" | **use** (in use). Optionally add `X-Client-Id` |
| Overpass (overpass-api.de and mirrors) | about 10,000 queries/day and 1 GB/day; "apps relying on public instances" discouraged | free | yes (ODbL) | "© OpenStreetMap contributors" | **use sparingly** (in use for route corridors). The offline pack should stay the main source |
| Esri World Imagery / Canvas tiles (server.arcgisonline.com) | Esri Master License Agreement; Esri says an ArcGIS account/licence is needed even though keyless access works | free tier needs an account | no (no offline export without a subscription) | "Imagery © Esri, Maxar, Earthstar Geographics, and the GIS User Community" / "© Esri" | **needs approval** (in use, keyless). See §2.9 |
| OpenFreeMap (tiles.openfreemap.org) | MIT software; OSM data ODbL; OpenMapTiles schema | free, no key | offline downloads ≤ 3,000 tiles / 50 MB each, ≤ 4 parallel requests, unique UA | "© OpenMapTiles © OpenStreetMap contributors" (OpenFreeMap credit optional) | **use** for a phone confirmation map (MapLibre) |
| Protomaps basemap / PMTiles | ODbL Produced Work; code BSD | free (self-host a `pmtiles extract`) | yes | "© OpenStreetMap contributors" (+ "Protomaps" courtesy) | **use** for an offline confirmation map |
| MapLibre Native (iOS) | BSD-2-Clause | free | n/a (library) | BSD-2 copyright notice in the notices file | **use** if a GPU confirmation map is added (foreground only) |
| Geoapify | own terms; OSM/OpenAddresses-based; storage of results allowed | free 3,000 credits/day, 5 req/s; paid from $59/month | yes (stated on their site) | "Powered by Geoapify" (free plan) + "© OpenStreetMap contributors" | **don't use (no gain)**: same OSM data as Nominatim/Photon; needs an account |
| LocationIQ | own ToS; OSM-based | free 5,000/day, 2 req/s; paid from $45/month | free plan: cache ≤ 48 h only | "Search by LocationIQ.com" backlink + OSM | **don't use**: OSM-based, short cache, account |
| HERE Geocoding & Search | HERE Platform Terms (18 Sep 2023 version shown as current) | free tier needs an account (price page didn't load) | **no**: ≤ 30 days | HERE attribution | **don't use / needs approval**: 30-day cache; §6.3(a) bans vehicle integration (only phone screen projection is exempt) |
| TomTom Search / Places | TomTom developer terms | free 2,500/month (Search), 5–10 K (Places); no card | cache per response headers only | TomTom credit | **don't use**: licence excludes "Automotive Usage" and "Navigation Functionality" without a separate agreement |
| Foursquare Places API | Places API PAYG licence + usage guidelines | 500 (pricing table) or 10,000 (marketing card) free Pro calls/month, then $15/1,000; Premium from the first call | **no**: ≤ 30 days (stricter readings say IDs only) | "Powered by Foursquare" on every screen showing the data | **don't use** |
| Foursquare OS Places (stand-alone file) | Apache-2.0, but downloads need an account + accepting terms (HF gate or FSQ portal) since Oct 2025 | free | yes | Foursquare NOTICE | **don't use** (account/terms gate). Its PH subset already reaches us through Overture |
| Mapbox Geocoding / Search Box | Mapbox ToS + product terms | 100,000 temporary geocodes/month free; permanent $5/1,000 (no free tier); Search Box 500 sessions free | temporary: **no**; permanent: yes (paid) | Mapbox | **don't use**: "only in conjunction with a Mapbox map"; vehicle apps need a commercial licence |
| Google Places / Maps Platform | GMP Terms §3.2.3 | paid | no | — | **excluded** (see GOOGLE_SHARE_REVIEW.md) |
| Apple MapKit search | DPLA Attachment 6 | free with the developer program | no | — | **excluded** |

**Recommendation in one line:** stay on open data (OSM via our packs + Nominatim/Photon, Overture, Wikidata, PSGC
+ COD-AB boundaries). None of the commercial providers fits offline packs on a dash-rendered OSM map within
their standard terms. The two OSM-based free tiers (Geoapify, LocationIQ) add no independent evidence because
they re-serve the same OSM data we already query. If the rider ever wants a paid "second opinion" geocoder,
HERE is the only one whose standard terms allow results on a non-HERE map. It still needs written HERE
approval for the dash (vehicle-integration clause) and caps caching at 30 days, so it could only be used
online and per query. Cost and approval are both needed first.

## 2. Notes per source

### 2.1 OpenStreetMap (ODbL 1.0)

- Licence: <https://opendatacommons.org/licenses/odbl/1-0/>. Attribution guideline (OSMF, 2021):
  <https://osmfoundation.org/wiki/Licence/Attribution_Guidelines>. Produced Work guideline:
  <https://osmfoundation.org/wiki/Licence/Community_Guidelines/Produced_Work_-_Guideline>.
- **Produced work vs derivative database.** Our 480×234 JPEG dash frames and phone map views are *Produced
  Works* (images, not meant for extracting the data). They need attribution but can carry any licence. The
  map pack (`part*.bin`, roads/areas per cell), the road corridor and the routing graph *are* derivative
  databases: they are OSM data reformatted, intended to be read back as data.
- **Personal app.** ODbL share-alike (§4.4) and the access duty (§4.6) apply only when a derivative database
  (or a produced work made from one) is used **publicly**, meaning "to Persons other than You or under Your
  control". A personal app on one phone is not public use.
- **Public GitHub repo/release (the current situation).** `mattxslv/pillion` is public, and its `mapdata`
  branch publishes the map pack. That *is* public conveyance of a derivative database, so:
  - §4.2: the pack must be offered **under ODbL** and must carry the licence (text or URI) and the
    copyright notice where users would look. Today the `mapdata` branch has only
    `"attribution": "© OpenStreetMap contributors (ODbL)"` in `manifest.json` and no licence file.
    **Fix (owner of `tools/mappack` / the workflow):** write a `MAP-LICENSE.txt` next to the pack, for example:
    `Map data © OpenStreetMap contributors. This database is made available under the Open Database License
    1.0: https://opendatacommons.org/licenses/odbl/1-0/ . Source: Geofabrik extract
    philippines-latest.osm.pbf (<date>). Changes: filtered to roads/areas/waterways in <bbox>, re-encoded
    by tools/mappack/build_mappack.py.`
  - §4.6: the derivative database is itself published, and the converter is public, so the
    "offer the database or the method" duty is met.
  - The Overture places tiles on the same branch are *not* OSM-derived (see 2.3), so ODbL does not spread
    to them. Keep them in separate files with their own licence file, as now.
- Geocoding results from Nominatim/Photon are ODbL data. Keeping a few results (recents, favourites) is fine
  and is not a substantial extract. Don't publish a database built from them unless it is under ODbL.

### 2.2 Geofabrik

<https://download.geofabrik.de/>: "License: ODbL 1.0", "Data processed by Geofabrik GmbH and created by
OpenStreetMap Contributors", free, updated daily, no user metadata. No published rate rule. One download per
CI run, with an identifying UA (`mappack.yml` already sends one), is polite.

### 2.3 Overture Maps Places

- Attribution page: <https://docs.overturemaps.org/attribution/>. The places theme has **no single theme
  licence**. Each record keeps its source's licence. The current source lines are:
  - Meta: "Data from Meta. Available under CDLA Permissive 2.0."
  - Microsoft: "Data from Microsoft. Available under CDLA Permissive 2.0."
  - Foursquare: "Data from Foursquare. Copyright 2024 Foursquare Labs, Inc. All rights reserved. Available
    under Apache 2.0." plus their NOTICE.txt.
  - AllThePlaces: "Data from AllThePlaces. Available under CC0 1.0."
  - PinMeTo, Krick, RenderSEO, DAC, BrightQuery, Birdeye, Uberall, OpenTravel Alliance: "Data from [X].
    Available under CDLA Permissive 2.0."
  - Overture asks for "Overture Maps Foundation, overturemaps.org" as a citation.
  - No OSM-derived (ODbL) source is listed for places, so no share-alike applies.
- CDLA-Permissive-2.0 (<https://cdla.dev/permissive-2-0/>) §2.1: data may be shared "so long as the Data
  Recipient makes available the text of this agreement with the shared Data". §3: no obligations on Results.
  → The published pack's `PLACES-LICENSE.txt` gives only a URL. **Better: include the full CDLA-2.0 text.**
- Apache-2.0 §4(d): redistributions must carry the NOTICE file. Foursquare's NOTICE
  (`s3://fsq-os-places-us-east-1/NOTICE.txt`, read 2026-12-27) asks to "preserve the full content of this
  NOTICE.txt file". → `PLACES-LICENSE.txt` on `mapdata` (35,902 Foursquare records) **lacks it. Fix in
  `tools/places/build_places.py`:** append the NOTICE text and the Apache-2.0 text, or at least the
  NOTICE plus the licence URL. The NOTICE text is also reproduced in `THIRD-PARTY-NOTICES.md`.
- Offline storage, display on our own map and in-vehicle use are all allowed (open licences, no
  field-of-use limits).

### 2.4 Wikidata

<https://www.wikidata.org/wiki/Wikidata:Licensing>: structured data is CC0. No attribution required. Wikidata
only accepts CC0/public-domain data, so coordinates there are safe to use. Coordinates copied in from other
sites despite that rule are a community-policing matter. The Query Service has fair-use limits: use dumps or
a few targeted queries, built offline.

### 2.5 PSA PSGC

The PSA site (psa.gov.ph, openstat.psa.gov.ph) returned HTTP 403 to our fetches on 2026-12-27, so the licence
text could not be read directly. A search snippet of PSA's OpenSTAT "Open Data Product Agreement" describes
PSA open data as Creative Commons Attribution (CC BY). The 2015 Joint Memorandum Circular on open data
(OP-DBM-PCDSPO No. 2015-01) sets the default for government data on data.gov.ph as "free and without
restriction, subject only to proper attribution to the publishing government agency". **Treat PSGC as CC BY
(credit PSA). Confirm by opening the PSA page in a browser before publishing a pack built from it.**

### 2.6 OCHA COD-AB Philippines and faeldon/philippines-json-maps

- HDX API `package_show?id=cod-ab-phl` (2026-12-27): `license_id: cc-by-igo` (CC BY 3.0 IGO), source
  "National Mapping and Resource Information Authority (NAMRIA), Philippines Statistics Authority (PSA)",
  maintainer OCHA FISS, last modified 2026-12-18. CC BY 3.0 IGO allows commercial use and adaptation, with
  no share-alike. It requires credit, a licence link, the title, and a note of changes. Disputes with an
  IGO licensor go to mediation/arbitration.
- <https://github.com/faeldon/philippines-json-maps>: repo licence **MIT** (GitHub API). The README says the
  boundaries come from COD-AB (NAMRIA and PSA), CC BY-IGO: "if you republish them, credit NAMRIA and PSA,
  through OCHA's COD-AB". `latest/` = PSGC 2026-3Q, built 2026-11-07.
- Required credit if bundled in a pack:
  `Administrative boundaries: NAMRIA and PSA, via OCHA COD-AB (data.humdata.org/dataset/cod-ab-phl),
  CC BY 3.0 IGO; GeoJSON by faeldon/philippines-json-maps (MIT); simplified/converted by Waypoint.`

### 2.7 GeoNames

<https://www.geonames.org/about.html>, <https://www.geonames.org/export/>: CC BY 4.0. "You should give credit
to GeoNames when using data or web services with a link or another reference to GeoNames". Commercial use is
allowed. Web services need a `username` account: 10,000 credits/day, 1,000/hour. → The dump (no account)
is fine. The web service is out (account). PH POI coverage is mostly populated places and landmarks, so
expect little gain over OSM + Overture.

### 2.8 Government POI lists (DOH NHFR, DepEd)

- **NHFR** (<https://nhfr.doh.gov.ph/>): an official registry, but no open licence and no bulk download
  were found. Bulk access would mean scraping the list pages. An NHFR manual says lat/lon were "not
  available or in poor quality" in most cases. **Don't use.**
- **DepEd masterlist** on data.gov.ph: licence "Open", PDF, address only (no coordinates). BetterGov.ph and
  Kaggle redistribute a CSV as CC BY 4.0. It could only help as name/address text for a geocoder, which
  adds little value. Low priority.
- data.gov.ph default terms: JMC 2015-01 says datasets are "free and without restriction" with attribution
  to the agency, unless the metadata names another licence. The portal's terms page could not be loaded
  (it returned only a title).

### 2.9 Online services in use

- **Nominatim**: <https://operations.osmfoundation.org/policies/nominatim/>. Max 1 req/s **summed over
  all users**. Identifying UA required: `WaypointNMAX/0.1 (personal navigation test)` passes, but it
  should carry a contact (URL/e-mail). No client-side autocomplete (Waypoint uses Photon for typing, which
  is correct). Attribution is required. "Apps must make sure that they can switch the service at our
  request at any time … without requiring a software update". Waypoint's endpoints live in the
  hot-reloadable `navcore.js` (`Online.nominatim`), so a JS update counts as that switch. Periodic
  requests count as bulk: don't add any.
- **Photon**: <https://photon.komoot.io/>: "please be fair - extensive usage will be throttled". No SLA.
  Software Apache-2.0, data OSM (attribute OSM).
- **Valhalla**: `Online.valhalla = https://valhalla1.openstreetmap.de/` (FOSSGIS). FOSSGIS terms
  (<https://www.fossgis.de/arbeitsgruppen/osm-server/nutzungsbedingungen/>, German; blocked by a bot check
  for us, so the content comes from search summaries and <https://routing.openstreetmap.de/about.html>):
  max 1 req/s, valid identifying User-Agent ("impersonating another application" gets blocked), max 2
  connections, no heavy use, show attribution and a "fix the map" link, don't hardcode URLs, availability
  not guaranteed. The Valhalla README asks published apps to announce themselves and to send an
  `X-Client-Id` header. Waypoint makes a route request plus one OSRM-format follow-up per route, which fits.
- **Overpass**: <https://dev.overpass-api.de/overpass-doc/en/preface/commons.html>: about 10,000 requests
  and 1 GB per day. It lists "Setting up an app for more than just OSM mappers and relying on the public
  instances as backend" as a problem. A one-rider app is far under the limits, but the offline map pack
  should stay the main road source.
- **Esri tiles** (`DashRenderer.tileUrl`, `baseUrlDay/Night`, `refUrlDay/Night`): served keyless, but per
  Esri (Esri Community answer, Dec 2024; <https://www.esri.com/en-us/legal/terms/web-site-service>) the
  service "can only be used with an ArcGIS Online or ArcGIS Enterprise license", needs Esri plus
  data-provider attribution, and is not for commercial use. The OSM wiki (citing Esri Leaflet) says free
  use requires a **free ArcGIS developer account**, no revenue, and attribution. **The current keyless use
  is a gap.** Options, for the rider to decide: (a) the rider creates a free ArcGIS account and key (not
  done here, since this needs account registration and accepting terms), or (b) turn satellite/Esri canvas
  off by default and use the open OSM rendering only. The dash already shows "Imagery © Esri" / "© Esri".
  The full credit is "Esri, Maxar, Earthstar Geographics, and the GIS User Community".

### 2.10 Phone confirmation map options (not built yet)

- **OpenFreeMap** (<https://openfreemap.org/>): no key, no limits on views, commercial OK. Attribution
  required (added automatically by MapLibre). Offline downloads ≤ 3,000 tiles and ≤ 50 MB each, ≤ 4
  parallel requests, unique UA.
- **Protomaps** (<https://docs.protomaps.com/basemaps/downloads>): basemap is an "ODbL Produced Work
  (OpenStreetMap attribution required)". Hotlinking the builds is discouraged. `pmtiles extract` a PH file
  once and host it ourselves (e.g. a release asset) to get a fully offline confirmation map.
- **MapLibre Native**: BSD-2-Clause (GitHub API, `LICENSE.md`). GPU rendering works only in the
  foreground, which is fine for a confirmation screen.
- Simplest option with zero new data: keep rendering our own OSM pack (what `WaypointHome` does now).

## 3. Commercial and free-tier geocoders, in detail

Rows are judged against Waypoint's design: **offline packs, our own OSM renderer, output on a motorcycle
dash, a personal app, no accounts or paid APIs without approval.**

| Provider | Cost / free quota | Caching / storage | Shown on a non-provider map | In-vehicle / navigation | Fit |
|---|---|---|---|---|---|
| Geoapify (<https://www.geoapify.com/pricing/>, terms v5 2024-02-02) | Free 3,000 credits/day, 5 req/s, no card, commercial OK with attribution. Paid $59–$609/month | Geocoding page: "we do not restrict you from storing results" | Allowed (own site: "show the results on any map") | Not restricted in terms | Licence fits, but **no independent evidence**: it is OSM + OpenAddresses, which is what Nominatim/Photon already give. Needs an account. → not worth it |
| LocationIQ (<https://locationiq.com/pricing>, <https://locationiq.com/tos>) | Free 5,000/day, 2 req/s, 60/min, backlink required. Paid from $45/month | Free plan: cache ≤ 48 h (FAQ "store forever" conflicts with this). Paid: while a customer | Not addressed | Not addressed | OSM-based (no independence), short cache, account → no |
| HERE Geocoding & Search (Platform Terms 2023-09-18: <https://www.here.com/en-gb/terms/here-platform-terms-september-2023>) | Free tier needs an account (pricing page didn't render). Permanent storage = separate paid plan | §6.4(j): ≤ 30 days outside the platform | §6.4(a): may be combined/overlaid if HERE vs non-HERE origin is distinguishable and attributed → **OK on our map** | §6.3(a): no integration into a vehicle system "including … in-vehicle screens". Only projecting a phone's screen is carved out. Waypoint renders its own frames for the dash → **needs HERE approval** | Best PH POI quality of the group (not measured by us). Fails the offline-pack model (30 days) and the vehicle clause. Account + approval needed |
| TomTom Search / Places (<https://docs.tomtom.com/pricing>, terms <https://docs.tomtom.com/legal/terms-and-conditions>) | Search 2,500/month free; Places Suggest 10 K, Details/Discover 5 K free; geocoding 20 K free; no card | Only as response headers allow; no derivative databases (secondary summaries) | No explicit ban found | §2.1 licence "excluding any Automotive Usage or Navigation Functionality" without a separate written agreement. "Navigation Functionality" = real-time turn-by-turn guidance → **Waypoint is exactly that** | **Not allowed** on standard terms |
| Foursquare Places API (<https://foursquare.com/pricing/>, <https://foursquare.com/legal/terms/apilicenseagreement/>, usage guidelines) | Pro: first 500 free per table (marketing says 10,000), then $15/1,000. Premium from $18.75/1,000 from the first call | Usage guidelines: refresh ≤ 30 days; a 2026 reading says only IDs may be kept | Not addressed | Not addressed | 30-day limit kills offline packs; "Powered by Foursquare" on every screen; account → no. Its open data already arrives via Overture |
| Foursquare OS Places file | Free, Apache-2.0 | Unlimited | Yes | Yes | Licence fine, but since Oct 2025 downloads need a Foursquare portal account or a Hugging Face login + accepting the gate terms (which grant use of your employer's name and logo) → **not allowed by our no-accounts rule** |
| Mapbox Geocoding v6 / Search Box (<https://www.mapbox.com/pricing>, <https://docs.mapbox.com/api/search/geocoding/>, <https://www.mapbox.com/legal/tos>) | Temporary 100 K/month free, then $0.75/1,000. **Permanent $5/1,000, no free tier**. Search Box 500 sessions free, then $3/1,000 | Temporary: "not allowed to be cached". Permanent: may be stored | "You may only use responses from the Geocoding API in conjunction with a Mapbox map" → **not on our map** | ToS: free use only if the app "is not related to vehicle usage"; vehicle apps need a commercial licence | **Not allowed** |

## 4. Attribution checklist (what must appear where)

| Place | Must show | Status (2026-12-27, code read only) |
|---|---|---|
| Dash map frames (JPEG to the TFT) | OSM credit on the map, *or* a credit shown at start ("splash … when a user starts the app, device"; may fade after 5 s). Esri credit whenever Esri tiles are drawn | Esri credit drawn (`DashRenderer` ~l.1519). **No OSM credit on the dash.** Suggest: "© OpenStreetMap" in the first ~5 s after the dash connects, or a permanent 8-px corner text like the Esri one |
| Phone confirmation map ("Is this the place?", `WaypointHome.swift`) | "© OpenStreetMap contributors" (map) + Overture (places), visible without interaction; OpenFreeMap/OpenMapTiles if those tiles are ever used | Present: "Map © OpenStreetMap contributors · Places © Overture Maps Foundation" |
| Place suggestions / search panel | Overture + OSM geocoders (Nominatim/Photon) | Present (`PhoneNav.placesAttribution`): "Places © Overture Maps Foundation … · Search © OpenStreetMap contributors (Nominatim, Photon)" |
| Route display | Valhalla/FOSSGIS + OSM; FOSSGIS asks for a "fix the map" link | Not shown. Add to About |
| App About / Settings ("Data licences") | Full list: OSM/ODbL with link to openstreetmap.org/copyright and "fix the map" (openstreetmap.org/fixthemap); Overture with per-source lines + Foursquare NOTICE; Esri; Valhalla/FOSSGIS; Photon (komoot); Nominatim (OSMF); boundaries (COD-AB/PSA, if shipped); Wikidata (courtesy); MapLibre (if added) | **No About/Data-licences screen found.** Recommended (UI owner); the text can be taken from `THIRD-PARTY-NOTICES.md` |
| Repo `THIRD-PARTY-NOTICES.md` | All of the above + library notices | Updated in this branch (data and services section added) |
| `mapdata` branch (published packs) | `MAP-LICENSE.txt` (ODbL notice + source + changes); `PLACES-LICENSE.txt` with the full CDLA-2.0 text + Foursquare NOTICE + Apache-2.0 | Map licence file **missing**; places licence file lacks the NOTICE/CDLA text → fix in the builders (owners of `tools/mappack`, `tools/places`) |

## 5. Things to watch

- `tools/search/share_links.tsv` (public repo) holds 61 fully resolved Google Maps URLs, including Google's
  coordinates (`!3d…!4d…`) and feature IDs. They are used only as a test oracle and never by the app, but a
  public file of Google coordinates is the one place the project republishes Google content. See
  GOOGLE_SHARE_REVIEW.md §6 for the suggested fix.
- The User-Agent `WaypointNMAX/0.1 (personal navigation test)` should include a contact (e.g. a GitHub URL)
  for Nominatim/FOSSGIS.
- Every policy above can change without notice. The public servers can block us at any time. Offline packs
  are the dependable layer.
