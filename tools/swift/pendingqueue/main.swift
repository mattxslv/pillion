// Unit test for iosApp/Shared/PendingRequests.swift (no Xcode project needed; runs on the macOS CI runner):
//   swiftc -o /tmp/pendingqueue-test iosApp/Shared/PendingRequests.swift tools/swift/pendingqueue/main.swift && /tmp/pendingqueue-test
import Foundation

var failures = 0
func check(_ ok: Bool, _ name: String) { print(ok ? "PASS  \(name)" : "FAIL  \(name)"); if !ok { failures += 1 } }

// MARK: ShareText

let link = "https://maps.app.goo.gl/AbC123xyz"
// Google Maps: the same text arrives as attributedContentText and as a plain-text attachment, plus the URL.
let gm = ShareText.combine(["Jollibee Cainta Junction\nOrtigas Ave Ext, Cainta, Rizal\n\(link)",
                            "Jollibee Cainta Junction\nOrtigas Ave Ext, Cainta, Rizal\n\(link)",
                            link])
check(gm == "Jollibee Cainta Junction\nOrtigas Ave Ext, Cainta, Rizal\n\(link)", "duplicate representations collapse to one copy")

// The link inside a text line goes to its own line, at the end.
let inline = ShareText.combine(["Check out SM City Dasmariñas \(link)", link])
check(inline == "Check out SM City Dasmariñas\n\(link)", "inline link split out and deduped")

// A short town line is kept even though the name contains it; a long duplicate fragment is dropped.
let town = ShareText.combine(["Jollibee Cainta\nCainta"])
check(town == "Jollibee Cainta\nCainta", "short contained line kept")
let frag = ShareText.combine(["Ortigas Ave Ext, Cainta", "Jollibee, Ortigas Ave Ext, Cainta, Rizal"])
check(frag == "Jollibee, Ortigas Ave Ext, Cainta, Rizal", "long contained line dropped, whatever the order")
let frag2 = ShareText.combine(["Jollibee, Ortigas Ave Ext, Cainta, Rizal", "Ortigas Ave Ext, Cainta"])
check(frag2 == frag, "containment dedupe is order independent")

// Same parts in the same order -> same text (deterministic), whitespace normalised.
check(ShareText.combine(["  Name   here \r\n", "\(link)."]) == "Name here\n\(link)", "whitespace and trailing dot")
check(ShareText.combine(["H4PJ+5P2 CYA Industries Inc. - Cainta"]) == "H4PJ+5P2 CYA Industries Inc. - Cainta", "plus code kept intact")
check(ShareText.combine(["geo:14.65,121.04?q=x"]) == "geo:14.65,121.04?q=x", "geo: link kept")
check(ShareText.urlTokens(in: "(see https://osm.org/go/abc)") == ["https://osm.org/go/abc"], "closing parenthesis stripped")
check(!ShareText.isUsable(ShareText.combine(["", "   \n  "])), "empty share is not usable")
check(ShareText.isUsable(ShareText.combine(["Dropped pin"])), "any text is usable (the script decides missing_info)")
check(ShareText.combine([String(repeating: "a", count: 5000)]).count == ShareText.maxLength, "length capped")

// MARK: Queue files

let tmpDir = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("pq-\(UUID().uuidString)")
let q = PendingQueue(dir: tmpDir)
let r1 = PendingRequest(id: "aaa", text: "First", receivedAt: 1_700_000_000.5, source: .share)
let r2 = PendingRequest(id: "bbb", text: "Second\nline", receivedAt: 1_700_000_003, source: .typed)
do { try q.save(r2); try q.save(r1) } catch { check(false, "save: \(error)") }
var listed = q.all()
check(listed == [r1, r2], "two requests round-trip, oldest first")
check(PendingQueue.fileName(for: r1) == "req-1700000000500-aaa.json", "file name carries the arrival time in ms")
check(PendingQueue.fileName(for: PendingRequest(id: "z", text: "", receivedAt: 5, source: .url)) == "req-0000000005000-z.json", "file name zero-padded")

