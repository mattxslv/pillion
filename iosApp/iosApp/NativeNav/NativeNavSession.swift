import Foundation
import CoreLocation
import CoreGraphics
import ImageIO
import UIKit
import ExternalAccessory
import os.log

private let navOSLog = OSLog(subsystem: "app.pillion.nativenav", category: "poc")
func navLog(_ s: String) {
    os_log("%{public}@", log: navOSLog, type: .default, s)
    DebugLog.append("NativeNav: \(s)")
    BugReport.shared.addLog(s)
    RideLog.shared.line(s)
}

/// Always-on ride log in Documents/Logs (visible over USB: the app has UIFileSharingEnabled), so a bug seen on a
/// ride can be read later from a PC without saving or sharing anything (owner 2026-12-29). One text file a day
/// (waypoint-YYYY-MM-DD.log, full timestamps) plus a dash picture every 5 s (frames-YYYY-MM-DD/HHmmss.jpg).
/// Kept 7 days (pictures 3 days).
final class RideLog {
    static let shared = RideLog()
    private let q = DispatchQueue(label: "app.pillion.ridelog", qos: .utility)
    private var handle: FileHandle?
    private var day = ""
    private var lastFrame = Date.distantPast
    private let dir: URL? = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first?.appendingPathComponent("Logs", isDirectory: true)
    private static func fmt(_ f: String) -> DateFormatter { let d = DateFormatter(); d.locale = Locale(identifier: "en_US_POSIX"); d.dateFormat = f; return d }
    private let dayF = fmt("yyyy-MM-dd"), timeF = fmt("HH:mm:ss.SSS"), fileF = fmt("HHmmss")

    func line(_ s: String) {
        let now = Date()
        q.async {
            guard let h = self.open(now) else { return }
            let t = "\(self.timeF.string(from: now)) \(s)\n"
            if let d = t.data(using: .utf8) { h.write(d) }
        }
    }

    /// A dash picture (from the push loop); one every 5 s is kept.
    func frame(_ jpeg: [UInt8]) {
        let now = Date()
        guard now.timeIntervalSince(lastFrame) >= 5 else { return }
        lastFrame = now
        q.async {
            guard let base = self.dir else { return }
            let d = base.appendingPathComponent("frames-\(self.dayF.string(from: now))", isDirectory: true)
            try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
            try? Data(jpeg).write(to: d.appendingPathComponent("\(self.fileF.string(from: now)).jpg"))
        }
    }

    /// q only. The day's file, opened (and old files pruned) when the day changes.
    private func open(_ now: Date) -> FileHandle? {
        let today = dayF.string(from: now)
        if today == day, let h = handle { return h }
        guard let base = dir else { return nil }
        let fm = FileManager.default
        try? fm.createDirectory(at: base, withIntermediateDirectories: true)
        try? handle?.close(); handle = nil
        let f = base.appendingPathComponent("waypoint-\(today).log")
        if !fm.fileExists(atPath: f.path) { fm.createFile(atPath: f.path, contents: nil) }
        // not readable while the phone is locked would lose the ride: keep it readable after the first unlock
        try? fm.setAttributes([.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication], ofItemAtPath: f.path)
        handle = try? FileHandle(forWritingTo: f); _ = try? handle?.seekToEnd()
        day = today
        prune(base, now)
        let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "?"
        handle?.write("---- \(timeF.string(from: now)) log opened (app \(v), \(UIDevice.current.model) iOS \(UIDevice.current.systemVersion))\n".data(using: .utf8)!)
        return handle
    }

    private func prune(_ base: URL, _ now: Date) {
        let fm = FileManager.default
        guard let items = try? fm.contentsOfDirectory(at: base, includingPropertiesForKeys: [.contentModificationDateKey]) else { return }
        for u in items {
            let m = (try? u.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? now
            let keepDays: Double = u.lastPathComponent.hasPrefix("frames-") ? 3 : 7
            if now.timeIntervalSince(m) > keepDays * 86400 { try? fm.removeItem(at: u) }
        }
    }
}

/// Native-navigation proof of concept (no ReplayKit, no screen mirroring).
///
/// Runs in the MAIN APP, not the broadcast extension: Core Location (background mode `location`)
/// keeps the process alive while locked, and the existing `external-accessory` background mode lets
/// it keep its EASession to the Yamaha CCU. Frames are drawn with CoreGraphics and JPEG-encoded with
/// ImageIO — CPU-only, because iOS forbids GPU/Metal work in the background.
///
/// Each frame shows GPS position, heading, speed and a ticking timestamp, so a parked test can see
/// exactly when (if ever) updates stop after locking. Everything is logged to the shared debug log
/// (Settings → Share debug log) with the app/lock state at that moment.
final class NativeNavSession: NSObject, ObservableObject, CLLocationManagerDelegate {
    static let shared = NativeNavSession()

    enum Mode: String, CaseIterable { case poc = "Test frame", demo = "Demo ride", live = "Live GPS (map)" }

    @Published private(set) var running = false
    @Published private(set) var status = "idle"
    @Published private(set) var preview: UIImage?
    @Published private(set) var scriptInfo = "script not loaded"
    @Published private(set) var navStatus = ""
    /// What to draw: the fixed PoC test frame, or the hot-reloadable navcore.js (demo ride / live GPS).
    @Published var mode: Mode = Mode(rawValue: UserDefaults.standard.string(forKey: "nativenav.mode") ?? "") ?? .live {
        didSet { UserDefaults.standard.set(mode.rawValue, forKey: "nativenav.mode"); if running { applyMode() } }
    }
    /// Start native navigation (in the remembered mode, Live GPS by default) as soon as the app launches,
    /// including when iOS relaunches it in the background for a location change. Off = start by hand
    /// (needed for the original screen mirroring, which uses the same dash link).
    @Published var autoStart = UserDefaults.standard.object(forKey: "nativenav.autoStart") as? Bool ?? true {
        didSet { UserDefaults.standard.set(autoStart, forKey: "nativenav.autoStart") }
    }

    /// Blue location pill in the Dynamic Island / status bar while the app uses GPS in the background. Off by
    /// default (rider's choice): with "Always" location access iOS then shows nothing. With "While Using" iOS
    /// shows it anyway.
    @Published var showLocationPill = UserDefaults.standard.object(forKey: "nativenav.locationPill") as? Bool ?? false {
        didSet { UserDefaults.standard.set(showLocationPill, forKey: "nativenav.locationPill"); lm.showsBackgroundLocationIndicator = showLocationPill }
    }

    /// Power mode. RIDING (the dash is connected, or was within the last 2 minutes): GPS for navigation, compass,
    /// map frames. IDLE (no dash): coarse cell / Wi-Fi location only, which keeps the app alive in the background
    /// at little cost and lets iOS wake it, no compass, no drawing in the background; the dash is looked for
    /// every 3 s and RIDING starts when it appears. Before 2026-12-22 the app kept full GPS + compass and drew
    /// the map 5 times a second all day while waiting for the bike.
    private(set) var riding = false              // main thread
    private var powerSet = false                 // main thread
    /// ASLEEP (2026-12-28, like Google Maps): in the background with no dash, no route and no request, all location
    /// updates stop, so iOS suspends the app and it uses no battery. It wakes when opened, when the bike's
    /// accessory connects (if iOS delivers it), or, with "Notice the bike while closed", on iOS's low-power
    /// significant-location-change wake-ups (cell towers; needs Location "Always").
    private var asleep = false                   // main thread
    private var awakeUntil = Date.distantPast    // guarded by lock: no sleep before this (just started / woken)
    private var wakeTask: UIBackgroundTaskIdentifier = .invalid   // main thread

    /// Wake up for the bike while the app is closed (significant location changes only: very little battery).
    @Published var wakeForBike = UserDefaults.standard.object(forKey: "nativenav.wakeForBike") as? Bool ?? true {
        didSet { UserDefaults.standard.set(wakeForBike, forKey: "nativenav.wakeForBike") }
    }
    /// Route options. Philippine expressways (Skyway, NLEX, SLEX, ...) are closed to motorcycles under 400 cc and
    /// most are tolled: both avoided by default. Changing one while a route choice is shown fetches it again.
    @Published var avoidTolls = UserDefaults.standard.object(forKey: "nativenav.avoidTolls") as? Bool ?? true {
        didSet { UserDefaults.standard.set(avoidTolls, forKey: "nativenav.avoidTolls"); pushRouteOptions() }
    }
    @Published var avoidHighways = UserDefaults.standard.object(forKey: "nativenav.avoidHighways") as? Bool ?? true {
        didSet { UserDefaults.standard.set(avoidHighways, forKey: "nativenav.avoidHighways"); pushRouteOptions() }
    }
    private func pushRouteOptions() { let t = avoidTolls, h = avoidHighways; engine.queue.async { self.engine.setRouteOptions(tolls: t, highways: h) } }
    private var lastDashSeen = Date.distantPast  // guarded by lock
    static let idleAfterDash: TimeInterval = 120

    /// Main thread.
    private func setPower(riding r: Bool, why: String) {
        guard running, r != riding || !powerSet else { return }
        riding = r; powerSet = true; asleep = false
        lm.delegate = self
        lm.allowsBackgroundLocationUpdates = true
        lm.showsBackgroundLocationIndicator = showLocationPill
        lm.pausesLocationUpdatesAutomatically = false
        if r {
            lm.desiredAccuracy = kCLLocationAccuracyBestForNavigation
            lm.distanceFilter = kCLDistanceFilterNone
            lm.activityType = .otherNavigation
            if CLLocationManager.headingAvailable() { lm.startUpdatingHeading() }
        } else {
            lm.desiredAccuracy = kCLLocationAccuracyThreeKilometers
            lm.distanceFilter = 500
            lm.activityType = .other
            lm.stopUpdatingHeading()
        }
        lm.startUpdatingLocation()
        if CLLocationManager.significantLocationChangeMonitoringAvailable() { lm.startMonitoringSignificantLocationChanges() }
        navLog("power: \(r ? "RIDING (navigation GPS)" : "IDLE (coarse location, no drawing)") - \(why)")
    }

    /// Main thread. Background, nothing to do: no location at all (iOS suspends the app). See [asleep].
    private func sleepPower(why: String) {
        guard running, !asleep else { return }
        asleep = true; riding = false; powerSet = false
        lm.stopUpdatingLocation(); lm.stopUpdatingHeading()
        let canWake = wakeForBike && lm.authorizationStatus == .authorizedAlways && CLLocationManager.significantLocationChangeMonitoringAvailable()
        if canWake { lm.startMonitoringSignificantLocationChanges() } else { lm.stopMonitoringSignificantLocationChanges() }
        navLog("power: ASLEEP (no location\(canWake ? ", wakes on significant moves" : "")) - \(why)")
    }

    /// Main thread. Stay up [seconds] to look for the dash (start, location wake-up, accessory connected).
    private func stayAwake(_ seconds: TimeInterval, why: String) {
        lock.lock(); awakeUntil = max(awakeUntil, Date().addingTimeInterval(seconds)); lock.unlock()
        if wakeTask == .invalid {
            wakeTask = UIApplication.shared.beginBackgroundTask(withName: "look for the bike") { [weak self] in self?.endWakeTask() }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) { [weak self] in
            guard let self = self else { return }
            self.lock.lock(); let until = self.awakeUntil; self.lock.unlock()
            if Date() >= until { self.endWakeTask() }
        }
        if asleep { navLog("awake for \(Int(seconds)) s - \(why)") }
    }
    private func endWakeTask() {
        guard wakeTask != .invalid else { return }
        UIApplication.shared.endBackgroundTask(wakeTask); wakeTask = .invalid
    }

    /// Main thread: something needs the app running in the background (a route, a destination being found).
    private func rideWork() -> Bool {
        let m = HomeModel.shared
        lock.lock(); let sr = scriptRoute; lock.unlock()
        // scriptRoute: the web screens (default) don't fill HomeModel, so a running route was not seen and the app
        // went to sleep mid-trip after 2 min with the bike off (review 2026-12-30).
        return sr || m.navMode || m.routeActive || m.pendingTrip != nil || backgroundTask != .invalid
    }
    /// The script has a route or a route choice (read by the session thread while waiting for the dash).
    private var scriptRoute = false   // guarded by lock
    /// Session thread / any thread off engine.queue.
    private func checkScriptRoute() {
        let r: Bool = engine.queue.sync {
            guard engine.isReady else { return false }
            return engine.navInfo.contains("\"nav\":true") || engine.mapOverlay.contains("\"choice\":true")
        }
        lock.lock(); scriptRoute = r; lock.unlock()
    }

