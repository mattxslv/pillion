import SwiftUI

#if DEBUG
/// Automated walk through the home screen for the CI simulator test (`-WaypointUITour`, tools/dashemu/ui_tour.sh):
/// each step drives HomeModel the way a tap would, logs "UITOUR <n> <name>" and writes Documents/tour_step.txt;
/// the script takes a screenshot whenever that file changes. Debug builds only.
enum HomeTour {
    static var requested: Bool { ProcessInfo.processInfo.arguments.contains("-WaypointUITour") }
    /// Set by a step: the home view opens Settings / focuses the search field.
    static let settingsNote = Notification.Name("WaypointTourSettings")
    static let focusNote = Notification.Name("WaypointTourFocus")
    static let closeSettingsNote = Notification.Name("WaypointTourCloseSettings")
    private static var started = false

    static func mark(_ n: Int, _ name: String) {
        navLog("UITOUR \(n) \(name)")
        if let d = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first {
            try? "\(n) \(name)".write(to: d.appendingPathComponent("tour_step.txt"), atomically: true, encoding: .utf8)
        }
    }

    static func start() {
        guard requested, !started else { return }
        started = true
        let m = HomeModel.shared, s = NativeNavSession.shared
        s.mode = .demo                                   // routes are ridden by the simulator (no GPS movement)
        UserDefaults.standard.set("auto", forKey: "waypoint.appearance")
        var t = 0.0
        func step(_ wait: Double, _ n: Int, _ name: String, _ body: @escaping () -> Void) {
            t += wait
            DispatchQueue.main.asyncAfter(deadline: .now() + t) { body(); DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) { mark(n, name) } }
        }
        step(25, 1, "home") { }
        step(10, 2, "suggestions") { NotificationCenter.default.post(name: focusNote, object: nil); m.query = "starbuck" }
        step(12, 3, "results") { m.submitSearch("starbucks") }
        step(14, 4, "result-selected") { if let r = m.results.dropFirst().first { m.selectResult(r.id) } }
        step(8, 5, "place-card") {
            if let r = m.results.first { m.openPlace(lat: r.lat, lon: r.lon, name: r.name, category: r.category, address: r.address) }
            else { m.openPlace(lat: 14.6560, lon: 121.0300, name: "Test place", category: "cafe") }
        }
        step(8, 6, "finding-routes") { if let p = m.place { m.directions(name: p.name, lat: p.lat, lon: p.lon, address: p.address) } }
        step(2, 7, "finding-routes-2") { }
        step(16, 8, "route-choice") { }
        step(6, 9, "route-choice-2nd") { if m.routeInfos.count > 1 { m.chooseRoute(1) } }
        step(8, 10, "nav-2d") { m.startRoute() }
        step(14, 11, "nav-riding") { }
        step(10, 12, "nav-tilted") { HomeMap.shared.setNavPitch(50) }
        step(10, 13, "nav-tilted-riding") { }
        step(6, 14, "end-route") { m.endRoute() }
        step(10, 15, "dropped-pin") { m.openPlace(lat: 14.6430, lon: 121.0450, name: nil, category: "") }
        step(10, 16, "place-saved-home") { if let p = m.place { m.setHomeWork(.home, label: p.label, spot: p.spot) } }
        step(8, 17, "home-chips") { m.closePlace(); m.clearSearch() }
        step(6, 18, "picker") { m.openPicker(.work) }
        step(8, 19, "settings") { m.picker = nil; DispatchQueue.main.asyncAfter(deadline: .now() + 1) { NotificationCenter.default.post(name: settingsNote, object: nil) } }
        step(8, 20, "dark-home") { NotificationCenter.default.post(name: closeSettingsNote, object: nil); UserDefaults.standard.set("dark", forKey: "waypoint.appearance") }
        step(8, 21, "dark-results") { m.submitSearch("jollibee") }
        step(14, 22, "done") { m.clearSearch(); UserDefaults.standard.set("auto", forKey: "waypoint.appearance") }
    }
}
#endif