var r1b = r1; r1b.attempts = 2; r1b.state = .retry; r1b.lastError = "network_unavailable"; r1b.notBefore = 1_700_000_100
do { try q.save(r1b) } catch { check(false, "update: \(error)") }
listed = q.all()
check(listed.count == 2 && listed[0] == r1b, "update replaces the same file (no duplicate)")
let leftovers = (try? FileManager.default.contentsOfDirectory(atPath: tmpDir.path)) ?? []
check(!leftovers.contains { $0.hasPrefix(".tmp-") }, "no temporary files left behind")

// Old files without the optional fields still decode.
let legacy = #"{"attempts":0,"id":"ccc","receivedAt":1700000005,"source":"url","state":"queued","text":"Old"}"#
try? legacy.data(using: .utf8)!.write(to: tmpDir.appendingPathComponent("req-1700000005000-ccc.json"))
check(q.all().contains { $0.id == "ccc" && $0.lastError == nil && $0.notBefore == nil }, "missing optional fields decode as nil")

// A corrupt file is set aside, not retried.
try? "{not json".data(using: .utf8)!.write(to: tmpDir.appendingPathComponent("req-1700000009000-bad.json"))
check(q.all().count == 3, "corrupt file skipped")
check(FileManager.default.fileExists(atPath: tmpDir.appendingPathComponent("bad-req-1700000009000-bad.json").path), "corrupt file renamed bad-…")

q.finish(id: "aaa")
check(!q.all().contains { $0.id == "aaa" }, "finish deletes the file")
check(q.processedIds() == ["aaa"], "finish remembers the id")
for i in 0..<(PendingQueue.processedCap + 5) { q.markProcessed("id\(i)") }
let ids = q.processedIds()
check(ids.count == PendingQueue.processedCap && ids.last == "id\(PendingQueue.processedCap + 4)" && !ids.contains("aaa"), "processed list capped, newest kept")
try? FileManager.default.removeItem(at: tmpDir)
check(PendingQueue(dir: tmpDir).all().isEmpty, "missing directory lists nothing")

// MARK: Policy

let now = 1_800_000_000.0
func req(_ id: String, _ ago: Double, state: PendingRequest.State = .queued, attempts: Int = 0, notBefore: Double? = nil) -> PendingRequest {
    return PendingRequest(id: id, text: id, receivedAt: now - ago, source: .share, attempts: attempts, state: state, notBefore: notBefore)
}

var p = RequestPolicy.plan([req("old", 20), req("new", 5)], processed: [], now: now, engineReady: true, inFlight: nil, force: false)
check(p.submit?.id == "new" && p.drop == ["old"], "only the newest is submitted; older ones are superseded")

p = RequestPolicy.plan([req("new", 5), req("old", 20)], processed: ["new"], now: now, engineReady: true, inFlight: nil, force: false)
check(p.submit?.id == "old" && p.drop == ["new"], "processed ids are dropped, never resubmitted")

p = RequestPolicy.plan([req("a", 5)], processed: [], now: now, engineReady: false, inFlight: nil, force: false)
check(p.submit == nil && p.waiting?.id == "a" && p.giveUp.isEmpty, "engine not ready: request waits (initializing)")

p = RequestPolicy.plan([req("a", RequestPolicy.initializingGiveUp + 1)], processed: [], now: now, engineReady: false, inFlight: nil, force: false)
check(p.giveUp.map { $0.id } == ["a"], "engine never ready: gives up after the initializing limit")

p = RequestPolicy.plan([req("a", RequestPolicy.maxAge + 1)], processed: [], now: now, engineReady: true, inFlight: nil, force: false)
check(p.drop == ["a"] && p.submit == nil, "too old: dropped")

p = RequestPolicy.plan([req("a", 30, state: .submitted, attempts: 1)], processed: [], now: now, engineReady: true, inFlight: "a", force: true)
check(p.submit == nil && p.waiting?.id == "a", "in flight in this process: not submitted twice")

p = RequestPolicy.plan([req("a", 30, state: .submitted, attempts: 1)], processed: [], now: now, engineReady: true, inFlight: nil, force: false)
check(p.submit?.id == "a", "submitted by an earlier run (app ended): submitted again")

