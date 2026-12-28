import SwiftUI
import CoreLocation
import UIKit
import Combine

/// A place the rider saved (Add / Save): name on the chip, label = address line, spot = "lat,lon" or search text.
struct SavedPlace: Codable, Equatable, Identifiable, Hashable {
    var name: String
    var label: String
    var spot: String
    var note: String = ""
    var id: String { name + "|" + spot }

    init(name: String, label: String, spot: String, note: String = "") {
        self.name = name; self.label = label; self.spot = spot; self.note = note
    }
    // places saved by older builds have no note
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        label = try c.decode(String.self, forKey: .label)
        spot = try c.decode(String.self, forKey: .spot)
        note = try c.decodeIfPresent(String.self, forKey: .note) ?? ""
    }
    /// The position, when the spot is "lat,lon" (older entries may be search text).
    var coordinate: CLLocationCoordinate2D? { HomeModel.coordinate(spot) }
}

/// State and behaviour of the home screen: search, results, place card, Home/Work/Add picker, saved places,
/// toasts, weather, trip card and the navigation view. Port of the browser design copy `phonejs/home.html`
/// (same rules, same texts); the map side lives in HomeMap.
final class HomeModel: ObservableObject {
    static let shared = HomeModel()
    private let session = NativeNavSession.shared

    enum Panel { case home, results, place }
    struct Result: Identifiable, Equatable {
        let id: Int
        let name: String
        var sub: String
        let category: String
        let address: String
        let km: Double
        let lat: Double
        let lon: Double
        var title: String { sub.isEmpty ? name : "\(name) · \(sub)" }
        var meta: String {
            [HomeModel.categoryName(category), km >= 0 ? String(format: "%.1f km", km) : ""].filter { !$0.isEmpty }.joined(separator: " · ")
        }
    }
    struct Place: Equatable {
        var name: String
        var category: String
        var km: Double
        var address: String
        let lat: Double
        let lon: Double
        let dropped: Bool
        var spot: String { String(format: "%.6f,%.6f", lat, lon) }
        var label: String {
            guard !address.isEmpty, address != name else { return name }
            let rest = address.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { $0 != name }.prefix(2).joined(separator: ", ")
            return rest.isEmpty ? name : "\(name), \(rest)"
        }
    }
    struct Toast: Identifiable, Equatable {
        let id = UUID()
        let title: String
        let sub: String
        let hasUndo: Bool
    }
    struct RouteInfo: Equatable { let min: Int; let km: Double }
    struct Live: Equatable {
        var lat: Double, lon: Double, heading: Double, speedKmh: Int
        var turnType = "", turnLabel = "", street = "", distM = 0, hint = ""
        var turnLat: Double? = nil, turnLon: Double? = nil
        var thenType = "", thenStreet = "", thenGap = Int.max
        var remainM: Int? = nil, remainS: Int? = nil, along = 0, routeLen = 0, arrived = false
    }
    struct Weather: Equatable {
        var temp: Int, code: Int, isDay: Bool
        /// Rain falling now (mm in the last 15 min, Open-Meteo "precipitation").
        var precip: Double = 0
        var hours: [(time: String, temp: Int, rain: Int, code: Int)]
        static func == (a: Weather, b: Weather) -> Bool { a.temp == b.temp && a.code == b.code && a.isDay == b.isDay && a.hours.count == b.hours.count }
    }
    enum PickKind: String, Identifiable { case home, work, add; var id: String { rawValue } }

