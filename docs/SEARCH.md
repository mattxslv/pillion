# Destination search

How Waypoint finds places, which data it may legally use with its own OpenStreetMap dash map, and how
it was tested. Code: `navcore/src/commonMain/.../search/` (ranking, link parsing),
`navcore/src/jsMain/.../js/Online.kt`, `OfflinePlaces.kt`, `PhoneNav.kt`; pack builder
`tools/places/build_places.py`.

## Sources, in order

| Source | Used for | Cost / key | Licence |
|---|---|---|---|
| **Offline places pack**: Overture Maps Places, the whole Philippines (1.09 million places) in 0.5° tiles, on the phone | suggestions as you type, Go, shared places | free, no key; 29 MB download with the offline map | CDLA-Permissive-2.0 (Meta, Microsoft…), Apache-2.0 (Foursquare), CC0 (AllThePlaces); attribution "© Overture Maps Foundation", shown under the suggestions |
| **Photon** (photon.komoot.io, OpenStreetMap) | suggestions after a 0.7 s pause, Go fallback | free, fair use, no key | ODbL, "© OpenStreetMap contributors" |
| **Nominatim** (OpenStreetMap) | Go fallback only (its policy forbids autocomplete), max 1 request/s | free, no key | ODbL |
| Valhalla (unchanged) | motorcycle routing | free public server | ODbL data |

A result whose own name contains the query's distinctive words wins (a shop beats the street it is on).
Ranking weighs name matches, then street, city and category words, the source's confidence, and
distance from the rider. Results naming the same place within 150 m are merged across sources. Without
a name match, the best street/area match is used and logged as approximate. Bare names (no comma) never
match OSM results more than 300 km away.

The pack (format 2, `build_places.py --bbox 116.9,4.5,126.7,21.2 --tiles 0.5`) is 278 tiles; the phone keeps
at most 4 loaded (the tiles within ~28 km of the rider, or of the town a shared place names), the central
Manila tile being ~15 MB of text. Tiles are released after 10 minutes without a search. Sources inside it:
Meta 1 047 000, Foursquare 36 000, Microsoft 6 300, AllThePlaces 5 500 (confidence ≥ 0.3, open places,
duplicates within 60 m merged). The stand-alone Foursquare OS Places dataset was evaluated too: since 2025
it is gated (a Hugging Face / Foursquare account must accept its terms), so it is not used; Overture already
carries its Philippine subset.

## Shared places (Google Maps → Share → Waypoint)

`navigateShared` (PhoneNav) → `MapLinks.parse` (link formats) → `ShareResolver` (jsMain) → route choice.

