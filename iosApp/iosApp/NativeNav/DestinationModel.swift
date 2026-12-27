import Foundation

// The destination JSON of `PhoneNav.destinationInfo()` (docs/DESTINATION_MODEL.md, "the contract"), decoded
// leniently: every field is optional and a field of an unexpected type is dropped instead of failing the whole
// decode, so a newer or older script never blanks the confirmation screen. The pre-contract form
// ({state: choosing|navigating|none, label, how, verified, km, min, routes}) decodes into the same struct
// (`isContract == false`).

extension KeyedDecodingContainer {
    /// The value for `key`, or nil when it is missing, null or of another type.
    func opt<T: Decodable>(_ key: Key) -> T? { (try? decodeIfPresent(T.self, forKey: key)) ?? nil }
}

struct DestError: Decodable, Equatable {
    var code: String
    var message: String
    /// The script's message with a capital first letter ("couldn't find …" -> "Couldn't find …").
    var displayMessage: String { message.prefix(1).uppercased() + message.dropFirst() }
    enum K: String, CodingKey { case code, message }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        code = c.opt(.code) ?? ""; message = c.opt(.message) ?? ""
    }
}

struct DestReason: Decodable, Equatable, Hashable {
    var code: String
    var text: String
    enum K: String, CodingKey { case code, text }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        code = c.opt(.code) ?? ""; text = c.opt(.text) ?? ""
    }
}

struct DestQuery: Decodable, Equatable {
    var raw: String?, name: String?, address: String?, admin: [String]?
    enum K: String, CodingKey { case raw, name, address, admin }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        raw = c.opt(.raw); name = c.opt(.name); address = c.opt(.address); admin = c.opt(.admin)
    }
}

struct DestConfidence: Decodable, Equatable {
    var identity: Double?, branch: Double?, position: Double?, address: Double?, admin: Double?
    var independentSources: Double?, arrival: Double?
    enum K: String, CodingKey { case identity, branch, position, address, admin, independentSources, arrival }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        identity = c.opt(.identity); branch = c.opt(.branch); position = c.opt(.position); address = c.opt(.address)
        admin = c.opt(.admin); independentSources = c.opt(.independentSources); arrival = c.opt(.arrival)
    }
}

struct DestSource: Decodable, Equatable, Hashable {
    var src: String, id: String?, lat: Double?, lon: Double?, upstream: String?
    enum K: String, CodingKey { case src, id, lat, lon, upstream }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        src = c.opt(.src) ?? ""; id = c.opt(.id); lat = c.opt(.lat); lon = c.opt(.lon); upstream = c.opt(.upstream)
    }
}

struct DestProperty: Decodable, Equatable {
    var osm: String?, inside: Bool?, distanceM: Double?
    /// Optional outline ([[lat, lon], ...]); drawn by the script (ConfirmMap), only its presence matters here.
    var hasOutline: Bool
    enum K: String, CodingKey { case osm, inside, distanceM, outline, rings }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        osm = c.opt(.osm); inside = c.opt(.inside); distanceM = c.opt(.distanceM)
        hasOutline = c.contains(.outline) || c.contains(.rings)
    }
}

struct DestAlternative: Decodable, Equatable, Hashable {
    var src: String?, lat: Double?, lon: Double?, distanceM: Double?, why: String?
    enum K: String, CodingKey { case src, lat, lon, distanceM, why }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        src = c.opt(.src); lat = c.opt(.lat); lon = c.opt(.lon); distanceM = c.opt(.distanceM); why = c.opt(.why)
    }
}

