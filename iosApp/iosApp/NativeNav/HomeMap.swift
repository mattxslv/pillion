import SwiftUI
import MapLibre
import Combine
import QuartzCore

/// The home screen's map: MapLibre Native (BSD-2) with our OpenFreeMap-based styles (`phonejs/map-style-day|night.json`,
/// downloaded from GitHub like navcore.js; OpenFreeMap "liberty" as a fallback). Port of the map side of the
/// browser design copy `phonejs/home.html`: search-result pins with names, route choice with time bubbles,
/// routes under the map labels, the ridden part grey, the street bubble at the next turn, the navigation arrow
/// and follow camera (3-D heading-up / 2-D north-up, smoothed every frame), tap / long-press place cards and
/// "Choose on the map". Without tiles the home screen falls back to our own map ([failed]).
final class HomeMap: NSObject, ObservableObject, MLNMapViewDelegate, UIGestureRecognizerDelegate {
    static let shared = HomeMap()
    static let dayStyle = URL(string: ScriptEngine.defaultBase + "map-style2-day.json")!
    static let nightStyle = URL(string: ScriptEngine.defaultBase + "map-style2-night.json")!
    static let fallbackDay = URL(string: "https://tiles.openfreemap.org/styles/liberty")!
    static let fallbackNight = URL(string: "https://tiles.openfreemap.org/styles/dark")!

    @Published private(set) var failed = false
    private(set) weak var map: MLNMapView?
    var onTouch: () -> Void = {}
    /// The rider dragged / zoomed the map (the home screen lowers the sheet).
    var onGesture: () -> Void = {}
    private var placeCoord: CLLocationCoordinate2D?
    private var lastLongPress = Date.distantPast
    private var model: HomeModel { HomeModel.shared }
    private var dark = false
    private var usingFallback = false
    private var styleReady = false
    private var centeredOnUser = false
    private var bag = Set<AnyCancellable>()
    // route overlay
    private var overlayVersion = -1
    private(set) var routes: [[CLLocationCoordinate2D]] = []
    private var sel = 0
    /// Google traffic of the chosen route: [from, to, level] point indices (mapOverlay "traffic").
    private var traffic: [[Int]] = []
    private var choice = false
    private var lastRouteKey = ""
    private var doneKey = ""
    private var doneAt: CFTimeInterval = 0
    private var streetKey = ""
    private var destKey = ""
    // markers
    private var placeMarker: MLNPointAnnotation?
    private var flashMarker: MLNPointAnnotation?
    private var destMarkers: [MLNPointAnnotation] = []
    // sheet height (ornaments and fitting stay above it)
    private var sheetHeight: CGFloat = 250
    // navigation camera
    private var link: CADisplayLink?
    /// The navigation arrow: a view moved every frame (a style source updated 60 times a second re-laid out the
    /// map each frame, so dragging the map during a trip ran at about 40 fps).
    private var navArrow: NavArrowAnnotation?
    private var navFrom: (lat: Double, lon: Double, hd: Double, t: CFTimeInterval)?
    private var navTo: (lat: Double, lon: Double, hd: Double, t: CFTimeInterval)?
    private var navBusyUntil: CFTimeInterval = 0
    /// Navigation camera the rider adjusted: tilt (two-finger swipe) and zoom (pinch). Default flat 2-D.
    private(set) var navPitch: CGFloat = 0
    private var navZoom: Double = 17
    private var navAdjusting = false      // a tilt / zoom gesture is running (the follow camera waits)
    private var navResumeGlide = false    // after it: glide back onto the rider instead of jumping
    private var wasNav = false
    private var liveTimer: Timer?

    // MARK: setup

    func makeView(dark: Bool) -> MLNMapView {
        self.dark = dark
        let m = MLNMapView(frame: .zero, styleURL: dark ? Self.nightStyle : Self.dayStyle)
        m.delegate = self
        m.automaticallyAdjustsContentInset = false
        m.showsUserLocation = true
        m.showsUserHeadingIndicator = true  // blue cone: where the phone points
        m.isRotateEnabled = true            // two-finger rotate; the locate button turns it back to north-up
        m.isPitchEnabled = true             // two-finger swipe up / down tilts the map (3-D)
        m.compassView.isHidden = true
        m.logoView.isHidden = true
        m.attributionButton.isHidden = true      // credits stay in Settings > About
        if let f = NativeNavSession.savedFix() { m.setCenter(f.coordinate, zoomLevel: 15, animated: false) }
        else if let h = HomeModel.coordinate(NativeNavSession.shared.home) { m.setCenter(h, zoomLevel: 15, animated: false) }
        else { m.setCenter(CLLocationCoordinate2D(latitude: 14.6518, longitude: 121.0493), zoomLevel: 14, animated: false) }
        // our tap (after the map's own double tap) and long press
        let tap = UITapGestureRecognizer(target: self, action: #selector(onTap(_:)))
        for g in m.gestureRecognizers ?? [] { if let t = g as? UITapGestureRecognizer, t.numberOfTapsRequired == 2 { tap.require(toFail: t) } }
        tap.delegate = self
        m.addGestureRecognizer(tap)
        let long = UILongPressGestureRecognizer(target: self, action: #selector(onLongPress(_:)))
        long.minimumPressDuration = 0.55
        long.delegate = self
        m.addGestureRecognizer(long)
        // lifting the finger after a long press must not also count as a tap (it closed the new pin's card
        // unless the press lasted ~1.5 s, beyond the tap's own time limit)
        tap.require(toFail: long)
        map = m; styleReady = false; overlayVersion = -1; destKey = ""; doneKey = ""
        wasNav = false; navArrow = nil   // a new view (back from the Google map): enter the navigation view again
        bind()
        startLink()
        return m
    }

    private func bind() {
        bag.removeAll()
        model.$resultsRevision.receive(on: RunLoop.main).sink { [weak self] _ in
            DispatchQueue.main.async { self?.drawResults(fit: false) }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.45) { self?.fitResults() }   // after the sheet resized
        }.store(in: &bag)
        model.$resultSel.receive(on: RunLoop.main).sink { [weak self] i in DispatchQueue.main.async { self?.drawResults(fit: false); if let i = i { self?.focusResult(i) } } }.store(in: &bag)
        model.$place.receive(on: RunLoop.main).sink { [weak self] p in DispatchQueue.main.async { self?.showPlace(p) } }.store(in: &bag)
        // saved places, Home and Work on the map
        model.$saved.receive(on: RunLoop.main).sink { [weak self] _ in DispatchQueue.main.async { self?.drawSaved() } }.store(in: &bag)
        NativeNavSession.shared.$home.receive(on: RunLoop.main).sink { [weak self] _ in DispatchQueue.main.async { self?.drawSaved() } }.store(in: &bag)
        NativeNavSession.shared.$work.receive(on: RunLoop.main).sink { [weak self] _ in DispatchQueue.main.async { self?.drawSaved() } }.store(in: &bag)
    }

    func setDark(_ d: Bool) {
        guard let m = map, d != dark else { return }
        dark = d; styleReady = false; overlayVersion = -1; usingFallback = false
        m.styleURL = d ? Self.nightStyle : Self.dayStyle
    }

    /// The bottom sheet's height (map padding when fitting and centring).
    func setSheetHeight(_ h: CGFloat) {
        sheetHeight = h
    }

    func retryIfFailed() {
        guard failed, let m = map else { return }
        failed = false; styleReady = false; overlayVersion = -1; usingFallback = false
        m.styleURL = dark ? Self.nightStyle : Self.dayStyle
    }

    // MARK: polling (once a second from the home screen; 10x a second while a route is on)

    func poll() {
        guard map != nil else { return }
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

    /// Stop the 10 Hz live poll (the Google map is on screen instead).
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
        guard let d = s.data(using: .utf8), let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any],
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
        model.liveUpdated(s)
        let nav = model.navMode
        if nav && !wasNav { enterNav() } else if !nav && wasNav { leaveNav() }
        wasNav = nav
        guard nav, let l = model.live else { return }
        let hd = l.heading >= 0 ? l.heading : (navTo?.hd ?? (map?.direction ?? 0))
        let now = CACurrentMediaTime()
        if navTo == nil || abs(l.lat - navTo!.lat) > 1e-7 || abs(l.lon - navTo!.lon) > 1e-7 || abs(hd - navTo!.hd) > 0.5 {
            if let p = pose(now) { navFrom = (p.lat, p.lon, p.hd, now - 0.1) } else { navFrom = nil }
            navTo = (l.lat, l.lon, hd, now)
        }
        updateDone(l)
        updateStreetBubble(l)
    }