    // search + results + place card
    @Published var query = ""
    @Published var searchFocused = false
    @Published var panel: Panel = .home
    @Published var searching = false
    @Published var results: [Result] = []
    @Published var resultSel: Int?
    @Published var place: Place?
    @Published var resultsRevision = 0          // HomeMap refits the map when this changes
    // trip
    @Published var pendingTrip: String?         // name while the route is being computed (after Directions)
    private var pendingAt = Date.distantPast
    private var pendingFromVersion = -2
    private var overlayVersion = -1
    @Published var routeActive = false
    @Published var routeChoice = false
    /// Tolls / expressways matter for this trip (the script asked the router): show the route option chips.
    @Published var routeOptionsMatter = true
    @Published var routeSel = 0
    @Published var routeInfos: [RouteInfo] = []
    // navigation view
    @Published var navMode = false
    @Published var navFollow = true
    @Published var live: Live?
    // places
    @Published var saved: [SavedPlace] = []
    @Published var homeLabel = UserDefaults.standard.string(forKey: "waypoint.homeLabel") ?? ""
    @Published var workLabel = UserDefaults.standard.string(forKey: "waypoint.workLabel") ?? ""
    @Published var picker: PickKind?
    /// Settings asked for the picker: opened once the Settings sheet is gone (two sheets can't overlap).
    var pickAfterSettings: PickKind?
    /// The place card's Save button turned into "Saved".
    @Published var placeSaved = false
    /// Saved place being renamed / given a note (sheet on the home screen).
    @Published var editSaved: SavedPlace?
    private var bag = Set<AnyCancellable>()
    private var expectHome = "", expectWork = ""
    @Published var mapPick: PickKind?           // "Choose on the map" overlay
    var pickName = ""
    // toast, weather
    @Published var toast: Toast?
    private var undoAction: (() -> Void)?
    @Published var weather: Weather?
    @Published var showWeatherHours = false

    init() {
        if let d = UserDefaults.standard.data(forKey: "waypoint.saved"), let s = try? JSONDecoder().decode([SavedPlace].self, from: d) { saved = s }
        if homeLabel.isEmpty { homeLabel = session.home }
        if workLabel.isEmpty { workLabel = session.work }
        expectHome = session.home; expectWork = session.work
        // Home / Work changed elsewhere (test panel, bike command): the chip shows the new text, not an old name.
        session.$home.dropFirst().sink { [weak self] v in
            guard let self = self, v != self.expectHome else { return }
            self.expectHome = v; self.homeLabel = v; UserDefaults.standard.set(v, forKey: "waypoint.homeLabel")
        }.store(in: &bag)
        session.$work.dropFirst().sink { [weak self] v in
            guard let self = self, v != self.expectWork else { return }
            self.expectWork = v; self.workLabel = v; UserDefaults.standard.set(v, forKey: "waypoint.workLabel")
        }.store(in: &bag)
    }

    // MARK: helpers

