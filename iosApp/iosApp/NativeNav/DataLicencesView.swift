import SwiftUI

/// Settings › About › Data licences: every data source and online service Waypoint uses and the credit each
/// asks for (docs/DATA_SOURCES.md §4, text from THIRD-PARTY-NOTICES.md).
struct DataLicencesView: View {
    private struct Entry: Identifiable {
        let id = UUID()
        let title: String
        let credit: String
        let detail: String
        let link: String?
    }

    private let map: [Entry] = [
        Entry(title: "OpenStreetMap",
              credit: "© OpenStreetMap contributors",
              detail: "Roads, buildings, landmarks and outlines for the dash and the phone map, and the search servers below. Available under the Open Database Licence (ODbL 1.0). The offline map is a Produced Work of this data.",
              link: "https://www.openstreetmap.org/copyright"),
        Entry(title: "Phone map tiles: OpenFreeMap",
              credit: "OpenFreeMap © OpenMapTiles · Data from OpenStreetMap",
              detail: "Vector tiles, fonts and icons for the home screen map (MapLibre Native, BSD-2), recoloured with the dash palette by Waypoint. Free, no key.",
              link: "https://openfreemap.org"),
        Entry(title: "Dash overview basemap: Esri",
              credit: "Basemap © Esri, HERE, Garmin, © OpenStreetMap contributors, and the GIS User Community",
              detail: "Light / dark grey canvas tiles when the dash or the check map is zoomed far out.",
              link: nil),
        Entry(title: "Fix the map",
              credit: "Something wrong or missing? Anyone can correct OpenStreetMap.",
              detail: "", link: "https://www.openstreetmap.org/fixthemap"),
    ]
    private let places: [Entry] = [
        Entry(title: "Overture Maps Places",
              credit: "Places © Overture Maps Foundation (overturemaps.org)",
              detail: "Each place keeps its source's licence:\n• Data from Meta. Available under CDLA Permissive 2.0.\n• Data from Microsoft. Available under CDLA Permissive 2.0.\n• Data from Foursquare. Copyright 2024 Foursquare Labs, Inc. All rights reserved. Available under Apache 2.0 (notice below).\n• Data from AllThePlaces. Available under CC0 1.0.\n• Other contributors (PinMeTo, Krick, RenderSEO, DAC, BrightQuery, Birdeye, Uberall, OpenTravel Alliance): available under CDLA Permissive 2.0.\nTransformed by Overture to its schema, then filtered and reduced by Waypoint.",
              link: "https://docs.overturemaps.org/attribution/"),
        Entry(title: "Wikidata",
              credit: "Some place data from Wikidata (CC0 1.0)",
              detail: "No attribution required; credited as a courtesy.",
              link: "https://www.wikidata.org/wiki/Wikidata:Licensing"),
        Entry(title: "Administrative boundaries",
              credit: "Boundaries: NAMRIA and PSA, via OCHA COD-AB, CC BY 3.0 IGO",
              detail: "data.humdata.org/dataset/cod-ab-phl; GeoJSON by faeldon/philippines-json-maps (MIT); simplified and converted by Waypoint. Place codes and names: Philippine Statistics Authority (PSGC).",
              link: "https://data.humdata.org/dataset/cod-ab-phl"),
    ]
    private let services: [Entry] = [
        Entry(title: "Routing: Valhalla (FOSSGIS)",
              credit: "Routing: Valhalla, FOSSGIS e.V., © OpenStreetMap contributors",
              detail: "Free public server (valhalla1.openstreetmap.de), fair use.",
              link: "https://www.fossgis.de"),
        Entry(title: "Search: Nominatim",
              credit: "Search © OpenStreetMap contributors (Nominatim, OpenStreetMap Foundation)",
              detail: "At most one request per second, per the OSMF usage policy.",
              link: "https://operations.osmfoundation.org/policies/nominatim/"),
        Entry(title: "Search: Photon (komoot)",
              credit: "Search © OpenStreetMap contributors (Photon by komoot)",
              detail: "Free public server, light use.",
              link: "https://photon.komoot.io"),
        Entry(title: "Map corridor: Overpass API",
              credit: "© OpenStreetMap contributors",
              detail: "Roads along a route when the offline map does not cover it.",
              link: "https://overpass-api.de"),
        Entry(title: "Weather: Open-Meteo",
              credit: "Weather data by Open-Meteo.com (CC BY 4.0)",
              detail: "Temperature and rain chance on the home screen. Free, no key.",
              link: "https://open-meteo.com"),
        Entry(title: "Reverse geocoding: Photon (komoot)",
              credit: "Addresses © OpenStreetMap contributors (Photon by komoot)",
              detail: "The street / area of a dropped pin or a place you set as Home / Work.",
              link: "https://photon.komoot.io"),
        Entry(title: "Satellite (optional)",
              credit: "Imagery © Esri, Maxar, Earthstar Geographics, and the GIS User Community",
              detail: "Only when satellite view is switched on.",
              link: nil),
    ]