    // MARK: style + layers

    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        failed = false
        let firstLabel = style.layers.first { $0 is MLNSymbolStyleLayer }
        func src(_ id: String) -> MLNShapeSource { let s = MLNShapeSource(identifier: id, shape: nil, options: nil); style.addSource(s); return s }
        func line(_ id: String, _ s: MLNSource, _ color: UIColor, _ w: Double) {
            let l = MLNLineStyleLayer(identifier: id, source: s)
            l.lineColor = NSExpression(forConstantValue: color); l.lineWidth = NSExpression(forConstantValue: w)
            l.lineJoin = NSExpression(forConstantValue: "round"); l.lineCap = NSExpression(forConstantValue: "round")
            if let f = firstLabel { style.insertLayer(l, below: f) } else { style.addLayer(l) }   // routes under the map's labels
        }
        let alt = src("wp-alt"), selS = src("wp-sel"), trafficS = src("wp-traffic"), done = src("wp-done")
        line("wp-alt-casing", alt, dark ? UIColor(hex: 0x2B4A9A) : UIColor(hex: 0x3D3BCD), 9)   // light: Google Maps colours
        line("wp-alt", alt, dark ? UIColor(hex: 0x9FB8F2) : UIColor(hex: 0xBDC6FF), 6)
        line("wp-casing", selS, dark ? UIColor(hex: 0x0D3390) : UIColor(hex: 0x1F048F), 9)
        line("wp-sel", selS, dark ? UIColor(hex: 0x4F8CFF) : UIColor(hex: 0x3C11F6), 6)
        // Google traffic on the chosen route: orange slow, red jammed (under the ridden part)
        line("wp-traffic", trafficS, Self.trafficSlow, 6)
        (style.layer(withIdentifier: "wp-traffic") as? MLNLineStyleLayer)?.lineColor =
            NSExpression(format: "TERNARY(lv == 2, %@, %@)", Self.trafficJam, Self.trafficSlow)
        line("wp-done", done, dark ? UIColor(hex: 0x5D7591) : UIColor(hex: 0xA9B8D0), 7)
        // route-choice time bubbles
        let bub = MLNSymbolStyleLayer(identifier: "wp-bub", source: src("wp-bub"))
        bub.iconImageName = NSExpression(forKeyPath: "img"); bub.iconAnchor = NSExpression(forConstantValue: "bottom")
        bub.iconAllowsOverlap = NSExpression(forConstantValue: true)
        style.addLayer(bub)
        // saved places (heart), Home, Work: round badges with the name under them (below the search pins)
        for (n, sym, col) in [("wp-mk-saved", "heart.fill", UIColor(hex: 0xE53A5B)), ("wp-mk-home", "house.fill", UIColor(hex: 0x1A73E8)),
                              ("wp-mk-work", "briefcase.fill", UIColor(hex: 0x1A73E8))] {
            style.setImage(Self.teardrop(sym, col, scale: 1.15), forName: n)
        }
        let mk = MLNSymbolStyleLayer(identifier: "wp-saved", source: src("wp-saved"))
        mk.iconImageName = NSExpression(forKeyPath: "img")
        mk.iconAllowsOverlap = NSExpression(forConstantValue: true); mk.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        // names only from street level, like Google Maps (zoomed out: just the badges)
        mk.text = NSExpression(format: "mgl_step:from:stops:($zoomLevel, '', %@)", [14: NSExpression(forKeyPath: "name")])
        mk.textFontNames = NSExpression(forConstantValue: ["Noto Sans Bold"])
        mk.textFontSize = NSExpression(forConstantValue: 13)
        mk.textAnchor = NSExpression(forConstantValue: "left")
        mk.textOffset = NSExpression(forConstantValue: NSValue(cgVector: CGVector(dx: 1.45, dy: 0)))
        mk.textOptional = NSExpression(forConstantValue: true)
        mk.maximumTextWidth = NSExpression(forConstantValue: 9)
        mk.textColor = NSExpression(format: "TERNARY(kind == 'saved', %@, %@)", dark ? UIColor(hex: 0xFF8FB1) : UIColor(hex: 0xD81B60),
                                    dark ? UIColor(hex: 0x8AB4F8) : UIColor(hex: 0x1A73E8))
        mk.textHaloColor = NSExpression(forConstantValue: dark ? UIColor(red: 20 / 255, green: 40 / 255, blue: 62 / 255, alpha: 0.95) : UIColor(white: 1, alpha: 0.97))
        mk.textHaloWidth = NSExpression(forConstantValue: 2.0)
        style.addLayer(mk)
        // search-result pins + names
        let res = MLNSymbolStyleLayer(identifier: "wp-res", source: src("wp-res"))
        res.iconImageName = NSExpression(forKeyPath: "pin"); res.iconAnchor = NSExpression(forConstantValue: "bottom")
        res.iconAllowsOverlap = NSExpression(forConstantValue: true); res.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        res.text = NSExpression(forKeyPath: "name")
        res.textFontNames = NSExpression(forConstantValue: ["Noto Sans Bold"])
        res.textFontSize = NSExpression(forConstantValue: 13)
        res.textAnchor = NSExpression(forConstantValue: "left")
        res.textJustification = NSExpression(forConstantValue: "left")
        res.textOffset = NSExpression(forConstantValue: NSValue(cgVector: CGVector(dx: 1.0, dy: -1.2)))
        res.textOptional = NSExpression(forConstantValue: true)
        res.maximumTextWidth = NSExpression(forConstantValue: 9)
        res.textColor = NSExpression(format: "TERNARY(sel == 1, %@, %@)", dark ? UIColor(hex: 0x7FB2FF) : UIColor(hex: 0x0F53FE), dark ? UIColor.white : UIColor(hex: 0x202124))
        res.textHaloColor = NSExpression(forConstantValue: dark ? UIColor(red: 20 / 255, green: 40 / 255, blue: 62 / 255, alpha: 0.95) : UIColor(white: 1, alpha: 0.97))
        res.textHaloWidth = NSExpression(forConstantValue: 2.2)
        style.addLayer(res)
        let resSub = MLNSymbolStyleLayer(identifier: "wp-res-sub", source: style.source(withIdentifier: "wp-res")!)
        resSub.text = NSExpression(forKeyPath: "sub")
        resSub.textFontNames = NSExpression(forConstantValue: ["Noto Sans Regular"])
        resSub.textFontSize = NSExpression(forConstantValue: 11.5)
        resSub.textAnchor = NSExpression(forConstantValue: "left")
        resSub.textOffset = NSExpression(forConstantValue: NSValue(cgVector: CGVector(dx: 1.15, dy: 0.05)))
        resSub.textOptional = NSExpression(forConstantValue: true)
        resSub.textAllowsOverlap = NSExpression(forConstantValue: true)
        resSub.textColor = NSExpression(forConstantValue: dark ? UIColor(hex: 0xC9D3E0) : UIColor(hex: 0x5F6368))
        resSub.textHaloColor = res.textHaloColor
        resSub.textHaloWidth = NSExpression(forConstantValue: 2.0)
        style.addLayer(resSub)
        // street bubble at the next turn (pointer tip on the turn)
        let sb = MLNSymbolStyleLayer(identifier: "wp-street", source: src("wp-street"))
        sb.iconImageName = NSExpression(forKeyPath: "img"); sb.iconAnchor = NSExpression(forConstantValue: "bottom-left")
        sb.iconOffset = NSExpression(forConstantValue: NSValue(cgVector: CGVector(dx: -21, dy: 0)))
        sb.iconAllowsOverlap = NSExpression(forConstantValue: true)
        style.addLayer(sb)
        styleReady = true
        overlayVersion = -1; destKey = ""; doneKey = ""; streetKey = ""
        drawResults(fit: false)
        drawSaved()
        poll()
    }

    /// Place pins of our map style ("wp-poi-<group>", tools/mapstyle/make_style.py): drawn on demand.
    func mapView(_ mapView: MLNMapView, didFailToLoadImage imageName: String) -> UIImage? {
        guard imageName.hasPrefix("wp-poi-") else { return nil }
        let g = Self.poiGroups[String(imageName.dropFirst(7))] ?? Self.poiGroups["other"]!
        return Self.teardrop(g.symbol, UIColor(hex: g.color), scale: 1)
    }
    /// Same groups as make_style.py POI_GROUPS: SF Symbol + pin colour (Google-Maps-like).
    static let poiGroups: [String: (symbol: String, color: UInt32)] = [
        "food": ("fork.knife", 0xF57C00), "cafe": ("cup.and.saucer.fill", 0xF57C00), "shop": ("bag.fill", 0x4A7BE8),
        "bank": ("banknote.fill", 0x7C80C9), "health": ("cross.fill", 0xE8453C), "lodging": ("bed.double.fill", 0xE8457C),
        "fuel": ("fuelpump.fill", 0x4A7BE8), "car": ("car.fill", 0x4A7BE8), "education": ("graduationcap.fill", 0x4A7BE8),
        "worship": ("building.columns.fill", 0x4A7BE8), "park": ("leaf.fill", 0x34A853), "fun": ("theatermasks.fill", 0x12B5CB),
        "civic": ("building.2.fill", 0x4A7BE8), "other": ("mappin", 0x4A7BE8),
    ]

    func mapViewDidFailLoadingMap(_ mapView: MLNMapView, withError error: Error) {
        if !usingFallback {
            navLog("home map: our style failed (\(error.localizedDescription)); OpenFreeMap liberty instead")
            usingFallback = true
            mapView.styleURL = dark ? Self.fallbackNight : Self.fallbackDay
            return
        }
        navLog("home map: tiles unavailable (\(error.localizedDescription)): our own map instead")
        failed = true
    }

    /// Our own position puck: blue dot + wide Google-Maps-like cone (where the phone points).
    func mapView(_ mapView: MLNMapView, viewFor annotation: MLNAnnotation) -> MLNAnnotationView? {
        if annotation is NavArrowAnnotation {
            return mapView.dequeueReusableAnnotationView(withIdentifier: NavArrowView.reuseId) ?? NavArrowView(reuseIdentifier: NavArrowView.reuseId)
        }
        guard annotation is MLNUserLocation else { return nil }
        return WaypointPuck(frame: CGRect(x: 0, y: 0, width: 96, height: 96))
    }

    func mapView(_ mapView: MLNMapView, didUpdate userLocation: MLNUserLocation?) {
        guard !centeredOnUser, let c = userLocation?.location?.coordinate else { return }
        centeredOnUser = true
        if DestinationController.shared.info == nil && model.panel == .home { mapView.setCenter(c, zoomLevel: 15, animated: false) }
    }

    func mapView(_ mapView: MLNMapView, regionWillChangeWith reason: MLNCameraChangeReason, animated: Bool) {
        let zoomOrTilt = reason.contains(.gesturePinch) || reason.contains(.gestureZoomIn) || reason.contains(.gestureZoomOut)
            || reason.contains(.gestureOneFingerZoom) || reason.contains(.gestureTilt)
        let moves = reason.contains(.gesturePan) || reason.contains(.gestureRotate)
        guard zoomOrTilt || moves else { return }
        onTouch()
        if !model.navMode { onGesture(); return }
        if moves {
            // dragging / rotating frees the map (Re-centre brings the follow camera back)
            navBusyUntil = 0; navAdjusting = false; if model.navFollow { model.navFollow = false }
        } else if model.navFollow {
            // tilting / zooming keeps following: the camera keeps the rider's new tilt and zoom
            navAdjusting = true
        }
    }
    func mapViewRegionIsChanging(_ mapView: MLNMapView) {
        guard model.navMode, navAdjusting else { return }
        navPitch = min(60, max(0, mapView.camera.pitch))
        navZoom = min(19, max(13, mapView.zoomLevel))
    }
    func mapView(_ mapView: MLNMapView, regionDidChangeWith reason: MLNCameraChangeReason, animated: Bool) {
        guard model.navMode, navAdjusting else { return }
        navPitch = min(60, max(0, mapView.camera.pitch))
        navZoom = min(19, max(13, mapView.zoomLevel))
        navAdjusting = false; navResumeGlide = true
    }

    // MARK: routes, bubbles, ridden part

    private func shapeSource(_ id: String) -> MLNShapeSource? { styleReady ? map?.style?.source(withIdentifier: id) as? MLNShapeSource : nil }
    private func polyline(_ c: [CLLocationCoordinate2D], attrs: [String: Any] = [:]) -> MLNPolylineFeature {
        let f = c.withUnsafeBufferPointer { MLNPolylineFeature(coordinates: $0.baseAddress!, count: UInt($0.count)) }
        f.attributes = attrs
        return f
    }
    private func collection(_ fs: [MLNShape & MLNFeature]) -> MLNShape { MLNShapeCollectionFeature(shapes: fs) }

    private func drawRoutes() {
        guard let selS = shapeSource("wp-sel"), let altS = shapeSource("wp-alt"), let bubS = shapeSource("wp-bub") else { return }
        let all = routes.enumerated().filter { $0.element.count >= 2 }
        selS.shape = collection(all.filter { $0.offset == sel }.map { polyline($0.element, attrs: ["i": $0.offset]) as MLNShape & MLNFeature })
        altS.shape = collection(all.filter { $0.offset != sel }.map { polyline($0.element, attrs: ["i": $0.offset]) as MLNShape & MLNFeature })
        shapeSource("wp-done")?.shape = nil
        drawTraffic()
        // time bubbles: a route choice with more than one route; each where this route is farthest from the others
        var bubs: [MLNShape & MLNFeature] = []
        if choice && all.count > 1 {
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
                let name = bubbleImage(HomeModel.fmtMin(info.min), selected: i == sel)
                let f = MLNPointFeature(); f.coordinate = best; f.attributes = ["i": i, "img": name]
                bubs.append(f)
            }
        }
        bubS.shape = collection(bubs)
    }

    static let trafficSlow = UIColor(hex: 0xF29900)
    static let trafficJam = UIColor(hex: 0xD93025)

    /// Google's slow / jammed stretches of the chosen route ([from, to, level] point indices from mapOverlay).
    private func drawTraffic() {
        guard let src = shapeSource("wp-traffic") else { return }
        guard sel < routes.count else { src.shape = nil; return }
        let r = routes[sel]
        let fs: [MLNShape & MLNFeature] = traffic.compactMap { t in
            guard t.count == 3, t[0] >= 0, t[1] < r.count, t[1] > t[0] else { return nil }
            return polyline(Array(r[t[0]...t[1]]), attrs: ["lv": t[2]]) as MLNShape & MLNFeature
        }
        src.shape = collection(fs)
    }

    /// Cut the chosen route at "along" metres: the ridden part grey, the rest blue.
    private func updateDone(_ l: HomeModel.Live) {
        guard let src = shapeSource("wp-done"), let selS = shapeSource("wp-sel"), sel < routes.count else { return }
        let r = routes[sel]
        guard r.count >= 2, l.along > 0 else { if !doneKey.isEmpty { doneKey = ""; src.shape = nil }; return }
        // Re-cutting the route re-lays out the whole line: at most once a second, and not while the rider is
        // moving the map around (that made dragging stutter).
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
        src.shape = polyline(Array(r[0...i]) + [cut])
        selS.shape = polyline([cut] + Array(r[min(i + 1, r.count - 1)...]))
    }

    private func updateStreetBubble(_ l: HomeModel.Live) {
        guard let src = shapeSource("wp-street") else { return }
        let straight = l.turnType == "CONTINUE" || l.turnType == "DEPART"
        guard let la = l.turnLat, let lo = l.turnLon, !l.street.isEmpty, !straight, !l.arrived else {
            if !streetKey.isEmpty { streetKey = ""; src.shape = nil }
            return
        }
        let key = "\(l.street)|\(l.turnType)|\(la)|\(lo)"
        guard key != streetKey else { return }
        streetKey = key
        let f = MLNPointFeature(); f.coordinate = CLLocationCoordinate2D(latitude: la, longitude: lo)
        f.attributes = ["img": streetBubbleImage(l.street, symbol: HomeModel.turnSymbol(l.turnType))]
        src.shape = f
    }

    /// The trip's destination pin (red), from the destination contract.
    private func updateDestination() {
        guard let m = map else { return }
        let info = DestinationController.shared.info
        var pts: [(String, Double, Double)] = []
        let show = HomeTripCard.visible(info, model)
        if show {
            if let c = info?.selectedCandidate, let la = c.lat, let lo = c.lon { pts.append((c.title, la, lo)) }
            else { for c in info?.candidates ?? [] { if let la = c.lat, let lo = c.lon { pts.append((c.title, la, lo)) } } }
        }
        let key = pts.map { "\($0.0)|\($0.1)|\($0.2)" }.joined(separator: ";")
        guard key != destKey else { return }
        destKey = key
        if !destMarkers.isEmpty { m.removeAnnotations(destMarkers) }
        destMarkers = pts.map { p in let a = MLNPointAnnotation(); a.coordinate = CLLocationCoordinate2D(latitude: p.1, longitude: p.2); a.title = p.0; return a }
        m.addAnnotations(destMarkers)
    }

    /// The route (or the destination) and the rider, above the sheet.
    func showRoute() {
        guard let m = map else { return }
        var cs = sel < routes.count ? routes[sel] : []
        cs += destMarkers.map { $0.coordinate }
        if let u = model.riderCoord { cs.append(u) }
        fit(cs, maxZoom: 16)
    }

    private func fit(_ cs: [CLLocationCoordinate2D], maxZoom: Double) {
        guard let m = map, let f = cs.first else { return }
        if cs.count == 1 { centerAboveSheet(f, zoom: maxZoom); return }
        var sw = f, ne = f
        for c in cs { sw.latitude = min(sw.latitude, c.latitude); sw.longitude = min(sw.longitude, c.longitude); ne.latitude = max(ne.latitude, c.latitude); ne.longitude = max(ne.longitude, c.longitude) }
        let pad = UIEdgeInsets(top: 140, left: 50, bottom: min(sheetHeight, 480) + 40, right: 50)
        let cam = m.cameraThatFitsCoordinateBounds(MLNCoordinateBounds(sw: sw, ne: ne), edgePadding: pad)
        let z = min(maxZoom, MLNZoomLevelForAltitude(cam.altitude, cam.pitch, cam.centerCoordinate.latitude, m.bounds.size))
        cam.altitude = MLNAltitudeForZoomLevel(z, cam.pitch, cam.centerCoordinate.latitude, m.bounds.size)
        m.setCamera(cam, withDuration: 0.8, animationTimingFunction: CAMediaTimingFunction(name: .easeInEaseOut))
    }

    /// Centre a point in the visible part of the map (above the sheet).
    func centerAboveSheet(_ c: CLLocationCoordinate2D, zoom: Double? = nil) {
        guard let m = map, m.bounds.height > 0 else { return }
        let z = zoom ?? m.zoomLevel
        // where the place should appear: the middle of the map part above the sheet
        let targetY = (m.bounds.height - min(sheetHeight, 480)) / 2 + 40
        let shift = m.bounds.midY - targetY
        let p = m.convert(c, toPointTo: m)
        let cc = m.convert(CGPoint(x: p.x, y: p.y + shift), toCoordinateFrom: m)
        let k = pow(2, m.zoomLevel - z)            // the shift in degrees at the new zoom
        let center = CLLocationCoordinate2D(latitude: c.latitude + (cc.latitude - c.latitude) * k, longitude: c.longitude)
        m.setCenter(center, zoomLevel: z, direction: 0, animated: true)
    }

    func centerOnMe() {
        guard let m = map, let c = model.riderCoord else { return }
        // back to north-up and flat as well (the map can be rotated / tilted with two fingers)
        let cam = MLNMapCamera(lookingAtCenter: c, altitude: MLNAltitudeForZoomLevel(max(m.zoomLevel, 15), 0, c.latitude, m.bounds.size), pitch: 0, heading: 0)
        m.setCamera(cam, withDuration: 0.6, animationTimingFunction: CAMediaTimingFunction(name: .easeInEaseOut))
    }

    // MARK: search results / place / flash

    private func drawResults(fit doFit: Bool) {
        guard let src = shapeSource("wp-res") else { return }
        let rs = model.results
        var fs: [MLNShape & MLNFeature] = []
        for r in rs {
            let s = model.resultSel == r.id
            let f = MLNPointFeature(); f.coordinate = CLLocationCoordinate2D(latitude: r.lat, longitude: r.lon)
            f.attributes = ["i": r.id, "name": r.name, "sub": r.sub, "sel": s ? 1 : 0,
                            "pin": pinImage(HomeModel.symbol(for: r.category), selected: s)]
            fs.append(f)
        }
        src.shape = collection(fs)
        if doFit { fitResults() }
    }
    /// Saved places (heart), Home and Work, when their spot is a position.
    private func drawSaved() {
        guard let src = shapeSource("wp-saved") else { return }
        var fs: [MLNShape & MLNFeature] = []
        func add(_ c: CLLocationCoordinate2D?, _ img: String, _ name: String, _ kind: String) {
            guard let c = c else { return }
            let f = MLNPointFeature(); f.coordinate = c
            f.attributes = ["img": img, "name": name, "kind": kind]
            fs.append(f)
        }
        let s = NativeNavSession.shared
        for p in model.saved { add(p.coordinate, "wp-mk-saved", p.name, "saved") }
        add(HomeModel.coordinate(s.home), "wp-mk-home", "Home", "home")
        add(HomeModel.coordinate(s.work), "wp-mk-work", "Work", "work")
        src.shape = collection(fs)
    }
    /// Results: zoom to the top match and the ones around it (within 3 km), not to far-away branches,
    /// which stay in the list (Google Maps does the same).
    private func fitResults() {
        guard let first = model.results.first else { return }
        let near = model.results.filter { HomeModel.haversine(first.lat, first.lon, $0.lat, $0.lon) <= 3.0 }   // km
        let cs = near.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lon) }
        if cs.count == 1 { centerAboveSheet(cs[0], zoom: 16); return }
        fit(cs, maxZoom: 16.5)
    }
    private func focusResult(_ i: Int) {
        guard let r = model.results.first(where: { $0.id == i }) else { return }
        centerAboveSheet(CLLocationCoordinate2D(latitude: r.lat, longitude: r.lon), zoom: max(map?.zoomLevel ?? 15, 15))
    }
    private func showPlace(_ p: HomeModel.Place?) {
        guard let m = map else { return }
        if let p = p, let c = placeCoord, c.latitude == p.lat, c.longitude == p.lon, placeMarker != nil { return }   // same place
        if let old = placeMarker { m.removeAnnotation(old); placeMarker = nil }
        placeCoord = nil
        guard let p = p else { return }
        let a = MLNPointAnnotation(); a.coordinate = CLLocationCoordinate2D(latitude: p.lat, longitude: p.lon); a.title = p.name
        m.addAnnotation(a); placeMarker = a; placeCoord = a.coordinate
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { [weak self] in self?.centerAboveSheet(a.coordinate) }   // after the sheet resized
    }
    /// A just-saved place: blue pin for a moment, the map moves there.
    func flash(spot: String) {
        let parts = spot.split(separator: ",").compactMap { Double($0.trimmingCharacters(in: .whitespaces)) }
        guard parts.count == 2, let m = map else { return }
        if let f = flashMarker { m.removeAnnotation(f) }
        let a = MLNPointAnnotation(); a.coordinate = CLLocationCoordinate2D(latitude: parts[0], longitude: parts[1]); a.subtitle = "flash"
        m.addAnnotation(a); flashMarker = a
        m.setCenter(a.coordinate, zoomLevel: max(m.zoomLevel, 16), animated: true)
        DispatchQueue.main.asyncAfter(deadline: .now() + 3.5) { [weak self] in if let f = self?.flashMarker, f === a { m.removeAnnotation(f); self?.flashMarker = nil } }
    }

    func mapView(_ mapView: MLNMapView, imageFor annotation: MLNAnnotation) -> MLNAnnotationImage? {
        let flash = (annotation.subtitle ?? nil) == "flash"
        let id = flash ? "pin-flash" : "pin-red"
        if let img = mapView.dequeueReusableAnnotationImage(withIdentifier: id) { return img }
        let img = Self.markerImage(flash ? UIColor(hex: 0x0F53FE) : UIColor(hex: 0xEA4335))
        return MLNAnnotationImage(image: img.withAlignmentRectInsets(UIEdgeInsets(top: 0, left: 0, bottom: img.size.height / 2, right: 0)), reuseIdentifier: id)
    }
    func mapView(_ mapView: MLNMapView, annotationCanShowCallout annotation: MLNAnnotation) -> Bool { false }

    /// The map position under the "Choose on the map" pin (its tip is 60 points above the centre).
    func pinPointCoordinate() -> CLLocationCoordinate2D? {
        guard let m = map else { return nil }
        return m.convert(CGPoint(x: m.bounds.midX, y: m.bounds.midY - 60), toCoordinateFrom: m)
    }

    // MARK: taps

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith o: UIGestureRecognizer) -> Bool { true }

    @objc private func onTap(_ g: UITapGestureRecognizer) {
        guard let m = map else { return }
        onTouch()
        guard !model.navMode, model.mapPick == nil, Date().timeIntervalSince(lastLongPress) > 0.8 else { return }
        let pt = g.location(in: m)
        let box = CGRect(x: pt.x - 14, y: pt.y - 14, width: 28, height: 28)
        // a search-result pin
        if let f = m.visibleFeatures(in: box, styleLayerIdentifiers: ["wp-res"]).first, let i = f.attribute(forKey: "i") as? Int {
            model.selectResult(i); return
        }
        // a saved place, Home or Work marker
        if let f = m.visibleFeatures(in: box, styleLayerIdentifiers: ["wp-saved"]).first as? MLNPointFeature {
            let name = f.attribute(forKey: "name") as? String ?? ""
            let kind = f.attribute(forKey: "kind") as? String ?? ""
            let label = kind == "home" ? model.homeLabel : kind == "work" ? model.workLabel
                : (model.savedEntry(lat: f.coordinate.latitude, lon: f.coordinate.longitude)?.label ?? "")
            model.openPlace(lat: f.coordinate.latitude, lon: f.coordinate.longitude, name: name, category: kind, address: label)
            return
        }
        // a route-choice bubble or the other route
        if choice, let f = m.visibleFeatures(in: box, styleLayerIdentifiers: ["wp-bub", "wp-alt"]).first, let i = f.attribute(forKey: "i") as? Int {
            model.chooseRoute(i); return
        }
        // a place label / icon of the map
        let labelLayers = Set((m.style?.layers ?? []).compactMap { l -> String? in
            guard l is MLNSymbolStyleLayer else { return nil }
            let id = l.identifier
            return id.hasPrefix("poi") || id.hasPrefix("label_") || id.hasPrefix("airport") || id.hasPrefix("water_name") || id.hasPrefix("highway-name") ? id : nil
        })
        if let f = m.visibleFeatures(in: box, styleLayerIdentifiers: labelLayers).first(where: { ($0.attribute(forKey: "name") as? String)?.isEmpty == false }) {
            let name = f.attribute(forKey: "name") as? String ?? ""
            let cat = (f.attribute(forKey: "subclass") as? String) ?? (f.attribute(forKey: "class") as? String) ?? ""
            let c = (f as? MLNPointFeature)?.coordinate ?? m.convert(pt, toCoordinateFrom: m)
            model.openPlace(lat: c.latitude, lon: c.longitude, name: name, category: cat)
            return
        }
        if model.place != nil { model.closePlace() }
    }

    @objc private func onLongPress(_ g: UILongPressGestureRecognizer) {
        guard g.state == .began, let m = map, !model.navMode, model.mapPick == nil else { return }
        lastLongPress = Date()
        let c = m.convert(g.location(in: m), toCoordinateFrom: m)
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        model.openPlace(lat: c.latitude, lon: c.longitude, name: nil, category: "")
    }

    // MARK: navigation camera (smoothed every frame between the script's ~10 updates a second)

    private func startLink() {
        link?.invalidate()
        let l = CADisplayLink(target: self, selector: #selector(onFrame))
        l.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)   // ProMotion: as smooth as the map
        l.add(to: .main, forMode: .common)
        l.isPaused = true                  // runs only in the navigation view
        link = l
    }
    private func pose(_ now: CFTimeInterval) -> (lat: Double, lon: Double, hd: Double)? {
        guard let to = navTo else { return nil }
        guard let from = navFrom else { return (to.lat, to.lon, to.hd) }
        let k = min(1, (now - to.t) / max(0.06, to.t - from.t))
        var dh = (to.hd - from.hd).truncatingRemainder(dividingBy: 360); if dh > 180 { dh -= 360 }; if dh < -180 { dh += 360 }
        return (from.lat + (to.lat - from.lat) * k, from.lon + (to.lon - from.lon) * k, from.hd + dh * k)
    }
    /// Like Google Maps: heading-up, the arrow low on the screen (~72 % down) so the road ahead fills the view.
    /// Flat by default; the rider's tilt (two-finger swipe) and zoom (pinch) are kept.
    private func navCamera(_ p: (lat: Double, lon: Double, hd: Double)) -> MLNMapCamera {
        guard let m = map else { return MLNMapCamera() }
        let pitch = navPitch, zoom = navZoom
        var c = CLLocationCoordinate2D(latitude: p.lat, longitude: p.lon)
        let mpp = 40075016.686 * cos(p.lat * .pi / 180) / (512 * pow(2, zoom))     // metres per point at that zoom
        // points between the screen centre and the arrow; tilted, the ground ahead is stretched
        let below = Double(m.bounds.height) * 0.22
        let ahead = below * mpp / cos(Double(pitch) * .pi / 180) * (pitch > 1 ? 0.8 : 1)
        let h = p.hd * .pi / 180
        c.latitude += ahead * cos(h) / 111_320
        c.longitude += ahead * sin(h) / (111_320 * cos(p.lat * .pi / 180))
        return MLNMapCamera(lookingAtCenter: c, altitude: MLNAltitudeForZoomLevel(zoom, pitch, c.latitude, m.bounds.size), pitch: pitch, heading: p.hd)
    }
    /// Tilt of the navigation view (CI tour; the rider tilts with two fingers).
    func setNavPitch(_ p: CGFloat) { navPitch = min(60, max(0, p)); glide(0.8) }
    @objc private func onFrame() {
        guard model.navMode, let m = map, let p = pose(CACurrentMediaTime()) else { return }
        if navArrow == nil { let a = NavArrowAnnotation(); navArrow = a; a.coordinate = CLLocationCoordinate2D(latitude: p.lat, longitude: p.lon); m.addAnnotation(a) }
        navArrow?.coordinate = CLLocationCoordinate2D(latitude: p.lat, longitude: p.lon)
        if let a = navArrow, let v = m.view(for: a) as? NavArrowView { v.point(p.hd - m.direction) }
        guard model.navFollow, !navAdjusting, CACurrentMediaTime() > navBusyUntil else { return }
        if navResumeGlide { navResumeGlide = false; glide(0.35); return }
        m.setCamera(navCamera(p), animated: false)
    }
    /// Glide into the navigation camera (Start, Re-centre), then the per-frame follow takes over.
    func glide(_ seconds: Double) {
        guard model.navMode, let m = map, let p = pose(CACurrentMediaTime()) else { return }
        model.navFollow = true
        navBusyUntil = CACurrentMediaTime() + seconds + 0.05
        m.setCamera(navCamera(p), withDuration: seconds, animationTimingFunction: CAMediaTimingFunction(name: .easeInEaseOut))
    }
    private func enterNav() {
        guard let m = map else { return }
        link?.isPaused = false
        m.showsUserLocation = false
        navPitch = 0; navZoom = 17; navAdjusting = false; navResumeGlide = false    // every trip starts flat (2-D)
        if let l = model.live { navTo = (l.lat, l.lon, l.heading >= 0 ? l.heading : 0, CACurrentMediaTime()); navFrom = nil }
        glide(1.4)
    }
    private func leaveNav() {
        link?.isPaused = true
        guard let m = map else { return }
        navFrom = nil; navTo = nil; navBusyUntil = 0
        if let a = navArrow { m.removeAnnotation(a); navArrow = nil }
        shapeSource("wp-street")?.shape = nil; shapeSource("wp-done")?.shape = nil; streetKey = ""; doneKey = ""
        m.showsUserLocation = true
        m.showsUserHeadingIndicator = true
        if let c = model.riderCoord {
            let cam = MLNMapCamera(lookingAtCenter: c, altitude: MLNAltitudeForZoomLevel(15, 0, c.latitude, m.bounds.size), pitch: 0, heading: 0)
            m.setCamera(cam, withDuration: 0.9, animationTimingFunction: CAMediaTimingFunction(name: .easeInEaseOut))
        }
        overlayVersion = -1
    }

    // MARK: images (drawn once per kind, given to the style)

    private func pinImage(_ symbol: String, selected: Bool) -> String {
        let name = (selected ? "pinS-" : "pin-") + symbol
        guard let style = map?.style else { return name }
        if style.image(forName: name) == nil { style.setImage(Self.pin(symbol, selected: selected), forName: name) }
        return name
    }
    private func bubbleImage(_ text: String, selected: Bool) -> String {
        let name = "bub-\(selected ? "s" : "o")-\(dark ? "d" : "l")-\(text)"
        guard let style = map?.style else { return name }
        if style.image(forName: name) == nil { style.setImage(Self.bubble(text, selected: selected, dark: dark), forName: name) }
        return name
    }
    private func streetBubbleImage(_ street: String, symbol: String) -> String {
        let name = "street-\(symbol)-\(street)"
        guard let style = map?.style else { return name }
        if style.image(forName: name) == nil { style.setImage(Self.streetBubble(street, symbol: symbol), forName: name) }
        return name
    }

    /// Small teardrop pin (place pins, saved / Home / Work): coloured head with a white symbol and outline, short
    /// point. The head is at the image centre (the style anchors the icon at its centre).
    static func teardrop(_ symbol: String, _ color: UIColor, scale k: CGFloat) -> UIImage {
        // Google-style: round head, 2 pt white ring, short pointer, big white symbol, soft shadow
        let r: CGFloat = 11 * k, tip: CGFloat = 4 * k, w = 2 * r + 8, h = 2 * (r + tip + 4)
        let cx = w / 2, cy = h / 2
        return UIGraphicsImageRenderer(size: CGSize(width: w, height: h)).image { ctx in
            let p = UIBezierPath()
            p.addArc(withCenter: CGPoint(x: cx, y: cy), radius: r, startAngle: .pi * 0.62, endAngle: .pi * 2.38, clockwise: true)
            p.addLine(to: CGPoint(x: cx, y: cy + r + tip)); p.close()
            ctx.cgContext.setShadow(offset: CGSize(width: 0, height: 1), blur: 3, color: UIColor.black.withAlphaComponent(0.30).cgColor)
            UIColor.white.setFill(); p.fill()
            ctx.cgContext.setShadow(offset: .zero, blur: 0, color: nil)
            color.setFill(); UIBezierPath(ovalIn: CGRect(x: cx - (r - 2), y: cy - (r - 2), width: 2 * (r - 2), height: 2 * (r - 2))).fill()
            if let s = UIImage(systemName: symbol, withConfiguration: UIImage.SymbolConfiguration(pointSize: 11 * k, weight: .bold))?
                .withTintColor(.white, renderingMode: .alwaysOriginal) {
                s.draw(in: CGRect(x: cx - s.size.width / 2, y: cy - s.size.height / 2, width: s.size.width, height: s.size.height))
            }
        }
    }
    /// Round badge (saved place / Home / Work): coloured disc, white outline, white symbol.
    static func badge(_ symbol: String, _ color: UIColor) -> UIImage {
        let d: CGFloat = 26, pad: CGFloat = 3
        return UIGraphicsImageRenderer(size: CGSize(width: d + pad * 2, height: d + pad * 2)).image { ctx in
            let r = CGRect(x: pad, y: pad, width: d, height: d)
            ctx.cgContext.setShadow(offset: CGSize(width: 0, height: 1), blur: 2.5, color: UIColor.black.withAlphaComponent(0.35).cgColor)
            color.setFill(); UIBezierPath(ovalIn: r).fill()
            ctx.cgContext.setShadow(offset: .zero, blur: 0, color: nil)
            let o = UIBezierPath(ovalIn: r.insetBy(dx: 0.9, dy: 0.9)); o.lineWidth = 1.8; UIColor.white.setStroke(); o.stroke()
            if let s = UIImage(systemName: symbol, withConfiguration: UIImage.SymbolConfiguration(pointSize: 12, weight: .bold))?
                .withTintColor(.white, renderingMode: .alwaysOriginal) {
                s.draw(in: CGRect(x: r.midX - s.size.width / 2, y: r.midY - s.size.height / 2, width: s.size.width, height: s.size.height))
            }
        }
    }
    /// Teardrop pin (red, or blue when selected) with a white outline and a white category symbol.
    static func pin(_ symbol: String, selected: Bool) -> UIImage {
        let w: CGFloat = selected ? 28 : 22, h: CGFloat = selected ? 37 : 29
        let r = w / 2 - 1.5, cx = w / 2, cy = r + 1.5
        return UIGraphicsImageRenderer(size: CGSize(width: w, height: h)).image { ctx in
            let p = UIBezierPath()
            p.addArc(withCenter: CGPoint(x: cx, y: cy), radius: r, startAngle: .pi * 0.82, endAngle: .pi * 2.18, clockwise: true)
            p.addLine(to: CGPoint(x: cx, y: h - 1.5)); p.close()
            ctx.cgContext.setShadow(offset: CGSize(width: 0, height: 1), blur: 2, color: UIColor.black.withAlphaComponent(0.3).cgColor)
            (selected ? UIColor(hex: 0x0F53FE) : UIColor(hex: 0xEA4335)).setFill(); p.fill()
            ctx.cgContext.setShadow(offset: .zero, blur: 0, color: nil)
            UIColor.white.setStroke(); p.lineWidth = 1.3; p.stroke()
            let cfg = UIImage.SymbolConfiguration(pointSize: selected ? 13 : 10, weight: .bold)
            if let s = UIImage(systemName: symbol, withConfiguration: cfg)?.withTintColor(.white, renderingMode: .alwaysOriginal) {
                s.draw(in: CGRect(x: cx - s.size.width / 2, y: cy - s.size.height / 2, width: s.size.width, height: s.size.height))
            }
        }
    }
    /// Time bubble: rounded label with a small pointer; blue/white (chosen) or white/dark (other route).
    static func bubble(_ text: String, selected: Bool, dark: Bool) -> UIImage {
        let font = UIFont.systemFont(ofSize: 13, weight: .semibold)
        let tw = ceil((text as NSString).size(withAttributes: [.font: font]).width)
        let w = tw + 20, bh: CGFloat = 26, h = bh + 7
        return UIGraphicsImageRenderer(size: CGSize(width: w + 4, height: h + 4)).image { ctx in
            ctx.cgContext.translateBy(x: 2, y: 1)
            let p = UIBezierPath(roundedRect: CGRect(x: 0, y: 0, width: w, height: bh), cornerRadius: 8)
            p.move(to: CGPoint(x: w / 2 - 6, y: bh - 0.5)); p.addLine(to: CGPoint(x: w / 2, y: h)); p.addLine(to: CGPoint(x: w / 2 + 6, y: bh - 0.5)); p.close()
            ctx.cgContext.setShadow(offset: CGSize(width: 0, height: 1), blur: 3, color: UIColor.black.withAlphaComponent(0.3).cgColor)
            (selected ? UIColor(hex: 0x0A1AC7) : (dark ? UIColor(hex: 0x2B3A4D) : .white)).setFill(); p.fill()
            ctx.cgContext.setShadow(offset: .zero, blur: 0, color: nil)
            let color: UIColor = selected ? .white : (dark ? UIColor(hex: 0xE8EAED) : UIColor(hex: 0x202124))
            let a: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: color]
            let sz = (text as NSString).size(withAttributes: a)
            (text as NSString).draw(at: CGPoint(x: (w - sz.width) / 2, y: (bh - sz.height) / 2), withAttributes: a)
        }
    }
    /// Street bubble at the next turn: blue label, turn arrow in a white circle, pointer at 21 points from the left.
    static func streetBubble(_ street: String, symbol: String) -> UIImage {
        let font = UIFont.systemFont(ofSize: 14, weight: .semibold)
        let tw = ceil((street as NSString).size(withAttributes: [.font: font]).width)
        let bh: CGFloat = 32, w = 4 + 24 + 7 + tw + 12, h = bh + 7
        return UIGraphicsImageRenderer(size: CGSize(width: w + 2, height: h + 2)).image { ctx in
            let p = UIBezierPath(roundedRect: CGRect(x: 0, y: 0, width: w, height: bh), cornerRadius: 12)
            p.move(to: CGPoint(x: 14, y: bh - 0.5)); p.addLine(to: CGPoint(x: 21, y: h)); p.addLine(to: CGPoint(x: 28, y: bh - 0.5)); p.close()
            ctx.cgContext.setShadow(offset: CGSize(width: 0, height: 2), blur: 4, color: UIColor.black.withAlphaComponent(0.35).cgColor)
            UIColor(hex: 0x1A73E8).setFill(); p.fill()
            ctx.cgContext.setShadow(offset: .zero, blur: 0, color: nil)
            UIColor.white.setFill(); UIBezierPath(ovalIn: CGRect(x: 4, y: 4, width: 24, height: 24)).fill()
            if let s = UIImage(systemName: symbol, withConfiguration: UIImage.SymbolConfiguration(pointSize: 12, weight: .bold))?
                .withTintColor(UIColor(hex: 0x1A73E8), renderingMode: .alwaysOriginal) {
                s.draw(in: CGRect(x: 16 - s.size.width / 2, y: 16 - s.size.height / 2, width: s.size.width, height: s.size.height))
            }
            let a: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: UIColor.white]
            let sz = (street as NSString).size(withAttributes: a)
            (street as NSString).draw(at: CGPoint(x: 35, y: (bh - sz.height) / 2), withAttributes: a)
        }
    }
    /// Navigation arrow: blue arrow in a white disc, pointing up (rotated by the heading on the map).
    static func arrowImage() -> UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: 44, height: 44)).image { ctx in
            ctx.cgContext.setShadow(offset: CGSize(width: 0, height: 2), blur: 3, color: UIColor.black.withAlphaComponent(0.4).cgColor)
            UIColor.white.setFill(); UIBezierPath(ovalIn: CGRect(x: 3, y: 3, width: 38, height: 38)).fill()
            ctx.cgContext.setShadow(offset: .zero, blur: 0, color: nil)
            let p = UIBezierPath()
            p.move(to: CGPoint(x: 22, y: 9)); p.addLine(to: CGPoint(x: 32, y: 33)); p.addLine(to: CGPoint(x: 22, y: 27.5)); p.addLine(to: CGPoint(x: 12, y: 33)); p.close()
            UIColor(hex: 0x1A73E8).setFill(); p.fill()
        }
    }
    /// Map marker for a place / dropped pin / just-saved place.
    static func markerImage(_ color: UIColor) -> UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: 30, height: 40)).image { ctx in
            let p = UIBezierPath()
            p.addArc(withCenter: CGPoint(x: 15, y: 14), radius: 12.5, startAngle: .pi * 0.8, endAngle: .pi * 2.2, clockwise: true)
            p.addLine(to: CGPoint(x: 15, y: 38)); p.close()
            ctx.cgContext.setShadow(offset: CGSize(width: 0, height: 2), blur: 3, color: UIColor.black.withAlphaComponent(0.35).cgColor)
            color.setFill(); p.fill()
            ctx.cgContext.setShadow(offset: .zero, blur: 0, color: nil)
            UIColor.white.withAlphaComponent(0.95).setFill(); UIBezierPath(ovalIn: CGRect(x: 10, y: 9, width: 10, height: 10)).fill()
        }
    }
}