    static func categoryName(_ c: String) -> String {
        guard !c.isEmpty else { return "" }
        let t = c.replacingOccurrences(of: "_", with: " ")
        return t.prefix(1).uppercased() + t.dropFirst()
    }
    static func fmtMin(_ m: Int) -> String {
        m < 60 ? "\(m) min" : (m % 60 == 0 ? "\(m / 60) hr" : "\(m / 60) hr \(m % 60) min")
    }
    static func fmtDist(_ m: Int) -> String {
        if m < 1000 { return (m < 100 ? "\(max(10, Int((Double(m) / 10).rounded()) * 10))" : "\(Int((Double(m) / 50).rounded()) * 50)") + " m" }
        return String(format: m < 10000 ? "%.1f km" : "%.0f km", Double(m) / 1000)
    }
    static func hhmm(_ d: Date) -> String { let f = DateFormatter(); f.dateFormat = "H:mm"; return f.string(from: d) }
    static func haversine(_ a: Double, _ b: Double, _ c: Double, _ d: Double) -> Double {
        let r = Double.pi / 180, x = (c - a) * r, y = (d - b) * r
        let h = sin(x / 2) * sin(x / 2) + cos(a * r) * cos(c * r) * sin(y / 2) * sin(y / 2)
        return 2 * 6371 * asin(sqrt(h))
    }
    /// Category -> SF Symbol for pins and list icons (same mapping as the preview's Material icons).
    static func symbol(for category: String) -> String {
        let c = category.lowercased()
        let table: [(String, String)] = [
            ("cafe|coffee", "cup.and.saucer.fill"), ("restaurant|food|fast_food|eat|bakery|diner", "fork.knife"),
            ("fuel|gas", "fuelpump.fill"), ("parking", "parkingsign"), ("atm|bank", "banknote.fill"),
            ("hospital|clinic|doctor", "cross.case.fill"), ("pharmacy|drug", "pills.fill"),
            ("school|college|university|kindergarten", "graduationcap.fill"), ("hotel|motel|lodging|guest", "bed.double.fill"),
            ("motorcycle|car_repair|repair", "bicycle"), ("mall|shop|store|supermarket|market|convenience", "bag.fill"),
            ("church|worship", "building.columns.fill"), ("park", "leaf.fill"), ("bar|pub", "music.note")]
        for (re, sym) in table where c.range(of: re, options: .regularExpression) != nil { return sym }
        return "mappin"
    }
    /// Turn type (navcore ManeuverType) -> SF Symbol for the turn card, "Then" box and street bubble.
    static func turnSymbol(_ t: String) -> String {
        switch t {
        case "LEFT", "SHARP_LEFT": return "arrow.turn.up.left"
        case "RIGHT", "SHARP_RIGHT": return "arrow.turn.up.right"
        case "SLIGHT_LEFT", "KEEP_LEFT", "EXIT_LEFT": return "arrow.up.left"
        case "SLIGHT_RIGHT", "KEEP_RIGHT", "EXIT_RIGHT": return "arrow.up.right"
        case "UTURN_LEFT": return "arrow.uturn.left"
        case "UTURN_RIGHT": return "arrow.uturn.right"
        case "ROUNDABOUT", "ROUNDABOUT_EXIT": return "arrow.triangle.2.circlepath"
        case "ARRIVE", "ARRIVE_LEFT", "ARRIVE_RIGHT": return "flag.fill"
        default: return "arrow.up"
        }
    }
    var riderCoord: CLLocationCoordinate2D? { session.currentFix()?.coordinate }
    func kmFrom(_ lat: Double, _ lon: Double) -> Double {
        guard let r = riderCoord else { return -1 }
        return Self.haversine(r.latitude, r.longitude, lat, lon)
    }

    // MARK: search

