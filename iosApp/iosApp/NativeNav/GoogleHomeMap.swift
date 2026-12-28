import SwiftUI
import GoogleMaps
import Combine
import Network
import QuartzCore

/// Which phone map the home screen shows: Google's own map (default) when the rider chose it, entered a Google key
/// (Settings, shared with Google routing) and has a connection; otherwise Waypoint's map (HomeMap: MapLibre, then
/// our own offline map). Approved by the owner 2026-12-28 (docs/HANDOFF.md).
final class PhoneMapChoice: ObservableObject {
    static let shared = PhoneMapChoice()
    static let choiceKey = "nativenav.phoneMap"      // "google" | "ours"
    static let googleKeyKey = "nativenav.script.googleKey"

    @Published private(set) var useGoogle = false
    /// Which map the phone shows and why, for Settings (a rider could not tell why Google's map was not shown).
    @Published private(set) var reason = ""
    private var online = true
    private let monitor = NWPathMonitor()
    private var providedKey: String?
    private var bag = Set<AnyCancellable>()

    private init() {
        monitor.pathUpdateHandler = { [weak self] path in
            DispatchQueue.main.async { self?.online = path.status == .satisfied; self?.update() }
        }
        monitor.start(queue: DispatchQueue(label: "waypoint.phonemap.net"))
        NotificationCenter.default.publisher(for: UserDefaults.didChangeNotification)
            .receive(on: RunLoop.main).sink { [weak self] _ in self?.update() }.store(in: &bag)
        update()
    }

    private func update() {
        let d = UserDefaults.standard
        let wantsGoogle = (d.string(forKey: Self.choiceKey) ?? "google") == "google"
        let key = (d.string(forKey: Self.googleKeyKey) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        var ok = wantsGoogle && !key.isEmpty && online
        if ok {
            // The SDK takes one key per app run: a changed key needs a restart (Waypoint's map until then).
            if providedKey == nil { _ = GMSServices.provideAPIKey(key); providedKey = key }
            if providedKey != key { ok = false }
        }
        let why: String
        if ok { why = "Showing Google's map" }
        else if !wantsGoogle { why = "Showing Waypoint's map: Waypoint is chosen above" }
        else if key.isEmpty { why = "Showing Waypoint's map: no Google key (enter it under Google routing)" }
        else if !online { why = "Showing Waypoint's map: no internet connection" }
        else { why = "Showing Waypoint's map: the key changed, close and reopen Waypoint to use it" }
        if why != reason { reason = why }
        if ok != useGoogle {
            navLog("phone map: \(ok ? "Google" : "Waypoint") (choice \(wantsGoogle ? "Google" : "Waypoint"), key \(key.isEmpty ? "none" : "set"), \(online ? "online" : "offline"))")
            useGoogle = ok
        }
    }
}

/// The map calls the rest of the app makes; they go to whichever map is on screen.
enum PhoneMap {
    static var googleActive: Bool { PhoneMapChoice.shared.useGoogle }
    /// Waypoint's own offline map is showing (MapLibre had no tiles).
    static var ownMapShown: Bool { !googleActive && HomeMap.shared.failed }
    static func setSheetHeight(_ h: CGFloat) { HomeMap.shared.setSheetHeight(h); GoogleHomeMap.shared.setSheetHeight(h) }
    static func setOnGesture(_ f: @escaping () -> Void) { HomeMap.shared.onGesture = f; GoogleHomeMap.shared.onGesture = f }
    static func poll() {
        if googleActive { HomeMap.shared.stopLive(); GoogleHomeMap.shared.poll() }
        else { GoogleHomeMap.shared.stopLive(); HomeMap.shared.poll() }
    }
    static func retryIfFailed() { if !googleActive { HomeMap.shared.retryIfFailed() } }
    static func centerOnMe() { googleActive ? GoogleHomeMap.shared.centerOnMe() : HomeMap.shared.centerOnMe() }
    static func showRoute() { googleActive ? GoogleHomeMap.shared.showRoute() : HomeMap.shared.showRoute() }
    static func flash(spot: String) { googleActive ? GoogleHomeMap.shared.flash(spot: spot) : HomeMap.shared.flash(spot: spot) }
    static func glide(_ s: Double) { googleActive ? GoogleHomeMap.shared.glide(s) : HomeMap.shared.glide(s) }
    static func setNavPitch(_ p: CGFloat) { googleActive ? GoogleHomeMap.shared.setNavPitch(p) : HomeMap.shared.setNavPitch(p) }
    static func pinPointCoordinate() -> CLLocationCoordinate2D? {
        googleActive ? GoogleHomeMap.shared.pinPointCoordinate() : HomeMap.shared.pinPointCoordinate()
    }
}

/// The home screen on Google's map (Maps SDK for iOS): the same overlays and navigation camera as HomeMap.
/// Google zoom levels are MapLibre's + 1 (256-point tiles instead of 512).
final class GoogleHomeMap: NSObject, GMSMapViewDelegate, UIGestureRecognizerDelegate {
    static let shared = GoogleHomeMap()