extension UIColor {
    convenience init(hex: UInt32, alpha: CGFloat = 1) {
        self.init(red: CGFloat((hex >> 16) & 0xff) / 255, green: CGFloat((hex >> 8) & 0xff) / 255, blue: CGFloat(hex & 0xff) / 255, alpha: alpha)
    }
}

struct HomeMapView: UIViewRepresentable {
    var dark: Bool
    var onTouch: () -> Void
    func makeUIView(context: Context) -> MLNMapView { HomeMap.shared.makeView(dark: dark) }
    func updateUIView(_ v: MLNMapView, context: Context) {
        HomeMap.shared.onTouch = onTouch
        HomeMap.shared.setDark(dark)
    }
}

/// Google's map (PhoneMapChoice), else the MapLibre map, or our own map when the tiles can't load.
struct HomeMapContainer: View {
    @ObservedObject private var homeMap = HomeMap.shared
    @ObservedObject private var choice = PhoneMapChoice.shared
    @ObservedObject private var dest = DestinationController.shared
    var dark: Bool
    var onTouch: () -> Void

    var body: some View {
        ZStack {
            if choice.useGoogle {
                GoogleMapView(dark: dark, onTouch: onTouch)
            } else {
                HomeMapView(dark: dark, onTouch: onTouch).opacity(homeMap.failed ? 0 : 1)
            }
            if !choice.useGoogle && homeMap.failed {
                ConfirmMapView(controller: dest, allowsPinPlacement: false, onTouch: onTouch)
                    .onAppear { dest.setMapVisible(true, browsing: true) }
                    .onDisappear { dest.setMapVisible(false) }
            }
        }
    }
}

