# Destination search

How Waypoint finds places, which data it may legally use with its own OpenStreetMap dash map, and how
it was tested. Code: `navcore/src/commonMain/.../search/` (ranking, link parsing),
`navcore/src/jsMain/.../js/Online.kt`, `OfflinePlaces.kt`, `PhoneNav.kt`; pack builder
`tools/places/build_places.py`.

## Sources, in order

| Source | Used for | Cost / key | Licence |
|---|---|---|---|
| **Offline places pack**: Overture Maps Places, Metro Manila box (~390 000 places), on the phone | suggestions as you type, Go, shared places | free, no key; 10.9 MB download with the offline map | CDLA-Permissive-2.0 (Meta, Microsoft…), Apache-2.0 (Foursquare), CC0 (AllThePlaces); attribution "© Overture Maps Foundation", shown under the suggestions |
| **Photon** (photon.komoot.io, OpenStreetMap) | suggestions after a 0.7 s pause, Go fallback | free, fair use, no key | ODbL, "© OpenStreetMap contributors" |
| **Nominatim** (OpenStreetMap) | Go fallback only (its policy forbids autocomplete), max 1 request/s | free, no key | ODbL |
| Valhalla (unchanged) | motorcycle routing | free public server | ODbL data |

A result whose own name contains the query's distinctive words wins (a shop beats the street it is on).
Ranking weighs name matches, then street, city and category words, the source's confidence, and
distance from the rider. Results naming the same place within 150 m are merged across sources. Without
a name match, the best street/area match is used and logged as approximate. Bare names (no comma) never
match OSM results more than 300 km away.

The pack covers 120.85–121.30 E, 14.30–14.95 N (Metro Manila with nearby Rizal, Bulacan, Cavite and
Laguna). Outside it, search is online only. A bigger box is a `--bbox` argument away (more MB on the
phone).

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