    private static let foursquareNotice = """
    © 2025 Foursquare Labs, Inc. All rights reserved.

    The Foursquare OS Places dataset (the “Data”) is licensed under the Apache License, Version 2.0 (the "License"). You may not use, modify, or distribute the Data except in compliance with the License.

    As set forth more fully in the License, if you use, modify, or distribute the Data, you must:
    * provide recipients with a copy of the License.
    * if applicable, include prominent notices to the extent you’ve changed the Data.
    * preserve attribution to Foursquare, including preserving the full content of this NOTICE.txt file.

    To ensure appropriate attribution to Foursquare, we recommend the following:
    * if using/distributing the Data in flat file form as-is or after making changes/modifications: include this NOTICE.txt file, which may be modified to include an additional notice of your changes/modifications, if any.
    * if using/distributing the Data in API form as-is or after making changes/modifications: include a copy of the content from this NOTICE.txt file prominently in your developer documentation for such API, which may be modified to include an additional notice of your changes/modifications, if any.

    You may obtain a copy of the License at: http://www.apache.org/licenses/LICENSE-2.0. Unless required by applicable law or agreed to in writing, the Data distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.

    See the License for the specific language governing permissions and limitations under the License.
    """

    var body: some View {
        List {
            Section(header: Text("Map data")) { ForEach(map) { row($0) } }
            Section(header: Text("Places and boundaries")) { ForEach(places) { row($0) } }
            Section(header: Text("Online services"),
                    footer: Text("Google and Apple map data are not used: a shared link only gives the place name and address to search.")) {
                ForEach(services) { row($0) }
            }
            Section(header: Text("Licence texts")) {
                link("Open Database Licence (ODbL 1.0)", "https://opendatacommons.org/licenses/odbl/1-0/")
                link("CDLA Permissive 2.0", "https://cdla.dev/permissive-2-0/")
                link("Apache License 2.0", "https://www.apache.org/licenses/LICENSE-2.0")
                link("CC0 1.0", "https://creativecommons.org/publicdomain/zero/1.0/")
                link("CC BY 3.0 IGO", "https://creativecommons.org/licenses/by/3.0/igo/")
            }
            Section(header: Text("Foursquare NOTICE")) {
                Text(Self.foursquareNotice).font(.caption2).foregroundColor(.secondary).textSelection(.enabled)
            }
        }
        .navigationTitle("Data licences")
    }

    private func row(_ e: Entry) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(e.title).font(.subheadline.weight(.semibold))
            Text(e.credit).font(.footnote)
            if !e.detail.isEmpty { Text(e.detail).font(.caption).foregroundColor(.secondary).fixedSize(horizontal: false, vertical: true) }
            if let l = e.link, let u = URL(string: l) {
                Link(l.replacingOccurrences(of: "https://", with: ""), destination: u).font(.caption)
            }
        }
        .padding(.vertical, 2)
    }

    private func link(_ title: String, _ url: String) -> some View {
        Group { if let u = URL(string: url) { Link(title, destination: u) } else { Text(title) } }
    }
}
