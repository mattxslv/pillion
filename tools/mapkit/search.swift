// Checks Apple Maps (MKLocalSearch) coverage for place searches, as the app's NavHost.placeSearch does.
// Run on macOS: swift tools/mapkit/search.swift "query" ... (biased to Quezon City).
import Foundation
import MapKit

let near = CLLocationCoordinate2D(latitude: 14.676, longitude: 121.0437)
for q in CommandLine.arguments.dropFirst() {
    let req = MKLocalSearch.Request()
    req.naturalLanguageQuery = q
    req.region = MKCoordinateRegion(center: near, latitudinalMeters: 60_000, longitudinalMeters: 60_000)
    req.resultTypes = [.pointOfInterest, .address]
    var done = false
    MKLocalSearch(request: req).start { resp, err in
        print("== \(q)" + (err.map { "  ERROR \($0.localizedDescription)" } ?? ""))
        for it in (resp?.mapItems ?? []).prefix(4) {
            let c = it.placemark.coordinate
            print(String(format: "   %.5f,%.5f  ", c.latitude, c.longitude) + "\(it.pointOfInterestCategory == nil ? "addr" : "POI ") \(it.name ?? "") | \(it.placemark.title ?? "")")
        }
        done = true
    }
    while !done { RunLoop.main.run(until: Date().addingTimeInterval(0.1)) }
}