    private(set) weak var map: GMSMapView?
    var onTouch: () -> Void = {}
    var onGesture: () -> Void = {}
    private var model: HomeModel { HomeModel.shared }
    private var dark = false
    private var centeredOnUser = false
    private var lastLongPress = Date.distantPast
    private var bag = Set<AnyCancellable>()
    // route overlay
    private var overlayVersion = -1
    private var routes: [[CLLocationCoordinate2D]] = []
    private var sel = 0
    /// Google traffic of the chosen route: [from, to, level] point indices (mapOverlay "traffic").
    private var traffic: [[Int]] = []
    private var choice = false
    private var lastRouteKey = ""
    private var doneKey = ""
    private var doneAt: CFTimeInterval = 0
    private var streetKey = ""
    private var destKey = ""
    private var routeLines: [GMSPolyline] = []
    private var selLine: GMSPolyline?
    private var doneLine: GMSPolyline?
    private var bubbles: [GMSMarker] = []
    private var resultMarkers: [GMSMarker] = []
    private var savedMarkers: [GMSMarker] = []
    private var savedNamed = false
    private var streetMarker: GMSMarker?
    private var destMarkers: [GMSMarker] = []
    private var placeMarker: GMSMarker?
    private var placeCoord: CLLocationCoordinate2D?
    private var flashMarker: GMSMarker?
    private var sheetHeight: CGFloat = 250
    // navigation camera
    private var link: CADisplayLink?
    private var navArrow: GMSMarker?
    private var navFrom: (lat: Double, lon: Double, hd: Double, t: CFTimeInterval)?
    private var navTo: (lat: Double, lon: Double, hd: Double, t: CFTimeInterval)?
    private var navBusyUntil: CFTimeInterval = 0
    private var navPitch: Double = 0
    private var navZoom: Float = 18
    private var navAdjusting = false
    private var navResumeGlide = false
    private var wasNav = false
    private var liveTimer: Timer?

    // MARK: setup

    func makeView(dark: Bool) -> GMSMapView {
        let start: CLLocationCoordinate2D, zoom: Float
        if let f = NativeNavSession.savedFix() { start = f.coordinate; zoom = 16 }
        else if let h = HomeModel.coordinate(NativeNavSession.shared.home) { start = h; zoom = 16 }
        else { start = CLLocationCoordinate2D(latitude: 14.6518, longitude: 121.0493); zoom = 15 }
        let o = GMSMapViewOptions()
        o.camera = GMSCameraPosition(target: start, zoom: zoom)
        o.frame = .zero
        let m = GMSMapView(options: o)
        m.delegate = self
        m.isMyLocationEnabled = true
        m.settings.myLocationButton = false
        m.settings.compassButton = false
        m.settings.rotateGestures = true
        m.settings.tiltGestures = true
        m.settings.indoorPicker = false
        m.isIndoorEnabled = false
        m.preferredFrameRate = .maximum
        // Navigation camera: which gesture started (drag / rotate frees the map, pinch / two-finger tilt keep following).
        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(onAdjust(_:)))
        let tilt = UIPanGestureRecognizer(target: self, action: #selector(onAdjust(_:))); tilt.minimumNumberOfTouches = 2
        let drag = UIPanGestureRecognizer(target: self, action: #selector(onFree(_:))); drag.maximumNumberOfTouches = 1
        let rotate = UIRotationGestureRecognizer(target: self, action: #selector(onFree(_:)))
        for g in [pinch, tilt, drag, rotate] as [UIGestureRecognizer] { g.delegate = self; g.cancelsTouchesInView = false; m.addGestureRecognizer(g) }
        map = m
        overlayVersion = -1; destKey = ""; doneKey = ""; streetKey = ""
        routeLines = []; selLine = nil; doneLine = nil; bubbles = []; resultMarkers = []; savedMarkers = []
        streetMarker = nil; destMarkers = []; placeMarker = nil; placeCoord = nil; flashMarker = nil; navArrow = nil; wasNav = false
        self.dark = !dark
        setDark(dark)
        bind()
        startLink()
        DispatchQueue.main.async { self.drawResults(); self.drawSaved(); self.poll() }
        return m
    }

    private func bind() {
        bag.removeAll()
        model.$resultsRevision.receive(on: RunLoop.main).sink { [weak self] _ in
            DispatchQueue.main.async { self?.drawResults() }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) { self?.fitResults() }
        }.store(in: &bag)
        model.$resultSel.receive(on: RunLoop.main).sink { [weak self] i in DispatchQueue.main.async { self?.drawResults(); if let i = i { self?.focusResult(i) } } }.store(in: &bag)
        model.$place.receive(on: RunLoop.main).sink { [weak self] p in DispatchQueue.main.async { self?.showPlace(p) } }.store(in: &bag)
        model.$saved.receive(on: RunLoop.main).sink { [weak self] _ in DispatchQueue.main.async { self?.drawSaved() } }.store(in: &bag)
        NativeNavSession.shared.$home.receive(on: RunLoop.main).sink { [weak self] _ in DispatchQueue.main.async { self?.drawSaved() } }.store(in: &bag)
        NativeNavSession.shared.$work.receive(on: RunLoop.main).sink { [weak self] _ in DispatchQueue.main.async { self?.drawSaved() } }.store(in: &bag)
    }

    func setDark(_ d: Bool) {
        guard let m = map, d != dark else { return }
        dark = d
        m.mapStyle = d ? (try? GMSMapStyle(jsonString: Self.nightStyle)) : nil
        overlayVersion = -1; streetKey = ""
        drawSaved(); drawResults()
    }

    func setSheetHeight(_ h: CGFloat) { sheetHeight = h }

    // MARK: polling (same as HomeMap)

    func poll() {
        guard let m = map else { stopLive(); return }
        if !centeredOnUser, let c = m.myLocation?.coordinate {
            centeredOnUser = true
            if DestinationController.shared.info == nil && model.panel == .home && !model.navMode { m.moveCamera(GMSCameraUpdate.setTarget(c, zoom: 16)) }
        }
        let e = ScriptEngine.shared
        e.queue.async {
            guard e.isReady else { return }
            let s = e.mapOverlay
            DispatchQueue.main.async { self.applyOverlay(s) }
        }
        updateDestination()
        let wantLive = model.routeActive || model.navMode
        if wantLive && liveTimer == nil {
            liveTimer = Timer.scheduledTimer(withTimeInterval: 0.1, repeats: true) { [weak self] _ in self?.pollLive() }
        } else if !wantLive, let t = liveTimer { t.invalidate(); liveTimer = nil; pollLive() }
    }

    func stopLive() { liveTimer?.invalidate(); liveTimer = nil }

    private func pollLive() {
        let e = ScriptEngine.shared
        e.queue.async {
            guard e.isReady else { return }
            let s = e.navInfo
            DispatchQueue.main.async { self.applyLive(s) }
        }
    }

    private func applyOverlay(_ s: String) {
        guard map != nil, let d = s.data(using: .utf8), let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any],
              let v = o["v"] as? Int else { return }
        let infos = (o["info"] as? [[String: Any]] ?? []).map { HomeModel.RouteInfo(min: $0["min"] as? Int ?? 0, km: $0["km"] as? Double ?? 0) }
        let raw = o["routes"] as? [[[Double]]] ?? []
        let rs = raw.map { r in r.compactMap { $0.count >= 2 ? CLLocationCoordinate2D(latitude: $0[0], longitude: $0[1]) : nil } }
        let active = rs.contains { $0.count >= 2 }
        model.overlayUpdated(active: active, choice: o["choice"] as? Bool ?? false, sel: o["sel"] as? Int ?? 0, infos: infos, version: v,
                             options: o["opts"] as? Bool ?? true)
        guard v != overlayVersion else { return }
        overlayVersion = v
        routes = rs; sel = o["sel"] as? Int ?? 0; choice = o["choice"] as? Bool ?? false
        traffic = o["traffic"] as? [[Int]] ?? []
        doneKey = ""
        drawRoutes()
        let key = rs.map { "\($0.count)" }.joined(separator: ",")
        if active && key != lastRouteKey && !model.navMode {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { self.updateDestination(); self.showRoute() }
        }
        lastRouteKey = key
    }