p = RequestPolicy.plan([req("a", 30, state: .retry, attempts: 1, notBefore: now + 10)], processed: [], now: now, engineReady: true, inFlight: nil, force: false)
check(p.submit == nil && p.waiting?.id == "a", "retry backoff respected")
p = RequestPolicy.plan([req("a", 30, state: .retry, attempts: 1, notBefore: now + 10)], processed: [], now: now, engineReady: true, inFlight: nil, force: true)
check(p.submit?.id == "a", "rider opened the app: backoff skipped")

p = RequestPolicy.plan([req("a", 30, state: .retry, attempts: RequestPolicy.maxAttempts)], processed: [], now: now, engineReady: true, inFlight: nil, force: true)
check(p.giveUp.map { $0.id } == ["a"] && p.submit == nil, "too many attempts: gives up")

var stuck = req("a", RequestPolicy.initializingGiveUp + 1, state: .retry, attempts: 0); stuck.lastError = "initializing"
p = RequestPolicy.plan([stuck], processed: [], now: now, engineReady: true, inFlight: nil, force: true)
check(p.giveUp.map { $0.id } == ["a"], "script stuck initializing: gives up after the initializing limit")
stuck.receivedAt = now - 30
p = RequestPolicy.plan([stuck], processed: [], now: now, engineReady: true, inFlight: nil, force: true)
check(p.submit?.id == "a", "script initializing for a short while: retried")

check(RequestPolicy.plan([], processed: [], now: now, engineReady: true, inFlight: nil, force: false) == RequestPolicy.Plan(), "empty queue: nothing to do")

check(RequestPolicy.retryDelay(attempts: 1, code: "network_unavailable") == 5, "first network retry after 5 s")
check(RequestPolicy.retryDelay(attempts: 3, code: "network_unavailable") == 20, "third network retry after 20 s")
check(RequestPolicy.retryDelay(attempts: 50, code: "network_unavailable") == 60, "retry delay capped at 60 s")
check(RequestPolicy.retryDelay(attempts: 2, code: "initializing") == 3, "initializing retried quickly")

// MARK: Outcome

typealias O = RequestPolicy.Outcome
func out(_ info: String?, _ state: String?, _ code: String?, age: Double) -> O {
    return RequestPolicy.outcome(reqId: "r1", infoReqId: info, state: state, errorCode: code, submittedAt: now - age, now: now)
}
check(out("r1", "resolving", nil, age: 2) == .pending, "resolving: keep watching")
check(out("r1", "resolving", nil, age: RequestPolicy.submitTimeout + 1) == .accepted, "resolving too long: stop tracking")
check(out("r1", "needs_confirmation", nil, age: 2) == .accepted, "needs_confirmation: accepted")
check(out("r1", "needs_choice", nil, age: 2) == .accepted, "needs_choice: accepted")
check(out("r1", "unresolved", nil, age: 2) == .accepted, "unresolved: accepted (the UI explains)")
check(out("r1", "error", "network_unavailable", age: 2) == .retry(code: "network_unavailable"), "network_unavailable: retry")
check(out("r1", "error", "initializing", age: 2) == .retry(code: "initializing"), "initializing: retry")
check(out("r1", "resolving", "initializing", age: 2) == .retry(code: "initializing"), "initializing while resolving: retry")
check(out("r1", "error", "not_found", age: 2) == .failed(code: "not_found"), "not_found: finished with an error")
check(out("r1", "error", "missing_info", age: 2) == .failed(code: "missing_info"), "missing_info: finished with an error")
check(out("r0", "needs_confirmation", nil, age: 1) == .pending, "older reqId still shown: wait")
check(out("r0", "needs_confirmation", nil, age: 5) == .accepted, "another reqId took over: stop tracking")
check(out(nil, "choosing", nil, age: 1) == .pending && out(nil, "choosing", nil, age: 4) == .accepted, "script without reqId: accepted after a moment")

check(out("r1", "idle", nil, age: 2) == .accepted, "our request cancelled (idle): stop tracking")

// MARK: Shared links

