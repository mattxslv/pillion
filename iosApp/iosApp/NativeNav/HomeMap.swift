import SwiftUI
import MapLibre

/// The home screen's map: MapLibre Native (BSD-2, open source) drawing OpenFreeMap vector tiles (free, no key,
/// no account; OpenStreetMap data, attribution shown by the map's (i) button). Drawn by the GPU every frame, so
/// panning / pinching / zooming is smooth like a map app (2026-12-27 rider request), unlike our picture-based
/// confirmation map (ConfirmMapView), which the destination check screen keeps (pins, branches, entrances).
///
/// Overlays from the navigation script: the route / route choices (PhoneNav.mapOverlay) and the destination
/// pin (destinationInfo). Without tiles (no signal and nothing cached) the home screen shows our own map
/// instead ([failed]); the dash never depends on this map.
final class HomeMap: NSObject, ObservableObject, MLNMapViewDelegate {
    static let shared = HomeMap()
    static let dayStyle = URL(string: "https://tiles.openfreemap.org/styles/liberty")!
    static let nightStyle = URL(string: "https://tiles.openfreemap.org/styles/dark")!

    /// The style could not load: the home screen falls back to ConfirmMapView.
    @Published private(set) var failed = false
    private(set) weak var map: MLNMapView?
    var onTouch: () -> Void = {}
    /// Height of the bottom sheet (ornaments and fitting stay above it).
    var bottomInset: CGFloat = 250

    private var styleReady = false
    private var centeredOnUser = false
    private var overlayVersion = -1
    private var routes: [[CLLocationCoordinate2D]] = []
    private var sel = 0
    private var destKey = ""

    func makeView(dark: Bool) -> MLNMapView {
        let m = MLNMapView(frame: .zero, styleURL: dark ? Self.nightStyle : Self.dayStyle)
        m.delegate = self
        m.showsUserLocation = true
        m.compassViewMargins = CGPoint(x: 14, y: 86)
        m.logoViewMargins = CGPoint(x: 10, y: bottomInset + 8)
        m.attributionButtonMargins = CGPoint(x: 10, y: bottomInset + 8)
        if let f = NativeNavSession.savedFix() {
            m.setCenter(f.coordinate, zoomLevel: 15, animated: false)
        } else {
            m.setCenter(CLLocationCoordinate2D(latitude: 14.6, longitude: 121.0), zoomLevel: 11, animated: false)
        }
        map = m; styleReady = false; overlayVersion = -1; destKey = ""; centeredOnUser = false
        return m
    }

    func setDark(_ dark: Bool) {
        guard let m = map else { return }
        let u = dark ? Self.nightStyle : Self.dayStyle
        if m.styleURL != u { styleReady = false; overlayVersion = -1; m.styleURL = u }
    }

    /// Try the tiles again (app back in front, after a failure).
    func retryIfFailed() {
        guard failed, let m = map else { return }
        failed = false; styleReady = false; overlayVersion = -1
        m.reloadStyle(nil)
    }

    // MARK: overlays (polled once a second by the home screen)

    func poll() {
        guard map != nil else { return }
        let e = ScriptEngine.shared
        e.queue.async {
            guard e.isReady else { return }
            let s = e.mapOverlay
            DispatchQueue.main.async { self.applyOverlay(s) }
        }
        updateDestination()
    }