    private func applyLive(_ s: String) {
        guard map != nil else { return }
        model.liveUpdated(s)
        let nav = model.navMode
        if nav && !wasNav { enterNav() } else if !nav && wasNav { leaveNav() }
        wasNav = nav
        guard nav, let l = model.live else { return }
        let hd = l.heading >= 0 ? l.heading : (navTo?.hd ?? (map?.camera.bearing ?? 0))
        let now = CACurrentMediaTime()
        if navTo == nil || abs(l.lat - navTo!.lat) > 1e-7 || abs(l.lon - navTo!.lon) > 1e-7 || abs(hd - navTo!.hd) > 0.5 {
            if let p = pose(now) { navFrom = (p.lat, p.lon, p.hd, now - 0.1) } else { navFrom = nil }
            navTo = (l.lat, l.lon, hd, now)
        }
        updateDone(l)
        updateStreetBubble(l)
    }

    // MARK: routes, bubbles, ridden part

    private func path(_ cs: [CLLocationCoordinate2D]) -> GMSPath {
        let p = GMSMutablePath()
        for c in cs { p.add(c) }
        return p
    }
    private func line(_ cs: [CLLocationCoordinate2D], _ color: UIColor, _ w: CGFloat, z: Int32, tag: Int? = nil) -> GMSPolyline {
        let l = GMSPolyline(path: path(cs))
        l.strokeColor = color; l.strokeWidth = w; l.zIndex = z
        if let t = tag { l.isTappable = true; l.userData = t }
        l.map = map
        return l
    }