struct DestCandidate: Decodable, Equatable, Identifiable {
    var id: String
    var name: String, branch: String?, building: String?, street: String?, barangay: String?, city: String?, province: String?
    var lat: Double?, lon: Double?, kind: String?, category: String?, distanceKm: Double?
    var sources: [DestSource]
    /// This candidate's own reasons (navcore adds them per candidate; the top-level ones are the selected one's).
    var reasons: [DestReason]
    var property: DestProperty?
    var alternatives: [DestAlternative]
    var classification: String?
    enum K: String, CodingKey {
        case id, name, branch, building, street, barangay, city, province, lat, lon, kind, category, distanceKm, sources, property, alternatives, classification, reasons
    }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        name = c.opt(.name) ?? ""
        branch = c.opt(.branch); building = c.opt(.building); street = c.opt(.street); barangay = c.opt(.barangay)
        city = c.opt(.city); province = c.opt(.province); lat = c.opt(.lat); lon = c.opt(.lon); kind = c.opt(.kind)
        // Stable fallback id (a random one would make every poll look like a new destination).
        id = c.opt(.id) ?? "\(name)|\(lat ?? 0)|\(lon ?? 0)"
        category = c.opt(.category); reasons = c.opt(.reasons) ?? []
        distanceKm = c.opt(.distanceKm); sources = c.opt(.sources) ?? []; property = c.opt(.property)
        alternatives = c.opt(.alternatives) ?? []; classification = c.opt(.classification)
    }

    /// Full branch name: "SM City Dasmariñas" or "Jollibee – Governor's Drive" when the branch is not in the name.
    var title: String {
        let n = name.isEmpty ? "Unnamed place" : name
        guard let b = branch?.trimmingCharacters(in: .whitespaces), !b.isEmpty,
              !n.localizedCaseInsensitiveContains(b) else { return n }
        return "\(n) – \(b)"
    }
    /// Street, barangay, city, province (only the parts that are known), one line.
    var addressLine: String {
        [street, barangay.map { $0.lowercased().hasPrefix("brgy") || $0.lowercased().hasPrefix("barangay") ? $0 : "Brgy. \($0)" }, city, province]
            .compactMap { $0?.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.joined(separator: ", ")
    }
    /// "OpenStreetMap · Overture (Meta)", each upstream once.
    var sourcesLine: String {
        var seen = Set<String>(), out: [String] = []
        for s in sources {
            let name = DestInfo.sourceName(s.src)
            var label = name
            if let u = s.upstream, u.lowercased() != "unknown" {
                let un = DestInfo.upstreamName(u)
                let osmBoth = un == "OpenStreetMap" && name.contains("OSM")   // "Nominatim (OSM)" already says it
                if !un.isEmpty && un != name && !name.contains(un) && !osmBoth { label += " (\(un))" }
            }
            if seen.insert(label).inserted { out.append(label) }
        }
        return out.joined(separator: " · ")
    }
    var hasPoint: Bool { lat != nil && lon != nil }
}

struct DestEntrance: Decodable, Equatable, Identifiable {
    var id: String, lat: Double?, lon: Double?, type: String?, label: String?, access: String?
    enum K: String, CodingKey { case id, lat, lon, type, label, access }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        lat = c.opt(.lat); lon = c.opt(.lon); type = c.opt(.type)
        label = c.opt(.label); access = c.opt(.access)
        id = c.opt(.id) ?? "\(lat ?? 0)|\(lon ?? 0)"
    }
}

struct DestArrival: Decodable, Equatable {
    var lat: Double?, lon: Double?, type: String?, description: String?, snapM: Double?, confidence: Double?
    var entrances: [DestEntrance]
    enum K: String, CodingKey { case lat, lon, type, description, snapM, confidence, entrances }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        lat = c.opt(.lat); lon = c.opt(.lon); type = c.opt(.type); description = c.opt(.description)
        snapM = c.opt(.snapM); confidence = c.opt(.confidence); entrances = c.opt(.entrances) ?? []
    }
    /// The entrance the arrival point is on (within ~2 m), if any.
    var chosenEntrance: DestEntrance? {
        guard let la = lat, let lo = lon else { return nil }
        return entrances.first { e in
            guard let a = e.lat, let b = e.lon else { return false }
            return abs(a - la) < 2e-5 && abs(b - lo) < 2e-5
        }
    }
}

struct DestRoute: Decodable, Equatable {
    var km: Double?, min: Double?
    enum K: String, CodingKey { case km, min }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        km = c.opt(.km); min = c.opt(.min)
    }
}

struct DestPersonal: Decodable, Equatable {
    var id: String?, verifiedAt: String?
    enum K: String, CodingKey { case id, verifiedAt }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        id = c.opt(.id); verifiedAt = c.opt(.verifiedAt)
    }
}

struct DestInfo: Decodable, Equatable {
    // Contract fields
    var reqId: String?
    var state: String
    var error: DestError?
    var query: DestQuery?
    var classification: String?
    var kind: String?
    var reasons: [DestReason]
    var confidence: DestConfidence?
    var candidates: [DestCandidate]
    var selected: String?
    var arrival: DestArrival?
    var route: DestRoute?
    var personal: DestPersonal?
    // Pre-contract fields (older scripts)
    var label: String?, how: String?, verified: Bool?, km: Double?, min: Double?, routes: Int?