/// Position puck like Google Maps: a blue dot with a white ring and a wide translucent cone that starts at the
/// sides of the dot and fades out, turned to where the phone points (same shape as phonejs/home.html meEl).
/// The navigation arrow's place on the map (moved every frame; see NavArrowView).
final class NavArrowAnnotation: MLNPointAnnotation {}

/// The navigation arrow: white disc with the blue arrow, turned to the heading. A view, so moving it every frame
/// only moves the view (a style source changed every frame made MapLibre lay the map out again each time).
final class NavArrowView: MLNAnnotationView {
    static let reuseId = "wp-nav-arrow"
    private let img = UIImageView(image: HomeMap.arrowImage())

    override init(reuseIdentifier: String?) {
        super.init(reuseIdentifier: reuseIdentifier)
        frame = CGRect(x: 0, y: 0, width: 44, height: 44)
        isUserInteractionEnabled = false
        img.frame = bounds
        addSubview(img)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    /// [deg] clockwise from screen-up (heading minus the map's rotation).
    func point(_ deg: Double) { img.transform = CGAffineTransform(rotationAngle: CGFloat(deg * .pi / 180)) }
}

final class WaypointPuck: MLNUserLocationAnnotationView {
    private let cone = UIImageView(image: WaypointPuck.coneImage)
    private let dot = UIView()

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        cone.frame = bounds
        cone.isHidden = true
        addSubview(cone)
        dot.frame = CGRect(x: bounds.midX - 12, y: bounds.midY - 12, width: 24, height: 24)
        dot.backgroundColor = UIColor(hex: 0x0A84FF)
        dot.layer.cornerRadius = 12
        dot.layer.borderWidth = 3
        dot.layer.borderColor = UIColor.white.cgColor
        dot.layer.shadowColor = UIColor.black.cgColor
        dot.layer.shadowOpacity = 0.35
        dot.layer.shadowRadius = 2
        dot.layer.shadowOffset = CGSize(width: 0, height: 1)
        addSubview(dot)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    override func update() {
        guard let map = mapView, let h = userLocation?.heading, h.headingAccuracy >= 0 else { cone.isHidden = true; return }
        let deg = h.trueHeading >= 0 ? h.trueHeading : h.magneticHeading
        cone.isHidden = false
        cone.transform = CGAffineTransform(rotationAngle: CGFloat((deg - map.direction) * .pi / 180))
    }