    private func drawRoutes() {
        for l in routeLines { l.map = nil }
        routeLines = []; selLine = nil
        doneLine?.map = nil; doneLine = nil
        for b in bubbles { b.map = nil }
        bubbles = []
        let all = routes.enumerated().filter { $0.element.count >= 2 }
        for (i, r) in all where i != sel {
            routeLines.append(line(r, dark ? UIColor(hex: 0x2B4A9A) : UIColor(hex: 0x5F8FD9), 9, z: 1, tag: i))
            routeLines.append(line(r, dark ? UIColor(hex: 0x9FB8F2) : UIColor(hex: 0xA8C7FA), 6, z: 2, tag: i))
        }
        if let r = all.first(where: { $0.offset == sel })?.element {
            routeLines.append(line(r, dark ? UIColor(hex: 0x0D3390) : UIColor(hex: 0x0B57D0), 9, z: 3))
            let s = line(r, dark ? UIColor(hex: 0x4F8CFF) : UIColor(hex: 0x1A73E8), 6, z: 4)
            routeLines.append(s); selLine = s
            // Google traffic: orange slow, red jammed (under the ridden part)
            for t in traffic where t.count == 3 && t[0] >= 0 && t[1] < r.count && t[1] > t[0] {
                routeLines.append(line(Array(r[t[0]...t[1]]), t[2] == 2 ? HomeMap.trafficJam : HomeMap.trafficSlow, 6, z: 5))
            }
        }
        guard choice && all.count > 1 else { return }
        for (i, r) in all {
            let others = all.filter { $0.offset != i }.map { $0.element }
            var best = r[r.count / 2], bestD = -1.0
            var k = Int(Double(r.count) * 0.15)
            while k < Int(Double(r.count) * 0.85) {
                let p = r[k]; var d = Double.infinity
                for x in others { var j = 0; while j < x.count { let dd = pow(x[j].latitude - p.latitude, 2) + pow(x[j].longitude - p.longitude, 2); if dd < d { d = dd }; j += max(1, x.count / 120) } }
                if d > bestD { bestD = d; best = p }
                k += max(1, r.count / 60)
            }
            let info = i < model.routeInfos.count ? model.routeInfos[i] : HomeModel.RouteInfo(min: 0, km: 0)
            let img = HomeMap.bubble(HomeModel.fmtMin(info.min), selected: i == sel, dark: dark)
            let mk = GMSMarker(position: best)
            mk.icon = img
            mk.groundAnchor = CGPoint(x: 0.5, y: (img.size.height - 3) / img.size.height)
            mk.zIndex = i == sel ? 61 : 60
            mk.userData = ["bub", i] as [Any]
            mk.map = map
            bubbles.append(mk)
        }
    }

    /// The ridden part grey, the rest blue (at most once a second, not while the rider moves the map).
    private func updateDone(_ l: HomeModel.Live) {
        guard sel < routes.count, let selL = selLine else { return }
        let r = routes[sel]
        guard r.count >= 2, l.along > 0 else { if !doneKey.isEmpty { doneKey = ""; doneLine?.map = nil; doneLine = nil; selL.path = path(r) }; return }
        let now = CACurrentMediaTime()
        if !doneKey.isEmpty && (now - doneAt < 1.0 || !model.navFollow || navAdjusting) { return }
        var seg: [Double] = [], total = 0.0
        for i in 1..<r.count { let d = HomeModel.haversine(r[i - 1].latitude, r[i - 1].longitude, r[i].latitude, r[i].longitude) * 1000; seg.append(d); total += d }
        let want = Double(l.along) * (l.routeLen > 0 ? total / Double(l.routeLen) : 1)
        var acc = 0.0, i = 0
        while i < seg.count && acc + seg[i] < want { acc += seg[i]; i += 1 }
        let f = i < seg.count && seg[i] > 0 ? (want - acc) / seg[i] : 1
        let a = r[i], b = r[min(i + 1, r.count - 1)]
        let cut = CLLocationCoordinate2D(latitude: a.latitude + (b.latitude - a.latitude) * f, longitude: a.longitude + (b.longitude - a.longitude) * f)
        let key = "\(i):" + String(format: "%.2f", f)
        guard key != doneKey else { return }
        doneKey = key; doneAt = now
        let donePath = path(Array(r[0...i]) + [cut])
        if let d = doneLine { d.path = donePath } else { doneLine = line([], dark ? UIColor(hex: 0x5D7591) : UIColor(hex: 0xA9B8D0), 7, z: 6); doneLine?.path = donePath }
        selL.path = path([cut] + Array(r[min(i + 1, r.count - 1)...]))
    }

    private func updateStreetBubble(_ l: HomeModel.Live) {
        let straight = l.turnType == "CONTINUE" || l.turnType == "DEPART"
        guard let la = l.turnLat, let lo = l.turnLon, !l.street.isEmpty, !straight, !l.arrived else {
            if !streetKey.isEmpty { streetKey = ""; streetMarker?.map = nil; streetMarker = nil }
            return
        }
        let key = "\(l.street)|\(l.turnType)|\(la)|\(lo)"
        guard key != streetKey else { return }
        streetKey = key
        streetMarker?.map = nil
        let img = HomeMap.streetBubble(l.street, symbol: HomeModel.turnSymbol(l.turnType))
        let mk = GMSMarker(position: CLLocationCoordinate2D(latitude: la, longitude: lo))
        mk.icon = img
        mk.groundAnchor = CGPoint(x: 21 / img.size.width, y: (img.size.height - 2) / img.size.height)
        mk.zIndex = 90
        mk.map = map
        streetMarker = mk
    }

    private func updateDestination() {
        guard let m = map else { return }
        let info = DestinationController.shared.info
        var pts: [(String, Double, Double)] = []
        if HomeTripCard.visible(info, model) {
            if let c = info?.selectedCandidate, let la = c.lat, let lo = c.lon { pts.append((c.title, la, lo)) }
            else { for c in info?.candidates ?? [] { if let la = c.lat, let lo = c.lon { pts.append((c.title, la, lo)) } } }
        }
        let key = pts.map { "\($0.0)|\($0.1)|\($0.2)" }.joined(separator: ";")
        guard key != destKey else { return }
        destKey = key
        for d in destMarkers { d.map = nil }
        destMarkers = pts.map { p in
            let mk = GMSMarker(position: CLLocationCoordinate2D(latitude: p.1, longitude: p.2))   // Google's red pin
            mk.zIndex = 80; mk.map = m
            return mk
        }
    }