    /// App launch (main thread): start by itself when Auto start is on.
    func autoStartIfWanted() {
        installRequestObservers()   // a share saved while the app was closed is picked up now
        guard autoStart, !running else { return }
        if mode == .poc { mode = .live }
        navLog("auto start (\(mode.rawValue))")
        start()
    }
    /// Full-screen map (no left panel). Persisted; read off-main via UserDefaults.
    @Published var fullMap = UserDefaults.standard.object(forKey: "nativenav.fullMap") as? Bool ?? true {
        didSet { let f = fullMap; UserDefaults.standard.set(f, forKey: "nativenav.fullMap"); engine.queue.async { self.engine.setLayout(full: f) } }
    }
    /// Map colours: "auto" (night map between sunset and sunrise, computed by the script), "day" or "night".
    @Published var themeMode = UserDefaults.standard.string(forKey: "nativenav.theme") ?? "auto" {
        didSet { let t = themeMode; UserDefaults.standard.set(t, forKey: "nativenav.theme"); engine.queue.async { self.engine.setTheme(t) } }
    }
    private let engine = ScriptEngine.shared
    private var pendingFixes: [CLLocationLike] = []   // guarded by lock
    /// Also send native guidance frames (svc 2/3/4) to test whether the NMAX draws them itself.
    var sendNativeInfo = false
    private var renderStatus = ""               // last engine status line (guarded by lock)

    /// Bug report: last 5 min of dash frames + log + navigation state + note, as one zip.
    func reportBug(note: String) {
        engine.queue.async {
            let state = self.engine.debugState()
            BugReport.shared.exportAndShare(note: note, state: state)
        }
    }
    // Dash overlays. Evidence: the LinkCard dash UI source (github.com/gillwei7/XMAX_RT1172,
    // EmbeddedWizard/GeneratedCode/Navigation.c) and maxdash's NMAX Tech MAX bike tests.
    //  - The +/- buttons are hidden while the shown frame's image type is 1 (junction view, "JCV").
    //  - The dark road bar is always drawn; svc 3 only sets its text (a single space blanks it).
    //  - The zoom switches are forwarded only after a zoom-level frame (svc 14), re-armed by one after each press.
    /// Dash's own text strip under the map (svc 3): 0 = blank (a space), 1 = current road name,
    /// 2 = original (send nothing: the dash shows "Road").
    @Published var stripMode = UserDefaults.standard.object(forKey: "nativenav.stripMode") as? Int ?? 1 {
        didSet { UserDefaults.standard.set(stripMode, forKey: "nativenav.stripMode") }
    }
    /// Dash +/- buttons: 0 = shown, 1 = hidden while moving (shown when stopped), 2 = always hidden.
    /// Hidden = map frames sent as image type 1 (junction view). The dash checks this per frame, and only
    /// acts on the zoom switches while the buttons are visible (verified on the bike 2026-12-20).
    @Published var hideZoomMode = UserDefaults.standard.object(forKey: "nativenav.hideZoomMode") as? Int
        ?? ((UserDefaults.standard.object(forKey: "nativenav.hideZoom") as? Bool ?? false) ? 2 : 0) {
        didSet { UserDefaults.standard.set(hideZoomMode, forKey: "nativenav.hideZoomMode") }
    }
    /// Whether the buttons are hidden right now (push loop only).
    private var zoomHidden = false
    var roadStrip: Bool { stripMode == 1 }
    /// svc 3 payload for the blank / original strip modes (road-name mode starts blank, then the script fills it).
    private var stripPayload: [UInt8] { stripMode == 2 ? [] : [0x20] }
    /// Zoom-level frame (svc 14): current 7 of max 26, no label. Arms the dash's zoom switches.
    private static let zoomLevelFrame: [UInt8] = [0x07, 0x1A, 0x00, 0x00]
    /// "Test dash on PC": IP of a PC running tools/dashemu (run-fake-dash.cmd). Set = connect to it over
    /// Wi-Fi instead of the bike; empty = the bike (default). Takes effect on the next connection attempt.
    @Published var pcDash = UserDefaults.standard.string(forKey: "nativenav.pcDash") ?? "" {
        didSet { UserDefaults.standard.set(pcDash.trimmingCharacters(in: .whitespaces), forKey: "nativenav.pcDash") }
    }
    /// Saved places for the bike's Home / Office commands.
    @Published var home = UserDefaults.standard.string(forKey: "nativenav.home") ?? "" {
        didSet { UserDefaults.standard.set(home, forKey: "nativenav.home"); pushPlaces() }
    }
    @Published var work = UserDefaults.standard.string(forKey: "nativenav.work") ?? "" {
        didSet { UserDefaults.standard.set(work, forKey: "nativenav.work"); pushPlaces() }
    }
    /// Recent destinations (typed or shared), newest first, kept for one-tap trips from the panel.
    struct Recent: Codable, Hashable { let label: String; let text: String; let shared: Bool }
    @Published private(set) var recents: [Recent] =
        (UserDefaults.standard.data(forKey: "nativenav.recents")).flatMap { try? JSONDecoder().decode([Recent].self, from: $0) } ?? []
    private func addRecent(_ r: Recent) {
        let apply = {
            // one entry per place: same text or same name (newest wins)
            var list = self.recents.filter { $0.text != r.text && $0.label.lowercased() != r.label.lowercased() }
            list.insert(r, at: 0)
            self.recents = Array(list.prefix(6))
            if let d = try? JSONEncoder().encode(self.recents) { UserDefaults.standard.set(d, forKey: "nativenav.recents") }
        }
        if Thread.isMainThread { apply() } else { DispatchQueue.main.async(execute: apply) }
    }
    /// A search the rider ran from the home screen (Enter): kept in Recent like typed destinations.
    func noteRecent(_ text: String) {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !t.isEmpty { addRecent(Recent(label: t, text: t, shared: false)) }
    }
    func goRecent(_ r: Recent) { if r.shared { enqueueRequest(r.text, source: .share) } else { navigate(to: r.text) } }
    func clearRecents() { recents = []; UserDefaults.standard.removeObject(forKey: "nativenav.recents") }
    /// Save the current GPS position as Home / Office ("lat,lon").
    /// Returns what happened, for Settings to show (the status card is hidden behind the sheet).
    @discardableResult
    func setPlaceHere(home isHome: Bool) -> String {
        lock.lock(); let l = loc; lock.unlock()
        guard let c = (l ?? Self.savedFix())?.coordinate else { setStatus("no GPS position yet"); return "No GPS position yet: go outside or allow Location" }
        let v = String(format: "%.6f,%.6f", c.latitude, c.longitude)
        if isHome { home = v } else { work = v }
        return (isHome ? "Home" : "Office") + " set to your position \u{2713}"
    }

    private func pushPlaces() { let h = home, w = work; engine.queue.async { self.engine.setPlaces(home: h, work: w) } }

    // MARK: Health watchdog + automated test

    private var watchdogTimer: DispatchSourceTimer?

    /// Logs "MAIN THREAD BLOCKED" when the UI thread stops responding for > 2 s (a freeze, e.g. a deadlock),
    /// so it shows up in bug reports and fails the simulator test.
    func startWatchdog() {
        guard watchdogTimer == nil else { return }
        let q = DispatchQueue(label: "app.pillion.watchdog", qos: .utility)
        var pending = false, reported = false
        var sentAt = Date()
        let t = DispatchSource.makeTimerSource(queue: q)
        t.schedule(deadline: .now() + 1, repeating: 0.5)
        t.setEventHandler {
            if pending {
                let d = Date().timeIntervalSince(sentAt)
                if d > 2 && !reported { reported = true; navLog("MAIN THREAD BLOCKED for \(Int(d)) s") }
                return
            }
            pending = true; sentAt = Date()
            DispatchQueue.main.async {
                q.async {
                    if reported { navLog("main thread responsive again after \(Int(Date().timeIntervalSince(sentAt))) s") }
                    pending = false; reported = false
                }
            }
        }
        t.resume()
        watchdogTimer = t
    }

    #if DEBUG
    /// `-autotest` launch argument (simulator test on CI): demo ride against the TCP dash emulator, then a
    /// destination search. Bike switches come from the emulator; the share comes from `simctl openurl`.
    private func runAutotestIfRequested() {
        guard ProcessInfo.processInfo.arguments.contains("-autotest") else { return }
        navLog("AUTOTEST start")
        mode = .demo
        start()
        // Offline map: real download from the mapdata branch, then the demo ride reads it from disk.
        DispatchQueue.main.asyncAfter(deadline: .now() + 6) {
            navLog("AUTOTEST map download")
            ScriptEngine.shared.queue.async { ScriptEngine.shared.downloadMap() }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 50) { navLog("AUTOTEST search"); self.navigate(to: "SM North EDSA") }
    }
    #endif

    func installShareObserver() {
        startWatchdog()
        #if DEBUG
        runAutotestIfRequested()
        #endif
        installRequestObservers()
    }

    // MARK: Destination requests: share sheet, typed search, waypointnav:// link (docs/SHARE_LIFECYCLE.md)
    //
    // Every request goes through the durable queue (PendingQueue, App Group `requests/`): the share extension
    // writes it there; typed searches and links are written here. The queue is drained at launch, when the app
    // becomes active, on the extension's Darwin notification, when the script engine finished loading, and
    // once a second while a request waits or is in flight. Only the newest request is handed to the script
    // (submitRequest with its reqId); older ones are superseded. A request stays on disk until the script
    // accepted it, so a share is not lost when the app is suspended, killed or still starting.

    /// Rider-facing error of the newest request: contract ErrorCode (docs/DESTINATION_MODEL.md, plus the
    /// Swift-side "request_failed" = gave up after retries), the Swift message for it (RequestErrors), the
    /// request it belongs to, and the script's own message when it sent one.
    struct RequestError: Equatable {
        let code: String
        let message: String
        let reqId: String?
        let detail: String?
        /// The request's text and source, so "Try again" can queue it again (retryRequest); nil when unknown.
        var text: String? = nil
        var source: PendingRequest.Source? = nil
    }
    /// Main thread. nil = nothing to show. Replaced when a newer request is submitted; dismissRequestError() clears it.
    @Published private(set) var requestError: RequestError?
    /// Requests saved and not yet accepted by the script (waiting, retrying or in flight). Main thread.
    @Published private(set) var pendingRequests = 0
    /// reqId of the newest request handed to the script (the `reqId` in destinationInfo()), nil before the first.
    @Published private(set) var activeRequestId: String?
    /// Shared places (Google Maps share, link, shared recent) still to be shown as a pin on the home screen
    /// once resolved: the rider taps Directions there (main thread).
    var sharePinIds = Set<String>()
    /// "idle" (nothing pending) | "waiting" (script / offline index not ready, or waiting to retry) |
    /// "submitted" (the script is resolving it).
    @Published private(set) var requestPhase = "idle"
    /// Location permission: "not_determined" | "when_in_use" | "always" | "denied" | "restricted" | "unknown".
    @Published private(set) var locationAccess = "not_determined"
    /// false = the rider turned Precise Location off for Waypoint (fixes are only km-accurate).
    @Published private(set) var preciseLocation = true
    /// Standing hint while location is denied/restricted or imprecise (nil = fine). Not tied to a request.
    @Published private(set) var locationNote: String?

    func dismissRequestError() { requestError = nil }

    /// "Try again" on a request error ([wave 3, review #8]): a request still in the queue (network retry) is
    /// processed now; a finished one (request_failed, routing_failed, not_found …) is queued again from its text.
    func retryRequest() {
        let e = requestError
        requestError = nil
        if let e = e, RequestPolicy.recoverable.contains(e.code), pendingRequests > 0 {
            drainRequests("rider retry", force: true)
        } else if let t = e?.text, !t.isEmpty {
            enqueueRequest(t, source: e?.source ?? .share)
        } else {
            drainRequests("rider retry", force: true)
        }
    }

    /// Follow Google short links (maps.app.goo.gl) to read the place's address from the redirect target (header
    /// only, see ShortLinkResolver). Off = shares use only their own text; a bare short link then asks the rider
    /// to type the place (missing_info). Read by navcore too (Prefs "resolveShortLinks"). Default on.
    @Published var resolveShortLinks = UserDefaults.standard.string(forKey: ShortLinkResolver.prefKey) != "0" {
        didSet { UserDefaults.standard.set(resolveShortLinks ? "1" : "0", forKey: ShortLinkResolver.prefKey) }
    }

    private var requestObserversInstalled = false   // main thread
    /// Queue file I/O and request bookkeeping. Never blocks on engine.queue (it may be busy loading the script).
    private let requestQueue = DispatchQueue(label: "app.pillion.nativenav.requests")
    private let requestStore: PendingQueue? = NativeNavSession.makeRequestStore()
    /// The request handed to the script; `submittedAt` is set once the script call was actually made.
    private struct InFlight { let id: String; var submittedAt: Double? }
    private var inFlight: InFlight?                    // requestQueue
    private var requestTimer: DispatchSourceTimer?     // requestQueue
    private var requestTickBusy = false                // requestQueue: an engine.queue round trip is under way
    private var preparedForId: String?                 // requestQueue: prepareForRequest already ran for this request
    /// Main thread: the rider pressed Stop; requests no longer start navigation until the rider starts it again.
    private var riderStopped = false
    /// requestQueue: keep ticking the script until then after handing a request to an OLDER script (no
    /// outcome to watch), so its fix wait and timeouts also run in the background.
    private var legacyPumpUntil = Date.distantPast
    private var engineReadyFlag = false                // guarded by lock: the script engine has a script loaded
    private var lastEngineFrameAt = Date.distantPast   // guarded by lock: last frame drawn through the script
    private var locationBlocked = false                // guarded by lock: location denied / restricted
    private var backgroundTask: UIBackgroundTaskIdentifier = .invalid   // main thread