check(ShareLinks.isShortLink(URL(string: "https://maps.app.goo.gl/AbC123")!), "maps.app.goo.gl is a short link")
check(ShareLinks.isShortLink(URL(string: "https://goo.gl/maps/xyz")!), "goo.gl/maps is a short link")
check(!ShareLinks.isShortLink(URL(string: "https://goo.gl/other")!), "other goo.gl links are not")
check(!ShareLinks.isShortLink(URL(string: "https://www.google.com/maps/place/X/@14.6,121.0,17z")!), "full Google URL is never fetched")
check(!ShareLinks.isShortLink(URL(string: "https://maps.apple.com/?q=X&ll=14.6,121.0")!), "Apple Maps URL is never fetched")
check(ShareLinks.isMapsTarget(URL(string: "https://www.google.com/maps/place/X")!), "google.com/maps is a target")
check(!ShareLinks.isMapsTarget(URL(string: "https://consent.google.com/ml?continue=x")!), "consent page is not a target")
let red = ShareLinks.redactURL("https://www.google.com/maps/place/Jollibee+Cainta/@14.6234,121.1011,17z/data=!3m1!4b1!8m2!3d14.62!4d121.10?entry=ttu&ll=14.6,121.1&q=Jollibee")
check(red == "https://www.google.com/maps/place/Jollibee+Cainta/@…/data=…?q=Jollibee", "redacted: \(red)")
check(!ShareLinks.redactURL("https://maps.google.com/?q=14.6234,121.1011&sll=14.6,121.1").contains("14.6"), "coordinate q / sll dropped")
check(ShareLinks.redactURL("https://maps.google.com/maps?ll=1.5,2.5&z=3") == "https://maps.google.com/maps", "query without text dropped")
check(ShareLinks.redact("Jollibee\nhttps://www.google.com/maps/@14.6,121.1,17z") == "Jollibee\nhttps://www.google.com/maps/@…", "links inside share text redacted")
// [wave 3, review #5] coordinates in path segments, q=loc:, and in plain text lines
func noCoords(_ s: String) -> Bool { return !s.contains("14.65") && !s.contains("121.03") }
let p1 = ShareLinks.redactURL("https://www.google.com/maps/place/14.6567,121.0302/@14.6,121.0,17z")
check(noCoords(p1) && p1.hasPrefix("https://www.google.com/maps/place/…"), "place/<lat>,<lon> redacted: \(p1)")
let p2 = ShareLinks.redactURL("https://www.google.com/maps/search/14.653100,+121.049000?entry=tts")
check(p2 == "https://www.google.com/maps/search/…", "search/<lat>,+<lon> redacted: \(p2)")
let p3 = ShareLinks.redactURL("https://www.google.com/maps/dir/14.6501,121.0301/SM+North+EDSA")
check(p3 == "https://www.google.com/maps/dir/…/SM+North+EDSA", "dir/<lat>,<lon>/<place> redacted: \(p3)")
let p4 = ShareLinks.redactURL("https://maps.google.com/maps?q=loc:14.6501,121.0301&z=17")
check(p4 == "https://maps.google.com/maps", "q=loc:<lat>,<lon> dropped: \(p4)")
let p5 = ShareLinks.redactURL("https://maps.google.com/?q=Jollibee+14.6501%2C121.0301")
check(noCoords(p5), "q with an encoded pair dropped: \(p5)")
let t1 = ShareLinks.redact("Dropped pin\n14.6567, 121.0302\nhttps://www.google.com/maps/search/14.6567,+121.0302")
check(noCoords(t1) && t1.hasPrefix("Dropped pin\n…"), "coordinates in share text lines redacted: \(t1)")
check(ShareLinks.redact("SM City Dasmariñas, Governor's Drive") == "SM City Dasmariñas, Governor's Drive", "plain text without coordinates unchanged")

// MARK: Messages

let msgs = RequestErrors.codes.map { RequestErrors.message(for: $0) }
check(Set(msgs).count == msgs.count, "every error code has its own message")
check(!msgs.contains { $0.lowercased().contains("no location") }, "the generic 'no location' text is never used")
check(!msgs.contains(RequestErrors.message(for: "something_new")), "unknown code gets the generic message, not a specific one")

print(failures == 0 ? "ALL PASS" : "\(failures) FAILED")
exit(failures == 0 ? 0 : 1)