    func showRoute() {
        var cs = sel < routes.count ? routes[sel] : []
        cs += destMarkers.map { $0.position }
        if let u = model.riderCoord { cs.append(u) }
        fit(cs, maxZoom: 17)
    }

    private func fit(_ cs: [CLLocationCoordinate2D], maxZoom: Float) {
        guard let m = map, let f = cs.first else { return }
        if cs.count == 1 { centerAboveSheet(f, zoom: maxZoom); return }
        var b = GMSCoordinateBounds(coordinate: f, coordinate: f)
        for c in cs { b = b.includingCoordinate(c) }
        let pad = UIEdgeInsets(top: 140, left: 50, bottom: min(sheetHeight, 480) + 40, right: 50)
        guard let cam = m.camera(for: b, insets: pad) else { return }
        let target = GMSCameraPosition(target: cam.target, zoom: min(maxZoom, cam.zoom), bearing: 0, viewingAngle: 0)
        animate(target, 0.8)
    }

    private func animate(_ cam: GMSCameraPosition, _ seconds: Double) {
        guard let m = map else { return }
        CATransaction.begin()
        CATransaction.setValue(seconds, forKey: kCATransactionAnimationDuration)
        CATransaction.setAnimationTimingFunction(CAMediaTimingFunction(name: .easeInEaseOut))
        m.animate(to: cam)
        CATransaction.commit()
    }

    /// Centre a point in the visible part of the map (above the sheet).
    func centerAboveSheet(_ c: CLLocationCoordinate2D, zoom: Float? = nil) {
        guard let m = map, m.bounds.height > 0 else { return }
        let z = zoom ?? m.camera.zoom
        let targetY = (m.bounds.height - min(sheetHeight, 480)) / 2 + 40
        let shift = m.bounds.midY - targetY
        // at bearing 0: metres per point at the new zoom, the centre moves south by the shift
        let mpp = 40075016.686 * cos(c.latitude * .pi / 180) / (256 * pow(2, Double(z)))
        let center = CLLocationCoordinate2D(latitude: c.latitude - Double(shift) * mpp / 111_320, longitude: c.longitude)
        animate(GMSCameraPosition(target: center, zoom: z, bearing: 0, viewingAngle: 0), 0.5)
    }

    func centerOnMe() {
        guard let m = map, let c = model.riderCoord else { return }
        animate(GMSCameraPosition(target: c, zoom: max(m.camera.zoom, 16), bearing: 0, viewingAngle: 0), 0.6)
    }

    // MARK: search results / saved / place / flash

    private func drawResults() {
        for mk in resultMarkers { mk.map = nil }
        resultMarkers = []
        guard map != nil else { return }
        for r in model.results {
            let s = model.resultSel == r.id
            let pin = HomeMap.pin(HomeModel.symbol(for: r.category), selected: s)
            let haloColor = dark ? UIColor(red: 20 / 255, green: 40 / 255, blue: 62 / 255, alpha: 0.95) : UIColor(white: 1, alpha: 0.97)
            var texts = [Self.Label(text: r.name, font: UIFont.systemFont(ofSize: 13, weight: .bold),
                                    color: s ? (dark ? UIColor(hex: 0x7FB2FF) : UIColor(hex: 0x0F53FE)) : (dark ? .white : UIColor(hex: 0x202124)),
                                    halo: haloColor, dx: 13, dy: -15.6)]
            if !r.sub.isEmpty {
                texts.append(Self.Label(text: r.sub, font: UIFont.systemFont(ofSize: 11.5), color: dark ? UIColor(hex: 0xC9D3E0) : UIColor(hex: 0x5F6368),
                                        halo: haloColor, dx: 13.2, dy: 0.6))
            }
            let (img, anchor) = Self.labeled(pin, anchor: CGPoint(x: pin.size.width / 2, y: pin.size.height - 1.5), texts)
            let mk = GMSMarker(position: CLLocationCoordinate2D(latitude: r.lat, longitude: r.lon))
            mk.icon = img; mk.groundAnchor = anchor
            mk.zIndex = s ? 51 : 50
            mk.userData = ["res", r.id] as [Any]
            mk.map = map
            resultMarkers.append(mk)
        }
    }

    /// Saved places (heart), Home and Work; names from street level (Google zoom 15), like Google Maps.
    private func drawSaved() {
        for mk in savedMarkers { mk.map = nil }
        savedMarkers = []
        guard let m = map else { return }
        savedNamed = m.camera.zoom >= 15
        let haloColor = dark ? UIColor(red: 20 / 255, green: 40 / 255, blue: 62 / 255, alpha: 0.95) : UIColor(white: 1, alpha: 0.97)
        func add(_ c: CLLocationCoordinate2D?, _ symbol: String, _ color: UIColor, _ name: String, _ kind: String) {
            guard let c = c else { return }
            let icon = HomeMap.teardrop(symbol, color, scale: 1.15)
            let textColor = kind == "saved" ? (dark ? UIColor(hex: 0xFF8FB1) : UIColor(hex: 0xD81B60)) : (dark ? UIColor(hex: 0x8AB4F8) : UIColor(hex: 0x1A73E8))
            let texts = savedNamed ? [Self.Label(text: name, font: UIFont.systemFont(ofSize: 13, weight: .bold), color: textColor, halo: haloColor, dx: 18.9, dy: 0)] : []
            let (img, anchor) = Self.labeled(icon, anchor: CGPoint(x: icon.size.width / 2, y: icon.size.height / 2), texts)
            let mk = GMSMarker(position: c)
            mk.icon = img; mk.groundAnchor = anchor; mk.zIndex = 40
            mk.userData = ["saved", name, kind] as [Any]
            mk.map = m
            savedMarkers.append(mk)
        }
        let s = NativeNavSession.shared
        for p in model.saved { add(p.coordinate, "heart.fill", UIColor(hex: 0xE53A5B), p.name, "saved") }
        add(HomeModel.coordinate(s.home), "house.fill", UIColor(hex: 0x1A73E8), "Home", "home")
        add(HomeModel.coordinate(s.work), "briefcase.fill", UIColor(hex: 0x1A73E8), "Work", "work")
    }

