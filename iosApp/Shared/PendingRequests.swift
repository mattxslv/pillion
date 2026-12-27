import Foundation

// Durable destination-request queue shared by the share extension and the app (docs/SHARE_LIFECYCLE.md).
//
// Foundation only, no UIKit: this file is compiled into the app, the share extension and the standalone
// unit test (`swiftc iosApp/Shared/PendingRequests.swift tools/swift/pendingqueue/main.swift`).
//
// One JSON file per request in `<App Group>/requests/`, written to a temporary name and renamed into place,
// so a reader never sees half a file and two quick shares never overwrite each other (the old single
// `navshare.txt` slot did). The app deletes a file once the script accepted the request and remembers the id
// in `processed.json`, so a request is handled once even if a delete fails or a stale copy reappears.

/// One destination request (contract: docs/DESTINATION_MODEL.md, "PendingRequest").
struct PendingRequest: Codable, Equatable {
    enum Source: String, Codable { case share, typed, url }
    enum State: String, Codable {
        /// Written, not handed to the script yet.
        case queued
        /// Waiting for the script engine / offline index to be ready.
        case initializing
        /// Handed to `submitRequest`; waiting for the outcome in `destinationInfo()`.
        case submitted
        /// A recoverable failure (network_unavailable, initializing): tried again on the next trigger.
        case retry
    }

    var id: String
    var text: String
    /// Seconds since 1970.
    var receivedAt: Double
    var source: Source
    /// Times handed to the script (a submission that ended in a recoverable error, or was lost with the app).
    var attempts: Int
    var state: State
    /// Contract ErrorCode of the last recoverable failure, if any.
    var lastError: String?
    /// Earliest next attempt (seconds since 1970) after a recoverable failure; nil = any time.
    var notBefore: Double?

    init(id: String = UUID().uuidString, text: String, receivedAt: Double, source: Source,
         attempts: Int = 0, state: State = .queued, lastError: String? = nil, notBefore: Double? = nil) {
        self.id = id; self.text = text; self.receivedAt = receivedAt; self.source = source
        self.attempts = attempts; self.state = state; self.lastError = lastError; self.notBefore = notBefore
    }

    /// Oldest first; ties broken by id so every reader gets the same order.
    static func ordered(_ list: [PendingRequest]) -> [PendingRequest] {
        return list.sorted { a, b in a.receivedAt != b.receivedAt ? a.receivedAt < b.receivedAt : a.id < b.id }
    }
}

// MARK: - Share text

/// Turns the representations of one share (attributed text, plain-text attachment, URL attachment) into one
/// deterministic text: the text lines in the order given, then the links, each once.
enum ShareText {
    static let maxLength = 4000
    /// Shorter text lines are only dropped when they are an exact duplicate (a town name like "Cainta" inside
    /// the name line is kept); longer ones also when another line contains them.
    static let minContainedLength = 12

    private static let urlRegex = try? NSRegularExpression(pattern: "(?:https?://|geo:)\\S+", options: [.caseInsensitive])

    /// Links in [s] ("https://…", "geo:…"), trailing punctuation removed.
    static func urlTokens(in s: String) -> [String] {
        guard let re = urlRegex else { return [] }
        let ns = s as NSString
        var out: [String] = []
        for m in re.matches(in: s, options: [], range: NSRange(location: 0, length: ns.length)) {
            var u = ns.substring(with: m.range)
            while let last = u.last, ")]}>,.;:!?\"'".contains(last) { u.removeLast() }
            if !u.isEmpty { out.append(u) }
        }
        return out
    }

