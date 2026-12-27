import Foundation

/// A point with an optional note (motorcycle parking entrance, pick-up / drop-off spot).
struct PlacePoint: Codable, Equatable, Hashable {
    var lat: Double
    var lon: Double
    var note: String = ""

    init(lat: Double, lon: Double, note: String = "") { self.lat = lat; self.lon = lon; self.note = note }
    enum CodingKeys: String, CodingKey { case lat, lon, note }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        lat = try c.decode(Double.self, forKey: .lat); lon = try c.decode(Double.self, forKey: .lon)
        note = c.opt(.note) ?? ""
    }
}

/// A destination the rider checked and saved ("personal verified destinations", docs/CONFIRM_SCREEN.md).
/// File format = navcore's PersonalPlace JSON (navcore/.../search/PersonalPlaces.kt, read by
/// `PhoneNav.setPersonalPlaces`): `id, name, aliases, lat, lon, arrival{lat,lon}, verifiedAt, address, category`,
/// plus app-only keys the script ignores (`motoEntrance`, `pickup`, `notes`, `note` inside points). Decoding is
/// lenient (a list written by another tool with fewer keys still loads).
struct PersonalPlace: Codable, Equatable, Identifiable, Hashable {
    var id: String = UUID().uuidString
    var name: String
    var aliases: [String] = []
    var lat: Double
    var lon: Double
    /// Where the route should end (gate, driveway, roadside), when different from the place itself.
    var arrival: PlacePoint?
    var motoEntrance: PlacePoint?
    var pickup: PlacePoint?
    /// "yyyy-MM-dd": the day the rider confirmed it.
    var verifiedAt: String
    var address: String = ""
    var category: String = ""
    var notes: String = ""

    enum CodingKeys: String, CodingKey {
        case id, name, aliases, lat, lon, arrival, motoEntrance, pickup, verifiedAt, address, category, notes
    }

    init(id: String = UUID().uuidString, name: String, aliases: [String] = [], lat: Double, lon: Double,
         arrival: PlacePoint? = nil, motoEntrance: PlacePoint? = nil, pickup: PlacePoint? = nil,
         verifiedAt: String, address: String = "", category: String = "", notes: String = "") {
        self.id = id; self.name = name; self.aliases = aliases; self.lat = lat; self.lon = lon
        self.arrival = arrival; self.motoEntrance = motoEntrance; self.pickup = pickup
        self.verifiedAt = verifiedAt; self.address = address; self.category = category; self.notes = notes
    }

    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        lat = try c.decode(Double.self, forKey: .lat)
        lon = try c.decode(Double.self, forKey: .lon)
        name = c.opt(.name) ?? "Saved place"
        id = c.opt(.id) ?? UUID().uuidString
        aliases = c.opt(.aliases) ?? []
        arrival = c.opt(.arrival); motoEntrance = c.opt(.motoEntrance); pickup = c.opt(.pickup)
        verifiedAt = c.opt(.verifiedAt) ?? ""
        address = c.opt(.address) ?? ""; category = c.opt(.category) ?? ""; notes = c.opt(.notes) ?? ""
    }

    /// What the script gets: the route ends at the arrival point, else at the motorcycle parking entrance.
    var forEngine: PersonalPlace {
        var p = self
        if p.arrival == nil { p.arrival = motoEntrance }
        return p
    }

    static func today() -> String {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"
        return f.string(from: Date())
    }
}

/// The personal verified-destination database: a JSON file in Application Support/personal/ (NOT in the
/// maps folder with the offline map / places packs, so a pack update or "Delete map" never touches it;
/// included in the iPhone backup). Nothing is ever added automatically (no learning from GPS stops):
/// only the rider's "Save verified destination" and the editor write it.
final class PersonalPlacesStore: ObservableObject {
    static let shared = PersonalPlacesStore()

    @Published private(set) var places: [PersonalPlace] = []
    @Published private(set) var lastError = ""

    static var fileURL: URL {
        let d = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("personal", isDirectory: true)
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d.appendingPathComponent("places.json")
    }

    private init() { places = Self.read() }

    /// Reads the file (any thread). A damaged file is kept aside (places.json.damaged) rather than overwritten.
    static func read() -> [PersonalPlace] {
        guard let d = try? Data(contentsOf: fileURL), !d.isEmpty else { return [] }
        if let list = try? JSONDecoder().decode([PersonalPlace].self, from: d) { return list }
        let aside = fileURL.appendingPathExtension("damaged")
        try? FileManager.default.removeItem(at: aside)
        try? FileManager.default.copyItem(at: fileURL, to: aside)
        navLog("personal places: file damaged, kept as \(aside.lastPathComponent)")
        return []
    }

    /// What the script receives (setPersonalPlaces): the same JSON as the file. Any thread.
    static func engineJSON() -> String { encodeForEngine(read()) }

    static func encodeForEngine(_ list: [PersonalPlace]) -> String {
        guard let d = try? JSONEncoder().encode(list.map(\.forEngine)), let s = String(data: d, encoding: .utf8) else { return "[]" }
        return s
    }

    func upsert(_ p: PersonalPlace) {
        var list = places
        if let i = list.firstIndex(where: { $0.id == p.id }) { list[i] = p } else { list.append(p) }
        save(list)
    }

    func delete(_ ids: Set<String>) { save(places.filter { !ids.contains($0.id) }) }

    private func save(_ list: [PersonalPlace]) {
        let sorted = list.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        do {
            let enc = JSONEncoder(); enc.outputFormatting = [.prettyPrinted, .sortedKeys]
            try enc.encode(sorted).write(to: Self.fileURL, options: [.atomic])
            places = sorted; lastError = ""
            navLog("personal places: saved \(sorted.count)")
            push()
        } catch {
            lastError = "Could not save: \(error.localizedDescription)"
            navLog("personal places: save failed \(error.localizedDescription)")
        }
    }

    /// Hands the list to the script (also done by ScriptEngine.load at every script start).
    func push() {
        let json = Self.encodeForEngine(places)
        let e = ScriptEngine.shared
        e.queue.async { if e.isReady { e.setPersonalPlaces(json) } }
    }
}