    /// App Group queue shared with the extension; without an App Group (simulator test, broken re-sign) typed
    /// searches and links still queue in Application Support (shares can't arrive then anyway).
    private static func makeRequestStore() -> PendingQueue? {
        if let d = AppGroup.requestsDir { return PendingQueue(dir: d) }
        guard let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else { return nil }
        return PendingQueue(dir: support.appendingPathComponent("requests", isDirectory: true))
    }

    /// The old single-slot handoff `navshare.txt` (older share extensions, the simulator test): read as a request.
    private static func legacyShareFiles() -> [URL] {
        var dirs = [AppGroup.container].compactMap { $0 }
        #if DEBUG
        if let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first { dirs.append(docs) }
        #endif
        return dirs.map { $0.appendingPathComponent("navshare.txt") }
    }

    /// Darwin notification from the extension, app activation, and a first look at the queue. Main thread;
    /// called at launch (also a background relaunch without UI) and when the UI appears.
    func installRequestObservers() {
        refreshLocationAccess()
        guard !requestObserversInstalled else { return }
        requestObserversInstalled = true
        let center = CFNotificationCenterGetDarwinNotifyCenter()
        CFNotificationCenterAddObserver(center, Unmanaged.passUnretained(self).toOpaque(), { _, _, _, _, _ in
            NativeNavSession.shared.drainRequests("share notification", force: false)
        }, "app.pillion.navshare" as CFString, nil, .deliverImmediately)
        // didBecomeActive = the scene became active (single-scene app): the rider opened Waypoint.
        NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in
            NativeNavSession.shared.refreshLocationAccess()
            NativeNavSession.shared.drainRequests("app active", force: true)
        }
        drainRequests("launch", force: false)
    }

    /// [text] from a waypointnav://share?t= link (iOSApp.onOpenURL) is queued as a "url" request; nil only
    /// looks at the queue (older callers).
    func handleShared(_ text: String?) {
        if let t = text { enqueueRequest(t, source: .url) } else { drainRequests("handleShared", force: false) }
    }

    /// Saves a new request (newest wins) and processes the queue. Any thread.
    func enqueueRequest(_ text: String, source: PendingRequest.Source) {
        let clean = source == .typed ? text.trimmingCharacters(in: .whitespacesAndNewlines) : ShareText.combine([text])
        guard ShareText.isUsable(clean) else { publishRequestError("missing_info", reqId: nil, detail: nil); return }
        let req = PendingRequest(text: clean, receivedAt: Date().timeIntervalSince1970, source: source)
        requestQueue.async {
            self.saveRequest(req)
            self.drainOnQueue("new \(source.rawValue) request", force: true)
        }
    }

    /// Process the queue. Any thread. [force] = retry now even inside a retry backoff (rider action).
    func drainRequests(_ why: String, force: Bool) {
        // Shares that came through the pasteboard inbox (no App Group, ShareInbox) join the queue first.
        guard Thread.isMainThread else { DispatchQueue.main.async { self.drainRequests(why, force: force) }; return }
        let inbox = ShareInbox.take()
        requestQueue.async {
            for r in inbox { self.saveRequest(r); navLog("request \(r.id.prefix(8)): taken from the share inbox") }
            self.drainOnQueue(why, force: force)
        }
    }

    /// The rider picked a suggestion (direct route): pending requests must not replace it later.
    private func supersedeRequests(_ why: String) {
        requestQueue.async {
            guard let q = self.requestStore else { return }
            for r in q.all() { q.finish(id: r.id); navLog("request \(r.id.prefix(8)): dropped (\(why))") }
            self.inFlight = nil
            self.publishQueueState()
        }
    }

    /// requestQueue.
    private func saveRequest(_ r: PendingRequest) {
        guard let q = requestStore else { navLog("request \(r.id.prefix(8)): NOT saved (no queue directory)"); return }
        do { try q.save(r) } catch { navLog("request \(r.id.prefix(8)): save failed: \(error.localizedDescription)") }
    }

    /// requestQueue.
    private func ingestLegacyShares() {
        for f in Self.legacyShareFiles() {
            guard let t = try? String(contentsOf: f, encoding: .utf8) else { continue }
            let text = ShareText.combine([t])
            if ShareText.isUsable(text) { saveRequest(PendingRequest(text: text, receivedAt: Date().timeIntervalSince1970, source: .share)) }
            try? FileManager.default.removeItem(at: f)
        }
    }

    /// requestQueue.
    private func drainOnQueue(_ why: String, force: Bool) {
        guard let q = requestStore else { return }
        ingestLegacyShares()
        let now = Date().timeIntervalSince1970
        lock.lock(); let ready = engineReadyFlag; lock.unlock()
        let plan = RequestPolicy.plan(q.all(), processed: Set(q.processedIds()), now: now, engineReady: ready,
                                      inFlight: inFlight?.id, force: force)
        for id in plan.drop {
            q.finish(id: id)
            if inFlight?.id == id { inFlight = nil }
            navLog("request \(id.prefix(8)): dropped (handled, superseded by a newer one, or too old)")
        }
        for r in plan.giveUp {
            q.finish(id: r.id)
            if inFlight?.id == r.id { inFlight = nil }
            let why = r.lastError.map { RequestErrors.message(for: $0) } ?? (ready ? nil : "The navigation script did not load.")
            navLog("request \(r.id.prefix(8)): GAVE UP after \(r.attempts) attempt(s), last error \(r.lastError ?? "none"), engine ready \(ready)")
            publishRequestError("request_failed", reqId: r.id, detail: why, text: r.text, source: r.source)
        }
        if var w = plan.waiting, !ready, w.state == .queued {
            w.state = .initializing
            saveRequest(w)
            navLog("request \(w.id.prefix(8)): waiting for the script engine (\(why))")
        }
        // [wave 3, review #6] Once per request (not on every timer tick of a retry or engine wait).
        if let target = plan.submit ?? plan.waiting, target.id != preparedForId {
            preparedForId = target.id
            DispatchQueue.main.async { self.prepareForRequest() }
        }
        if let r = plan.submit { submit(r) }
        publishQueueState()
        if inFlight != nil || plan.waiting != nil || Date() < legacyPumpUntil { ensureRequestTimer() } else { stopRequestTimer() }
    }

    /// Main thread, once per request: the request needs the script engine. Navigation is started only when the
    /// rider has not stopped it ([wave 3, review #6]); after Stop the engine resolves the request without the dash
    /// stream or navigation GPS. `lastDashSeen` is not touched, so the IDLE power fallback still follows.
    private func prepareForRequest() {
        if !running && !riderStopped {
            if mode == .poc { mode = .live }
            start()
        } else if running {
            setPower(riding: true, why: "destination request")
        } else {
            engine.queue.async {
                if !self.engine.isReady { self.engine.load(fetch: false); self.publishScriptInfo() }
                self.engineDidLoad()
            }
        }
    }