    /// 96 x 96 pt, centre = the position: from the dot's sides (x 38 / 58, y 44) out to an arc of radius 46.
    static let coneImage: UIImage = UIGraphicsImageRenderer(size: CGSize(width: 96, height: 96)).image { ctx in
        let path = UIBezierPath()
        path.move(to: CGPoint(x: 38, y: 44))
        path.addLine(to: CGPoint(x: 18.4, y: 12.8))
        path.addArc(withCenter: CGPoint(x: 48, y: 48), radius: 46, startAngle: CGFloat(-130 * Double.pi / 180),
                    endAngle: CGFloat(-50 * Double.pi / 180), clockwise: true)
        path.addLine(to: CGPoint(x: 58, y: 44))
        path.close()
        path.addClip()
        let blue = UIColor(hex: 0x0A84FF)
        let colors = [blue.withAlphaComponent(0.45).cgColor, blue.withAlphaComponent(0.45).cgColor, blue.withAlphaComponent(0).cgColor] as CFArray
        guard let g = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors, locations: [0, 0.2, 1]) else { return }
        ctx.cgContext.drawRadialGradient(g, startCenter: CGPoint(x: 48, y: 48), startRadius: 0, endCenter: CGPoint(x: 48, y: 48),
                                         endRadius: 46, options: [])
    }
}