    private func applyOverlay(_ s: String) {
        guard let d = s.data(using: .utf8),
              let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any],
              let v = o["v"] as? Int, v != overlayVersion else { return }
        overlayVersion = v
        sel = o["sel"] as? Int ?? 0
        let raw = o["routes"] as? [[[Double]]] ?? []
        routes = raw.map { r in r.compactMap { $0.count >= 2 ? CLLocationCoordinate2D(latitude: $0[0], longitude: $0[1]) : nil } }
        applyRoutes()
        // New route / route choices: show all of it (after the destination pin of this poll is placed).
        if routes.contains(where: { $0.count >= 2 }) {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { self.updateDestination(); self.showDestination() }
        }
    }

    private func applyRoutes() {
        guard styleReady, let style = map?.style,
              let selSource = style.source(withIdentifier: "wp-route-sel") as? MLNShapeSource,
              let altSource = style.source(withIdentifier: "wp-route-alt") as? MLNShapeSource else { return }
        func line(_ c: [CLLocationCoordinate2D]) -> MLNPolyline {
            c.withUnsafeBufferPointer { MLNPolyline(coordinates: $0.baseAddress!, count: UInt($0.count)) }
        }
        let usable = routes.enumerated().filter { $0.element.count >= 2 }
        selSource.shape = usable.first(where: { $0.offset == sel }).map { line($0.element) }
        let alts = usable.filter { $0.offset != sel }.map { line($0.element) }
        altSource.shape = alts.isEmpty ? nil : MLNMultiPolyline(polylines: alts)
    }

    private func updateDestination() {
        guard let m = map else { return }
        let info = DestinationController.shared.info
        var pts: [(title: String, lat: Double, lon: Double)] = []
        if let c = info?.selectedCandidate, let la = c.lat, let lo = c.lon {
            pts.append((c.title, la, lo))
        } else {
            for c in info?.candidates ?? [] { if let la = c.lat, let lo = c.lon { pts.append((c.title, la, lo)) } }
        }
        let key = pts.map { "\($0.title)|\($0.lat)|\($0.lon)" }.joined(separator: ";")
        guard key != destKey else { return }
        destKey = key
        if let old = m.annotations, !old.isEmpty { m.removeAnnotations(old) }
        m.addAnnotations(pts.map { p -> MLNPointAnnotation in
            let a = MLNPointAnnotation()
            a.coordinate = CLLocationCoordinate2D(latitude: p.lat, longitude: p.lon)
            a.title = p.title
            return a
        })
    }

    // MARK: buttons

    func centerOnMe() {
        guard let m = map else { return }
        guard let c = m.userLocation?.location?.coordinate ?? NativeNavSession.savedFix()?.coordinate else { return }
        m.setCenter(c, zoomLevel: max(m.zoomLevel, 15), animated: true)
    }

    /// The route (or the destination) and the rider, above the sheet.
    func showDestination() {
        guard let m = map else { return }
        var cs = routes.indices.contains(sel) ? routes[sel] : []
        if let a = m.annotations { cs += a.map { $0.coordinate } }
        if let u = m.userLocation?.location?.coordinate { cs.append(u) }
        guard let f = cs.first else { return }
        if cs.count == 1 { m.setCenter(f, zoomLevel: 16, animated: true); return }
        var sw = f, ne = f
        for c in cs {
            sw.latitude = min(sw.latitude, c.latitude); sw.longitude = min(sw.longitude, c.longitude)
            ne.latitude = max(ne.latitude, c.latitude); ne.longitude = max(ne.longitude, c.longitude)
        }
        m.setVisibleCoordinateBounds(MLNCoordinateBounds(sw: sw, ne: ne),
                                     edgePadding: UIEdgeInsets(top: 120, left: 40, bottom: bottomInset + 40, right: 40),
                                     animated: true, completionHandler: nil)
    }

    // MARK: MLNMapViewDelegate

    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        failed = false
        let alt = MLNShapeSource(identifier: "wp-route-alt", shape: nil, options: nil)
        let selected = MLNShapeSource(identifier: "wp-route-sel", shape: nil, options: nil)
        style.addSource(alt)
        style.addSource(selected)
        func lineLayer(_ id: String, _ src: MLNSource, _ color: UIColor, _ width: Double) -> MLNLineStyleLayer {
            let l = MLNLineStyleLayer(identifier: id, source: src)
            l.lineColor = NSExpression(forConstantValue: color)
            l.lineWidth = NSExpression(forConstantValue: width)
            l.lineJoin = NSExpression(forConstantValue: "round")
            l.lineCap = NSExpression(forConstantValue: "round")
            return l
        }
        style.addLayer(lineLayer("wp-route-alt", alt, UIColor.systemGray.withAlphaComponent(0.85), 6))
        style.addLayer(lineLayer("wp-route-casing", selected, UIColor(red: 0.06, green: 0.32, blue: 0.78, alpha: 1), 9))
        style.addLayer(lineLayer("wp-route-sel", selected, UIColor.systemBlue, 6))
        styleReady = true
        overlayVersion = -1     // re-read the route for the new style
        destKey = ""
        poll()
    }

    func mapViewDidFailLoadingMap(_ mapView: MLNMapView, withError error: Error) {
        navLog("home map: tiles unavailable (\(error.localizedDescription)): our own map instead")
        failed = true
    }

    func mapView(_ mapView: MLNMapView, didUpdate userLocation: MLNUserLocation?) {
        guard !centeredOnUser, let c = userLocation?.location?.coordinate else { return }
        centeredOnUser = true
        if DestinationController.shared.info == nil { mapView.setCenter(c, zoomLevel: 15, animated: false) }
    }

    func mapView(_ mapView: MLNMapView, regionWillChangeWith reason: MLNCameraChangeReason, animated: Bool) {
        if reason.contains(.gesturePan) || reason.contains(.gesturePinch) { onTouch() }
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

/// MapLibre map, or our own map when the tiles can't load.
struct HomeMapContainer: View {
    @ObservedObject private var homeMap = HomeMap.shared
    @ObservedObject private var dest = DestinationController.shared
    var dark: Bool
    var onTouch: () -> Void

    var body: some View {
        ZStack {
            HomeMapView(dark: dark, onTouch: onTouch).opacity(homeMap.failed ? 0 : 1)
            if homeMap.failed {
                ConfirmMapView(controller: dest, allowsPinPlacement: false, onTouch: onTouch)
                    .onAppear { dest.setMapVisible(true, browsing: true) }
                    .onDisappear { dest.setMapVisible(false) }
            }
        }
    }
}