    enum K: String, CodingKey {
        case reqId, state, error, query, classification, kind, reasons, confidence, candidates, selected, arrival, route, personal
        case label, how, verified, km, min, routes
    }
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: K.self)
        reqId = c.opt(.reqId); state = c.opt(.state) ?? "idle"; error = c.opt(.error); query = c.opt(.query)
        classification = c.opt(.classification); kind = c.opt(.kind); reasons = c.opt(.reasons) ?? []
        confidence = c.opt(.confidence); candidates = c.opt(.candidates) ?? []; selected = c.opt(.selected)
        arrival = c.opt(.arrival); route = c.opt(.route); personal = c.opt(.personal)
        label = c.opt(.label); how = c.opt(.how); verified = c.opt(.verified); km = c.opt(.km); min = c.opt(.min); routes = c.opt(.routes)
    }

    static func decode(_ json: String) -> DestInfo? {
        let t = json.trimmingCharacters(in: .whitespacesAndNewlines)
        guard t.hasPrefix("{"), let d = t.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(DestInfo.self, from: d)
    }

    /// The contract form (reqId / candidates / classification), as opposed to the older {state, label, ...}.
    var isContract: Bool { reqId != nil || classification != nil || !candidates.isEmpty || state.hasPrefix("needs_") }
    /// Nothing to show (idle / none).
    var isEmpty: Bool { state == "idle" || state == "none" || state.isEmpty }

    var selectedCandidate: DestCandidate? {
        if let s = selected, let c = candidates.first(where: { $0.id == s }) { return c }
        return candidates.count == 1 ? candidates[0] : nil
    }
    /// The rider has to look at the phone: a choice, a confirmation, or a problem.
    var needsAttention: Bool {
        if !isContract { return state == "choosing" }
        return ["needs_choice", "needs_confirmation", "unresolved", "error"].contains(state)
    }
    var displayName: String {
        if let c = selectedCandidate { return c.title }
        if let n = query?.name, !n.isEmpty { return n }
        if let l = label, !l.isEmpty { return l }
        return query?.raw ?? "Destination"
    }

    // MARK: Verification banner

    enum Banner: Equatable {
        case verified, check, multiple, approximate, unavailable
        var title: String {
            switch self {
            case .verified: return "Verified destination"
            case .check: return "Check destination"
            case .multiple: return "Multiple branches found"
            case .approximate: return "Approximate location"
            case .unavailable: return "Exact location unavailable"
            }
        }
        var symbol: String {
            switch self {
            case .verified: return "checkmark.seal.fill"
            case .check: return "exclamationmark.triangle.fill"
            case .multiple: return "list.number"
            case .approximate: return "scope"
            case .unavailable: return "mappin.slash"
            }
        }
    }

    var banner: Banner? {
        if !isContract {
            if isEmpty { return nil }
            return (verified ?? true) ? nil : .check
        }
        let codes = Set(reasons.map(\.code))
        if state == "needs_choice" || error?.code == "ambiguous" || (selected == nil && candidates.count > 1) { return .multiple }
        if classification == "UNRESOLVED" || codes.contains("no_geometry") || (candidates.isEmpty && state == "unresolved") { return .unavailable }
        if classification == "VERIFIED" { return .verified }
        if !codes.isDisjoint(with: ["admin_centroid", "area_result", "approximate_address"]) || kind == "area" { return .approximate }
        if classification == "NEEDS_CONFIRMATION" { return .check }
        return nil
    }

    /// Plain-language reasons (the script's own text; a fallback for a reason without text).
    var reasonTexts: [String] {
        reasons.map { r in r.text.isEmpty ? Self.reasonFallback(r.code) : r.text }.filter { !$0.isEmpty }
    }

    static func reasonFallback(_ code: String) -> String {
        switch code {
        case "branch_conflict": return "Several branches match and the share does not say which one."
        case "position_conflict": return "Map sources disagree about where this place is."
        case "outside_admin": return "The pin is outside the town or city in the address."
        case "admin_centroid": return "Only the town or barangay was found; the pin is its centre."
        case "no_geometry": return "No exact position is known for this place."
        case "area_result": return "The result is an area, not a single place."
        case "approximate_address": return "Only the street or address was found, not the place itself."
        case "unmatched_words": return "Some words of the search did not match the result."
        case "snap_far": return "The nearest road is far from the pin."
        case "arrival_uncertain": return "The entrance or parking is not mapped; check where the route ends."
        case "single_source": return "Only one source knows this place."
        case "stale": return "The information may be out of date."
        default: return ""
        }
    }

    /// "45 min", "1 hr", "2 hr 13 min" (minutes in).
    static func durationText(_ minutes: Double) -> String {
        let m = max(1, Int(minutes.rounded()))
        if m < 60 { return "\(m) min" }
        return m % 60 == 0 ? "\(m / 60) hr" : "\(m / 60) hr \(m % 60) min"
    }

    static func sourceName(_ s: String) -> String {
        switch s {
        case "search": return "Online search"
        case "overture": return "Overture"
        case "osm": return "OpenStreetMap"
        case "nominatim": return "Nominatim (OSM)"
        case "photon": return "Photon (OSM)"
        case "wikidata": return "Wikidata"
        case "personal": return "Your saved place"
        default: return s
        }
    }
    static func upstreamName(_ u: String) -> String {
        switch u {
        case "meta": return "Meta"
        case "foursquare": return "Foursquare"
        case "microsoft": return "Microsoft"
        case "alltheplaces": return "AllThePlaces"
        case "osm": return "OpenStreetMap"
        default: return u
        }
    }
    static func arrivalTypeName(_ t: String?) -> String {
        switch t ?? "" {
        case "personal": return "Your saved arrival point"
        case "moto_parking_entrance": return "Motorcycle parking entrance"
        case "parking_entrance": return "Parking entrance"
        case "vehicle_entrance": return "Vehicle entrance"
        case "driveway": return "Driveway"
        case "roadside": return "Roadside"
        case "manual": return "Your pin"
        case "place": return "At the place"
        default: return "Arrival point"
        }
    }
}