    /// Enter / a recent / a Nearby category: every match as pins + a list; one match -> its place card;
    /// a lat,lon or nothing found -> the full destination search (session.navigate).
    func submitSearch(_ text: String? = nil) {
        let q = (text ?? query).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return }
        query = q; searchFocused = false
        closePlace()
        session.noteRecent(q)
        if q.range(of: #"^-?\d+(\.\d+)?\s*,\s*-?\d+(\.\d+)?$"#, options: .regularExpression) != nil {
            closeResults(); session.navigate(to: q); return
        }
        panel = .results; searching = true; results = []; resultSel = nil
        session.searchPlaces(q) { [weak self] list in
            guard let self = self, self.query == q, self.panel == .results else { return }
            self.searching = false
            if list.isEmpty { self.closeResults(); self.session.navigate(to: q); return }
            if list.count == 1 {
                let r = list[0]; self.closeResults()
                self.openPlace(lat: r.lat, lon: r.lon, name: r.name, category: r.category)   // address from reverse geocoding
                return
            }
            // same name several times ("Starbucks" x 8): add the street so they can be told apart
            var count: [String: Int] = [:]
            for r in list { count[r.name, default: 0] += 1 }
            self.results = list.enumerated().map { i, r in
                let parts = r.address.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                return Result(id: i, name: r.name, sub: (count[r.name] ?? 0) > 1 ? (parts.first ?? "") : "", category: r.category,
                              address: r.address, km: r.km, lat: r.lat, lon: r.lon)
            }
            self.resultsRevision += 1
        }
    }
    func closeResults() { panel = place != nil ? .place : .home; results = []; resultSel = nil; searching = false; resultsRevision += 1 }
    func selectResult(_ i: Int) { resultSel = i }
    /// ✕ in the search bar: clears it; open results / place card close. The map stays where it is.
    func clearSearch() {
        query = ""; session.updateSuggestions("")
        if panel != .home { closeResults(); closePlace() }
    }

    // MARK: place card

    func openPlace(lat: Double, lon: Double, name: String?, category: String, address: String = "") {
        searchFocused = false
        closeResultsKeepingQuery()
        let p = Place(name: name ?? "Dropped pin", category: category, km: kmFrom(lat, lon), address: address.isEmpty ? "" : address,
                      lat: lat, lon: lon, dropped: name == nil)
        place = p; panel = .place; placeSaved = savedEntry(lat: lat, lon: lon) != nil
        if address.isEmpty || name == nil {
            Self.reverseGeocode(lat: lat, lon: lon) { [weak self] addr in
                guard let self = self, var cur = self.place, cur.lat == lat, cur.lon == lon else { return }
                cur.address = addr
                if cur.dropped { cur.name = addr.split(separator: ",").first.map(String.init) ?? addr }
                self.place = cur
            }
        }
    }
    private func closeResultsKeepingQuery() { results = []; resultSel = nil; searching = false; resultsRevision += 1 }
    func closePlace() { place = nil; if panel == .place { panel = .home } }

    func directions(name: String, lat: Double, lon: Double, address: String = "") {
        searchFocused = false
        closePlace(); closeResultsKeepingQuery(); panel = .home
        query = name
        startPending(name)
        session.goToPlace(name: name, lat: lat, lon: lon, address: address)
    }
    private func startPending(_ name: String) {
        pendingTrip = name; pendingAt = Date(); pendingFromVersion = overlayVersion
        let at = pendingAt
        DispatchQueue.main.asyncAfter(deadline: .now() + 25) { [weak self] in
            if let self = self, self.pendingAt == at { self.pendingTrip = nil }
        }
    }

    func setHomeWork(_ kind: PickKind, label: String, spot: String, flash: Bool = false) {
        let before = (session.home, homeLabel, session.work, workLabel)
        if kind == .home { expectHome = spot; session.home = spot; homeLabel = label; UserDefaults.standard.set(label, forKey: "waypoint.homeLabel") }
        else { expectWork = spot; session.work = spot; workLabel = label; UserDefaults.standard.set(label, forKey: "waypoint.workLabel") }
        showToast(kind == .home ? "Home saved" : "Work saved", label) { [weak self] in
            guard let self = self else { return }
            self.expectHome = before.0; self.expectWork = before.2
            self.session.home = before.0; self.homeLabel = before.1; self.session.work = before.2; self.workLabel = before.3
            UserDefaults.standard.set(before.1, forKey: "waypoint.homeLabel"); UserDefaults.standard.set(before.3, forKey: "waypoint.workLabel")
            self.showToast("Undone", "", nil)
        }
        if flash { HomeMap.shared.flash(spot: spot) }
    }
    func removeHomeWork(_ kind: PickKind) {
        if kind == .home { expectHome = ""; session.home = ""; homeLabel = ""; UserDefaults.standard.removeObject(forKey: "waypoint.homeLabel") }
        else { expectWork = ""; session.work = ""; workLabel = ""; UserDefaults.standard.removeObject(forKey: "waypoint.workLabel") }
    }
    func savePlace(name: String, label: String, spot: String) {
        saved.append(SavedPlace(name: name, label: label, spot: spot)); storeSaved()
        placeSaved = true
        showToast("\(name) saved", "In your places on the home screen") { [weak self] in
            guard let self = self, !self.saved.isEmpty else { return }
            self.saved.removeLast(); self.storeSaved(); self.placeSaved = false
        }
    }
    func deleteSaved(_ p: SavedPlace) {
        saved.removeAll { $0 == p }; storeSaved()
        if let pl = place, savedEntry(lat: pl.lat, lon: pl.lon) == nil { placeSaved = false }
    }
    /// Rename / note: keeps the position in the list.
    func updateSaved(_ old: SavedPlace, name: String, note: String) {
        guard let i = saved.firstIndex(of: old) else { return }
        let n = name.trimmingCharacters(in: .whitespacesAndNewlines)
        saved[i].name = n.isEmpty ? old.name : n
        saved[i].note = note.trimmingCharacters(in: .whitespacesAndNewlines)
        storeSaved()
        showToast("\(saved[i].name) updated", saved[i].note.isEmpty ? saved[i].label : saved[i].note, nil)
    }
    /// The saved place at this position (within ~2 m), if any.
    func savedEntry(lat: Double, lon: Double) -> SavedPlace? {
        saved.first { p in
            guard let c = p.coordinate else { return false }
            return abs(c.latitude - lat) < 0.00002 && abs(c.longitude - lon) < 0.00002
        }
    }
    static func coordinate(_ spot: String) -> CLLocationCoordinate2D? {
        let parts = spot.split(separator: ",").compactMap { Double($0.trimmingCharacters(in: .whitespaces)) }
        guard parts.count == 2, abs(parts[0]) <= 90, abs(parts[1]) <= 180 else { return nil }
        return CLLocationCoordinate2D(latitude: parts[0], longitude: parts[1])
    }
    private func storeSaved() { if let d = try? JSONEncoder().encode(saved) { UserDefaults.standard.set(d, forKey: "waypoint.saved") } }
    func copy(_ spot: String) { UIPasteboard.general.string = spot; showToast("Copied", spot, nil) }

    /// Home / Work / saved place / shared recent: straight to the destination (no list).
    func goTo(spot: String, name: String) {
        searchFocused = false
        closeResults(); closePlace()
        query = name
        startPending(name)
        let parts = spot.split(separator: ",").compactMap { Double($0.trimmingCharacters(in: .whitespaces)) }
        if parts.count == 2 { session.goToPlace(name: name, lat: parts[0], lon: parts[1]) } else { session.navigate(to: spot) }
    }

    // MARK: picker (Set home / Set work / Add a place)

    func openPicker(_ kind: PickKind) { searchFocused = false; pickName = ""; picker = kind }
    func savePicked(_ kind: PickKind, label: String, spot: String) {
        picker = nil; mapPick = nil
        switch kind {
        case .home, .work: setHomeWork(kind, label: label, spot: spot, flash: true)
        case .add:
            let n = pickName.trimmingCharacters(in: .whitespaces)
            let name = n.isEmpty ? (label.split(separator: ",").first.map(String.init) ?? label) : n
            saved.append(SavedPlace(name: name, label: label, spot: spot)); storeSaved()
            showToast("\(name) saved", label) { [weak self] in
                guard let self = self, !self.saved.isEmpty else { return }
                self.saved.removeLast(); self.storeSaved(); self.showToast("Undone", "", nil)
            }
            HomeMap.shared.flash(spot: spot)
        }
    }
    func pickCurrentLocation(_ kind: PickKind, done: @escaping () -> Void) {
        guard let c = riderCoord else { showToast("No GPS position yet", "Go outside or allow Location", nil); done(); return }
        Self.reverseGeocode(lat: c.latitude, lon: c.longitude) { [weak self] name in
            done()
            self?.savePicked(kind, label: name, spot: String(format: "%.6f,%.6f", c.latitude, c.longitude))
        }
    }
    func pickOnMap(_ kind: PickKind, at c: CLLocationCoordinate2D, done: @escaping () -> Void) {
        Self.reverseGeocode(lat: c.latitude, lon: c.longitude) { [weak self] name in
            done()
            self?.savePicked(kind, label: name, spot: String(format: "%.6f,%.6f", c.latitude, c.longitude))
        }
    }

    // MARK: trip / navigation

    func startRoute() { session.command("start") }
    func endRoute() { session.command("stop"); pendingTrip = nil }
    func chooseRoute(_ i: Int) { routeSel = i; session.chooseRoute(i); DispatchQueue.main.asyncAfter(deadline: .now() + 0.08) { HomeMap.shared.poll() } }
    /// Called with every overlay poll: the pending trip ends when the route is there (or after 25 s / a failure).
    func overlayUpdated(active: Bool, choice: Bool, sel: Int, infos: [RouteInfo], version: Int, options: Bool = true) {
        // only real changes (each assignment redraws the home screen)
        if routeOptionsMatter != options { routeOptionsMatter = options }
        if routeActive != active { routeActive = active }
        if routeChoice != choice { routeChoice = choice }
        if routeSel != sel { routeSel = sel }
        if routeInfos != infos { routeInfos = infos }
        overlayVersion = version
        if pendingTrip != nil && ((active && version != pendingFromVersion) || Date().timeIntervalSince(pendingAt) > 25) { pendingTrip = nil }
        let st = DestinationController.shared.info?.state ?? ""
        if pendingTrip != nil && (st == "unresolved" || st == "error") { pendingTrip = nil }
    }
    func liveUpdated(_ json: String) {
        guard let d = json.data(using: .utf8), let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] else { return }
        let riding = (o["nav"] as? Bool) ?? false
        guard riding, let lat = o["lat"] as? Double, let lon = o["lon"] as? Double else {
            if navMode { navMode = false; live = nil }
            return
        }
        var l = Live(lat: lat, lon: lon, heading: (o["heading"] as? Double) ?? -1, speedKmh: (o["speedKmh"] as? Int) ?? 0)
        if let t = o["turn"] as? [String: Any] {
            l.turnType = t["type"] as? String ?? ""; l.turnLabel = t["label"] as? String ?? ""; l.street = t["street"] as? String ?? ""
            l.distM = t["distM"] as? Int ?? 0; l.hint = t["hint"] as? String ?? ""
            l.turnLat = t["lat"] as? Double; l.turnLon = t["lon"] as? Double
        }
        if let t = o["then"] as? [String: Any] {
            l.thenType = t["type"] as? String ?? ""; l.thenStreet = t["street"] as? String ?? ""; l.thenGap = t["gapM"] as? Int ?? Int.max
        }
        l.remainM = o["remainM"] as? Int; l.remainS = o["remainS"] as? Int
        l.along = o["along"] as? Int ?? 0; l.routeLen = o["routeLen"] as? Int ?? 0; l.arrived = o["arrived"] as? Bool ?? false
        if !navMode { navMode = true; navFollow = true }
        if live != l { live = l }
    }

    // MARK: toast

    func showToast(_ title: String, _ sub: String, _ undo: (() -> Void)?) {
        undoAction = undo
        let t = Toast(title: title, sub: sub, hasUndo: undo != nil)
        withAnimation(.easeOut(duration: 0.2)) { toast = t }
        DispatchQueue.main.asyncAfter(deadline: .now() + 4) { [weak self] in
            if self?.toast?.id == t.id { withAnimation(.easeIn(duration: 0.2)) { self?.toast = nil } }
        }
    }
    func undo() { let u = undoAction; undoAction = nil; withAnimation { toast = nil }; u?() }

    // MARK: weather (Open-Meteo: free, no key; credit in Settings > About)

    private var weatherAt = Date.distantPast
    func refreshWeather(force: Bool = false) {
        guard force || Date().timeIntervalSince(weatherAt) > 15 * 60 else { return }
        let c = riderCoord ?? Self.coordinate(session.home) ?? CLLocationCoordinate2D(latitude: 14.6518, longitude: 121.0493)
        weatherAt = Date()
        let s = String(format: "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code,is_day,precipitation&hourly=precipitation_probability,temperature_2m,weather_code&forecast_hours=6&timezone=auto", c.latitude, c.longitude)
        guard let url = URL(string: s) else { return }
        URLSession.shared.dataTask(with: url) { [weak self] data, _, _ in
            guard let data = data, let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
                  let cur = o["current"] as? [String: Any] else { return }
            let h = o["hourly"] as? [String: Any] ?? [:]
            func nums(_ k: String) -> [Double] { (h[k] as? [Any] ?? []).map { ($0 as? NSNumber)?.doubleValue ?? 0 } }
            let times = h["time"] as? [String] ?? [], temps = nums("temperature_2m")
            let rain = nums("precipitation_probability").map { Int($0) }, codes = nums("weather_code").map { Int($0) }
            var hours: [(time: String, temp: Int, rain: Int, code: Int)] = []
            for i in 0..<min(6, times.count) {
                let hh = times[i].split(separator: "T").last.map { String($0.prefix(2)) } ?? ""
                hours.append((time: (Int(hh).map { "\($0):00" }) ?? hh, temp: Int((i < temps.count ? temps[i] : 0).rounded()),
                              rain: i < rain.count ? rain[i] : 0, code: i < codes.count ? codes[i] : 0))
            }
            let w = Weather(temp: Int(((cur["temperature_2m"] as? Double) ?? 0).rounded()), code: (cur["weather_code"] as? Int) ?? 0,
                            isDay: ((cur["is_day"] as? Int) ?? 1) == 1, precip: (cur["precipitation"] as? NSNumber)?.doubleValue ?? 0, hours: hours)
            DispatchQueue.main.async { self?.weather = w }
        }.resume()
    }
    static func weatherKind(_ code: Int) -> (kind: String, text: String) {
        switch code {
        case 0: return ("clear", "Clear")
        case 1...2: return ("partly", "Partly cloudy")
        case 3: return ("cloud", "Cloudy")
        case 4...48: return ("fog", "Fog")
        case 49...57: return ("cloud", "Light drizzle")   // forecast models call a grey sky drizzle: not a rain alert
        case 58...67, 80...82: return ("rain", "Rain")
        case 68...77, 85...86: return ("rain", "Showers")
        case 95...99: return ("storm", "Thunderstorm")
        default: return ("cloud", "Cloudy")
        }
    }
    static func weatherSymbol(_ code: Int, day: Bool) -> String {
        switch weatherKind(code).kind {
        case "clear": return day ? "sun.max.fill" : "moon.stars.fill"
        case "partly": return day ? "cloud.sun.fill" : "cloud.moon.fill"
        case "cloud": return "cloud.fill"
        case "fog": return "cloud.fog.fill"
        case "rain": return "cloud.rain.fill"
        default: return "cloud.bolt.rain.fill"
        }
    }
    var greeting: String {
        let h = Calendar.current.component(.hour, from: Date())
        return h < 5 ? "Good evening" : h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening"
    }
    /// The line under the greeting: a rain warning when it matters, else the dash status.
    var helloLine: (text: String, rain: Bool) {
        if let w = weather {
            let kind = Self.weatherKind(w.code).kind
            // "Raining now" only when rain is actually falling (>= 0.3 mm in 15 min), not for a grey sky
            if (kind == "rain" || kind == "storm") && w.precip >= 0.3 { return ("Raining now, ride carefully", true) }
            let p = w.hours.prefix(2).map { $0.rain }.max() ?? 0
            if p >= 50 { return ("Rain likely within 2 hours (\(p)%), bring a raincoat", true) }
        }
        let s = session.status.lowercased()
        let connected = s.contains("stream") || s.contains("frames") || s.contains("connected")
        return (connected ? "Dash connected" : "Dash not connected", false)
    }

    // MARK: reverse geocoding (Photon: free, no key) — street / area of a point, else its coordinates

    static func reverseGeocode(lat: Double, lon: Double, done: @escaping (String) -> Void) {
        let fallback = String(format: "%.5f, %.5f", lat, lon)
        guard let url = URL(string: String(format: "https://photon.komoot.io/reverse?lat=%.6f&lon=%.6f&limit=1", lat, lon)) else { done(fallback); return }
        var req = URLRequest(url: url, timeoutInterval: 8)
        req.setValue("Waypoint/1.0 (NMAX navigation)", forHTTPHeaderField: "User-Agent")
        URLSession.shared.dataTask(with: req) { data, _, _ in
            var out = fallback
            if let data = data, let o = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
               let f = (o["features"] as? [[String: Any]])?.first, let p = f["properties"] as? [String: Any] {
                var parts: [String] = []
                if let n = p["name"] as? String { parts.append(n) }
                if let st = p["street"] as? String { parts.append(((p["housenumber"] as? String).map { $0 + " " } ?? "") + st) }
                if let d = (p["district"] as? String) ?? (p["locality"] as? String) { parts.append(d) }
                if let c = p["city"] as? String { parts.append(c) }
                var uniq: [String] = []
                for x in parts where !uniq.contains(x) { uniq.append(x) }
                if !uniq.isEmpty { out = uniq.prefix(3).joined(separator: ", ") }
            }
            DispatchQueue.main.async { done(out) }
        }.resume()
    }
}
