import SwiftUI
import UIKit

/// Camera of the confirmation map: Web Mercator at a fractional zoom with 256-pt tiles, the centre in the
/// middle of the view. Exactly the formula ConfirmMap.kt draws with, so touches map to the same coordinates.
struct MapCamera: Equatable {
    var lat: Double
    var lon: Double
    var zoom: Double

    static let minZoom = 7.0      // the tile basemap covers the whole country (own roads from zoom 14)
    static let maxZoom = 19.5

    var isSet: Bool { lat.isFinite && lon.isFinite && zoom.isFinite }
    static let unset = MapCamera(lat: .nan, lon: .nan, zoom: 17)

    var worldSize: Double { 256 * pow(2, zoom) }
    static func worldX(_ lon: Double) -> Double { (lon + 180) / 360 }
    static func worldY(_ lat: Double) -> Double {
        let r = min(max(lat, -85.0511), 85.0511) * .pi / 180
        return (1 - log(tan(r) + 1 / cos(r)) / .pi) / 2
    }
    static func lon(worldX x: Double) -> Double { x * 360 - 180 }
    static func lat(worldY y: Double) -> Double { atan(sinh(.pi * (1 - 2 * y))) * 180 / .pi }

    /// View point of a coordinate (view of `size`, origin top-left).
    func point(lat la: Double, lon lo: Double, in size: CGSize) -> CGPoint {
        let ws = worldSize
        return CGPoint(x: (Self.worldX(lo) - Self.worldX(lon)) * ws + Double(size.width) / 2,
                       y: (Self.worldY(la) - Self.worldY(lat)) * ws + Double(size.height) / 2)
    }
    /// Coordinate under a view point.
    func coordinate(at p: CGPoint, in size: CGSize) -> (lat: Double, lon: Double) {
        let ws = worldSize
        let x = Self.worldX(lon) + (Double(p.x) - Double(size.width) / 2) / ws
        let y = Self.worldY(lat) + (Double(p.y) - Double(size.height) / 2) / ws
        return (Self.lat(worldY: y), Self.lon(worldX: x))
    }
    /// Moved by a drag of `t` points (the map follows the finger).
    func panned(by t: CGPoint) -> MapCamera {
        let ws = worldSize
        var c = self
        c.lon = Self.lon(worldX: Self.worldX(lon) - Double(t.x) / ws)
        c.lat = Self.lat(worldY: Self.worldY(lat) - Double(t.y) / ws)
        return c
    }
    /// Zoomed by `factor` keeping the coordinate under `focus` (view point) still.
    func zoomed(by factor: Double, about focus: CGPoint, in size: CGSize) -> MapCamera {
        let newZoom = min(max(zoom + log2(max(factor, 0.01)), Self.minZoom), Self.maxZoom)
        let ox = Double(focus.x) - Double(size.width) / 2, oy = Double(focus.y) - Double(size.height) / 2
        let fx = Self.worldX(lon) + ox / worldSize, fy = Self.worldY(lat) + oy / worldSize
        var c = self
        c.zoom = newZoom
        c.lon = Self.lon(worldX: fx - ox / c.worldSize)
        c.lat = Self.lat(worldY: fy - oy / c.worldSize)
        return c
    }
    /// Camera that shows all `points` inside `size` minus `inset` on each side.
    static func fitting(_ points: [(Double, Double)], in size: CGSize, inset: CGFloat = 56, maxZoom: Double = 17.5) -> MapCamera {
        guard let first = points.first else { return .unset }
        var x0 = worldX(first.1), x1 = x0, y0 = worldY(first.0), y1 = y0
        for p in points { let x = worldX(p.1), y = worldY(p.0); x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
        let w = max(Double(size.width - 2 * inset), 60), h = max(Double(size.height - 2 * inset), 60)
        var z = maxZoom
        if x1 - x0 > 0 || y1 - y0 > 0 {
            let zx = x1 - x0 > 0 ? log2(w / ((x1 - x0) * 256)) : maxZoom
            let zy = y1 - y0 > 0 ? log2(h / ((y1 - y0) * 256)) : maxZoom
            z = min(zx, zy, maxZoom)
        }
        z = min(max(z, minZoom), Self.maxZoom)
        return MapCamera(lat: lat(worldY: (y0 + y1) / 2), lon: lon(worldX: (x0 + x1) / 2), zoom: z)
    }
}

/// One rendered confirmation-map picture and the camera / tap targets it was drawn with.
struct ConfirmFrame {
    struct Hit: Decodable, Equatable {
        let k: String      // cand | ent | alt | arrival
        let id: String
        let x: Double      // logical px in the picture
        let y: Double
    }
    let image: UIImage
    let camera: MapCamera      // .unset for the static overview fallback
    let size: CGSize
    let hits: [Hit]
    /// false = static overview picture (older script): no panning / zooming.
    let interactive: Bool
}

/// The confirmation map: shows the last rendered picture and moves / scales it under the fingers until the
/// next picture (rendered at most ~10 times a second, see DestinationController) replaces it.
struct ConfirmMapView: UIViewRepresentable {
    @ObservedObject var controller: DestinationController
    /// Long press places a pin (false while "Move pin" mode uses the centre crosshair instead).
    var allowsPinPlacement: Bool
    /// Any touch on the map (tap or drag start): the home screen closes the keyboard with it.
    var onTouch: () -> Void = {}