    private func fitResults() {
        guard let first = model.results.first else { return }
        let near = model.results.filter { HomeModel.haversine(first.lat, first.lon, $0.lat, $0.lon) <= 3.0 }
        let cs = near.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lon) }
        if cs.count == 1 { centerAboveSheet(cs[0], zoom: 17); return }
        fit(cs, maxZoom: 17.5)
    }
    private func focusResult(_ i: Int) {
        guard let r = model.results.first(where: { $0.id == i }) else { return }
        centerAboveSheet(CLLocationCoordinate2D(latitude: r.lat, longitude: r.lon), zoom: max(map?.camera.zoom ?? 16, 16))
    }
    private func showPlace(_ p: HomeModel.Place?) {
        guard let m = map else { return }
        if let p = p, let c = placeCoord, c.latitude == p.lat, c.longitude == p.lon, placeMarker != nil { return }
        placeMarker?.map = nil; placeMarker = nil; placeCoord = nil
        guard let p = p else { return }
        let c = CLLocationCoordinate2D(latitude: p.lat, longitude: p.lon)
        let mk = GMSMarker(position: c); mk.zIndex = 85; mk.map = m
        placeMarker = mk; placeCoord = c
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { [weak self] in self?.centerAboveSheet(c) }
    }
    func flash(spot: String) {
        let parts = spot.split(separator: ",").compactMap { Double($0.trimmingCharacters(in: .whitespaces)) }
        guard parts.count == 2, let m = map else { return }
        flashMarker?.map = nil
        let c = CLLocationCoordinate2D(latitude: parts[0], longitude: parts[1])
        let mk = GMSMarker(position: c)
        mk.icon = GMSMarker.markerImage(with: UIColor(hex: 0x0F53FE)); mk.zIndex = 86; mk.map = m
        flashMarker = mk
        animate(GMSCameraPosition(target: c, zoom: max(m.camera.zoom, 17), bearing: m.camera.bearing, viewingAngle: m.camera.viewingAngle), 0.5)
        DispatchQueue.main.asyncAfter(deadline: .now() + 3.5) { [weak self] in if let f = self?.flashMarker, f === mk { f.map = nil; self?.flashMarker = nil } }
    }

    /// The map position under the "Choose on the map" pin (its tip is 60 points above the centre).
    func pinPointCoordinate() -> CLLocationCoordinate2D? {
        guard let m = map else { return nil }
        return m.projection.coordinate(for: CGPoint(x: m.bounds.midX, y: m.bounds.midY - 60))
    }

    // MARK: taps and gestures

    private var tapsAllowed: Bool { !model.navMode && model.mapPick == nil && Date().timeIntervalSince(lastLongPress) > 0.8 }

    func mapView(_ mapView: GMSMapView, didTap marker: GMSMarker) -> Bool {
        onTouch()
        guard tapsAllowed, let d = marker.userData as? [Any], let kind = d.first as? String else { return true }
        switch kind {
        case "res": if let i = d[1] as? Int { model.selectResult(i) }
        case "saved":
            let name = d[1] as? String ?? "", k = d[2] as? String ?? ""
            let c = marker.position
            let label = k == "home" ? model.homeLabel : k == "work" ? model.workLabel : (model.savedEntry(lat: c.latitude, lon: c.longitude)?.label ?? "")
            model.openPlace(lat: c.latitude, lon: c.longitude, name: name, category: k, address: label)
        case "bub": if choice, let i = d[1] as? Int { model.chooseRoute(i) }
        default: break
        }
        return true
    }
    func mapView(_ mapView: GMSMapView, didTap overlay: GMSOverlay) {
        onTouch()
        guard tapsAllowed, choice, let i = overlay.userData as? Int else { return }
        model.chooseRoute(i)
    }
    func mapView(_ mapView: GMSMapView, didTapPOIWithPlaceID placeID: String, name: String, location: CLLocationCoordinate2D) {
        onTouch()
        guard tapsAllowed else { return }
        model.openPlace(lat: location.latitude, lon: location.longitude, name: name.replacingOccurrences(of: "\n", with: " "), category: "")
    }
    func mapView(_ mapView: GMSMapView, didTapAt coordinate: CLLocationCoordinate2D) {
        onTouch()
        guard tapsAllowed else { return }
        if model.place != nil { model.closePlace() }
    }
    func mapView(_ mapView: GMSMapView, didLongPressAt coordinate: CLLocationCoordinate2D) {
        guard !model.navMode, model.mapPick == nil else { return }
        lastLongPress = Date()
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        model.openPlace(lat: coordinate.latitude, lon: coordinate.longitude, name: nil, category: "")
    }
    func mapView(_ mapView: GMSMapView, willMove gesture: Bool) {
        guard gesture else { return }
        onTouch()
        if !model.navMode { onGesture() }
    }
    func mapView(_ mapView: GMSMapView, idleAt position: GMSCameraPosition) {
        if (position.zoom >= 15) != savedNamed { drawSaved() }
        guard model.navMode, navAdjusting else { return }
        navPitch = min(60, max(0, position.viewingAngle))
        navZoom = min(20, max(14, position.zoom))
        navAdjusting = false; navResumeGlide = true
    }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith o: UIGestureRecognizer) -> Bool { true }

    /// Pinch / two-finger tilt during a trip: keep following with the rider's new zoom and tilt.
    @objc private func onAdjust(_ g: UIGestureRecognizer) {
        guard g.state == .began, model.navMode, model.navFollow else { return }
        navAdjusting = true
    }
    /// Drag / rotate during a trip: the map is free (Re-centre brings the follow camera back).
    @objc private func onFree(_ g: UIGestureRecognizer) {
        guard g.state == .began, model.navMode else { return }
        if let p = g as? UIPanGestureRecognizer, p.numberOfTouches > 1 { return }
        navBusyUntil = 0; navAdjusting = false
        if model.navFollow { model.navFollow = false }
    }

    // MARK: navigation camera (smoothed every frame between the script's ~10 updates a second)

    private func startLink() {
        link?.invalidate()
        let l = CADisplayLink(target: self, selector: #selector(onFrame))
        l.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)
        l.add(to: .main, forMode: .common)
        l.isPaused = true
        link = l
    }
    private func pose(_ now: CFTimeInterval) -> (lat: Double, lon: Double, hd: Double)? {
        guard let to = navTo else { return nil }
        guard let from = navFrom else { return (to.lat, to.lon, to.hd) }
        let k = min(1, (now - to.t) / max(0.06, to.t - from.t))
        var dh = (to.hd - from.hd).truncatingRemainder(dividingBy: 360); if dh > 180 { dh -= 360 }; if dh < -180 { dh += 360 }
        return (from.lat + (to.lat - from.lat) * k, from.lon + (to.lon - from.lon) * k, from.hd + dh * k)
    }
    /// Heading-up, the arrow low on the screen (~72 % down); the rider's tilt and zoom are kept.
    private func navCamera(_ p: (lat: Double, lon: Double, hd: Double)) -> GMSCameraPosition {
        guard let m = map else { return GMSCameraPosition(latitude: p.lat, longitude: p.lon, zoom: navZoom) }
        var c = CLLocationCoordinate2D(latitude: p.lat, longitude: p.lon)
        let mpp = 40075016.686 * cos(p.lat * .pi / 180) / (256 * pow(2, Double(navZoom)))
        let below = Double(m.bounds.height) * 0.22
        let ahead = below * mpp / cos(navPitch * .pi / 180) * (navPitch > 1 ? 0.8 : 1)
        let h = p.hd * .pi / 180
        c.latitude += ahead * cos(h) / 111_320
        c.longitude += ahead * sin(h) / (111_320 * cos(p.lat * .pi / 180))
        return GMSCameraPosition(target: c, zoom: navZoom, bearing: p.hd, viewingAngle: navPitch)
    }
    func setNavPitch(_ p: CGFloat) { navPitch = min(60, max(0, Double(p))); glide(0.8) }
    @objc private func onFrame() {
        guard model.navMode, let m = map, let p = pose(CACurrentMediaTime()) else { return }
        let pos = CLLocationCoordinate2D(latitude: p.lat, longitude: p.lon)
        if navArrow == nil {
            let a = GMSMarker(position: pos)
            a.icon = HomeMap.arrowImage(); a.groundAnchor = CGPoint(x: 0.5, y: 0.5); a.isFlat = true; a.zIndex = 100
            a.map = m
            navArrow = a
        }
        navArrow?.position = pos
        navArrow?.rotation = p.hd
        guard model.navFollow, !navAdjusting, CACurrentMediaTime() > navBusyUntil else { return }
        if navResumeGlide { navResumeGlide = false; glide(0.35); return }
        m.camera = navCamera(p)
    }
    func glide(_ seconds: Double) {
        guard model.navMode, map != nil, let p = pose(CACurrentMediaTime()) else { return }
        model.navFollow = true
        navBusyUntil = CACurrentMediaTime() + seconds + 0.05
        animate(navCamera(p), seconds)
    }
    private func enterNav() {
        guard let m = map else { return }
        link?.isPaused = false
        m.isMyLocationEnabled = false
        navPitch = 0; navZoom = 18; navAdjusting = false; navResumeGlide = false
        if let l = model.live { navTo = (l.lat, l.lon, l.heading >= 0 ? l.heading : 0, CACurrentMediaTime()); navFrom = nil }
        glide(1.4)
    }
    private func leaveNav() {
        link?.isPaused = true
        guard let m = map else { return }
        navFrom = nil; navTo = nil; navBusyUntil = 0
        navArrow?.map = nil; navArrow = nil
        streetMarker?.map = nil; streetMarker = nil; doneLine?.map = nil; doneLine = nil; streetKey = ""; doneKey = ""
        m.isMyLocationEnabled = true
        if let c = model.riderCoord { animate(GMSCameraPosition(target: c, zoom: 16, bearing: 0, viewingAngle: 0), 0.9) }
        overlayVersion = -1
    }

    // MARK: marker images with names (Google markers have no text labels)

    struct Label { let text: String; let font: UIFont; let color: UIColor; let halo: UIColor; let dx: CGFloat; let dy: CGFloat }

    /// [icon] with text to its right; each label's left edge is [dx] from the anchor, its middle [dy] below it.
    /// Returns the image and the anchor as a fraction of the image (GMSMarker.groundAnchor).
    static func labeled(_ icon: UIImage, anchor a: CGPoint, _ labels: [Label]) -> (UIImage, CGPoint) {
        guard !labels.isEmpty else { return (icon, CGPoint(x: a.x / icon.size.width, y: a.y / icon.size.height)) }
        let maxW: CGFloat = 120, halo: CGFloat = 2.2
        let sizes = labels.map { l -> CGSize in
            let r = (l.text as NSString).boundingRect(with: CGSize(width: maxW, height: 60), options: [.usesLineFragmentOrigin],
                                                      attributes: [.font: l.font], context: nil)
            return CGSize(width: ceil(r.width), height: ceil(r.height))
        }
        // bounds in anchor coordinates
        var minX = -a.x, minY = -a.y, maxX = icon.size.width - a.x, maxY = icon.size.height - a.y
        for (l, s) in zip(labels, sizes) {
            minX = min(minX, l.dx - halo); maxX = max(maxX, l.dx + s.width + halo)
            minY = min(minY, l.dy - s.height / 2 - halo); maxY = max(maxY, l.dy + s.height / 2 + halo)
        }
        let size = CGSize(width: maxX - minX, height: maxY - minY)
        let origin = CGPoint(x: -minX, y: -minY)      // the anchor inside the image
        let img = UIGraphicsImageRenderer(size: size).image { _ in
            icon.draw(at: CGPoint(x: origin.x - a.x, y: origin.y - a.y))
            for (l, s) in zip(labels, sizes) {
                let rect = CGRect(x: origin.x + l.dx, y: origin.y + l.dy - s.height / 2, width: s.width, height: s.height)
                let stroke: [NSAttributedString.Key: Any] = [.font: l.font, .strokeColor: l.halo, .strokeWidth: halo * 2 / l.font.pointSize * 100]
                (l.text as NSString).draw(with: rect, options: [.usesLineFragmentOrigin], attributes: stroke, context: nil)
                (l.text as NSString).draw(with: rect, options: [.usesLineFragmentOrigin], attributes: [.font: l.font, .foregroundColor: l.color], context: nil)
            }
        }
        return (img, CGPoint(x: origin.x / size.width, y: origin.y / size.height))
    }

    /// Google's standard night style (Maps Platform styling sample).
    static let nightStyle = """
    [{"elementType":"geometry","stylers":[{"color":"#242f3e"}]},{"elementType":"labels.text.fill","stylers":[{"color":"#746855"}]},\
    {"elementType":"labels.text.stroke","stylers":[{"color":"#242f3e"}]},\
    {"featureType":"administrative.locality","elementType":"labels.text.fill","stylers":[{"color":"#d59563"}]},\
    {"featureType":"poi","elementType":"labels.text.fill","stylers":[{"color":"#d59563"}]},\
    {"featureType":"poi.park","elementType":"geometry","stylers":[{"color":"#263c3f"}]},\
    {"featureType":"poi.park","elementType":"labels.text.fill","stylers":[{"color":"#6b9a76"}]},\
    {"featureType":"road","elementType":"geometry","stylers":[{"color":"#38414e"}]},\
    {"featureType":"road","elementType":"geometry.stroke","stylers":[{"color":"#212a37"}]},\
    {"featureType":"road","elementType":"labels.text.fill","stylers":[{"color":"#9ca5b3"}]},\
    {"featureType":"road.highway","elementType":"geometry","stylers":[{"color":"#746855"}]},\
    {"featureType":"road.highway","elementType":"geometry.stroke","stylers":[{"color":"#1f2835"}]},\
    {"featureType":"road.highway","elementType":"labels.text.fill","stylers":[{"color":"#f3d19c"}]},\
    {"featureType":"transit","elementType":"geometry","stylers":[{"color":"#2f3948"}]},\
    {"featureType":"transit.station","elementType":"labels.text.fill","stylers":[{"color":"#d59563"}]},\
    {"featureType":"water","elementType":"geometry","stylers":[{"color":"#17263c"}]},\
    {"featureType":"water","elementType":"labels.text.fill","stylers":[{"color":"#515c6d"}]},\
    {"featureType":"water","elementType":"labels.text.stroke","stylers":[{"color":"#17263c"}]}]
    """
}

struct GoogleMapView: UIViewRepresentable {
    var dark: Bool
    var onTouch: () -> Void
    func makeUIView(context: Context) -> GMSMapView { GoogleHomeMap.shared.makeView(dark: dark) }
    func updateUIView(_ v: GMSMapView, context: Context) {
        GoogleHomeMap.shared.onTouch = onTouch
        GoogleHomeMap.shared.setDark(dark)
    }
}