- **Link formats**: `maps.app.goo.gl` (redirect followed by the app), `/maps/place/<name>/…`, `?q=<name,
  address>` / `?q=<lat,lon>`, `/maps/search/<lat>,+<lon>` (Google's **dropped pin**) and `/maps/search/<words>`,
  `/maps/dir/…` and `api=1` directions, Apple Maps links, `geo:`, OpenStreetMap `mlat/mlon`, plus codes.
  Review pages (`/maps/reviews/…`) and map / Street View links (`/maps/@…`) name no place: "no place in that
  link". Labels such as "Dropped pin" are never searched as names.
- **Strict name matching** for shares (`PlaceText.scoreShared`): whole words only (no typing prefixes: "SEC"
  never matches "Security Bank"), the brand word must be in the place's own name, names of 1–2 words need every
  word, longer names at least half.
- **All sources at once**: offline pack + Nominatim + Photon (Philippines only for shares). A match found by
  two sources within 300 m ranks higher.
- **Place-word check** (`ShareCheck`): words of the share the match lacks are looked up as a town / district /
  province (Photon `place`, then Nominatim; two-word names such as "San Pablo"; short forms BGC, QC, SJDM,
  GenTri, Dasma, Nova, CDO, GenSan by their full name). The match must lie inside the place's own bounds
  (padded ~1 km; San Jose del Monte is not Marilao, Fairview is inside Quezon City), or within a radius when
  no bounds came back (city 8 km, district 5 km, barangay 3 km, province 35 km); else the name is searched
  around that place (its tile of the pack is loaded for it); else "couldn't find X in <town>", and the bare
  brand is NOT tried afterwards. A wrong branch is never substituted. With no connection, a known town word
  (`PhPlaces`, ~400 names) refuses the match instead.
- **Whole words only**: "onestop" still finds "One-Stop", but a word inside another ("eight" in "Heights")
  no longer matches (`PlaceText.joinedWordsHit`).
- **Areas** ("Cubao, Quezon City"): the OpenStreetMap place itself.
- **Confidence** (since 2026-12-27, [CONFIDENCE.md](CONFIDENCE.md), contract [DESTINATION_MODEL.md](DESTINATION_MODEL.md)):
  every found place gets evidence dimensions and a classification. Only VERIFIED places (a picked point, a
  personal place, or a uniquely named place on which two independent upstreams agree; Nominatim + Photon count
  as one, OpenStreetMap) go to the dash's route choice. Chains without a branch, areas, disagreeing sources,
  single-source matches and address fallbacks wait for the rider on the iPhone (state needs_choice /
  needs_confirmation, dash: "Check destination on iPhone"); the candidates are also in `PhoneNav.shareChoices`.
- **Address only** (the business is in no open data): Metro Manila OpenStreetMap has almost no house numbers,
  so the shared address is matched against the STREET field of the pack first: other shops listed at the
  same house number and street give the exact spot ("≈ 119 Visayas Ave (at Wealth Tea)",
  `PlaceIndex.atAddress`); else the street in the shared district ("≈ Visayas Avenue"), with "Not exact:
  going to the address". `AddressText` splits "119 Visayas Ave, Project 8, Quezon City, 1116 Metro Manila".
- **Route snap**: when Valhalla had to move the destination more than 250 m to reach a road (inside a
  compound, a mall block, a pin on a river), the dash says "Destination N m off the road: check the pin".
- The dash label shows the place that was **found** (name, town), not only the shared name.
- Only the newest request (share / search) may set the destination: an older slow answer is dropped.
- Network deadlines: 12 s per search request (4 s when the offline pack already has an exact match), 8 s per
  place lookup; Nominatim at most 1 request per second.

### Tests

- `ShareMatchTest` (commonTest): word prefixes, missing town words, descriptive words, two-word names, anchors
  and radii, dropped-pin links, placeholder names, review / Street View links, Unicode.
- `tools/search/share_flow_test.js`: the real `navcore.js` with a fake network (19 cases: dropped pin, name-only
  link, no internet, servers that never answer, HTTP 500, other-town branch with and without connection,
  Unicode, two shares in a row, address-only, two sources disagreeing, share-sheet wording, malformed and
  review links). Runs in CI. Before the first fix 5 of these failed.
### Benchmark: real share links

`tools/search/share_eval.js` runs `tools/search/share_links.tsv` (61 public `maps.app.goo.gl` links: QC,
Fairview, Cubao, E. Rodriguez, Marikina, Makati, BGC, Cavite, Bulacan, Davao…) through the real `navcore.js`
with the real pack and the real Nominatim / Photon / Valhalla, in both share formats (link only; "Name\n<link>"
as the Google Maps app shares). Google's own pin in the link is used ONLY as the oracle; the app never reads
it. Correct = within 250 m of it. Each case also records the resolve time and the Valhalla route (length,
how far the destination was snapped to a road).

| 61 links, rider in QC | correct | correct, "check" shown | wrong, "check" shown | **wrong, no warning** | not found (message) | no pin to compare | route built | resolve time (median / p90) |
|---|---|---|---|---|---|---|---|---|
| first 38 links, before this work | 12 | 0 | 0 | **20** | 6 | — | — | — |
| 2026-12-22 evening (Metro Manila pack) | 24 | 4 | 10 | **7** | 8 | 8 | 53 / 53 | 1.6 s / 3.5 s |
| 2026-12-22 night (nationwide pack, word / alias / twin / bounds fixes) | 21 | 9 | 8 | **6 → 5** | 9 → 10 | 8 | 52 / 52 | 1.5 s / 2.5 s |

("6 → 5": the last run still accepted a Marilao shop on San Jose del Monte's boundary road as "in SJDM";
the bounds padding was cut from 1 km to 300 m and that link re-run alone: "couldn't find … in San Jose del
Monte".) The text format gives the same results as the link alone. No destination was snapped more than
150 m. What is left wrong without a warning is open-data position error for the RIGHT business (Overture's
SEC Dasmariñas 3.6 km, SEC Cabanatuan 1.4 km, SEC San Pablo 0.7 km, SEC Trece 0.46 km off Google's pin) and
the shared AREA "Cubao" (OpenStreetMap's centre point is 0.87 km from Google's); only a second data source
for those places could fix them. Three of the "correct" ones were marked "check" only because another
branch of the chain exists (the did-you-mean list then shows it). "Wrong, check shown"
are chain names shared with no address ("Al Dente", "La Piazza", "Italianni's"): the nearest branch is taken
and the others are offered, since the branch meant is not in the link in any form the app may use.

## What Google and Apple allow (checked 2026-12-22)

- **Google Maps Platform Terms §3.2.3(e)**: "Customer will not use the Google Maps Core Services with
  or near a non-Google Map … will not (i) display or use Places content on a non-Google Map". **§3.2.3(f)**
  forbids use in a device embedded in a vehicle. So Google Places, Place Details and the **Maps Tools
  Resolution API** (`mapstools.googleapis.com/v1:resolveMapsUrls`: it resolves `maps.app.goo.gl` links to
  place IDs at $0, but a place ID only helps with other Google APIs) **are not used**.
- **Apple Developer Program License Agreement, Attachment 6 §2.4**: Map Data (which includes coordinates
  and points of interest) may be displayed on a map "only on an Apple map". So MapKit `MKLocalSearch`
  (briefly used on 2026-12-22) **was removed**.
- **Shared Google/Apple links** therefore give only the place's **name and address**, which are searched
  in the open sources. A dropped pin (`?q=lat,lon`, coordinates in the place path, Apple `ll=` with no
  place name), typed `lat,lon`, plus codes (an open standard), `geo:` URIs and OpenStreetMap `mlat/mlon`
  links are used directly. Never used: the place position inside Google links (`!3d…!4d…`, `geocode=`,
  `!1d…!2d…`), Google `ftid`/`cid` ids, Apple `ll=` of a named place, or any map-camera position
  (`@lat,lon`, `center=`, `#map=`). Google links are not scraped.

## Tests

- `navcore/src/commonTest/.../SearchTest.kt` (runs in `:navcore:jvmTest`): ranking, prefixes while typing,
  accents, a shop written differently ("OneStop" = "One-Stop"), nearer branch first, duplicates within and
  across sources, missing places, every link type (Google place / query / dropped pin / directions /
  camera-only, Apple named place / pin, geo:, OpenStreetMap), invalid links and malformed escapes.
- `navcore/src/jvmTest/.../PlacePackEvalTest.kt`: the real pack (set `PLACES_PACK` to its folder).
- Node end-to-end run (2026-12-22, real pack, real Nominatim/Photon/Valhalla): suggestions, shares
  and typed searches all reached a Valhalla route; a Google place link whose embedded position was set
  to 1.0,1.0 still routed to TriNoma (the position was not used); a camera-only link said "no place in
  that link"; an unknown place said "no place found".

### Coverage, same 18 searches (2026-12-22, PC, rider position per area)

| Search (area) | Offline pack top result | Nominatim top result |
|---|---|---|
| OneStop Shop, Congressional Ave (QC) | One-Stop Motoparts, 1.0 km | nothing |
| onestop congressional (QC) | One-Stop Motoparts, 1.0 km | "OneStop", 11 843 km |
| jollibee congressional (QC) | Jollibee, 0.5 km | Jollibee, 0.5 km |
| mercury drug visayas (QC) | Mercury Drug, 0.1 km | Mercury Drug, 0.1 km |
| motorcycle parts (QC) | shops 0.8–4.1 km | shops 8–10 km |
| yamaha (Commonwealth) | Yamaha Commonwealth, 2.6 km | Yamaha, 13.5 km |
| hardware (Commonwealth) | hardware stores 0.6–1.1 km | 36 km |
| puregold commonwealth | Puregold Commonwealth, 2.9 km | a drugstore |
| dental clinic (Fairview) | clinics 0.2–0.4 km | other continents |
| sm fairview | SM Fairview terminal / shops, 0.1 km | ACE Hardware |
| vulcanizing (Fairview) | 3.0–3.1 km | 10.6 km |
| araneta coliseum (Cubao) | Smart Araneta Coliseum entries, 0.1–0.2 km | Smart Araneta Coliseum, 0.2 km |
| farmers market cubao | Farmers Market, 0.1–0.3 km | Farmers' Market, 0.1 km |
| riverbanks (Marikina) | Riverbanks Mall, 1.5–1.8 km | Riverbanks, 1.8 km |
| marikina shoe museum | Marikina Shoe Museum, 0.5 km | Museo ng Sapatos, 0.5 km |
| concepcion dos (Marikina) | barangay hall, 1.5 km | Concepcion Dos, 2.5 km |
| mang inasal (Marikina) | Mang Inasal, 0.1–0.4 km | Mang Inasal, 12.9 km |
| honda (Cubao) | Honda, 0.8 km | Honda Cars Fairview, 12.3 km |

Search time on the PC: 3–100 ms per search, pack load ~0.5 s. Not yet measured on the iPhone.

## Known limits

- Overture data is mostly Facebook business pages: some entries have wrong positions or cities (e.g.
  copies of "Smart Araneta Coliseum" placed in Valenzuela). Suggestions show the address and distance so
  the right one can be picked; Go prefers nearby results.
- A shop missing from Overture and OSM can only be found down to its street (from the address).
- The pack is loaded into memory on the first search (~50 MB while loaded, freed after 10 idle minutes);
  this load briefly pauses dash frames (~0.5 s on PC). Unverified on the phone.
- Pre-existing, unrelated: the online route-corridor map request (Overpass) is too long for long routes
  (HTTP 414); the offline map pack covers that case.