    func makeUIView(context: Context) -> ConfirmMapUIView {
        let v = ConfirmMapUIView()
        let c = controller
        v.onCameraChange = { cam, interactive in c.cameraChanged(cam, interactive: interactive) }
        v.onSizeChange = { size in c.viewSizeChanged(size) }
        v.onHit = { hit in c.tapped(hit) }
        v.onPinDropped = { lat, lon in c.pinDropped(lat: lat, lon: lon) }
        return v
    }

    func updateUIView(_ v: ConfirmMapUIView, context: Context) {
        v.allowsPinPlacement = allowsPinPlacement
        v.onTouch = onTouch
        if v.cameraRevision != controller.cameraRevision {
            let first = v.cameraRevision < 0
            v.cameraRevision = controller.cameraRevision
            // +/- buttons, recentre: glide to the new camera (the old picture scales), then the new one replaces it.
            if first { v.setCamera(controller.camera) }
            else { UIView.animate(withDuration: 0.25, delay: 0, options: [.curveEaseInOut, .beginFromCurrentState]) { v.setCamera(controller.camera) } }
        }
        v.show(controller.frame)
        v.pendingPin = controller.pendingPin
    }
}

final class ConfirmMapUIView: UIView, UIGestureRecognizerDelegate {
    var onCameraChange: ((MapCamera, Bool) -> Void)?
    var onSizeChange: ((CGSize) -> Void)?
    var onHit: ((ConfirmFrame.Hit) -> Void)?
    var onPinDropped: ((Double, Double) -> Void)?
    var allowsPinPlacement = true
    var onTouch: (() -> Void)?
    var cameraRevision = -1
    /// A pin the rider just dropped, shown until the script's own picture includes it.
    var pendingPin: PlacePoint? { didSet { if pendingPin != oldValue { layoutPin() } } }

    private let imageView = UIImageView()
    private let pinView = UIImageView()
    private var frameShown: ConfirmFrame?
    private(set) var camera = MapCamera.unset
    private var lastSize = CGSize.zero
    private var dragPin: CGPoint?        // view point of a pin being placed with a long press

