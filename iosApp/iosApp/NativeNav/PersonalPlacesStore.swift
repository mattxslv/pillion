import Foundation

/// A point with an optional note (motorcycle parking entrance, pick-up / drop-off spot).
struct PlacePoint: Codable, Equatable, Hashable {
    var lat: Double
    var lon: Double
    var note: String = ""
}

/// A destination the rider checked and saved ("personal verified destinations", docs/CONFIRM_SCREEN.md).
/// The JSON of this struct is both the file format and what `PhoneNav.setPersonalPlaces(json)` receives
/// (a JSON array of these objects).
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
    var notes: String = ""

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
    static func engineJSON() -> String {
        guard let d = try? JSONEncoder().encode(read()), let s = String(data: d, encoding: .utf8) else { return "[]" }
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
        let json = (try? JSONEncoder().encode(places)).flatMap { String(data: $0, encoding: .utf8) } ?? "[]"
        let e = ScriptEngine.shared
        e.queue.async { if e.isReady { e.setPersonalPlaces(json) } }
    }
}
