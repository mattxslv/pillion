# Third-Party Notices

Pillion uses the following third-party libraries. Full license texts are reproduced or
referenced below as their licenses require.

## SmartDeviceLink Java Suite — `com.smartdevicelink:sdl_android` 5.8.0
## SmartDeviceLink BSON — `com.smartdevicelink:bson_java_port` (transitive of sdl_android)

Copyright (c) 2017 - 2020, SmartDeviceLink Consortium, Inc.
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

* Redistributions of source code must retain the above copyright notice, this
  list of conditions and the following disclaimer.

* Redistributions in binary form must reproduce the above copyright notice,
  this list of conditions and the following disclaimer in the documentation
  and/or other materials provided with the distribution.

* Neither the name of SmartDeviceLink Consortium, Inc. nor the names of its
  contributors may be used to endorse or promote products derived from
  this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

Project: https://github.com/smartdevicelink/sdl_java_suite (sdl_android) and
https://github.com/smartdevicelink/bson_c_lib (bson_java_port).

## Bouncy Castle — `org.bouncycastle:bcpkix-jdk15to18` 1.81

MIT-style license:

Copyright (c) 2000-2026 The Legion of the Bouncy Castle Inc. (https://www.bouncycastle.org)

Permission is hereby granted, free of charge, to any person obtaining a copy of
this software and associated documentation files (the "Software"), to deal in
the Software without restriction, including without limitation the rights to
use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
of the Software, and to permit persons to whom the Software is furnished to do
so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Conscrypt — `org.conscrypt:conscrypt-android` 2.5.3

Licensed under the Apache License, Version 2.0 (the "License"); you may not use
this file except in compliance with the License. You may obtain a copy of the
License at http://www.apache.org/licenses/LICENSE-2.0. Unless required by
applicable law or agreed to in writing, software distributed under the License
is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
KIND, either express or implied. See the License for the specific language
governing permissions and limitations under the License.

Project: https://github.com/google/conscrypt

## libadb-android — `com.github.MuntashirAkon:libadb-android` 3.1.1

libadb-android is distributed under a dual GPL-3.0 / Apache-2.0 license. This
project exercises the **Apache-2.0 leg** of that dual license. The Apache
License, Version 2.0 text is at http://www.apache.org/licenses/LICENSE-2.0;
the software is provided "AS IS", WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND.

Project: https://github.com/MuntashirAkon/libadb-android

## spake2-android — `com.github.MuntashirAkon.spake2-java:spake2-android` 2.2.1 (transitive of libadb-android)

Licensed under the **GNU Lesser General Public License, version 3 only**
(LGPL-3.0-only). The library is used unmodified as a Gradle (Maven) dependency;
the corresponding source is always available from the upstream project at
https://github.com/MuntashirAkon/spake2-java (source offer), and LGPL-3.0
license terms at https://www.gnu.org/licenses/lgpl-3.0.html.

## General notices

- The Apache-2.0 licensed components above are provided by their respective
  copyright holders "AS IS", WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
  either express or implied.
- BSD-3-Clause components additionally disclaim all implied warranties and any
  liability for damages, as stated in their full notices above.
- The library sections above list runtime dependencies of the shipped Android application;
  the data and online services used by the Waypoint iPhone app are listed below.
  Build-time tooling (the Gradle/Android toolchain, Kotlin compiler) is not
  linked into the app and is covered by its own licenses.

# Data and online services (Waypoint, the iPhone navigation app)

The Waypoint app (`iosApp/`, `navcore/`) draws its own map and searches places from the open data below,
and makes requests to the public services listed. Details, sources and the dates the terms were checked:
`docs/DATA_SOURCES.md`. Show the short credits in the app ("Data licences" / About) and next to maps as
described there.

## OpenStreetMap — map, roads, routing graph, geocoding results

Map data © OpenStreetMap contributors, available under the Open Database License 1.0 (ODbL):
https://www.openstreetmap.org/copyright and https://opendatacommons.org/licenses/odbl/1-0/ .
Report map errors at https://www.openstreetmap.org/fixthemap .
The offline map pack is built from the Geofabrik extract `asia/philippines-latest.osm.pbf`
(https://download.geofabrik.de/, data processed by Geofabrik GmbH) by `tools/mappack/build_mappack.py`
(filtered to roads, areas and waterways, re-encoded into cells). The pack is a derivative database of
OpenStreetMap and is made available under the ODbL 1.0. Map images drawn from it (dash frames, phone
map) are Produced Works: "Contains information from OpenStreetMap, which is made available here under the
Open Database License (ODbL)."

## Overture Maps Places — offline places pack

Places © Overture Maps Foundation, https://overturemaps.org (places theme, release named in the pack's
`PLACES-LICENSE.txt`). Filtered to the Philippines, low-confidence and closed places dropped, duplicates
merged, fields reduced, by `tools/places/build_places.py`. Each record keeps its source's licence:

- Data from Meta. Available under CDLA Permissive 2.0.
- Data from Microsoft. Available under CDLA Permissive 2.0.
- Data from Uberall, PinMeTo, DAC, OpenTravel Alliance (and other CDLA sources listed by Overture).
  Available under CDLA Permissive 2.0.
- Data from AllThePlaces. Available under CC0 1.0.
- Data from Foursquare. Copyright 2024 Foursquare Labs, Inc. All rights reserved. Available under
  Apache 2.0. Foursquare data was transformed to the Overture schema. Its NOTICE follows.

Licence texts: CDLA-Permissive-2.0 https://cdla.dev/permissive-2-0/ ; Apache-2.0
https://www.apache.org/licenses/LICENSE-2.0 ; CC0-1.0 https://creativecommons.org/publicdomain/zero/1.0/ .

Foursquare NOTICE.txt (reproduced in full as Apache-2.0 §4(d) and the notice require; source
https://fsq-os-places-us-east-1.s3.amazonaws.com/NOTICE.txt, read 2026-12-27):

> © 2025 Foursquare Labs, Inc. All rights reserved.
>
> The Foursquare OS Places dataset (the “Data”) is licensed under the Apache License, Version 2.0 (the
> "License"). You may not use, modify, or distribute the Data except in compliance with the License.
>
> As set forth more fully in the License, if you use, modify, or distribute the Data, you must:
> * provide recipients with a copy of the License.
> * if applicable, include prominent notices to the extent you’ve changed the Data.
> * preserve attribution to Foursquare, including preserving the full content of this NOTICE.txt file.
>
> To ensure appropriate attribution to Foursquare, we recommend the following:
> * if using/distributing the Data in flat file form as-is or after making changes/modifications: include
>   this NOTICE.txt file, which may be modified to include an additional notice of your
>   changes/modifications, if any.
> * if using/distributing the Data in API form as-is or after making changes/modifications: include a copy
>   of the content from this NOTICE.txt file prominently in your developer documentation for such API,
>   which may be modified to include an additional notice of your changes/modifications, if any.
>
> You may obtain a copy of the License at: http://www.apache.org/licenses/LICENSE-2.0. Unless required by
> applicable law or agreed to in writing, the Data distributed under the License is distributed on an "AS
> IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
>
> See the License for the specific language governing permissions and limitations under the License.

Changes to the Foursquare records: transformed by Overture to its schema, then filtered and reduced as above.

## Other open data (only when used in a pack)

- Wikidata — structured data under CC0 1.0 (https://www.wikidata.org/wiki/Wikidata:Licensing). No
  attribution required; credited as a courtesy: "Some place data from Wikidata."
- Philippine Standard Geographic Code (PSGC) — Philippine Statistics Authority, open data (credit PSA).
- Administrative boundaries — National Mapping and Resource Information Authority (NAMRIA) and Philippine
  Statistics Authority (PSA), via OCHA "Philippines - Subnational Administrative Boundaries" (COD-AB),
  https://data.humdata.org/dataset/cod-ab-phl , CC BY 3.0 IGO
  (https://creativecommons.org/licenses/by/3.0/igo/). GeoJSON/TopoJSON conversion by
  faeldon/philippines-json-maps (MIT License, Copyright (c) James Faeldon,
  https://github.com/faeldon/philippines-json-maps). Simplified and converted by Waypoint.
- GeoNames — https://www.geonames.org , CC BY 4.0.

## Online services (requests made by the app)

- Nominatim (https://nominatim.openstreetmap.org, OpenStreetMap Foundation) — search, under the Nominatim
  Usage Policy (https://operations.osmfoundation.org/policies/nominatim/). Results © OpenStreetMap
  contributors, ODbL.
- Photon (https://photon.komoot.io, komoot; software Apache-2.0) — search. Results © OpenStreetMap
  contributors, ODbL.
- Valhalla routing (https://valhalla1.openstreetmap.de, run by FOSSGIS e.V.; Valhalla is MIT-licensed,
  https://github.com/valhalla/valhalla) — routes on © OpenStreetMap contributors data, under the FOSSGIS
  usage terms (https://www.fossgis.de/arbeitsgruppen/osm-server/nutzungsbedingungen/).
- Overpass API (https://overpass-api.de and listed mirrors) — road data along a route, © OpenStreetMap
  contributors, ODbL.
- Esri World Imagery and World Light/Dark Gray Canvas (server.arcgisonline.com), optional satellite and
  grey base map — "Imagery © Esri, Maxar, Earthstar Geographics, and the GIS User Community"; "© Esri".
  Subject to Esri's terms of use (https://www.esri.com/en-us/legal/terms/web-site-service), which require
  an ArcGIS account. See docs/DATA_SOURCES.md §2.9.

Google Maps and Apple Maps content is not used: from a shared Google/Apple link only the place's name and
address text are read and searched in the open data above (docs/GOOGLE_SHARE_REVIEW.md).