    override init(frame: CGRect) {
        super.init(frame: frame)
        clipsToBounds = true
        backgroundColor = UIColor.secondarySystemBackground
        imageView.contentMode = .scaleToFill
        imageView.layer.minificationFilter = .trilinear
        addSubview(imageView)
        let cfg = UIImage.SymbolConfiguration(pointSize: 40, weight: .semibold)
        pinView.image = UIImage(systemName: "mappin.circle.fill", withConfiguration: cfg)?.withRenderingMode(.alwaysTemplate)
        pinView.tintColor = UIColor.systemPurple
        pinView.isHidden = true
        pinView.layer.shadowColor = UIColor.black.cgColor; pinView.layer.shadowOpacity = 0.35
        pinView.layer.shadowRadius = 3; pinView.layer.shadowOffset = CGSize(width: 0, height: 2)
        addSubview(pinView)

        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.maximumNumberOfTouches = 2
        pan.delegate = self
        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(handlePinch(_:)))
        pinch.delegate = self
        let long = UILongPressGestureRecognizer(target: self, action: #selector(handleLongPress(_:)))
        long.minimumPressDuration = 0.45
        long.delegate = self
        let tap = UITapGestureRecognizer(target: self, action: #selector(handleTap(_:)))
        tap.delegate = self
        [pan, pinch, long, tap].forEach { addGestureRecognizer($0) }
        isAccessibilityElement = true
        accessibilityLabel = "Destination map"
        accessibilityHint = "Drag to move the map, pinch to zoom, touch and hold to place a pin."
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    /// Back on screen (e.g. the home map after the check screen closed): the shared controller renders for the
    /// view size it heard last, so tell it ours again.
    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil && bounds.width > 0 && bounds.height > 0 { lastSize = bounds.size; onSizeChange?(bounds.size) }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        imageView.bounds = CGRect(origin: .zero, size: frameShown?.size ?? bounds.size)
        imageView.center = CGPoint(x: bounds.midX, y: bounds.midY)
        applyTransform()
        if bounds.size != lastSize && bounds.width > 0 && bounds.height > 0 {
            lastSize = bounds.size
            onSizeChange?(bounds.size)
        }
    }

    // MARK: picture

    func show(_ f: ConfirmFrame?) {
        guard let f = f else { imageView.image = nil; frameShown = nil; return }
        if let old = frameShown, old.image === f.image { return }
        frameShown = f
        imageView.image = f.image
        imageView.bounds = CGRect(origin: .zero, size: f.size)
        imageView.center = CGPoint(x: bounds.midX, y: bounds.midY)
        if !camera.isSet && f.camera.isSet { camera = f.camera }
        applyTransform()
    }

    func setCamera(_ c: MapCamera) {
        camera = c
        applyTransform()
    }

    /// Picture drawn with camera R shown at the live camera L: scale 2^(zL - zR) about the view centre after
    /// shifting by L's centre measured in R's pixels.
    private func applyTransform() {
        guard let f = frameShown, f.interactive, f.camera.isSet, camera.isSet else {
            imageView.transform = .identity; layoutPin(); return
        }
        let s = CGFloat(pow(2, camera.zoom - f.camera.zoom))
        let ws = f.camera.worldSize
        let dx = CGFloat((MapCamera.worldX(camera.lon) - MapCamera.worldX(f.camera.lon)) * ws)
        let dy = CGFloat((MapCamera.worldY(camera.lat) - MapCamera.worldY(f.camera.lat)) * ws)
        imageView.transform = CGAffineTransform(scaleX: s, y: s).translatedBy(x: -dx, y: -dy)
        layoutPin()
    }

    /// View point of a point of the picture (its logical pixels).
    private func viewPoint(picture p: CGPoint) -> CGPoint {
        let mid = CGPoint(x: bounds.midX, y: bounds.midY)
        guard let f = frameShown else { return p }
        let rel = CGPoint(x: p.x - f.size.width / 2, y: p.y - f.size.height / 2)
        let t = imageView.transform
        let q = rel.applying(t)
        return CGPoint(x: q.x + mid.x, y: q.y + mid.y)
    }

    private func layoutPin() {
        if let p = dragPin {
            pinView.isHidden = false
            pinView.sizeToFit()
            pinView.center = CGPoint(x: p.x, y: p.y - pinView.bounds.height / 2)
        } else if let pp = pendingPin, camera.isSet {
            pinView.isHidden = false
            pinView.sizeToFit()
            let p = camera.point(lat: pp.lat, lon: pp.lon, in: bounds.size)
            pinView.center = CGPoint(x: p.x, y: p.y - pinView.bounds.height / 2)
        } else {
            pinView.isHidden = true
        }
    }

    // MARK: gestures

    private var interactive: Bool { frameShown?.interactive ?? false }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith o: UIGestureRecognizer) -> Bool {
        (g is UIPanGestureRecognizer && o is UIPinchGestureRecognizer) || (g is UIPinchGestureRecognizer && o is UIPanGestureRecognizer)
    }

    override func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
        if g is UILongPressGestureRecognizer { return allowsPinPlacement && camera.isSet && interactive }
        if g is UITapGestureRecognizer { return true }
        return interactive && camera.isSet
    }

    @objc private func handlePan(_ g: UIPanGestureRecognizer) {
        if g.state == .began { onTouch?() }
        let t = g.translation(in: self)
        g.setTranslation(.zero, in: self)
        camera = camera.panned(by: t)
        applyTransform()
        onCameraChange?(camera, g.state == .began || g.state == .changed)
    }

    @objc private func handlePinch(_ g: UIPinchGestureRecognizer) {
        let k = Double(g.scale)
        g.scale = 1
        camera = camera.zoomed(by: k, about: g.location(in: self), in: bounds.size)
        applyTransform()
        onCameraChange?(camera, g.state == .began || g.state == .changed)
    }

    @objc private func handleLongPress(_ g: UILongPressGestureRecognizer) {
        let p = g.location(in: self)
        switch g.state {
        case .began:
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            dragPin = p; layoutPin()
        case .changed:
            dragPin = p; layoutPin()
        case .ended:
            dragPin = nil
            let c = camera.coordinate(at: p, in: bounds.size)
            pendingPin = PlacePoint(lat: c.lat, lon: c.lon)
            layoutPin()
            onPinDropped?(c.lat, c.lon)
        default:
            dragPin = nil; layoutPin()
        }
    }

    @objc private func handleTap(_ g: UITapGestureRecognizer) {
        onTouch?()
        guard let f = frameShown else { return }
        let p = g.location(in: self)
        var best: ConfirmFrame.Hit?
        var bestD = CGFloat(26)
        for h in f.hits {
            let q = viewPoint(picture: CGPoint(x: h.x, y: h.y))
            let d = hypot(q.x - p.x, q.y - p.y)
            if d < bestD { bestD = d; best = h }
        }
        if let b = best {
            UISelectionFeedbackGenerator().selectionChanged()
            onHit?(b)
        }
    }
}
