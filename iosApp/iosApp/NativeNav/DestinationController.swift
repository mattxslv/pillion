import CoreLocation
import SwiftUI
import UIKit

/// State and actions of the destination confirmation screen (DestinationConfirmView), kept apart from
/// NativeNavSession. Reads `destinationInfo()` (docs/DESTINATION_MODEL.md), sends the rider's choices to the
/// script (chooseCandidate / setManualPin / chooseEntrance / confirmDestination / cancelDestination) and renders
/// the phone-size map (confirmFrame) on the shared engine queue without starving the dash:
///   - only while the map is on screen and the app is active (not in the background, not locked);
///   - one render in flight, later requests coalesced into one with the newest camera;
///   - at most ~10 per second, and spaced by 2.5x the last render's cost (so the map uses well under half of
///     the queue even on a slow phone, and the dash's 6 fps frames always find gaps);
///   - at most 2x the screen scale and ~2.2 million pixels per picture.
/// When the script is older than the contract (a function is missing) every action falls back to the
/// pre-contract flow (route choice: command start / stop, navigateToPlace) and the map to overviewFrame.
final class DestinationController: ObservableObject {
    static let shared = DestinationController()

    @Published private(set) var info: DestInfo?
    @Published private(set) var frame: ConfirmFrame?
    @Published private(set) var cameraRevision = 0
    @Published private(set) var mapLoading = false
    /// Which map the picture is drawn from: offline | dash | none ("" = not drawn yet).
    @Published private(set) var mapData = ""
    /// The script has the contract API (confirmDestination); false = older script, fallbacks in use.
    @Published private(set) var hasContractAPI = false
    @Published private(set) var hasConfirmMap = false
    @Published private(set) var scriptReady = false
    /// A pin the rider dropped, shown until the script's answer arrives.
    @Published var pendingPin: PlacePoint?
    /// Short message after an action ("Pin set", "Needs a newer navigation script", ...).
    @Published var toast: String?
    /// Small picture for the home screen card.
    @Published private(set) var cardImage: UIImage?

    private(set) var camera = MapCamera.unset
    private let engine = ScriptEngine.shared
    private let locationManager = CLLocationManager()   // only for its last known `location`; never started
    private var viewSize = CGSize.zero
    private var mapVisible = false
    private var homeVisible = false
    private var appActive = UIApplication.shared.applicationState != .background
    private var dark = false
    private var lastJSON = ""
    private var polledAt = Date.distantPast
    private var userMovedCamera = false
    private var demoJSON: String?