    /// Runs of whitespace -> one space, trimmed.
    static func collapse(_ s: String) -> String {
        return s.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// "Name\nAddress\nhttps://…": text lines in the order of [parts] (pass them in a fixed order: attributed
    /// text first, then attachments by index, plain text before URL), duplicates removed, links last.
    static func combine(_ parts: [String]) -> String {
        var textLines: [String] = []
        var urls: [String] = []
        for part in parts {
            for raw in part.components(separatedBy: .newlines) {
                var rest = raw
                for u in urlTokens(in: raw) {
                    if !urls.contains(u) { urls.append(u) }
                    rest = rest.replacingOccurrences(of: u, with: " ")
                }
                let t = collapse(rest)
                // Punctuation left over after taking the link out (". " / "-") is not a line.
                if t.rangeOfCharacter(from: .alphanumerics) != nil { textLines.append(t) }
            }
        }
        let lower = textLines.map { $0.lowercased() }
        var kept: [String] = []
        for i in 0..<textLines.count {
            let l = lower[i]
            var dropped = false
            for j in 0..<textLines.count where j != i {
                let o = lower[j]
                if o == l { if j < i { dropped = true; break } else { continue } }
                if l.count >= minContainedLength && o.count > l.count && o.contains(l) { dropped = true; break }
            }
            if !dropped { kept.append(textLines[i]) }
        }
        var out = (kept + urls).joined(separator: "\n")
        if out.count > maxLength { out = String(out.prefix(maxLength)) }
        return out
    }

    /// Anything to search at all? (Whether it names a place is decided by the script: missing_info.)
    static func isUsable(_ text: String) -> Bool {
        return !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

// MARK: - Queue files

/// The request files in one directory. Safe to use from the app and the extension at the same time: the
/// extension only creates new files; only the app updates and deletes them.
final class PendingQueue {
    let dir: URL
    static let processedCap = 300

    init(dir: URL) { self.dir = dir }

    var processedFile: URL { return dir.appendingPathComponent("processed.json") }

    @discardableResult
    func ensureDir() -> Bool {
        return (try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)) != nil
    }

    /// "req-<13-digit receivedAt ms>-<id>.json": sorts by arrival in a directory listing too.
    static func fileName(for r: PendingRequest) -> String {
        let ms = String(Int64(max(0, (r.receivedAt * 1000).rounded())))
        let padded = String(repeating: "0", count: max(0, 13 - ms.count)) + ms
        return "req-\(padded)-\(r.id).json"
    }

    /// Writes (or replaces) the request's file atomically: temporary file, then rename(2).
    func save(_ r: PendingRequest) throws {
        ensureDir()
        let enc = JSONEncoder()
        enc.outputFormatting = [.sortedKeys]
        let data = try enc.encode(r)
        let dest = dir.appendingPathComponent(Self.fileName(for: r))
        let tmp = dir.appendingPathComponent(".tmp-\(UUID().uuidString)")
        try data.write(to: tmp)
        if rename(tmp.path, dest.path) != 0 {
            try? FileManager.default.removeItem(at: tmp)
            throw CocoaError(.fileWriteUnknown)
        }
    }

    /// Every readable request, oldest first. Unreadable files are renamed "bad-…" (kept for bug reports,
    /// never retried).
    func all() -> [PendingRequest] {
        let fm = FileManager.default
        guard let names = try? fm.contentsOfDirectory(atPath: dir.path) else { return [] }
        let dec = JSONDecoder()
        var out: [PendingRequest] = []
        for n in names where n.hasPrefix("req-") && n.hasSuffix(".json") {
            let u = dir.appendingPathComponent(n)
            if let d = try? Data(contentsOf: u), let r = try? dec.decode(PendingRequest.self, from: d) {
                out.append(r)
            } else {
                _ = rename(u.path, dir.appendingPathComponent("bad-" + n).path)
            }
        }
        return PendingRequest.ordered(out)
    }

    func remove(id: String) {
        let fm = FileManager.default
        guard let names = try? fm.contentsOfDirectory(atPath: dir.path) else { return }
        for n in names where n.hasPrefix("req-") && n.hasSuffix("-\(id).json") {
            try? fm.removeItem(at: dir.appendingPathComponent(n))
        }
    }

    func processedIds() -> [String] {
        guard let d = try? Data(contentsOf: processedFile),
              let ids = try? JSONDecoder().decode([String].self, from: d) else { return [] }
        return ids
    }

    /// Remembers [id] as handled (newest last, at most `processedCap` kept).
    func markProcessed(_ id: String) {
        var ids = processedIds().filter { $0 != id }
        ids.append(id)
        if ids.count > Self.processedCap { ids.removeFirst(ids.count - Self.processedCap) }
        ensureDir()
        if let d = try? JSONEncoder().encode(ids) { try? d.write(to: processedFile, options: [.atomic]) }
    }

    /// Done with [id]: remember it, then delete its file (in that order, so a crash in between can't
    /// process it twice).
    func finish(id: String) {
        markProcessed(id)
        remove(id: id)
    }
}

// MARK: - Policy (pure)

/// Which request to hand to the script, when to retry, when to give up. No I/O, no clock: all inputs passed in.
enum RequestPolicy {
    /// Submissions that ended in a recoverable error (or were lost when the app ended) before giving up.
    static let maxAttempts = 4
    /// A request older than this is dropped instead of setting a destination hours later.
    static let maxAge: Double = 6 * 3600
    /// Waiting this long for the engine/offline index (state initializing) gives up with `initializing`.
    static let initializingGiveUp: Double = 600
    /// A submitted request still "resolving" after this long stops being tracked (the script keeps it).
    static let submitTimeout: Double = 120
    /// Without a `reqId` in destinationInfo (older script), a submission counts as accepted after this long.
    static let legacyAcceptDelay: Double = 3

    static let recoverable: Set<String> = ["network_unavailable", "initializing"]

    /// Seconds to wait before retrying after a recoverable error ([attempts] already counts the failed try).
    static func retryDelay(attempts: Int, code: String?) -> Double {
        if code == "initializing" { return 3 }
        let n = max(0, attempts - 1)
        return min(60, 5 * pow(2, Double(min(n, 10))))   // 5, 10, 20, 40, 60, 60 …
    }

    struct Plan: Equatable {
        /// Hand this one to the script now.
        var submit: PendingRequest?
        /// Kept, not submittable yet (engine not ready, backoff, already in flight).
        var waiting: PendingRequest?
        /// Delete and mark processed: already handled, superseded by a newer request, or too old.
        var drop: [String] = []
        /// Too many failures: show an error, then delete and mark processed.
        var giveUp: [PendingRequest] = []
    }

    /// Only the newest live request may set the destination; everything older is superseded.
    /// [inFlight] = id the app handed to the script in this process (a `submitted` request with another id
    /// was lost with an earlier run and is submitted again). [force] ignores the retry backoff (the rider
    /// opened the app).
    static func plan(_ requests: [PendingRequest], processed: Set<String>, now: Double,
                     engineReady: Bool, inFlight: String?, force: Bool) -> Plan {
        var p = Plan()
        var live: [PendingRequest] = []
        for r in PendingRequest.ordered(requests) {
            if processed.contains(r.id) || now - r.receivedAt > maxAge { p.drop.append(r.id) } else { live.append(r) }
        }
        guard let newest = live.last else { return p }
        p.drop += live.dropLast().map { $0.id }
        if newest.state == .submitted && newest.id == inFlight { p.waiting = newest; return p }
        if newest.attempts >= maxAttempts { p.giveUp.append(newest); return p }
        // The script keeps answering `initializing` (offline index never ready): don't retry forever.
        if newest.lastError == "initializing" && now - newest.receivedAt > initializingGiveUp { p.giveUp.append(newest); return p }
        if !engineReady {
            if now - newest.receivedAt > initializingGiveUp { p.giveUp.append(newest) } else { p.waiting = newest }
            return p
        }
        if let nb = newest.notBefore, now < nb, !force { p.waiting = newest; return p }
        p.submit = newest
        return p
    }

    enum Outcome: Equatable {
        /// Still being resolved: keep watching.
        case pending
        /// The script owns it now (a result, a choice to make, or a non-recoverable error it shows itself).
        case accepted
        /// The script reported a non-recoverable error (shown to the rider; the request is finished).
        case failed(code: String)
        /// Recoverable (network_unavailable, initializing): keep the request and try again later.
        case retry(code: String)
    }

    /// What `destinationInfo()` says about request [reqId] submitted at [submittedAt].
    /// [infoReqId]/[state]/[errorCode] are the JSON's `reqId`, `state` and `error.code` (nil when absent).
    static func outcome(reqId: String, infoReqId: String?, state: String?, errorCode: String?,
                        submittedAt: Double, now: Double) -> Outcome {
        let age = now - submittedAt
        guard let rid = infoReqId, !rid.isEmpty else {
            // Script without reqId in destinationInfo: nothing to match, accept after a moment.
            return age >= legacyAcceptDelay ? .accepted : .pending
        }
        if rid != reqId {
            // Another request took over (newer), or the script hasn't switched yet: give it a moment.
            return age >= legacyAcceptDelay ? .accepted : .pending
        }
        switch state ?? "" {
        case "error":
            let code = errorCode ?? "unknown"
            return recoverable.contains(code) ? .retry(code: code) : .failed(code: code)
        case "resolving", "":
            if let code = errorCode, recoverable.contains(code) { return .retry(code: code) }
            return age >= submitTimeout ? .accepted : .pending
        case "idle":
            // Our reqId back at idle: the rider (or the dash) cancelled it.
            return .accepted
        default:
            // needs_choice / needs_confirmation / confirmed / navigating / unresolved: the UI takes over.
            return .accepted
        }
    }
}

// MARK: - Shared links (docs/GOOGLE_SHARE_REVIEW.md §5)

/// Which links the app may follow over the network, and how links are written to logs.
enum ShareLinks {
    /// Google short links: the only links ever fetched (to read the redirect target's text).
    static func isShortLink(_ url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased(), scheme == "https" || scheme == "http",
              let host = url.host?.lowercased() else { return false }
        let path = url.path.lowercased()
        return host == "maps.app.goo.gl" || (host == "goo.gl" && path.hasPrefix("/maps")) || (host == "g.co" && path.hasPrefix("/kgs"))
    }

    /// Hosts a short link's redirect chain may pass through before the target (at most 3 hops).
    static func isShortLinkHost(_ host: String) -> Bool {
        return ["maps.app.goo.gl", "goo.gl", "g.co"].contains(host.lowercased())
    }

    /// A Google Maps page (the only acceptable redirect target; a consent page or anything else = not opened).
    static func isMapsTarget(_ url: URL) -> Bool {
        guard let host = url.host?.lowercased(), host.contains("google.") else { return false }
        return host.hasPrefix("maps.") || url.path.lowercased().hasPrefix("/maps")
    }

    private static func regex(_ p: String) -> NSRegularExpression? { return try? NSRegularExpression(pattern: p, options: [.caseInsensitive]) }
    private static let atCamera = regex("/@[^/?#]*")
    private static let dataPart = regex("/data=[^?#]*")
    private static let bangCoord = regex("!(3d|4d)-?[0-9.]+")
    private static let latLonValue = regex("^-?[0-9.]+(,|%2C)[+]?-?[0-9.]+$")
    /// A coordinate pair anywhere: "14.6567,121.0302", "14.65, +121.03", "14.65%2C121.03", "loc:14.65,121.03".
    /// (No backslashes: [.] and [ ] instead of escapes.)
    private static let coordPair = regex("-?[0-9]{1,3}[.][0-9]+[ ]*(,|%2C)[ +]*-?[0-9]{1,3}[.][0-9]+")

    private static func strip(_ s: String, _ re: NSRegularExpression?, _ with: String) -> String {
        guard let re = re else { return s }
        return re.stringByReplacingMatches(in: s, options: [], range: NSRange(location: 0, length: (s as NSString).length), withTemplate: with)
    }

    /// [url] for logs: no "/@lat,lon,zoom", no "/data=…" (Google ids, !3d/!4d coordinates), and of the query only
    /// q / query / daddr when they are text (ll=, sll=, center= and coordinate values dropped).
    static func redactURL(_ url: String) -> String {
        var base = url.components(separatedBy: "#")[0]
        var query = ""
        if let q = base.range(of: "?") { query = String(base[q.upperBound...]); base = String(base[..<q.lowerBound]) }
        base = strip(strip(strip(base, atCamera, "/@…"), dataPart, "/data=…"), bangCoord, "")
        // [wave 3, review #5] Coordinates in path segments (/maps/place/<lat>,<lon>, /maps/search/<lat>,+<lon>,
        // /maps/dir/<lat>,<lon>/…) too.
        base = strip(base, coordPair, "…")
        let keep = query.components(separatedBy: "&").filter { p in
            let parts = p.components(separatedBy: "=")
            let k = parts[0].lowercased()
            guard k == "q" || k == "query" || k == "daddr", parts.count > 1 else { return false }
            let v = parts.dropFirst().joined(separator: "=")
            // Drop a bare "lat,lon", "loc:lat,lon" or any value holding a coordinate pair.
            return (strip(v, latLonValue, "") == v && strip(v, coordPair, "") == v) || v.isEmpty
        }
        return keep.isEmpty ? base : base + "?" + keep.joined(separator: "&")
    }

    /// [text] with every link in it redacted and every coordinate pair in the text lines replaced by "…"
    /// (share text for logs; [wave 3, review #5]).
    static func redact(_ text: String) -> String {
        var out = text
        for u in ShareText.urlTokens(in: text) { out = out.replacingOccurrences(of: u, with: redactURL(u)) }
        return strip(out, coordPair, "…")
    }
}

// MARK: - Rider-facing messages (contract ErrorCode -> text)

enum RequestErrors {
    /// Contract codes (docs/DESTINATION_MODEL.md) plus the Swift-side `request_failed` (gave up after retries).
    static let codes = ["missing_info", "not_found", "gps_unavailable", "location_denied", "network_unavailable",
                        "initializing", "ambiguous", "unverified", "routing_failed", "request_failed"]

    static func message(for code: String) -> String {
        switch code {
        case "missing_info":
            return "No place in this share. Share a place (not a map view) from Google Maps, or type the name."
        case "not_found":
            return "Couldn't find this place in the open map data. Check the name, or place a pin on the map."
        case "gps_unavailable":
            return "Destination found, but there is no GPS position yet to route from. The route starts when GPS is back."
        case "location_denied":
            return "Location access is off for Waypoint. Turn it on in Settings > Privacy & Security > Location Services > Waypoint to route."
        case "network_unavailable":
            return "No internet connection. Your destination is saved and will be searched again when you're back online."
        case "initializing":
            return "Waypoint is still starting (loading the offline map). Your destination is saved and will be searched in a moment."
        case "ambiguous":
            return "Several branches match this place. Pick the right one."
        case "unverified":
            return "Couldn't verify where this place is. Check the pin on the map before riding."
        case "routing_failed":
            return "Couldn't calculate a route to this place. Try again, or move the pin onto a road."
        case "request_failed":
            return "Couldn't process this destination after several tries. Share it again, or type it."
        default:
            return "Something went wrong with this destination. Share it again, or type it."
        }
    }

    /// Shown (not an error) while the rider has turned Precise Location off for Waypoint.
    static let reducedAccuracyNote =
        "Precise Location is off for Waypoint: distances and the order of nearby branches may be wrong. Turn on Precise Location in Settings > Waypoint > Location."
}