    /// requestQueue. Hands [rIn] to the script: submitRequest when the script has it, else (older script) the
    /// previous navigateShared / navigateTo calls.
    private func submit(_ rIn: PendingRequest) {
        var next = rIn
        next.attempts += 1
        next.state = .submitted
        next.notBefore = nil
        saveRequest(next)
        let r = next
        inFlight = InFlight(id: r.id, submittedAt: nil)
        let flat = ShareLinks.redact(r.text).replacingOccurrences(of: "\n", with: " | ")   // no coordinates in logs
        if r.source == .typed { navLog("request \(r.id.prefix(8)) typed: \(flat) (attempt \(r.attempts))") }
        else { navLog("shared place: \(flat) [request \(r.id.prefix(8)), \(r.source.rawValue), attempt \(r.attempts)]") }
        lock.lock(); let blocked = locationBlocked; lock.unlock()
        DispatchQueue.main.async {
            if r.attempts == 1 && r.source != .typed {
                let firstLine = r.text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }
                    .first { !$0.isEmpty && !$0.lowercased().hasPrefix("http") && !$0.lowercased().hasPrefix("geo:") }
                self.addRecent(Recent(label: firstLine ?? "Google Maps link", text: r.text, shared: true))
            }
            self.activeRequestId = r.id
            if r.source != .typed { self.sharePinIds.insert(r.id) }
            if self.requestError?.reqId != r.id { self.requestError = nil }
            if blocked { self.publishRequestError("location_denied", reqId: r.id, detail: nil, text: r.text, source: r.source) }
            self.beginBackgroundWork()
            // Positions are read here on the main thread (CLLocationManager), then the script call is queued.
            let fix = self.searchFix()
            let origin = self.legacyOriginFix()
            self.engine.queue.async {
                guard self.engine.isReady else {
                    self.requestQueue.async { self.backToWaiting(r.id) }
                    return
                }
                let viaContract = self.engine.submitRequest(r.id, text: r.text, lat: fix.lat, lon: fix.lon,
                                                            accuracyM: fix.accuracy, source: r.source.rawValue)
                if !viaContract {
                    let sim = self.currentMode != .live
                    if r.source == .typed { self.engine.navigateTo(r.text, lat: origin.lat, lon: origin.lon, simulate: sim) }
                    else { self.engine.navigateShared(r.text, lat: origin.lat, lon: origin.lon, simulate: sim) }
                }
                self.requestQueue.async {
                    guard self.inFlight?.id == r.id else { return }
                    if viaContract {
                        self.inFlight?.submittedAt = Date().timeIntervalSince1970
                        navLog("request \(r.id.prefix(8)): submitRequest (fix \(fix.lat.isNaN ? "none" : "±\(Int(fix.accuracy)) m"))")
                    } else {
                        // Older script: no reqId/outcome to watch; it owns the request now (the old behaviour).
                        navLog("request \(r.id.prefix(8)): script has no submitRequest, used \(r.source == .typed ? "navigateTo" : "navigateShared")")
                        self.inFlight = nil
                        self.requestStore?.finish(id: r.id)
                        self.legacyPumpUntil = Date().addingTimeInterval(90)
                        self.ensureRequestTimer()
                        self.publishQueueState()
                    }
                }
            }
        }
    }

    /// requestQueue: the engine lost its script between planning and submitting; wait again (not a failed try).
    private func backToWaiting(_ id: String) {
        guard inFlight?.id == id else { return }
        inFlight = nil
        lock.lock(); engineReadyFlag = false; lock.unlock()
        if var r = requestStore?.all().first(where: { $0.id == id }) {
            r.attempts = max(0, r.attempts - 1); r.state = .initializing
            saveRequest(r)
        }
        publishQueueState()
        ensureRequestTimer()
    }

    /// Main thread. Position for submitRequest: ONLY a fresh fix (at most 2 min old, accuracy known), else NaN.
    /// The script searches without it and may use it to ORDER candidates, never to filter or pick a branch;
    /// a stale or saved position must not steer the search (first vs. second share gave different places).
    private func searchFix() -> (lat: Double, lon: Double, accuracy: Double) {
        lock.lock(); let l = loc; lock.unlock()
        for c in [l, lm.location].compactMap({ $0 }) where c.horizontalAccuracy >= 0 && -c.timestamp.timeIntervalSinceNow < 120 {
            return (c.coordinate.latitude, c.coordinate.longitude, c.horizontalAccuracy)
        }
        return (.nan, .nan, .nan)
    }

    /// Main thread. Route origin for OLDER scripts (navigateShared/navigateTo wait 30 s for a fix and then fail):
    /// the current fix, else the phone's last known position (< 30 min), else the one saved last time (< 6 h).
    private func legacyOriginFix() -> (lat: Double, lon: Double) {
        lock.lock(); var l = loc; lock.unlock()
        if l == nil, let c = lm.location, Date().timeIntervalSince(c.timestamp) < 1800 {
            l = c; navLog("request: no fix yet, route origin = the phone's last known position (\(Int(-c.timestamp.timeIntervalSinceNow)) s old)")
        }
        if l == nil, let c = Self.savedFix() {
            l = c; navLog("request: no fix yet, route origin = the position saved last time (\(Int(-c.timestamp.timeIntervalSinceNow) / 60) min old)")
        }
        return (l?.coordinate.latitude ?? .nan, l?.coordinate.longitude ?? .nan)
    }

    // Watching a submitted request.

    /// requestQueue.
    private func ensureRequestTimer() {
        guard requestTimer == nil else { return }
        let t = DispatchSource.makeTimerSource(queue: requestQueue)
        t.schedule(deadline: .now() + 1, repeating: 1)
        t.setEventHandler { [weak self] in self?.requestTick() }
        t.resume()
        requestTimer = t
    }

    /// requestQueue.
    private func stopRequestTimer() {
        requestTimer?.cancel()
        requestTimer = nil
    }

    /// requestQueue, once a second while a request waits or is in flight.
    private func requestTick() {
        guard !requestTickBusy else { return }   // the engine is busy (e.g. loading): don't pile up calls
        if let f = inFlight {
            guard let at = f.submittedAt else { return }   // the script call hasn't been made yet
            requestTickBusy = true
            let id = f.id
            engine.queue.async {
                self.pumpEngineIfIdle()
                let json = self.engine.isReady ? self.engine.destinationInfo : ""
                self.requestQueue.async { self.requestTickBusy = false; self.evaluate(id: id, submittedAt: at, json: json) }
            }
            return
        }
        if Date() < legacyPumpUntil {
            requestTickBusy = true
            engine.queue.async {
                self.pumpEngineIfIdle()
                self.requestQueue.async { self.requestTickBusy = false; self.drainOnQueue("timer", force: false) }
            }
            return
        }
        lock.lock(); let ready = engineReadyFlag; lock.unlock()
        if !ready {
            // The engine may have been loaded by another path (e.g. the panel): look, without blocking.
            requestTickBusy = true
            engine.queue.async {
                let r = self.engine.isReady
                if r { self.lock.lock(); self.engineReadyFlag = true; self.lock.unlock() }
                self.requestQueue.async { self.requestTickBusy = false; self.drainOnQueue("timer", force: false) }
            }
            return
        }
        drainOnQueue("timer", force: false)
    }

    /// engine.queue. Without the dash or the app on screen nothing calls the script's frame(), so GPS fixes did
    /// not reach it and its timers (network timeouts, the wait for a fix) did not run: a share received in
    /// the background stalled until the app was opened, then failed. While a request is in flight (or for 90 s
    /// after handing one to an older script without submitRequest): deliver the
    /// queued fixes and run one frame (dash size, thrown away) a second.
    private func pumpEngineIfIdle() {
        guard engine.isReady else { return }
        lock.lock()
        let idle = Date().timeIntervalSince(lastEngineFrameAt) > 1.5
        let fixes = idle ? pendingFixes : []
        if idle { pendingFixes.removeAll() }
        lock.unlock()
        guard idle else { return }
        for f in fixes { engine.onLocation(f) }
        let size = NaviLite.defaultDashSize
        _ = engine.render(width: Int(size.width), height: Int(size.height), nowMs: Date().timeIntervalSince1970 * 1000)
    }

    /// requestQueue: what destinationInfo() says about the request in flight.
    private func evaluate(id: String, submittedAt: Double, json: String) {
        guard inFlight?.id == id, let q = requestStore else { return }
        let o = (try? JSONSerialization.jsonObject(with: Data(json.utf8))) as? [String: Any]
        let err = o?["error"] as? [String: Any]
        let code = err?["code"] as? String
        let detail = err?["message"] as? String
        let state = o?["state"] as? String
        let outcome = RequestPolicy.outcome(reqId: id, infoReqId: o?["reqId"] as? String, state: state, errorCode: code,
                                            submittedAt: submittedAt, now: Date().timeIntervalSince1970)
        let record = outcome == .pending ? nil : q.all().first(where: { $0.id == id })   // text for "Try again"
        switch outcome {
        case .pending:
            return
        case .accepted:
            q.finish(id: id)
            inFlight = nil
            navLog("request \(id.prefix(8)): accepted by the script (\(state ?? "?"))")
        case .failed(let c):
            q.finish(id: id)
            inFlight = nil
            navLog("request \(id.prefix(8)): finished with error \(c)")
            publishRequestError(c, reqId: id, detail: detail, text: record?.text, source: record?.source)
        case .retry(let c):
            inFlight = nil
            if var r = q.all().first(where: { $0.id == id }) {
                // Waiting for the offline index is not a failed try; a network failure is.
                if c == "initializing" { r.attempts = max(0, r.attempts - 1) }
                r.state = .retry
                r.lastError = c
                r.notBefore = Date().timeIntervalSince1970 + RequestPolicy.retryDelay(attempts: max(1, r.attempts), code: c)
                saveRequest(r)
                navLog("request \(id.prefix(8)): \(c), kept for a retry (attempt \(r.attempts) of \(RequestPolicy.maxAttempts))")
            }
            publishRequestError(c, reqId: id, detail: detail, text: record?.text, source: record?.source)
        }
        drainOnQueue("request \(outcome == .accepted ? "accepted" : "finished")", force: false)
    }

    /// requestQueue: publish the queue size / phase; release the background time when nothing is left.
    private func publishQueueState() {
        let count = requestStore?.all().count ?? 0
        let phase = inFlight != nil ? "submitted" : (count > 0 ? "waiting" : "idle")
        DispatchQueue.main.async {
            if self.pendingRequests != count { self.pendingRequests = count }
            if self.requestPhase != phase { self.requestPhase = phase }
            if phase == "idle" { self.endBackgroundWork() }
        }
    }

    /// Any thread.
    private func publishRequestError(_ code: String, reqId: String?, detail: String?,
                                     text: String? = nil, source: PendingRequest.Source? = nil) {
        let e = RequestError(code: code, message: RequestErrors.message(for: code), reqId: reqId, detail: detail,
                             text: text, source: source)
        DispatchQueue.main.async { self.requestError = e }
    }

    /// Main thread. A little background time so a request that arrived while in the background can finish
    /// its search even when location updates are not keeping the app alive.
    private func beginBackgroundWork() {
        guard backgroundTask == .invalid else { return }
        backgroundTask = UIApplication.shared.beginBackgroundTask(withName: "destination request") { [weak self] in
            self?.endBackgroundWork()
        }
    }

    private func endBackgroundWork() {
        guard backgroundTask != .invalid else { return }
        UIApplication.shared.endBackgroundTask(backgroundTask)
        backgroundTask = .invalid
    }

    /// Main thread: location permission and precision, published for the UI and checked when submitting.
    func refreshLocationAccess() {
        let access: String
        switch lm.authorizationStatus {
        case .authorizedAlways: access = "always"
        case .authorizedWhenInUse: access = "when_in_use"
        case .denied: access = "denied"
        case .restricted: access = "restricted"
        case .notDetermined: access = "not_determined"
        @unknown default: access = "unknown"
        }
        let granted = access == "always" || access == "when_in_use"
        let precise = lm.accuracyAuthorization == .fullAccuracy
        let blocked = access == "denied" || access == "restricted"
        lock.lock(); locationBlocked = blocked; lock.unlock()
        if locationAccess != access { locationAccess = access }
        if preciseLocation != (precise || !granted) { preciseLocation = precise || !granted }
        let note: String? = blocked ? RequestErrors.message(for: "location_denied")
            : (granted && !precise ? RequestErrors.reducedAccuracyNote : nil)
        if locationNote != note { locationNote = note }
    }

    /// Same actions as the bike's switches (also used by the panel buttons).
    func command(_ name: String) {
        engine.queue.async { let st = self.engine.command(name); navLog("command \(name): \(st)") }
    }

    private let lm = CLLocationManager()
    private let lock = NSLock()
    private var loc: CLLocation?            // guarded by lock
    private var heading: Double = -1        // guarded by lock (compass, degrees)
    private var appState = "foreground"     // guarded by lock
    private var conn: DashConn?
    private var dash = NaviLite.defaultDashSize
    private var startedAt = Date()
    private var sessions = 0, frames = 0, acks = 0, timeouts = 0
    private var seq = 1

    // MARK: performance settings (persisted; the push thread reads them through UserDefaults)

    /// Target JPEG size in KB. Bluetooth moves ~50 KB/s (27 ms + 21 ms/KB per frame, maxdash's NMAX
    /// measurements), so this is the main frame-rate lever: 4.5 = fast (blurrier), 6.5 = balanced, 9 = sharp.
    /// jpge encoder (sharper at the same size); off = iOS ImageIO as before.
    @Published var jpgeEncoder = UserDefaults.standard.object(forKey: "nativenav.jpge") as? Bool ?? true {
        didSet { UserDefaults.standard.set(jpgeEncoder, forKey: "nativenav.jpge") }
    }
    @Published var jpegTargetKB = NativeNavSession.targetKB() {
        didSet {
            UserDefaults.standard.set(jpegTargetKB, forKey: "nativenav.jpegTargetKB")
            let l = Self.styleLite(forTargetKB: jpegTargetKB); engine.queue.async { self.engine.setStyleLite(l) }
        }
    }
    /// "Sharp" keeps the full openstreetmap.org look; the smaller targets use the JPEG-light style (~20 % fewer bytes).
    /// Frame-size target (KB). Balanced is 7.5 KB (was 6.5): the map draws lighter now (faded alleys), so the
    /// extra KB goes into JPEG quality (sharper) and stays under the 8 KB cap. An old stored 6.5 moves up.
    static func targetKB() -> Double {
        let v = UserDefaults.standard.object(forKey: "nativenav.jpegTargetKB") as? Double ?? 7.5
        return v == 6.5 ? 7.5 : v
    }
    private static func styleLite(forTargetKB kb: Double) -> Int { kb >= 9 ? 0 : 2 }
    /// No CPU duty limit, up to 30 fps on fast links (frame rate before battery).
    @Published var fullPower = UserDefaults.standard.object(forKey: "nativenav.fullPower") as? Bool ?? true {
        didSet { UserDefaults.standard.set(fullPower, forKey: "nativenav.fullPower") }
    }
    /// EXPERIMENTAL, UNVERIFIED on the bike: image frames in flight before waiting for an IMAGE_ACK.
    /// 1 = stop-and-wait (the documented NaviLite behaviour); 2 = the next frame is already on the wire while
    /// the dash decodes the previous one (would hide the ~27 ms turnaround). Falls back to 1 for the session
    /// if the dash stops answering. Applied when a connection starts.
    @Published var pipelineDepth = UserDefaults.standard.object(forKey: "nativenav.pipeline") as? Int ?? 1 {
        didSet { UserDefaults.standard.set(pipelineDepth, forKey: "nativenav.pipeline") }
    }
    /// Frame pacing: at most this many pictures per second, never two closer than 1/fps (see FramePacer).
    /// 0 = as fast as the link allows. Default 8: on the bike (2026-12-22) 5 and 8 fps showed no flicker, while
    /// Max, 10 and 12 fps made the dash flash its map black now and then, at every frame size.
    /// Pacing cap. 8 fps had no flicker on 2026-12-21, but flickered again on 2026-12-27 once the pacer made
    /// the stream regular (before, render + ACK time kept the real rate lower), so the default is 6 and a
    /// stored 8 is moved to 6 once.
    static func storedFpsCap() -> Int {
        let d = UserDefaults.standard
        if !d.bool(forKey: "nativenav.fpsCap.v2") {
            d.set(true, forKey: "nativenav.fpsCap.v2")
            if d.object(forKey: "nativenav.fpsCap") as? Int == 8 { d.set(6, forKey: "nativenav.fpsCap") }
        }
        return d.object(forKey: "nativenav.fpsCap") as? Int ?? 6
    }
    @Published var fpsCap = NativeNavSession.storedFpsCap() {
        didSet { let f = fpsCap; UserDefaults.standard.set(f, forKey: "nativenav.fpsCap"); engine.queue.async { self.engine.setTargetFps(f) } }
    }
    /// Draw the map for the moment the frame will be SEEN (measured draw + Bluetooth + decode delay), not for now.
    @Published var latencyComp = UserDefaults.standard.object(forKey: "nativenav.latencyComp") as? Bool ?? true {
        didSet { UserDefaults.standard.set(latencyComp, forKey: "nativenav.latencyComp") }
    }
    /// A timing line per frame in the log (bug reports). Off = one summary every 10 s.
    @Published var diag = UserDefaults.standard.object(forKey: "nativenav.diag") as? Bool ?? false {
        didSet { UserDefaults.standard.set(diag, forKey: "nativenav.diag") }
    }
    /// Last 10-second performance summary (fps, KB, timings), also in the log as "perf ...".
    @Published private(set) var perfLine = ""

    /// Counters for one 10-second performance summary.
    private struct Stats {
        var frames = 0, acks = 0, bytes = 0, replaced = 0, timeouts = 0
        var renderMs = 0.0, jpegMs = 0.0, ackMs = 0.0, cycleMs = 0.0
        var since = Date()
    }
    private var observers: [NSObjectProtocol] = []

    // MARK: control (main thread)

    func start() {
        guard !running else { return }
        running = true
        riderStopped = false
        startedAt = Date(); sessions = 0; frames = 0; acks = 0; timeouts = 0
        DebugLog.rotate(header: "NativeNav PoC start — \(ProcessInfo.processInfo.operatingSystemVersionString)")
        lm.delegate = self
        // "Always": lets iOS relaunch the app in the background (significant location change) after it was
        // ended, so navigation comes back by itself, and hides the location pill. Unverified on the bike.
        lm.requestAlwaysAuthorization()
        // Launched by iOS in the background (location wake-up): don't draw previews nobody sees.
        let st0 = UIApplication.shared.applicationState == .background ? "background" : "foreground"
        lock.lock(); appState = st0; lock.unlock()
        powerSet = false
        setPower(riding: dashPresent() || st0 == "foreground", why: "start (\(st0))")
        stayAwake(30, why: "start")
        // The bike connecting while we run in the background: stay up so the poll connects.
        EAAccessoryManager.shared().registerForLocalNotifications()
        observers.append(NotificationCenter.default.addObserver(forName: .EAAccessoryDidConnect, object: nil, queue: .main) { [weak self] _ in
            navLog("accessory connected")
            self?.stayAwake(60, why: "accessory connected")
        })
        observeAppState()
        let m = mode, n = themeMode
        // The download gets 4 s, then the saved copy is used (a share waited up to ~36 s on a weak signal) and the
        // download, still running, is used next start. Never swapped into the running engine: the simulator test
        // 2026-12-30 crashed 2 s after start doing that while the dash was being drawn (other threads read it).
        engine.queue.async {
            if !self.engine.isReady {
                let done = DispatchSemaphore(value: 0)
                var ok = false
                DispatchQueue.global(qos: .userInitiated).async {
                    let got = self.engine.downloadFiles()
                    ok = got; done.signal()
                    if !got { navLog("script: download failed, using the saved copy") }
                }
                let fresh = done.wait(timeout: .now() + 4) == .success && ok
                if !fresh { navLog("script: download slow or failed, using the saved copy (a new one is used next start)") }
                self.engine.load(fetch: false); self.publishScriptInfo()
            }
            self.applyModeOnQueue(m, n); self.engineDidLoad()
        }
        UIApplication.shared.isIdleTimerDisabled = false // we WANT the phone to lock for the test
        setStatus("starting")
        navLog("started; location auth=\(lm.authorizationStatus.rawValue)")
        lock.lock(); sessionGen += 1; let gen = sessionGen; lock.unlock()
        Thread.detachNewThread { [weak self] in self?.sessionLoop(gen) }
    }

    func stop() {
        guard running else { return }
        running = false
        riderStopped = true
        lm.stopUpdatingLocation(); lm.stopUpdatingHeading(); lm.stopMonitoringSignificantLocationChanges(); riding = false; powerSet = false; asleep = false
        endWakeTask()
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        observers.removeAll()
        conn?.close()
        setStatus("stopped")
        navLog("stopped by user")
    }

    private func setStatus(_ s: String) { DispatchQueue.main.async { self.status = s } }

    /// Re-download navcore.js + map data and restart the current mode. No Xcode rebuild needed.
    /// Settings › Update navigation script: "" | "Downloading…" | the result, shown under the button.
    @Published private(set) var scriptUpdate = ""

    /// Downloads off the engine queue (the dash keeps drawing; up to ~36 s on a bad network), then loads the
    /// new copy on it. The rider sees progress and the result (before 2026-12-27 nothing visible changed).
    func reloadScript() {
        guard scriptUpdate != "Downloading…" else { return }
        scriptUpdate = "Downloading…"
        let m = mode, n = themeMode
        DispatchQueue.global(qos: .userInitiated).async {
            let ok = self.engine.downloadFiles()
            self.engine.queue.async {
                self.engine.load(fetch: false); self.publishScriptInfo(); self.applyModeOnQueue(m, n); self.engineDidLoad()
                let ready = self.engine.isReady
                let f = DateFormatter(); f.dateFormat = "HH:mm"
                let msg = !ready ? "Update failed: the script did not start (send the log)"
                    : ok ? "Updated \u{2713} (\(f.string(from: Date())))" : "No connection: kept the saved copy"
                DispatchQueue.main.async { self.scriptUpdate = msg }
            }
        }
    }

    /// engine.queue: no route, route choice or destination request in the script (safe to swap the script).
    private func engineIdle() -> Bool {
        guard engine.isReady else { return true }
        if engine.navInfo.contains("\"nav\":true") || engine.mapOverlay.contains("\"choice\":true") { return false }
        let o = (try? JSONSerialization.jsonObject(with: Data(engine.destinationInfo.utf8))) as? [String: Any]
        let st = o?["state"] as? String ?? "idle"
        return st == "idle" && requestStore?.all().isEmpty != false
    }

    /// engine.queue, right after a script load: requests that waited for the engine go now.
    private func engineDidLoad() {
        let ready = engine.isReady
        lock.lock(); engineReadyFlag = ready; lock.unlock()
        drainRequests(ready ? "script engine ready" : "script engine NOT ready", force: false)
    }

    /// Online destination (search → Valhalla route → corridor map), all inside navcore.js.
    /// Demo mode simulates the ride from the current position (parked test).
    /// Typed destination: queued as a "typed" request (newest wins, reqId, see enqueueRequest).
    func navigate(to q: String) {
        addRecent(Recent(label: q, text: q, shared: false))
        if mode == .poc { mode = .demo }
        enqueueRequest(q, source: .typed)
    }

    // MARK: Destination suggestions (search-as-you-type)

    struct PlaceSuggestion: Identifiable, Decodable, Hashable {
        let name: String; let address: String; let category: String; let source: String
        let lat: Double; let lon: Double; let km: Double
        var id: String { "\(name)|\(lat)|\(lon)" }
    }
    @Published private(set) var suggestions: [PlaceSuggestion] = []
    /// Heading over the list when it holds "Did you mean?" choices after an unsure share ("" while typing).
    @Published private(set) var suggestionsTitle = ""
    /// The online part of the current suggestion search has answered (or was not needed): "No suggestions" may show.
    @Published private(set) var suggestDone = true
    @Published private(set) var placesAttribution = ""
    private var suggestGen = 0
    private var pickedName = ""
    private var shareChoicesAt = 0.0

    /// Polled once a second (panel timer): new choices from the script replace the suggestion list.
    func pollShareChoices() {
        engine.queue.async {
            guard self.engine.isReady else { return }
            let json = self.engine.shareChoices
            guard !json.isEmpty, let d = json.data(using: .utf8),
                  let o = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
                  let at = o["at"] as? Double, at > self.shareChoicesAt else { return }
            self.shareChoicesAt = at
            let title = o["title"] as? String ?? "Did you mean?"
            let places = (try? JSONSerialization.data(withJSONObject: o["places"] ?? []))
                .flatMap { try? JSONDecoder().decode([PlaceSuggestion].self, from: $0) } ?? []
            DispatchQueue.main.async { self.suggestGen += 1; self.suggestions = places; self.suggestionsTitle = title }
        }
    }

    /// Offline matches at once (places pack on the phone), then merged with online ones after a short pause.
    func updateSuggestions(_ text: String) {
        suggestGen += 1
        let gen = suggestGen
        let q = text.trimmingCharacters(in: .whitespacesAndNewlines)
        suggestionsTitle = ""
        suggestDone = false
        if q.count < 1 || q == pickedName || q.lowercased().hasPrefix("http") || q.range(of: #"^-?\d+\.\d+\s*,\s*-?\d+\.\d+$"#, options: .regularExpression) != nil {
            suggestions = []; suggestDone = true; return
        }
        lock.lock(); let l = loc; lock.unlock()
        let lat = l?.coordinate.latitude ?? .nan, lon = l?.coordinate.longitude ?? .nan
        func decode(_ json: String) -> [PlaceSuggestion] { (try? JSONDecoder().decode([PlaceSuggestion].self, from: Data(json.utf8))) ?? [] }
        engine.queue.async {
            guard self.engine.isReady else { return }
            let list = decode(self.engine.suggest(q, lat: lat, lon: lon))
            let attr = self.engine.placesAttribution
            DispatchQueue.main.async { if gen == self.suggestGen { self.suggestions = list; self.placesAttribution = attr } }
        }
        // Online (Photon, typo tolerant) after a short pause, from 3 letters (like the design copy: 0.45 s).
        if q.count < 3 { DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { if gen == self.suggestGen { self.suggestDone = true } }; return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) {
            guard gen == self.suggestGen else { return }
            self.engine.queue.async {
                self.engine.suggestOnline(q, lat: lat, lon: lon) { json in
                    let list = decode(json)
                    DispatchQueue.main.async { if gen == self.suggestGen { if !list.isEmpty { self.suggestions = list }; self.suggestDone = true } }
                }
            }
        }
    }

    // (The destination overview moved to DestinationController / DestinationConfirmView, 2026-12-27.)

    /// The rider picked a suggestion: route to its position (starts Live GPS if needed).
    func pick(_ s: PlaceSuggestion) {
        pickedName = s.name
        suggestGen += 1
        suggestions = []; suggestionsTitle = ""
        addRecent(Recent(label: s.name, text: s.address.isEmpty ? s.name : "\(s.name), \(s.address)", shared: false))
        supersedeRequests("a suggestion was picked")
        if mode == .poc { mode = .live }
        if !running { start() }
        lock.lock(); let l = loc; lock.unlock()
        let lat = l?.coordinate.latitude ?? .nan, lon = l?.coordinate.longitude ?? .nan
        let sim = mode != .live
        engine.queue.async { self.engine.navigateToPlace(s.name, placeLat: s.lat, placeLon: s.lon, lat: lat, lon: lon, simulate: sim) }
    }

    /// The rider's position now (live fix, else the last saved one), for the home screen.
    func currentFix() -> CLLocation? {
        lock.lock(); let l = loc; lock.unlock()
        return l ?? Self.savedFix()
    }

    /// Search results for the home screen (Enter in the search bar): offline + online places, typo-tolerant
    /// (PhoneNav.searchPlaces: near the rider first; older scripts suggestOnline). `done` on the main thread; [] when nothing was found.
    func searchPlaces(_ text: String, done: @escaping ([PlaceSuggestion]) -> Void) {
        let q = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { done([]); return }
        let f = currentFix()
        let lat = f?.coordinate.latitude ?? .nan, lon = f?.coordinate.longitude ?? .nan
        engine.queue.async {
            guard self.engine.isReady, self.engine.has("suggestOnline") else { DispatchQueue.main.async { done([]) }; return }
            self.engine.searchPlaces(q, lat: lat, lon: lon) { json in
                let list = (try? JSONDecoder().decode([PlaceSuggestion].self, from: Data(json.utf8))) ?? []
                DispatchQueue.main.async { done(list) }
            }
        }
    }

    /// Route to a place with a known position (search result, place card, saved place): like picking a suggestion.
    func goToPlace(name: String, lat: Double, lon: Double, address: String = "") {
        pick(PlaceSuggestion(name: name, address: address, category: "", source: "", lat: lat, lon: lon, km: -1))
    }

    /// Pick route [index] of the route choice on the phone.
    func chooseRoute(_ index: Int) { engine.queue.async { self.engine.chooseRoute(index) } }

    /// Load the places pack before the first letter is typed.
    func preloadPlaces() { engine.queue.async { if self.engine.isReady { self.engine.preloadPlaces() } } }

    func deviate() { engine.queue.async { navLog(self.engine.deviate() ? "demo: wrong turn" : "demo: no side road ahead") } }

    private func publishScriptInfo() { let i = engine.info; DispatchQueue.main.async { self.scriptInfo = i } }

    private func applyMode() { let m = mode, n = themeMode; engine.queue.async { self.applyModeOnQueue(m, n) } }

    private var currentMode: Mode { lock.lock(); defer { lock.unlock() }; return modeSnapshot }
    private var modeSnapshot: Mode = .poc   // guarded by lock; read off the main thread

    /// Call on engine.queue.
    private func applyModeOnQueue(_ m: Mode, _ theme: String) {
        lock.lock(); modeSnapshot = m; lock.unlock()
        engine.setTheme(theme)
        engine.setLayout(full: UserDefaults.standard.object(forKey: "nativenav.fullMap") as? Bool ?? true)
        engine.setPlaces(home: UserDefaults.standard.string(forKey: "nativenav.home") ?? "",
                         work: UserDefaults.standard.string(forKey: "nativenav.work") ?? "")
        engine.setStyleLite(Self.styleLite(forTargetKB: NativeNavSession.targetKB()))
        engine.setTargetFps(Self.storedFpsCap())
        engine.setRouteOptions(tolls: UserDefaults.standard.object(forKey: "nativenav.avoidTolls") as? Bool ?? true,
                               highways: UserDefaults.standard.object(forKey: "nativenav.avoidHighways") as? Bool ?? true)
        switch m {
        case .demo: engine.startDemo(kmh: 40)
        case .live: engine.startLive()
        case .poc: break
        }
        navLog("mode -> \(m.rawValue)")
    }

    /// One frame as a CGImage: navcore.js when a script mode is active and loaded, else the PoC frame.
    private func produceImage(now: Date) -> CGImage? {
        let w = Int(dash.width), h = Int(dash.height)
        if currentMode != .poc && engine.isReady {
            lock.lock(); let fixes = pendingFixes; pendingFixes.removeAll(); lastEngineFrameAt = Date(); lock.unlock()
            let img: CGImage? = engine.queue.sync {
                for f in fixes { engine.onLocation(f) }
                let rendered = engine.render(width: w, height: h, nowMs: now.timeIntervalSince1970 * 1000)
                let r = rendered.0
                self.lock.lock(); self.renderStatus = rendered.1; self.lock.unlock()
                let ns = engine.navStatus
                DispatchQueue.main.async { if self.navStatus != ns { self.navStatus = ns } }
                return r
            }
            if img != nil { return img }
        }
        return currentMode == .poc ? pocImage(now: now) : startingImage()
    }

    private var lastPreview = Date.distantPast
    private func publishPreview(_ img: CGImage) {
        lock.lock(); let st = appState; lock.unlock()
        guard st == "foreground" || st == "unlocked", Date().timeIntervalSince(lastPreview) > 0.2 else { return }
        lastPreview = Date()
        let ui = UIImage(cgImage: img)
        DispatchQueue.main.async { self.preview = ui }
    }

    private func observeAppState() {
        let nc = NotificationCenter.default
        func on(_ name: Notification.Name, _ state: String) {
            observers.append(nc.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                guard let self = self else { return }
                // Unlocking the phone into ANOTHER app is not "on screen" (it kept full GPS and drew previews).
                let state = state == "unlocked" && UIApplication.shared.applicationState == .background ? "background" : state
                self.lock.lock(); self.appState = state; self.lock.unlock()
                navLog("app state -> \(state)")
            })
        }
        on(UIApplication.didEnterBackgroundNotification, "background")
        on(UIApplication.willEnterForegroundNotification, "foreground")
        on(UIApplication.protectedDataWillBecomeUnavailableNotification, "LOCKED")
        on(UIApplication.protectedDataDidBecomeAvailableNotification, "unlocked")
    }

    // MARK: CLLocationManagerDelegate

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let l = locations.last else { return }
        // A significant-move wake-up while asleep: look for the bike for a while.
        if asleep && running { stayAwake(30, why: "significant location change") }
        lock.lock()
        let f = CLLocationLike(timeMs: l.timestamp.timeIntervalSince1970 * 1000, lat: l.coordinate.latitude,
                               lon: l.coordinate.longitude, speed: l.speed, course: l.course, accuracy: l.horizontalAccuracy,
                               compass: heading)
        loc = l; pendingFixes.append(f); if pendingFixes.count > 30 { pendingFixes.removeFirst() }
        lock.unlock()
        Self.saveFix(l)
    }

    // Last good position, kept across launches: route origin for older scripts right after a cold start
    // (legacyOriginFix). Never used to steer a search.
    private static var fixSavedAt = Date.distantPast
    private static func saveFix(_ l: CLLocation) {
        guard l.horizontalAccuracy >= 0, l.horizontalAccuracy < 500, Date().timeIntervalSince(fixSavedAt) > 60 else { return }
        fixSavedAt = Date()
        UserDefaults.standard.set([l.coordinate.latitude, l.coordinate.longitude, l.timestamp.timeIntervalSince1970], forKey: "nativenav.lastFix")
    }
    /// The saved position if it is less than 6 hours old.
    static func savedFix() -> CLLocation? {
        guard let a = UserDefaults.standard.array(forKey: "nativenav.lastFix") as? [Double], a.count == 3 else { return nil }
        let t = Date(timeIntervalSince1970: a[2])
        guard Date().timeIntervalSince(t) < 6 * 3600 else { return nil }
        return CLLocation(coordinate: CLLocationCoordinate2D(latitude: a[0], longitude: a[1]), altitude: 0,
                          horizontalAccuracy: 1000, verticalAccuracy: -1, timestamp: t)
    }

    func locationManager(_ manager: CLLocationManager, didUpdateHeading newHeading: CLHeading) {
        lock.lock(); heading = newHeading.trueHeading >= 0 ? newHeading.trueHeading : newHeading.magneticHeading; lock.unlock()
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        navLog("location error: \(error.localizedDescription)")
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        navLog("location auth changed: \(manager.authorizationStatus.rawValue), precise \(manager.accuracyAuthorization == .fullAccuracy)")
        DispatchQueue.main.async { self.refreshLocationAccess() }
    }

    // MARK: session loop (background thread) — same shape as SampleHandler.sessionLoop

    /// The NMAX dash (or the PC test dash) is there to connect to. Any thread.
    private func dashPresent() -> Bool {
        if !(UserDefaults.standard.string(forKey: "nativenav.pcDash") ?? "").isEmpty { return true }
        #if DEBUG
        return true   // simulator: TCP dash emulator
        #else
        return EAAccessoryManager.shared().connectedAccessories.contains { $0.protocolStrings.contains(BroadcastConfig.dashProtocol) }
        #endif
    }

    /// Bumped by start(): an older session thread (still sleeping after a quick Stop -> Start) ends instead of
    /// running next to the new one (two loops fought over the dash connection).
    private var sessionGen = 0   // guarded by lock
    private func isCurrent(_ gen: Int) -> Bool { lock.lock(); defer { lock.unlock() }; return gen == sessionGen }

    private func sessionLoop(_ gen: Int) {
        var waitingLogged = false
        var openFailures = 0
        while running && isCurrent(gen) {
            let accs = EAAccessoryManager.shared().connectedAccessories
            var c: DashConn?
            let pc = UserDefaults.standard.string(forKey: "nativenav.pcDash") ?? ""
            if !pc.isEmpty {
                c = TCPConn(host: pc, port: 7220)   // tools/dashemu default port
                setStatus("connecting to the test dash on PC \(pc)…")
            } else if accs.contains(where: { $0.protocolStrings.contains(BroadcastConfig.dashProtocol) }) { c = EAConn() }
            #if DEBUG
            if c == nil { c = TCPConn(host: BroadcastConfig.emulatorHost, port: BroadcastConfig.emulatorPort) }
            #endif
            guard let next = c else {
                if !waitingLogged { waitingLogged = true; navLog("waiting for bike (\(accs.count) accessories)") }
                setStatus("waiting for bike: dash in NAV mode, StreetCross closed, mirroring stopped")
                lock.lock(); let st = appState; let seen = lastDashSeen; let awake = awakeUntil; lock.unlock()
                let onScreen = st == "foreground" || st == "unlocked"
                if !onScreen && Date().timeIntervalSince(seen) > Self.idleAfterDash && Date() > awake { checkScriptRoute() }
                if onScreen {
                    // App on screen (searching a destination before the ride): accurate GPS.
                    DispatchQueue.main.async { if !self.riding { self.setPower(riding: true, why: "app on screen") } }
                } else if Date().timeIntervalSince(seen) > Self.idleAfterDash && Date() > awake {
                    // Background and no dash for 2 minutes (bike off, parked): a route still running keeps the GPS
                    // (like Google Maps); otherwise ASLEEP: no location, iOS suspends the app (no battery use).
                    DispatchQueue.main.async {
                        if self.rideWork() { if !self.riding { self.setPower(riding: true, why: "route running in the background") } }
                        else { self.sleepPower(why: "app in the background: no dash, no route") }
                    }
                }
                if onScreen {
                    // App on screen: keep the in-app preview alive (lets you check the screen without the bike).
                    for _ in 0..<5 where running { if let img = produceImage(now: Date()) { publishPreview(img) }; Thread.sleep(forTimeInterval: 0.2) }
                } else {
                    Thread.sleep(forTimeInterval: 3)   // background: nothing drawn, just look for the dash
                }
                continue
            }
            waitingLogged = false
            lock.lock(); lastDashSeen = Date(); lock.unlock()
            DispatchQueue.main.async { if !self.riding { self.setPower(riding: true, why: "dash found") } }
            next.logger = { navLog($0) }
            conn = next
            sessions += 1
            seq = 1
            do {
                do { try next.connect(); openFailures = 0 } catch { openFailures += 1; throw error }
                try handshake()
                setStatus("streaming to dash \(Int(dash.width))x\(Int(dash.height))")
                setScriptStreaming(true)
                pushLoop()
            } catch {
                navLog("session error: \((error as NSError).localizedDescription)")
            }
            setScriptStreaming(false)
            next.close()
            lock.lock(); lastDashSeen = Date(); lock.unlock()
            // The connection could not even be opened (another app such as Y-Connect holds it): wait longer each
            // time (up to 6 s) instead of retrying every 1.5 s forever.
            let wait = openFailures > 1 ? min(6.0, 1.5 * Double(openFailures)) : 1.5
            if running && isCurrent(gen) { setStatus("reconnecting…"); navLog("session ended — retrying in \(wait) s"); Thread.sleep(forTimeInterval: wait) }
        }
    }

    /// [wave 3, review #11] The script's map-detail steering must only count frames that go to the dash, not the
    /// keep-alive frames pumped for a request in the background (older scripts: no setStreaming, nothing happens).
    private func setScriptStreaming(_ on: Bool) {
        engine.queue.async { if self.engine.has("setStreaming") { self.engine.callIfPresent("setStreaming", [on]) } }
    }

    /// Set when a session was resumed without the dash's hello (see handshake); cleared at the first IMAGE_ACK.
    private var resumed = false

    /// [gotHello]: the dash's hello (svc 66) was already read (it came in the middle of a stream).
    private func handshake(gotHello: Bool = false) throws {
        guard let conn = conn else { return }
        resumed = false
        if !gotHello {
            let deadline = Date().addingTimeInterval(12)
            do {
                var f = try conn.readFrame(timeout: 12)
                while f.svc != 66 {
                    if Date() > deadline { throw NSError(domain: "nativenav", code: 2, userInfo: [NSLocalizedDescriptionKey: "no hello from the dash"]) }
                    f = try conn.readFrame(timeout: max(0.1, deadline.timeIntervalSinceNow))
                }
            } catch {
                // Ride logs 2026-12-29/30: on a link reopened while the bike stays on, the dash never says hello
                // again (every retry timed out until the bike was switched off). It may still be logged in from
                // the last link: send the setup and pictures as before; LinkWatch drops it if nothing answers.
                let saved = UserDefaults.standard.string(forKey: "nativenav.lastCCU") ?? ""
                guard !conn.isClosed, !saved.isEmpty else { throw error }
                navLog("no hello from the dash on this link: resuming the last login (\(saved), unverified on the bike)")
                dash = NaviLite.dashSize(ccuPartNumber: saved)
                sendSetup(conn)
                resumed = true
                return
            }
        }
        conn.write(NaviLite.frame(6, 81, 0, [1, 0]))
        conn.write(NaviLite.frame(6, 33, 1, NaviLite.hexB("1c07000100000000")))
        var f = try conn.readFrame(timeout: 12); while f.svc != 83 { f = try conn.readFrame(timeout: 12) }
        conn.write(NaviLite.frame(6, 84, 1, NaviLite.secDataAckPayload(f.payload)))
        let ccu = NaviLite.partNumber(f.payload)
        dash = NaviLite.dashSize(ccuPartNumber: ccu)
        UserDefaults.standard.set(ccu, forKey: "nativenav.lastCCU")
        navLog("CCU \(ccu) — dash \(Int(dash.width))x\(Int(dash.height))")
        sendSetup(conn)
    }

    private func sendSetup(_ conn: DashConn) {
        let homeSet: UInt8 = (UserDefaults.standard.string(forKey: "nativenav.home") ?? "").isEmpty ? 0 : 1
        let workSet: UInt8 = (UserDefaults.standard.string(forKey: "nativenav.work") ?? "").isEmpty ? 0 : 1
        let setup: [(UInt8, UInt8, [UInt8])] = [
            // 10 / 11: Home / Office saved (enables the dash's Home / Office actions).
            (2, 0, [0, 0]), (31, 0, [1, 0]), (10, 0, [homeSet, 0]), (11, 0, [workSet, 0]), (13, 0, [1, 0]), (12, 0, [0, 0]),
            (14, 1, Self.zoomLevelFrame), (3, 1, stripPayload), (17, 1, NaviLite.hexB("00000000036d7068")),
            (13, 0, [1, 0]), (12, 0, [1, 0])]
        for (s, p, pl) in setup { conn.write(NaviLite.frame(6, s, p, pl)) }
        navLog("auth + setup done (strip mode \(stripMode), hide +/- mode \(hideZoomMode))")
    }

    /// One finished frame (drawn + JPEG-encoded).
    private struct Prepared { let img: CGImage; let jpg: [UInt8]; let renderMs: Double; let jpegMs: Double; let at: Date }
    private let renderQueue = DispatchQueue(label: "app.pillion.nativenav.render", qos: .utility)   // below the UI thread
    private var jpegQuality = 0.5   // renderQueue only
    private var capped = 0, cappedLogAt = Date.distantPast   // renderQueue only
    private var jpgeQuality = 30, loggedEncoder = false       // renderQueue only

    /// Draw and encode a frame. Call on renderQueue.
    private func prepare(_ t0: Date) -> Prepared? {
        guard let img = produceImage(now: t0) else { return nil }
        if Self.isBlack(img) {
            // Never send it: the dash keeps showing the previous frame. Logged with what the script did.
            lock.lock(); let rs = renderStatus; lock.unlock()
            navLog(String(format: "BLACK FRAME skipped (script %.0f ms, draw %.0f ms, %ld ops, status %@)",
                          engine.lastJsMs, engine.lastDrawMs, engine.lastOps, rs))
            return nil
        }
        let tR = Date()
        // Frame rate first: on the bike every KB costs ~21 ms of Bluetooth time on top of ~27 ms per frame
        // (maxdash measurements), so ~6.5 KB is ~6.5 fps. The phone has CPU to spare (a 480x234 JPEG takes a
        // few ms), so busy frames are re-encoded at lower quality right away until they fit, instead of
        // drifting down over many slow frames. Size is roughly linear in quality here (~20 KB per 1.0).
        // Quality floor per preset: below ~0.3 the map visibly smears; a busy frame may then exceed the target.
        let kb = max(2.5, min(14.0, NativeNavSession.targetKB()))
        let target = Int(kb * 1000), minQ = kb < 6 ? 0.25 : kb < 9 ? 0.32 : 0.4
        let hardCap = min(target * 3 / 2, 8000)
        // Optimised encoder (jpge: Huffman tables fitted to each frame) = more quality in the same bytes.
        // Its own quality scale (libjpeg 1-100); ImageIO below stays as the fallback.
        if UserDefaults.standard.object(forKey: "nativenav.jpge") as? Bool ?? true {
            let minJ = kb < 6 ? 12 : kb < 9 ? 16 : 22
            var jq = jpgeQuality
            if var jpg = jpgeEncode(img, jq) {
                var tries = 0
                // Size falls ~3 % per quality point here: step by the overshoot.
                while jpg.count > target && jq > minJ && tries < 5 {
                    jq = max(minJ, jq - max(2, (jpg.count - target) / 250))
                    guard let j = jpgeEncode(img, jq) else { break }
                    jpg = j; tries += 1
                }
                var capTries = 0
                while jpg.count > hardCap && jq > 6 && capTries < 4 {
                    jq = max(6, jq - 4)
                    guard let j = jpgeEncode(img, jq) else { break }
                    jpg = j; capTries += 1
                }
                if capTries > 0 {
                    capped += 1
                    if t0.timeIntervalSince(cappedLogAt) > 10 {
                        navLog("jpeg (jpge): \(capped) frames over the \(hardCap) B cap in 10 s (last: quality \(jq) -> \(jpg.count) B)")
                        cappedLogAt = t0; capped = 0
                    }
                }
                jpgeQuality = jpg.count < target * 3 / 4 ? min(80, jq + 2) : max(minJ, jq)
                if !loggedEncoder { loggedEncoder = true; navLog("jpeg encoder: jpge (optimised tables), quality \(jq), \(jpg.count) B") }
                return Prepared(img: img, jpg: jpg, renderMs: tR.timeIntervalSince(t0) * 1000, jpegMs: Date().timeIntervalSince(tR) * 1000, at: t0)
            }
            if !loggedEncoder { loggedEncoder = true; navLog("jpeg encoder: jpge failed, using ImageIO") }
        }
        var q = jpegQuality
        guard var jpg = jpeg(img, quality: q) else { return nil }
        var tries = 0
        while jpg.count > target && q > minQ && tries < 4 {
            q = max(minQ, q - max(0.03, Double(jpg.count - target) / 20000))
            guard let j = jpeg(img, quality: q) else { break }
            jpg = j; tries += 1
        }
        // Hard cap: never send a frame over ~9.5 KB (1.5 x the 6.5 KB default target). Busy light-theme frames
        // came out at ~12 KB at the quality floor; the browser dash shows them, but the bike flashed black
        // (suspected: the dash drops oversized images). Below the floor if that is what it takes.
        var capTries = 0
        while jpg.count > hardCap && q > 0.12 && capTries < 4 {
            q = max(0.12, q - 0.06)
            guard let j = jpeg(img, quality: q) else { break }
            jpg = j; capTries += 1
        }
        if capTries > 0 {
            capped += 1
            if t0.timeIntervalSince(cappedLogAt) > 10 {
                navLog("jpeg: \(capped) frames over the \(hardCap) B cap in 10 s (last: quality \(String(format: "%.2f", q)) -> \(jpg.count) B)")
                cappedLogAt = t0; capped = 0
            }
        }
        // Simple frames get the quality back slowly (sharper text when the map is quiet).
        jpegQuality = jpg.count < target * 3 / 4 ? min(0.5, q + 0.02) : max(minQ, q)
        return Prepared(img: img, jpg: jpg, renderMs: tR.timeIntervalSince(t0) * 1000, jpegMs: Date().timeIntervalSince(tR) * 1000, at: t0)
    }

    /// True when nearly all of a 16x8 grid of sample pixels is pure black (nothing drawn there). Every real
    /// map frame fills its background first (the darkest theme colour is ~#101418), so this never hits a
    /// night map.
    static func isBlack(_ img: CGImage) -> Bool {
        guard img.bitsPerPixel == 32, let data = img.dataProvider?.data, let p = CFDataGetBytePtr(data) else { return false }
        let bpr = img.bytesPerRow, w = img.width, h = img.height, len = CFDataGetLength(data)
        var black = 0, total = 0
        for gy in 0..<8 {
            for gx in 0..<16 {
                let x = (gx * 2 + 1) * w / 32, y = (gy * 2 + 1) * h / 16
                let o = y * bpr + x * 4
                guard o + 2 < len else { continue }
                total += 1
                if p[o] < 6 && p[o + 1] < 6 && p[o + 2] < 6 { black += 1 }
            }
        }
        return total > 0 && black * 10 >= total * 9
    }

    /// Push loop, paced by the dash's IMAGE_ACK. The next frame is drawn while the dash is still decoding the
    /// current one, so drawing time does not add to every frame: the Bluetooth link and the dash set the rate.
    /// With `pipelineDepth` 2 (experimental) the next frame is written before the previous ACK arrives.
    private func pushLoop() {
        guard let conn = conn else { return }
        var lastReport = Date()
        var lastInfo = Date.distantPast
        var lastBlank = Date.distantPast
        var consecutiveTimeouts = 0
        var watch = LinkWatch(now: Date())
        var ahead: Prepared?
        var aheadPending = false
        let aheadReady = DispatchSemaphore(value: 0)
        var st = Stats()
        var outstanding = 0                 // image frames written, not yet acknowledged
        var sentAt: [Date] = []             // when each of them was written (oldest first)
        var depth = max(1, min(2, UserDefaults.standard.object(forKey: "nativenav.pipeline") as? Int ?? 1))
        var pipelineFailed = false
        var latencyMs = 250.0               // frame drawn -> ACK seen (EMA): about when the dash shows it
        var latencySent = -1.0
        var pacer = FramePacer(fps: Self.storedFpsCap())
        var gaps = FrameIntervals()         // time between image writes (perf line)
        var lastSentJpg: [UInt8] = [], lastSentAt = Date.distantPast, skippedSame = 0, skipLogAt = Date(), skippedRun = 0
        if depth > 1 { navLog("EXPERIMENTAL pipelining: up to \(depth) frames in flight (unverified on the bike)") }
        defer { if aheadPending { aheadReady.wait() } }   // never leave a draw running into the next session
        while running {
            if conn.isClosed { navLog("link closed"); return }
            let t0 = Date()
            let fullPower = UserDefaults.standard.object(forKey: "nativenav.fullPower") as? Bool ?? true
            let diag = UserDefaults.standard.bool(forKey: "nativenav.diag")
            var fr: Prepared?
            if aheadPending { aheadReady.wait(); aheadPending = false; fr = ahead; ahead = nil }
            // A frame drawn ahead goes stale if the dash took long to answer: draw a fresh one then.
            if let f = fr, t0.timeIntervalSince(f.at) > 0.5 { fr = nil; st.replaced += 1 }
            if fr == nil { fr = renderQueue.sync { prepare(Date()) } }
            guard let frame = fr else { navLog("render failed"); Thread.sleep(forTimeInterval: 0.1); continue }
            let img = frame.img, jpg = frame.jpg, renderMs = frame.renderMs, jpegMs = frame.jpegMs
            // The same picture as the last one sent (stopped, nothing moved): don't send it again. Each picture
            // the dash decodes can flash its map area black for 30-70 ms (bike videos 2026-12-22); one per
            // half second keeps the stream alive (the dash treats a pause as a restart).
            if jpg == lastSentJpg && t0.timeIntervalSince(lastSentAt) < 0.5 {
                skippedSame += 1
                if t0.timeIntervalSince(skipLogAt) > 30 { navLog("unchanged frames not resent: \(skippedSame) in 30 s"); skipLogAt = t0; skippedSame = 0 }
                // Stopped (red light): check far less often. Each check draws and encodes a full frame; at 80 ms
                // that is ~12 a second, more work than riding, and iOS kills a background app that keeps the CPU
                // busy for about a minute (ride test 2026-12-29: link lost after a minute at a light).
                usleep(skippedRun >= 3 ? 220_000 : 80_000)
                skippedRun += 1
                continue
            }
            if renderMs + jpegMs > (diag ? 150 : 400) {
                // Where a slow frame's time went: waiting for the script queue, the script, drawing, JPEG.
                let js = engine.lastJsMs, dr = engine.lastDrawMs, ops = engine.lastOps
                navLog("SLOW FRAME \(Int(renderMs + jpegMs)) ms: render \(Int(renderMs)) (script \(Int(js)), draw \(Int(dr)), ops \(ops), queue wait \(Int(max(0, renderMs - js - dr)))) jpeg \(Int(jpegMs)) (\(jpg.count / 1024) KB)")
            }
            publishPreview(img)
            // currentMode takes the lock itself (NSLock is not re-entrant): read it before locking.
            let isPoc = currentMode == .poc
            lock.lock(); let rs = isPoc ? "test frame" : renderStatus; lock.unlock()
            BugReport.shared.record(jpg, status: rs)
            RideLog.shared.frame(jpg)
            // Image type 3 = plain map; 1 = junction view (the dash hides its +/- buttons for it).
            // "While moving": hide above ~11 km/h, show again below ~5 km/h (so the switches work when stopped).
            lock.lock(); let spd = loc?.speed ?? -1; lock.unlock()
            let wasHidden = zoomHidden
            switch hideZoomMode {
            case 2: zoomHidden = true
            case 1: if spd > 3 { zoomHidden = true } else if spd < 1.5 { zoomHidden = false }
            default: zoomHidden = false
            }
            if wasHidden != zoomHidden { navLog("dash +/- buttons \(zoomHidden ? "hidden" : "shown") (speed \(String(format: "%.1f", spd)) m/s)") }
            if wasHidden && !zoomHidden { conn.write(NaviLite.frame(6, 14, 1, Self.zoomLevelFrame)) }   // re-arm switches
            let imageType: UInt8 = zoomHidden ? 1 : 3
            var pl: [UInt8] = [imageType, UInt8(seq & 0xff), UInt8((seq >> 8) & 0xff)]; pl.append(contentsOf: jpg); seq = (seq + 1) & 0xffff
            // Never two pictures closer than 1/fps (the dash flickers when they come faster; see FramePacer).
            let capNow = Self.storedFpsCap()
            pacer.minInterval = capNow > 0 ? 1.0 / Double(capNow) : 0
            let paceWait = pacer.delay(now: Date())
            if paceWait > 0 { usleep(UInt32(paceWait * 1_000_000)) }
            conn.write(NaviLite.frame(6, 0, 1, pl))
            let wroteAt = Date()
            pacer.sent(at: wroteAt); gaps.add(wroteAt, targetInterval: pacer.minInterval)
            lastSentJpg = jpg; lastSentAt = wroteAt; skippedRun = 0
            sentAt.append(wroteAt); outstanding += 1
            frames += 1; st.frames += 1; st.bytes += jpg.count; st.renderMs += renderMs; st.jpegMs += jpegMs
            let scripted = currentMode != .poc && engine.isReady
            if t0.timeIntervalSince(lastBlank) >= 5 {
                lastBlank = t0
                // "Not navigating" (svc 2 = 0): the dash then hides its blue arrival-time box (it showed a broken
                // "32558") and its text strip runs full width. Our own cards show the guidance.
                if !sendNativeInfo { conn.write(NaviLite.frame(6, 2, 0, [0, 0])) }
                // Blank strip: re-sent now and then (the dash forgets the text whenever it pauses the stream).
                if stripMode == 0 { conn.write(NaviLite.frame(6, 3, 1, [0x20])) }
            }
            if (sendNativeInfo || (scripted && roadStrip)) && t0.timeIntervalSince(lastInfo) >= 1 {
                lastInfo = t0
                if scripted {
                    let frames = engine.queue.sync { () -> [[UInt8]] in
                        engine.setStripRoadName(true)
                        return engine.nativeFrames(nowMs: t0.timeIntervalSince1970 * 1000)
                    }
                    // Road strip only: nav status (svc 2) + road name (svc 3). Byte 6 of a frame is its service id.
                    for f in frames where sendNativeInfo || (f.count > 6 && (f[6] == 2 || f[6] == 3)) { conn.write(f) }
                } else { sendNativeFrames(conn, now: t0) }
            }
            // Draw the next frame while this one travels to the dash and is decoded.
            aheadPending = true
            renderQueue.async { ahead = self.prepare(Date()); aheadReady.signal() }
            // Wait for IMAGE_ACKs until fewer than `depth` frames are in flight (depth 1 = stop-and-wait).
            while outstanding >= depth && running {
                if awaitAck(conn, timeout: 2, &watch) {
                    if resumed { resumed = false; navLog("resumed: the dash is taking pictures again without a new login") }
                    if watch.stalled { navLog("dash taking pictures again") }
                    watch.acked(at: Date())
                    acks += 1; st.acks += 1; consecutiveTimeouts = 0
                    outstanding -= 1
                    let sent = sentAt.isEmpty ? wroteAt : sentAt.removeFirst()
                    let ackMs = Date().timeIntervalSince(sent) * 1000
                    let cycle = Date().timeIntervalSince(frame.at) * 1000
                    st.ackMs += ackMs; st.cycleMs += cycle
                    latencyMs += (min(cycle, 1500) - latencyMs) * 0.2
                    if diag {
                        navLog(String(format: "frame %d: %d B render %.0f jpeg %.0f ack %.0f cycle %.0f ms, %d in flight",
                                      frames, jpg.count, renderMs, jpegMs, ackMs, cycle, outstanding))
                    }
                } else {
                    timeouts += 1; st.timeouts += 1; consecutiveTimeouts += 1
                    navLog("no IMAGE_ACK within 2 s (\(consecutiveTimeouts) in a row, \(outstanding) in flight)")
                    if depth > 1 && !pipelineFailed {
                        // The dash may simply not answer a second frame while it decodes the first: back to the
                        // documented stop-and-wait for the rest of this session.
                        pipelineFailed = true; depth = 1; outstanding = 0; sentAt.removeAll()
                        navLog("pipelining: the dash did not keep up — back to stop-and-wait")
                        break
                    }
                    // Dropped only when the dash has gone silent: a reopened link gets no hello from it (LinkWatch).
                    switch watch.missedAck(at: Date()) {
                    case .dead: navLog("link presumed dead (nothing from the dash for \(Int(watch.silentFor(at: Date()))) s)"); return
                    case .stalled: navLog("dash not taking pictures but still talking: keeping the link, sending on")
                    case .wait: break
                    }
                    outstanding = max(0, outstanding - 1); if !sentAt.isEmpty { sentAt.removeFirst() }
                }
            }
            // Tell the script how far ahead to draw (0 = off). Cheap, so sent whenever it moved by > 10 ms.
            let comp = (UserDefaults.standard.object(forKey: "nativenav.latencyComp") as? Bool ?? true) ? latencyMs : 0
            if abs(comp - latencySent) > 10 { latencySent = comp; engine.queue.async { self.engine.setDisplayLatency(comp) } }
            if Date().timeIntervalSince(lastReport) >= 10 {
                lastReport = Date()
                lock.lock(); let state = appState; let l = loc; lock.unlock()
                let age = l.map { String(format: "%.1fs", Date().timeIntervalSince($0.timestamp)) } ?? "none"
                let q = renderQueue.sync { jpegQuality }
                navLog("alive \(Int(Date().timeIntervalSince(startedAt)))s state=\(state) frames=\(frames) acks=\(acks) timeouts=\(timeouts) sessions=\(sessions) gpsAge=\(age) jpeg=\(jpg.count)B q=\(String(format: "%.2f", q))")
                let dt = max(0.001, Date().timeIntervalSince(st.since))
                let nf = max(1.0, Double(st.frames)), na = max(1.0, Double(st.acks))
                let line = String(format: "%.1f fps · %.1f KB/frame · %.0f KB/s · render %.0f ms · jpeg %.0f ms · ack %.0f ms · shown after %.0f ms · q %.2f · replaced %d · timeouts %d · pipeline %d · cap %d · %@ · unchanged skipped %d%@",
                                  Double(st.acks) / dt, Double(st.bytes) / nf / 1024, Double(st.bytes) / 1024 / dt,
                                  st.renderMs / nf, st.jpegMs / nf, st.ackMs / na, latencyMs, q, st.replaced, st.timeouts, depth,
                                  Self.storedFpsCap(), gaps.summary, skippedSame,
                                  fullPower ? " · full power" : "")
                gaps.newWindow()
                navLog("perf " + line)
                DispatchQueue.main.async { self.perfLine = line }
                st = Stats()
            }
            // Pacing. Full power: only a 30 fps ceiling. Otherwise drawing may use at most ~60 % of the time
            // (battery; searches and the UI stay responsive) and 20 fps: on the bike the Bluetooth wait already
            // covers both, so this only bites on fast links (PC test dash).
            let spent = Date().timeIntervalSince(t0)
            let work = (renderMs + jpegMs) / 1000
            // (The fps cap is applied by the pacer right before each image is written.)
            let rest = fullPower ? (1.0 / 30 - spent) : min(max(1.0 / 20 - spent, work / 0.6 - spent), 1.0)
            if rest > 0 { usleep(UInt32(rest * 1_000_000)) }
        }
    }

    private func awaitAck(_ conn: DashConn, timeout: TimeInterval, _ watch: inout LinkWatch) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while running {
            let left = deadline.timeIntervalSinceNow
            if left <= 0 { return false }
            guard let f = try? conn.readFrame(timeout: left) else { return false }
            watch.received(at: Date())
            if f.svc == 80 { return true }
            if f.svc == 66 {
                // The dash started over on this link (hello again): log in again and carry on streaming.
                navLog("dash said hello again: logging in again")
                do { try handshake(gotHello: true) } catch { navLog("login again failed: \((error as NSError).localizedDescription)") }
                return false
            }
            handleDashCommand(f)
        }
        return false
    }

    /// Native guidance test (svc 2 nav status, 3 road name, 4 next-turn). Layout per docs/PROTOCOL.md;
    /// svc 4 string encoding is inferred (UInt8 length prefix) and UNVERIFIED on the NMAX.
    /// Requests from the bike (handlebar switches / dash menu). Service ids from docs/PROTOCOL.md; which
    /// of them the NMAX actually sends is NOT verified yet, so every frame is logged for discovery.
    private func handleDashCommand(_ f: NaviFrame) {
        let hex = f.payload.prefix(16).map { String(format: "%02x", $0) }.joined()
        let name: String?
        switch f.svc {
        case 48: name = "start"
        case 49: name = "stop"
        case 50: name = "view"           // cycles 2D map / 3D map / 3D satellite / satellite
        case 51: name = "zoomIn"
        case 52: name = "zoomOut"
        case 53: name = "home"
        case 54: name = "work"
        case 60: name = "slower"         // PC test dash only: demo ride speed -10 / +10 / reset to 10 km/h
        case 61: name = "faster"
        case 62: name = "speedReset"
        default: name = nil
        }
        // Unmapped requests are logged as BUG MARK: pressing an unused switch while riding marks the
        // moment in the log, to find it later in a bug report.
        let known: Set<Int> = [55, 56, 65, 69, 70]
        navLog("dash -> phone svc=\(f.svc) payload=\(hex)" + (name.map { " -> \($0)" } ?? (known.contains(f.svc) ? "" : "  <<< BUG MARK")))
        if f.svc == 51 || f.svc == 52 {
            // Re-arm the dash's zoom switches, or only the first press of the session reaches us.
            conn?.write(NaviLite.frame(6, 14, 1, Self.zoomLevelFrame))
        } else if f.svc == 55 {
            // The dash (re)starts the picture: it forgot the strip text and zoom state, so send them again.
            conn?.write(NaviLite.frame(6, 13, 0, [1, 0]))
            if !sendNativeInfo { conn?.write(NaviLite.frame(6, 2, 0, [0, 0])) }
            conn?.write(NaviLite.frame(6, 14, 1, Self.zoomLevelFrame))
            conn?.write(NaviLite.frame(6, 3, 1, stripPayload))
        }
        if let n = name, currentMode != .poc { command(n) }
    }

    private func sendNativeFrames(_ conn: DashConn, now: Date) {
        let sec = Calendar.current.component(.second, from: now)
        conn.write(NaviLite.frame(6, 2, 0, [1, 0]))
        conn.write(NaviLite.frame(6, 3, 1, Array("PILLION TEST \(timeString(now))".utf8.prefix(64))))
        var p: [UInt8] = [35]                                     // TURN_ARROW_TURN_R
        let dist = Float(sec * 10)
        withUnsafeBytes(of: dist.bitPattern.littleEndian) { p.append(contentsOf: $0) }
        let unit = Array("m".utf8), road = Array("Test Street".utf8)
        p.append(UInt8(unit.count)); p.append(contentsOf: unit)
        p.append(UInt8(road.count)); p.append(contentsOf: road)
        conn.write(NaviLite.frame(6, 4, 1, p))
    }

    // MARK: rendering (CPU only)

    private let timeFmt: DateFormatter = { let f = DateFormatter(); f.dateFormat = "HH:mm:ss"; return f }()
    private func timeString(_ d: Date) -> String { timeFmt.string(from: d) }

    /// jpge encode (JpgeBridge.mm), nil on failure.
    private func jpgeEncode(_ img: CGImage, _ quality: Int) -> [UInt8]? {
        autoreleasepool { WPJpegEncode(img, Int32(max(1, min(100, quality)))).map { [UInt8]($0) } }
    }

    private func jpeg(_ img: CGImage, quality: Double = 0.5) -> [UInt8]? {
        autoreleasepool {
            let data = NSMutableData()
            guard let dest = CGImageDestinationCreateWithData(data as CFMutableData, "public.jpeg" as CFString, 1, nil) else { return nil }
            CGImageDestinationAddImage(dest, img, [kCGImageDestinationLossyCompressionQuality: quality] as CFDictionary)
            guard CGImageDestinationFinalize(dest) else { return nil }
            return [UInt8](data as Data)
        }
    }

    /// Live mode while the script loads: a plain "Waypoint · starting" picture (was the PoC test screen).
    private func startingImage() -> CGImage? {
        autoreleasepool {
            let w = Int(dash.width), h = Int(dash.height)
            guard let ctx = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0,
                                      space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
            ctx.translateBy(x: 0, y: CGFloat(h)); ctx.scaleBy(x: 1, y: -1)
            UIGraphicsPushContext(ctx)
            defer { UIGraphicsPopContext() }
            UIColor(white: 0.08, alpha: 1).setFill()
            UIRectFill(CGRect(x: 0, y: 0, width: w, height: h))
            func center(_ s: String, _ y: CGFloat, _ size: CGFloat, bold: Bool, _ c: UIColor) {
                let a: [NSAttributedString.Key: Any] = [.font: bold ? UIFont.boldSystemFont(ofSize: size) : UIFont.systemFont(ofSize: size), .foregroundColor: c]
                let sz = (s as NSString).size(withAttributes: a)
                (s as NSString).draw(at: CGPoint(x: (CGFloat(w) - sz.width) / 2, y: y), withAttributes: a)
            }
            center("Waypoint", CGFloat(h) / 2 - 34, 34, bold: true, .white)
            center("starting…", CGFloat(h) / 2 + 10, 20, bold: false, UIColor(white: 0.7, alpha: 1))
            return ctx.makeImage()
        }
    }

    private func pocImage(now: Date) -> CGImage? {
        autoreleasepool {
            let w = Int(dash.width), h = Int(dash.height)
            guard let ctx = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0,
                                      space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
            ctx.translateBy(x: 0, y: CGFloat(h)); ctx.scaleBy(x: 1, y: -1) // UIKit (top-left) coordinates
            UIGraphicsPushContext(ctx)
            defer { UIGraphicsPopContext() }

            lock.lock(); let l = loc; let hdg = heading; let st = appState; lock.unlock()
            let panelW: CGFloat = 164
            UIColor(red: 0.06, green: 0.42, blue: 0.23, alpha: 1).setFill()
            UIRectFill(CGRect(x: 0, y: 0, width: panelW, height: CGFloat(h)))
            UIColor(white: 0.1, alpha: 1).setFill()
            UIRectFill(CGRect(x: panelW, y: 0, width: CGFloat(w) - panelW, height: CGFloat(h)))

            // Heading arrow: GPS course when moving, else compass heading.
            let course = (l?.course ?? -1) >= 0 && (l?.speed ?? 0) > 1 ? l!.course : hdg
            if course >= 0 {
                ctx.saveGState()
                ctx.translateBy(x: panelW / 2, y: 70)
                ctx.rotate(by: CGFloat(course * .pi / 180))
                let p = UIBezierPath()
                p.move(to: CGPoint(x: 0, y: -44)); p.addLine(to: CGPoint(x: 32, y: 36))
                p.addLine(to: CGPoint(x: 0, y: 20)); p.addLine(to: CGPoint(x: -32, y: 36)); p.close()
                UIColor.white.setFill(); p.fill()
                ctx.restoreGState()
            }
            func text(_ s: String, _ x: CGFloat, _ y: CGFloat, _ size: CGFloat, bold: Bool = false, color: UIColor = .white) {
                (s as NSString).draw(at: CGPoint(x: x, y: y), withAttributes: [
                    .font: bold ? UIFont.boldSystemFont(ofSize: size) : UIFont.systemFont(ofSize: size),
                    .foregroundColor: color])
            }
            text(course >= 0 ? String(format: "%03.0f°", course) : "---°", 44, 124, 30, bold: true)
            text(String(format: "%.0f km/h", max(0, (l?.speed ?? 0) * 3.6)), 30, 166, 24, bold: true)
            text("NATIVE NAV POC", 14, 206, 14, bold: true, color: UIColor(white: 0.85, alpha: 1))

            let x = panelW + 14
            text(timeString(now), x, 8, 52, bold: true)
            let stColor: UIColor = st == "LOCKED" ? UIColor(red: 1, green: 0.85, blue: 0.3, alpha: 1) : UIColor(white: 0.8, alpha: 1)
            text("phone: \(st)", x, 74, 20, bold: true, color: stColor)
            if let l = l {
                text(String(format: "%.5f, %.5f", l.coordinate.latitude, l.coordinate.longitude), x, 104, 20)
                text(String(format: "±%.0f m   gps age %.1f s", l.horizontalAccuracy, now.timeIntervalSince(l.timestamp)), x, 132, 18)
            } else {
                text("waiting for GPS…", x, 104, 20)
            }
            text("frames \(frames)  acks \(acks)  t/o \(timeouts)", x, 166, 16, color: UIColor(white: 0.7, alpha: 1))
            text("session #\(sessions)  up \(Int(now.timeIntervalSince(startedAt)))s", x, 190, 16, color: UIColor(white: 0.7, alpha: 1))

            return ctx.makeImage()
        }
    }
}