    private init() {
        let nc = NotificationCenter.default
        nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in self?.appActive = false }
        nc.addObserver(forName: UIApplication.protectedDataWillBecomeUnavailableNotification, object: nil, queue: .main) { [weak self] _ in self?.appActive = false }
        nc.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            guard let self = self else { return }
            self.appActive = true
            self.poll(force: true)
            self.requestRender()
        }
    }

    // MARK: visibility

    /// [browsing] = the home screen's full-screen map: without a destination it opens on the rider.
    func setMapVisible(_ v: Bool, browsing: Bool = false) {
        mapVisible = v
        if v { userMovedCamera = false; if browsing && info == nil { centerOnRider() } else { fitCamera() }; poll(force: true); requestRender() }
    }
    func setHomeVisible(_ v: Bool) { homeVisible = v; if v { poll(force: true) } }
    func setDark(_ d: Bool) { guard d != dark else { return }; dark = d; requestRender(); cardSignature = "" ; refreshCard() }

    // MARK: polling destinationInfo (cheap JSON call; about once a second while the home or confirm screen shows)

    func poll(force: Bool = false) {
        guard appActive, mapVisible || homeVisible else { return }
        guard force || Date().timeIntervalSince(polledAt) > 0.9 else { return }
        polledAt = Date()
        if let demo = demoJSON { apply(json: demo); return }
        engine.queue.async {
            let ready = self.engine.isReady
            let json = ready ? self.engine.destinationInfo : ""
            let contract = ready && self.engine.has("confirmDestination")
            let map = ready && self.engine.has("confirmFrame")
            DispatchQueue.main.async {
                if self.scriptReady != ready { self.scriptReady = ready }
                if self.hasContractAPI != contract { self.hasContractAPI = contract }
                if self.hasConfirmMap != map { self.hasConfirmMap = map }
                self.apply(json: json)
            }
        }
    }

    private func apply(json: String) {
        guard json != lastJSON else { return }
        lastJSON = json
        let decoded = DestInfo.decode(json)
        let next = (decoded?.isEmpty ?? true) ? nil : decoded
        let old = info
        info = next
        // A different request (or the first): frame it. Same request, new data (pin moved, branch chosen): redraw.
        if old?.reqId != next?.reqId || (old == nil) != (next == nil) || (old?.isContract == false && old?.label != next?.label) {
            userMovedCamera = false
            pendingPin = nil
            fitCamera()
        } else if old?.selected != next?.selected || old?.candidates != next?.candidates {
            pendingPin = nil
            if !userMovedCamera { fitCamera() }
        }
        requestRender()
        refreshCard()
    }

    // MARK: camera

    /// Frames the destination, the other candidates, disagreeing sources, the arrival point and entrances.
    func fitCamera() {
        guard let i = info else { return }
        var pts: [(Double, Double)] = []
        let sel = i.selectedCandidate
        for c in (sel.map { [$0] } ?? i.candidates) { if let la = c.lat, let lo = c.lon { pts.append((la, lo)) } }
        if let s = sel { for a in s.alternatives { if let la = a.lat, let lo = a.lon { pts.append((la, lo)) } } }
        if let a = i.arrival {
            if let la = a.lat, let lo = a.lon { pts.append((la, lo)) }
            for e in a.entrances { if let la = e.lat, let lo = e.lon { pts.append((la, lo)) } }
        }
        let size = viewSize.width > 10 ? viewSize : CGSize(width: 390, height: 420)
        let cam = pts.isEmpty ? MapCamera.unset : MapCamera.fitting(pts, in: size, inset: 60, maxZoom: 17.5)
        camera = cam
        cameraRevision += 1
    }

    func recenter() { userMovedCamera = false; fitCamera(); requestRender() }

    /// Camera on the rider's last position (zoom 16); unset (= the script picks the rider) without a fix.
    func centerOnRider() {
        let f = riderFix()
        camera = f.lat.isFinite && f.lon.isFinite ? MapCamera(lat: f.lat, lon: f.lon, zoom: 16) : .unset
        cameraRevision += 1
        userMovedCamera = true
        requestRender()
    }

    func zoom(by steps: Double) {
        guard camera.isSet else { return }
        var c = camera
        c.zoom = min(max(c.zoom + steps, MapCamera.minZoom), MapCamera.maxZoom)
        camera = c; cameraRevision += 1; userMovedCamera = true
        requestRender()
    }

    /// From the map view (gestures). `interactive` = the finger is still down.
    func cameraChanged(_ c: MapCamera, interactive: Bool) {
        camera = c
        userMovedCamera = true
        requestRender()
    }

    func viewSizeChanged(_ s: CGSize) {
        let first = viewSize.width < 10
        viewSize = s
        if first && !userMovedCamera { fitCamera() }
        requestRender()
    }

    // MARK: rendering (engine queue, coalesced and throttled)

    private var renderBusy = false
    private var renderAgain = false
    private var lastRenderStart = Date.distantPast
    private var lastCost = 0.05          // seconds, JS + drawing of the last picture
    private(set) var lastStats = ""      // "js 34 ms · draw 21 ms · offline" (Settings › Advanced)

    private func renderScale(_ size: CGSize) -> CGFloat {
        var s = min(UIScreen.main.scale, 2)
        let px = Double(size.width * size.height * s * s)
        if px > 2.2e6 { s = CGFloat(sqrt(2.2e6 / Double(size.width * size.height))) }
        return max(1, s)
    }

    func requestRender() {
        guard mapVisible, appActive, viewSize.width > 10, viewSize.height > 10 else { return }
        if renderBusy { renderAgain = true; return }
        let gap = max(0.1, lastCost * 2.5)
        let wait = gap - Date().timeIntervalSince(lastRenderStart)
        if wait > 0.005 {
            renderBusy = true
            DispatchQueue.main.asyncAfter(deadline: .now() + wait) { self.renderBusy = false; self.requestRender() }
            return
        }
        renderBusy = true; renderAgain = false; lastRenderStart = Date()
        // Rendered 25 % larger on each side than the view (hidden margin): a pinch out or a drag shows map,
        // not blank edges, until the next picture arrives (ConfirmMap insetX / insetY keep labels inside).
        let size = viewSize
        let mx = (size.width * 0.25).rounded(), my = (size.height * 0.25).rounded()
        let big = CGSize(width: size.width + 2 * mx, height: size.height + 2 * my)
        let cam = camera, scale = renderScale(big), dk = dark
        let w = Int(big.width.rounded()), h = Int(big.height.rounded())
        let w0 = Int(size.width.rounded()), h0 = Int(size.height.rounded())
        engine.queue.async {
            let t0 = CFAbsoluteTimeGetCurrent()
            var out: ConfirmFrame?
            var loading = false, data = "none", stats = ""
            if self.engine.isReady {
                let now = Date().timeIntervalSince1970 * 1000
                if let r = self.engine.renderConfirm(width: w, height: h, scale: scale, lat: cam.isSet ? cam.lat : .nan,
                                                     lon: cam.isSet ? cam.lon : .nan, zoom: cam.zoom, dark: dk, nowMs: now,
                                                     inset: CGSize(width: mx, height: my)) {
                    let st = Self.decodeStatus(r.status)
                    loading = (st?.loading ?? 0) != 0
                    data = st?.data ?? "none"
                    let used = MapCamera(lat: st?.lat ?? cam.lat, lon: st?.lon ?? cam.lon, zoom: st?.zoom ?? cam.zoom)
                    if let cg = r.image {
                        out = ConfirmFrame(image: UIImage(cgImage: cg, scale: scale, orientation: .up), camera: used,
                                           size: CGSize(width: w, height: h), hits: st?.hits ?? [], interactive: true)
                    }
                    stats = "js \(Int(r.jsMs)) ms · draw \(Int(r.drawMs)) ms · \(data)"
                } else if let cg = self.engine.renderOverview(width: w0, height: h0, scale: Int(scale.rounded()), nowMs: now) {
                    // Older script: the static overview (route choice / route), no gestures.
                    out = ConfirmFrame(image: UIImage(cgImage: cg, scale: CGFloat(Int(scale.rounded())), orientation: .up),
                                       camera: .unset, size: CGSize(width: w0, height: h0), hits: [], interactive: false)
                    data = "overview"
                }
            }
            let cost = CFAbsoluteTimeGetCurrent() - t0
            DispatchQueue.main.async {
                self.renderBusy = false
                self.lastCost = cost
                if !stats.isEmpty { self.lastStats = stats }
                if let f = out {
                    // First picture without a camera (NaN = "on the destination"): adopt the one the script used.
                    if !self.camera.isSet && f.camera.isSet { self.camera = f.camera; self.cameraRevision += 1 }
                    self.frame = f
                }
                if self.mapLoading != loading { self.mapLoading = loading }
                if self.mapData != data { self.mapData = data }
                if self.renderAgain || loading {
                    self.renderAgain = false
                    DispatchQueue.main.asyncAfter(deadline: .now() + (loading ? 0.15 : 0)) { self.requestRender() }
                }
            }
        }
    }

    private struct Status: Decodable {
        var loading: Int?; var data: String?; var zoom: Double?; var lat: Double?; var lon: Double?; var hits: [ConfirmFrame.Hit]?
    }
    private static func decodeStatus(_ s: String) -> Status? {
        guard let d = s.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(Status.self, from: d)
    }

    // MARK: home card picture (rendered once per destination change, only while the home screen shows)

    private var cardSignature = ""
    private func refreshCard() {
        guard homeVisible, appActive, let i = info else { if info == nil { cardImage = nil; cardSignature = "" }; return }
        let sig = "\(i.reqId ?? i.label ?? "")|\(i.selected ?? "")|\(i.candidates.count)|\(i.arrival?.lat ?? 0)|\(i.state)"
        guard sig != cardSignature else { return }
        cardSignature = sig
        var pts: [(Double, Double)] = []
        if let s = i.selectedCandidate, let la = s.lat, let lo = s.lon { pts.append((la, lo)) }
        else { for c in i.candidates { if let la = c.lat, let lo = c.lon { pts.append((la, lo)) } } }
        let size = CGSize(width: 360, height: 180)
        let cam = pts.isEmpty ? MapCamera.unset : MapCamera.fitting(pts, in: size, inset: 36, maxZoom: 16.5)
        let scale = min(UIScreen.main.scale, 2), dk = dark
        engine.queue.async {
            guard self.engine.isReady else { return }
            let now = Date().timeIntervalSince1970 * 1000
            var img: UIImage?
            if let r = self.engine.renderConfirm(width: 360, height: 180, scale: scale, lat: cam.isSet ? cam.lat : .nan,
                                                 lon: cam.isSet ? cam.lon : .nan, zoom: cam.zoom, dark: dk, nowMs: now), let cg = r.image {
                img = UIImage(cgImage: cg, scale: scale, orientation: .up)
            } else if let cg = self.engine.renderOverview(width: 480, height: 270, scale: Int(scale.rounded()), nowMs: now) {
                img = UIImage(cgImage: cg, scale: CGFloat(Int(scale.rounded())), orientation: .up)
            }
            DispatchQueue.main.async { if sig == self.cardSignature { self.cardImage = img } }
        }
    }

    // MARK: actions

    private func riderFix() -> (lat: Double, lon: Double, acc: Double) {
        let l = locationManager.location.flatMap { Date().timeIntervalSince($0.timestamp) < 1800 ? $0 : nil } ?? NativeNavSession.savedFix()
        guard let c = l else { return (.nan, .nan, -1) }
        return (c.coordinate.latitude, c.coordinate.longitude, c.horizontalAccuracy)
    }
    private var simulate: Bool { NativeNavSession.shared.mode != .live }

    /// Runs `body` on the engine queue; it returns false when the script lacks the function (fallback used).
    private func onEngine(_ what: String, _ body: @escaping (ScriptEngine) -> Bool) {
        if demoJSON != nil { toast = "Demo: \(what)"; return }
        engine.queue.async {
            guard self.engine.isReady else { DispatchQueue.main.async { self.toast = "Navigation is not running" }; return }
            let native = body(self.engine)
            navLog("confirm: \(what)\(native ? "" : " (older script: fallback)")")
            DispatchQueue.main.async { self.polledAt = .distantPast; self.poll(force: true) }
        }
    }

    func choose(_ c: DestCandidate) {
        if demoJSON != nil { demoSelect(c.id); return }
        let req = info?.reqId ?? ""
        let fix = riderFix(), sim = simulate
        onEngine("choose \(c.id)") { e in
            if e.callIfPresent("chooseCandidate", [req, c.id]) != nil { return true }
            if let la = c.lat, let lo = c.lon { e.navigateToPlace(c.name, placeLat: la, placeLon: lo, lat: fix.lat, lon: fix.lon, simulate: sim) }
            return false
        }
    }

    func chooseEntrance(_ id: String) {
        let req = info?.reqId ?? ""
        let ent = info?.arrival?.entrances.first { $0.id == id }
        onEngine("entrance \(id)") { e in
            if e.callIfPresent("chooseEntrance", [req, id]) != nil { return true }
            if let la = ent?.lat, let lo = ent?.lon, e.callIfPresent("setArrival", [req, la, lo]) != nil { return true }
            DispatchQueue.main.async { self.toast = "Choosing an entrance needs a newer navigation script" }
            return false
        }
    }

    /// Long press on the map, or "Set pin here" in move-pin mode.
    func pinDropped(lat: Double, lon: Double) {
        pendingPin = PlacePoint(lat: lat, lon: lon)
        if demoJSON != nil { toast = String(format: "Demo: pin %.5f, %.5f", lat, lon); return }
        let req = info?.reqId ?? ""
        let name = info?.displayName ?? "Pin"
        let fix = riderFix(), sim = simulate
        onEngine("pin \(lat),\(lon)") { e in
            if e.callIfPresent("setManualPin", [req, lat, lon]) != nil { return true }
            // Older script: route to the pin (the route choice still waits for Start).
            e.navigateToPlace(name, placeLat: lat, placeLon: lon, lat: fix.lat, lon: fix.lon, simulate: sim)
            return false
        }
        toast = "Pin set: the route now ends there"
    }

    /// Use an alternative source's position (a disagreeing marker) as the destination.
    func useAlternative(_ a: DestAlternative) {
        guard let la = a.lat, let lo = a.lon else { return }
        pinDropped(lat: la, lon: lo)
    }

    func tapped(_ hit: ConfirmFrame.Hit) {
        switch hit.k {
        // [lifecycle wave 3, review #9] The selected pin is a hit too: tapping it must not re-choose (that would demote
        // a confirmed destination and drop the chosen entrance).
        case "cand": if hit.id != info?.selected, let c = info?.candidates.first(where: { $0.id == hit.id }) { choose(c) }
        case "ent": chooseEntrance(hit.id)
        case "alt":
            if let s = info?.selectedCandidate, let i = Int(hit.id), i >= 0, i < s.alternatives.count {
                tappedAlternative = s.alternatives[i]
            }
        default: break
        }
    }
    /// The disagreeing source the rider tapped on the map (the screen explains it and offers to use it).
    @Published var tappedAlternative: DestAlternative?

    /// Start navigation: the rider checked the destination.
    func confirm() {
        let req = info?.reqId ?? ""
        let fix = riderFix()
        onEngine("confirm") { e in
            if e.callIfPresent("confirmDestination", [req, fix.lat, fix.lon]) != nil { return true }
            _ = e.command("start")
            return false
        }
    }

    func cancel() {
        let req = info?.reqId ?? ""
        onEngine("cancel") { e in
            if e.callIfPresent("cancelDestination", [req]) != nil { return true }
            _ = e.command("stop")
            return false
        }
        if demoJSON == nil { pendingPin = nil }
    }

    /// Search the same request again (network back, GPS back): a new request through the durable queue
    /// (NativeNavSession.enqueueRequest, which hands it to submitRequest or the older flow).
    func retry() {
        guard let raw = info?.query?.raw, !raw.isEmpty else { return }
        if demoJSON != nil { toast = "Demo: retry"; return }
        NativeNavSession.shared.enqueueRequest(raw, source: raw.contains("http") || raw.contains("\n") ? .share : .typed)
        toast = "Searching again…"
    }

    /// The destination is confirmed and its route choice is on the dash: start it now (same as Go on the bike).
    func startRoute() {
        onEngine("start route") { e in _ = e.command("start"); return true }
    }

    // MARK: DEBUG demo (`-WaypointDemoConfirm [conflict|branches|sources|area|verified|error|notfound]`, CI screenshots)

    #if DEBUG
    /// Shows the confirmation screen with a sample destination (no ride, no network). True when started.
    func startDemoIfRequested() -> Bool {
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-WaypointDemoConfirm") else { return false }
        let which = i + 1 < args.count && !args[i + 1].hasPrefix("-") ? args[i + 1] : "conflict"
        let json = DemoDestinations.json(which)
        demoJSON = json
        ScriptEngine.confirmDemoJSON = json
        homeVisible = true
        let e = engine
        e.queue.async {
            if !e.isReady { e.load(fetch: false) } else { e.setConfirmDemo(json) }
            let ready = e.isReady, map = e.has("confirmFrame")
            DispatchQueue.main.async {
                self.scriptReady = ready; self.hasConfirmMap = map; self.hasContractAPI = true
                self.lastJSON = ""; self.apply(json: json)
            }
        }
        navLog("confirm demo: \(which)")
        return true
    }
    #endif

    private func demoSelect(_ id: String) {
        guard var json = demoJSON, let d = json.data(using: .utf8),
              var o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any] else { return }
        o["selected"] = id
        o["state"] = "needs_confirmation"
        if let nd = try? JSONSerialization.data(withJSONObject: o), let s = String(data: nd, encoding: .utf8) { json = s }
        demoJSON = json
        ScriptEngine.confirmDemoJSON = json
        engine.queue.async { self.engine.setConfirmDemo(json) }
        apply(json: json)
    }
}
