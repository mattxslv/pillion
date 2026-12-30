import Foundation
import ImageIO
import JavaScriptCore
import UIKit

/// Hosts `navcore.js` (the Kotlin navigation engine compiled to JavaScript) in JavaScriptCore so
/// navigation/rendering changes can be hot-reloaded from GitHub or the dev PC without an Xcode
/// rebuild. JavaScriptCore runs on the CPU, so it keeps working while the app is in the background.
///
/// Thread confinement: every JS call goes through `queue` (serial).
final class ScriptEngine {
    static let shared = ScriptEngine()
    static let defaultBase = "https://raw.githubusercontent.com/mattxslv/pillion/feature/nmax-native-navigation/phonejs/"
    private static let files = ["navcore.js", "qc.roads.txt", "qc.route.txt"]

    let queue = DispatchQueue(label: "app.pillion.nativenav.script")
    private var ctx: JSContext?
    private var nav: JSValue?
    private var cmds: [Double] = []     // the frame's draw list (op code + numbers; see draw())
    private var strs: [Any] = []
    private(set) var info = "script not loaded"
    var isReady: Bool { nav != nil }

    var baseURL: String {
        get { UserDefaults.standard.string(forKey: "nativenav.scriptBase") ?? Self.defaultBase }
        set { UserDefaults.standard.set(newValue, forKey: "nativenav.scriptBase") }
    }

    private var cacheDir: URL {
        let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("phonejs")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    /// Call on `queue`. Downloads the newest files when `fetch` (falls back to cache, then to the copy
    /// bundled in the app), evaluates the script and loads the map/route.
    /// Downloads the script files into the cache (blocking, up to ~12 s per file). Any thread: callers that
    /// must not stall the dash run it off `queue`, then `load(fetch: false)` (NativeNavSession.reloadScript).
    func downloadFiles() -> Bool {
        var base = baseURL.trimmingCharacters(in: .whitespaces)
        if !base.hasSuffix("/") { base += "/" }
        for f in Self.files {
            guard let url = URL(string: base + f + "?t=\(Int(Date().timeIntervalSince1970))"),
                  let data = Self.httpGet(url) else { navLog("script: download failed \(base)\(f)"); return false }
            try? data.write(to: cacheDir.appendingPathComponent(f), options: .atomic)   // never read half-written
        }
        return true
    }

    func load(fetch: Bool) {
        var source = "bundled"
        if fetch {
            source = downloadFiles() ? "downloaded \(baseURL)" : "cache (download failed)"
        }
        func read(_ f: String) -> String? {
            if let s = try? String(contentsOf: cacheDir.appendingPathComponent(f), encoding: .utf8) { return s }
            let parts = f.split(separator: ".", maxSplits: 1).map(String.init)
            guard let u = Bundle.main.url(forResource: parts[0], withExtension: parts[1], subdirectory: "phonejs") else { return nil }
            return try? String(contentsOf: u, encoding: .utf8)
        }
        if !fetch && FileManager.default.fileExists(atPath: cacheDir.appendingPathComponent("navcore.js").path) { source = "cache" }
        guard let js = read("navcore.js"), let roads = read("qc.roads.txt"), let route = read("qc.route.txt") else {
            info = "script missing (no download, no cache, no bundled copy)"; nav = nil; navLog(info); return
        }
        pending.removeAll()   // callbacks of the previous script context
        let c = JSContext()!
        c.exceptionHandler = { _, e in navLog("JS exception: \(e?.toString() ?? "?")") }
        let host = JSValue(newObjectIn: c)!
        // Older scripts: a plain JS array (every number crosses as a boxed NSNumber).
        let submit: @convention(block) (JSValue, JSValue) -> Void = { [weak self] a, b in
            self?.cmds = (a.toArray() ?? []).map { ($0 as? NSNumber)?.doubleValue ?? 0 }; self?.strs = b.toArray() ?? []
        }
        // Newer scripts: the first `count` numbers of a Float64Array, copied out in one go (the pointer is
        // only valid while JS is not running, so copy, don't keep).
        let submitTyped: @convention(block) (JSValue, Int, JSValue) -> Void = { [weak self] a, count, b in
            guard let self = self else { return }
            self.strs = b.toArray() ?? []
            let ctxRef = a.context.jsGlobalContextRef
            var exc: JSValueRef? = nil
            if let obj = JSValueToObject(ctxRef, a.jsValueRef, &exc), exc == nil,
               let ptr = JSObjectGetTypedArrayBytesPtr(ctxRef, obj, &exc), exc == nil {
                let len = JSObjectGetTypedArrayLength(ctxRef, obj, &exc)
                let n = max(0, min(count, len))
                let p = ptr.assumingMemoryBound(to: Double.self)
                self.cmds = Array(UnsafeBufferPointer(start: p, count: n))
            } else {
                self.cmds = (a.toArray() ?? []).prefix(max(0, count)).map { ($0 as? NSNumber)?.doubleValue ?? 0 }
            }
        }
        let textWidth: @convention(block) (String, Double, Bool) -> Double = { s, size, bold in
            Double((s as NSString).size(withAttributes: [.font: Self.font(bold, size)]).width)
        }
        let log: @convention(block) (String) -> Void = { navLog("js: \($0)") }
        host.setObject(submit, forKeyedSubscript: "submit" as NSString)
        host.setObject(submitTyped, forKeyedSubscript: "submitTyped" as NSString)
        host.setObject(textWidth, forKeyedSubscript: "textWidth" as NSString)
        host.setObject(log, forKeyedSubscript: "log" as NSString)
        // Small settings the script wants kept across restarts (3D, zoom step): "nativenav.script.<key>".
        let getPref: @convention(block) (String) -> Any = { key in
            UserDefaults.standard.string(forKey: "nativenav.script.\(key)") ?? NSNull()
        }
        let setPref: @convention(block) (String, String) -> Void = { key, value in
            guard key.count < 40 && value.count < 2000 else { return }
            UserDefaults.standard.set(value, forKey: "nativenav.script.\(key)")
        }
        host.setObject(getPref, forKeyedSubscript: "getPref" as NSString)
        host.setObject(setPref, forKeyedSubscript: "setPref" as NSString)
        // Async GET for the online services (search/routing/map). The callback runs on `queue`.
        // Callbacks are held STRONGLY in `pending` until the request finishes: a JSManagedValue owned by
        // this (Swift-only) object is not kept alive by JS, so the garbage collector could drop the callback
        // and the search would never complete (found by the simulator test).
        let fetch: @convention(block) (String, JSValue) -> Void = { [weak self] urlString, cb in
            guard let self = self, let url = URL(string: urlString) else { cb.call(withArguments: [NSNull(), 0]); return }
            var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 45)
            req.setValue("WaypointNMAX/0.1 (personal navigation test)", forHTTPHeaderField: "User-Agent")
            let id = self.hold(cb)
            URLSession.shared.dataTask(with: req) { d, r, _ in
                let code = (r as? HTTPURLResponse)?.statusCode ?? 0
                let body: Any = d.flatMap { String(data: $0, encoding: .utf8) } ?? NSNull()
                self.queue.async {
                    let cb = self.release(id)
                    self.timed("fetch callback \(url.host ?? "")") { cb?.call(withArguments: [body, code]) }
                }
            }.resume()
        }
        host.setObject(fetch, forKeyedSubscript: "fetch" as NSString)
        // Async POST (Google Routes API, when the rider entered a key). `headers` is a JSON object.
        let post: @convention(block) (String, String, String, JSValue) -> Void = { [weak self] urlString, body, headers, cb in
            guard let self = self, let url = URL(string: urlString) else { cb.call(withArguments: [NSNull(), 0]); return }
            var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 15)
            req.httpMethod = "POST"
            req.httpBody = body.data(using: .utf8)
            req.setValue("WaypointNMAX/0.1 (personal navigation test)", forHTTPHeaderField: "User-Agent")
            if let d = headers.data(using: .utf8), let h = (try? JSONSerialization.jsonObject(with: d)) as? [String: String] {
                for (k, v) in h { req.setValue(v, forHTTPHeaderField: k) }
            }
            if let b = Bundle.main.bundleIdentifier { req.setValue(b, forHTTPHeaderField: "X-Ios-Bundle-Identifier") }
            let id = self.hold(cb)
            URLSession.shared.dataTask(with: req) { d, r, _ in
                let code = (r as? HTTPURLResponse)?.statusCode ?? 0
                let text: Any = d.flatMap { String(data: $0, encoding: .utf8) } ?? NSNull()
                self.queue.async {
                    let cb = self.release(id)
                    self.timed("post callback \(url.host ?? "")") { cb?.call(withArguments: [text, code]) }
                }
            }.resume()
        }
        host.setObject(post, forKeyedSubscript: "post" as NSString)
        // [lifecycle] Google SHORT links only (maps.app.goo.gl, goo.gl/maps, g.co/kgs): read the redirect target,
        // never the page (ShortLinkResolver, docs/GOOGLE_SHARE_REVIEW.md §5). Any other URL - full Google and Apple
        // Maps links included - is not fetched: cb(null) and the script parses the link locally.
        // [wave 3, review #10] cb(url) = the Maps target; cb("") = opened but not a Google Maps place (consent page,
        // 404, other host) or short links turned off: permanent, ask the rider to type the place; cb(null) = network
        // failure (retryable), and also any non-short URL (an older script then parses it locally, as before).
        let resolve: @convention(block) (String, JSValue) -> Void = { [weak self] urlString, cb in
            guard let self = self, let url = URL(string: urlString), ShareLinks.isShortLink(url) else {
                cb.call(withArguments: [NSNull()]); return
            }
            guard ShortLinkResolver.enabled else { cb.call(withArguments: [""]); return }
            let id = self.hold(cb)
            ShortLinkResolver.resolve(url) { result in
                let final: Any = result ?? NSNull()
                self.queue.async { self.release(id)?.call(withArguments: [final]) }
            }
        }
        host.setObject(resolve, forKeyedSubscript: "resolve" as NSString)
        // [perf] A one-shot timer on `queue` (navcore Work.kt): destination search slices (~40 ms each) also run
        // between dash frames, so a search finishes sooner without one long slice. The dash frames share this
        // serial queue, so a frame waits at most one slice. Callback held strongly until it fires (see fetch).
        let later: @convention(block) (Double, JSValue) -> Void = { [weak self] ms, cb in
            guard let self = self else { return }
            let id = self.hold(cb)
            self.queue.asyncAfter(deadline: .now() + max(0, min(ms, 60_000)) / 1000) {
                let cb = self.release(id)
                self.timed("search work") { cb?.call(withArguments: []) }
            }
        }
        host.setObject(later, forKeyedSubscript: "later" as NSString)
        installFileHost(host)
        c.setObject(host, forKeyedSubscript: "NavHost" as NSString)
        c.evaluateScript("var console = { log: function(s){ NavHost.log(String(s)); }, warn: function(s){ NavHost.log('WARN ' + s); }, error: function(s){ NavHost.log('ERROR ' + s); } };")
        c.evaluateScript(js)
        guard let cls = c.evaluateScript("navcore.app.pillion.nav.js.PhoneNav"), !cls.isUndefined,
              let n = cls.construct(withArguments: []) else {
            info = "script loaded but PhoneNav not found (\(source))"; nav = nil; navLog(info); return
        }
        let summary = n.invokeMethod("load", withArguments: [roads, route])?.toString() ?? "?"
        ctx = c; nav = n
        info = "\(summary) — \(source) — \(js.count / 1024) KB"
        navLog("script: \(info)")
        // Personal verified destinations (stored by the app, outside the map packs) and the DEBUG demo destination.
        setPersonalPlaces(PersonalPlacesStore.engineJSON())
        if let demo = Self.confirmDemoJSON { setConfirmDemo(demo) }
    }

    // All below: call on `queue`.

    func startDemo(kmh: Double) { nav?.invokeMethod("startDemo", withArguments: [kmh]) }
    func startLive() { nav?.invokeMethod("startLive", withArguments: []) }
    func navigateTo(_ q: String, lat: Double, lon: Double, simulate: Bool) {
        timed("navigateTo") { nav?.invokeMethod("navigateTo", withArguments: [q, lat, lon, simulate]) }
    }
    /// Offline place suggestions (JSON array); "[]" when the script/pack can't (older script). Call on `queue`.
    func suggest(_ q: String, lat: Double, lon: Double) -> String {
        guard let n = nav, n.hasProperty("suggest") else { return "[]" }
        return n.invokeMethod("suggest", withArguments: [q, lat, lon])?.toString() ?? "[]"
    }
    /// Offline + online (Photon) suggestions; `done` runs on `queue`. Call on `queue`.
    func suggestOnline(_ q: String, lat: Double, lon: Double, done: @escaping (String) -> Void) {
        guard let n = nav, n.hasProperty("suggestOnline"), let ctx = n.context else { done("[]"); return }
        let cb: @convention(block) (String) -> Void = { done($0) }
        n.invokeMethod("suggestOnline", withArguments: [q, lat, lon, JSValue(object: cb, in: ctx) as Any])
    }
    /// Search (results list): places of that name near the rider first (navcore searchPlaces).
    func searchPlaces(_ q: String, lat: Double, lon: Double, done: @escaping (String) -> Void) {
        guard let n = nav, n.hasProperty("searchPlaces"), let ctx = n.context else { suggestOnline(q, lat: lat, lon: lon, done: done); return }
        let cb: @convention(block) (String) -> Void = { done($0) }
        n.invokeMethod("searchPlaces", withArguments: [q, lat, lon, JSValue(object: cb, in: ctx) as Any])
    }
    func preloadPlaces() { if let n = nav, n.hasProperty("preloadPlaces") { timed("preloadPlaces") { n.invokeMethod("preloadPlaces", withArguments: []) } } }
    var placesAttribution: String {
        guard let n = nav, n.hasProperty("placesAttribution") else { return "" }
        return n.forProperty("placesAttribution")?.toString() ?? ""
    }
    func navigateToPlace(_ name: String, placeLat: Double, placeLon: Double, lat: Double, lon: Double, simulate: Bool) {
        timed("navigateToPlace") { nav?.invokeMethod("navigateToPlace", withArguments: [name, placeLat, placeLon, lat, lon, simulate]) }
    }
    func navigateShared(_ text: String, lat: Double, lon: Double, simulate: Bool) {
        timed("navigateShared") { nav?.invokeMethod("navigateShared", withArguments: [text, lat, lon, simulate]) }
    }
    // [lifecycle hook, acc/lifecycle — minimal; owned by NativeNavSession's request queue]
    /// Contract call `submitRequest(reqId, text, lat, lon, accuracyM, source)` (docs/DESTINATION_MODEL.md);
    /// lat/lon/accuracyM may be NaN. false = the loaded script has no submitRequest (older script: the caller
    /// falls back to navigateShared / navigateTo). Call on `queue`.
    func submitRequest(_ reqId: String, text: String, lat: Double, lon: Double, accuracyM: Double, source: String) -> Bool {
        guard let n = nav, n.hasProperty("submitRequest") else { return false }
        timed("submitRequest") { n.invokeMethod("submitRequest", withArguments: [reqId, text, lat, lon, accuracyM, source]) }
        return true
    }
    /// Navigation state as JSON (for bug reports).
    func debugState() -> String { nav?.invokeMethod("debugState", withArguments: [])?.toString() ?? "{\"script\":\"not loaded\"}" }
    var navStatus: String { nav?.forProperty("status")?.toString() ?? "" }
    /// Dash text strip: true = current road name, false = blank (script property `stripText`).
    func setStripRoadName(_ on: Bool) { nav?.setValue(on ? NSNull() : " ", forProperty: "stripText") }
    func setTheme(_ t: String) { nav?.setValue(t, forProperty: "theme") }
    func setLayout(full: Bool) { nav?.setValue(full ? "full" : "panel", forProperty: "layout") }
    /// How long after a frame is drawn the dash shows it (ms); the script moves the rider that far ahead.
    func setDisplayLatency(_ ms: Double) { nav?.setValue(ms, forProperty: "displayLatencyMs") }
    /// Avoid tolls / expressways (older scripts without it: ignored).
    func setRouteOptions(tolls: Bool, highways: Bool) {
        if let n = nav, n.hasProperty("setRouteOptions") { n.invokeMethod("setRouteOptions", withArguments: [tolls, highways]) }
    }
    /// JPEG-light map style level (0 = full OSM look, 2 = softer edges + lighter buildings, ~20 % smaller frames).
    func setStyleLite(_ level: Int) { nav?.setValue(level, forProperty: "styleLite") }
    /// The app's pacing cap (frames per second, 0 = none); the script steers map detail relative to it.
    func setTargetFps(_ fps: Int) { nav?.setValue(Double(fps), forProperty: "targetFps") }
    /// Handlebar/app command: zoomIn, zoomOut, overview, satellite, start, stop, home, work.
    @discardableResult func command(_ name: String) -> String {
        timed("command \(name)") { nav?.invokeMethod("command", withArguments: [name]) }?.toString() ?? ""
    }
    func setPlaces(home: String, work: String) {
        nav?.setValue(home, forProperty: "homeQuery"); nav?.setValue(work, forProperty: "workQuery")
    }

    // JS callbacks of in-flight requests, kept alive until they are called. Queue-confined.
    private var pending: [Int: JSValue] = [:]
    private var nextPending = 0
    private func hold(_ cb: JSValue) -> Int { nextPending += 1; pending[nextPending] = cb; return nextPending }
    private func release(_ id: Int) -> JSValue? { pending.removeValue(forKey: id) }

    // Satellite tiles: downloaded on demand, decoded on the CPU, cached in memory. Queue-confined.
    private var tileCache: [String: CGImage] = [:]
    private var tileOrder: [String] = []
    private var tileLoading = Set<String>()

    private func tileImage(_ url: String) -> CGImage? {
        if let img = tileCache[url] { return img }
        guard !tileLoading.contains(url), tileLoading.count < 8, let u = URL(string: url) else { return nil }
        tileLoading.insert(url)
        var req = URLRequest(url: u, cachePolicy: .returnCacheDataElseLoad, timeoutInterval: 20)
        req.setValue("WaypointNMAX/0.1 (personal navigation test)", forHTTPHeaderField: "User-Agent")
        URLSession.shared.dataTask(with: req) { [weak self] d, r, _ in
            var img: CGImage?
            if let d = d, (r as? HTTPURLResponse)?.statusCode == 200, let src = CGImageSourceCreateWithData(d as CFData, nil) {
                img = CGImageSourceCreateImageAtIndex(src, 0, [kCGImageSourceShouldCacheImmediately: true] as CFDictionary)
            }
            self?.queue.async {
                guard let self = self else { return }
                self.tileLoading.remove(url)
                if let img = img {
                    self.tileCache[url] = img; self.tileOrder.append(url)
                    if self.tileOrder.count > 200 { self.tileCache.removeValue(forKey: self.tileOrder.removeFirst()) }
                }
            }
        }.resume()
        return nil
    }

    private static func uiColor(_ v: UInt32) -> UIColor {
        UIColor(red: CGFloat((v >> 16) & 0xff) / 255, green: CGFloat((v >> 8) & 0xff) / 255,
                blue: CGFloat(v & 0xff) / 255, alpha: CGFloat((v >> 24) & 0xff) / 255)
    }
    func deviate() -> Bool { nav?.invokeMethod("deviate", withArguments: [])?.toBool() ?? false }

    func onLocation(_ l: CLLocationLike) {
        nav?.invokeMethod("onLocation", withArguments: [l.timeMs, l.lat, l.lon, l.speed, l.course, l.accuracy, l.compass])
    }

    func nativeFrames(nowMs: Double) -> [[UInt8]] {
        guard let arr = nav?.invokeMethod("nativeFramesHex", withArguments: [nowMs])?.toArray() as? [String] else { return [] }
        return arr.map { NaviLite.hexB($0) }
    }

    /// Renders one frame (CPU, CoreGraphics) and returns it, plus the engine's status line.
    /// Last frame's timings in ms (script / CoreGraphics drawing / draw-op count), for slow-frame logs.
    private(set) var lastJsMs = 0.0, lastDrawMs = 0.0, lastOps = 0

    /// Times a JS call and logs it when slow (> 250 ms), e.g. a search or a map download being parsed.
    @discardableResult
    private func timed(_ what: String, _ body: () -> JSValue?) -> JSValue? {
        let t0 = CFAbsoluteTimeGetCurrent()
        let r = body()
        let ms = (CFAbsoluteTimeGetCurrent() - t0) * 1000
        if ms > 250 { navLog("SLOW JS \(what): \(Int(ms)) ms") }
        return r
    }

    func render(width: Int, height: Int, nowMs: Double) -> (CGImage?, String) {
        guard let n = nav else { return (nil, "no script") }
        let t0 = CFAbsoluteTimeGetCurrent()
        let status = n.invokeMethod("frame", withArguments: [nowMs, width, height])?.toString() ?? "?"
        let t1 = CFAbsoluteTimeGetCurrent()
        defer {
            lastJsMs = (t1 - t0) * 1000; lastDrawMs = (CFAbsoluteTimeGetCurrent() - t1) * 1000; lastOps = cmds.count
        }
        guard let ctx = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                  space: CGColorSpaceCreateDeviceRGB(),
                                  bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return (nil, status) }
        ctx.translateBy(x: 0, y: CGFloat(height)); ctx.scaleBy(x: 1, y: -1)
        // Street names are drawn a letter at a time along the road; with glyphs snapped to whole pixels each
        // letter jumps on its own as the map moves ("dancing" labels). Sub-pixel glyph positions keep them still.
        ctx.setAllowsFontSubpixelPositioning(true); ctx.setShouldSubpixelPositionFonts(true)
        ctx.setAllowsFontSubpixelQuantization(false); ctx.setShouldSubpixelQuantizeFonts(false)
        UIGraphicsPushContext(ctx)
        draw(ctx)
        UIGraphicsPopContext()
        return (ctx.makeImage(), status)
    }

    /// Phone-size overview of the destination (route choice or the active route), drawn by the script at
    /// `width` x `height` logical pixels and rasterised at `scale` x (vector ops, so text and roads stay
    /// sharp). nil when there is no destination. Engine queue.
    func renderOverview(width: Int, height: Int, scale: Int, nowMs: Double) -> CGImage? {
        guard let n = nav, has("overviewFrame") else { return nil }
        let st = n.invokeMethod("overviewFrame", withArguments: [nowMs, width, height])?.toString() ?? ""
        guard !st.isEmpty, st != "undefined" else { return nil }
        return rasterize(width: width, height: height, scale: CGFloat(scale))
    }

    /// Draws the current draw list at `width` x `height` logical pixels times `scale` (may be fractional).
    fileprivate func rasterize(width: Int, height: Int, scale: CGFloat) -> CGImage? {
        let pw = max(1, Int((CGFloat(width) * scale).rounded())), ph = max(1, Int((CGFloat(height) * scale).rounded()))
        guard let ctx = CGContext(data: nil, width: pw, height: ph, bitsPerComponent: 8, bytesPerRow: 0,
                                  space: CGColorSpaceCreateDeviceRGB(),
                                  bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return nil }
        let sx = CGFloat(pw) / CGFloat(max(1, width)), sy = CGFloat(ph) / CGFloat(max(1, height))
        ctx.translateBy(x: 0, y: CGFloat(ph)); ctx.scaleBy(x: sx, y: -sy)
        ctx.setAllowsFontSubpixelPositioning(true); ctx.setShouldSubpixelPositionFonts(true)
        UIGraphicsPushContext(ctx)
        draw(ctx)
        UIGraphicsPopContext()
        return ctx.makeImage()
    }
    /// {state, label, how, verified, km, min, routes} of the current destination ("" before the script runs).
    /// [wave 3, review #12] "" when the script returns nothing (undefined / null); the JSON itself is never altered.
    var destinationInfo: String {
        guard let v = nav?.invokeMethod("destinationInfo", withArguments: []), !v.isUndefined, !v.isNull else { return "" }
        return v.toString() ?? ""
    }

    /// Live guidance for the phone's navigation view (PhoneNav.navInfo); "" with an older script.
    var navInfo: String {
        guard has("navInfo"), let v = nav?.invokeMethod("navInfo", withArguments: []), !v.isUndefined, !v.isNull else { return "" }
        return v.toString() ?? ""
    }
    /// Route choice made on the phone (PhoneNav.chooseRoute).
    func chooseRoute(_ index: Int) {
        guard has("chooseRoute") else { return }
        nav?.invokeMethod("chooseRoute", withArguments: [index])
    }

    /// Route lines for the native home map (PhoneNav.mapOverlay); "" with an older script.
    var mapOverlay: String {
        guard has("mapOverlay"), let v = nav?.invokeMethod("mapOverlay", withArguments: []), !v.isUndefined, !v.isNull else { return "" }
        return v.toString() ?? ""
    }

    private func draw(_ g: CGContext) {
        let c = cmds
        var i = 0
        var clipDepth = 0
        func num() -> CGFloat { let v = i < c.count ? c[i] : 0; i += 1; return CGFloat(v) }
        func rgba() -> UInt32 { let v = i < c.count ? c[i] : 0; i += 1; return UInt32(truncatingIfNeeded: Int64(v)) }
        func color() -> CGColor {
            let v = rgba()
            return CGColor(srgbRed: CGFloat((v >> 16) & 0xff) / 255, green: CGFloat((v >> 8) & 0xff) / 255,
                           blue: CGFloat(v & 0xff) / 255, alpha: CGFloat((v >> 24) & 0xff) / 255)
        }
        func points(_ n: Int) -> [CGPoint] { (0..<n).map { _ in let x = num(); let y = num(); return CGPoint(x: x, y: y) } }
        while i < c.count {
            let op = Int(num())
            switch op {
            case 1: let r = CGRect(x: num(), y: num(), width: num(), height: num()); g.setFillColor(color()); g.fill(r)
            case 2:
                let r = CGRect(x: num(), y: num(), width: num(), height: num()); let rad = num()
                g.setFillColor(color()); g.addPath(CGPath(roundedRect: r, cornerWidth: rad, cornerHeight: rad, transform: nil)); g.fillPath()
            case 3:
                let n = Int(num()); let w = num(); let col = color(); let p = points(n)
                g.setLineWidth(w); g.setLineCap(.round); g.setLineJoin(.round); g.setStrokeColor(col)
                g.addLines(between: p); g.strokePath()
            case 4:
                let n = Int(num()); let col = color(); let p = points(n)
                g.setFillColor(col); g.addLines(between: p); g.closePath(); g.fillPath()
            case 5:
                let cx = num(), cy = num(), r = num()
                g.setFillColor(color()); g.fillEllipse(in: CGRect(x: cx - r, y: cy - r, width: 2 * r, height: 2 * r))
            case 6:
                let cx = num(), cy = num(), r = num(), w = num()
                g.setStrokeColor(color()); g.setLineWidth(w); g.strokeEllipse(in: CGRect(x: cx - r, y: cy - r, width: 2 * r, height: 2 * r))
            case 7:
                let idx = Int(num()); let x = num(); let y = num(); let size = num()
                let v = rgba()
                let bold = num() != 0; let align = Int(num())
                let s = (idx < strs.count ? strs[idx] as? String : nil) ?? ""
                let f = Self.font(bold, Double(size))
                let attrs: [NSAttributedString.Key: Any] = [.font: f, .foregroundColor: UIColor(
                    red: CGFloat((v >> 16) & 0xff) / 255, green: CGFloat((v >> 8) & 0xff) / 255,
                    blue: CGFloat(v & 0xff) / 255, alpha: CGFloat((v >> 24) & 0xff) / 255)]
                let w = (s as NSString).size(withAttributes: attrs).width
                let dx: CGFloat = align == 1 ? -w / 2 : (align == 2 ? -w : 0)
                (s as NSString).draw(at: CGPoint(x: x + dx, y: y - f.ascender), withAttributes: attrs)
            case 8:
                if clipDepth > 0 { g.restoreGState(); clipDepth -= 1 }
                let r = CGRect(x: num(), y: num(), width: num(), height: num())
                g.saveGState(); clipDepth += 1; g.clip(to: r)
            case 9: while clipDepth > 0 { g.restoreGState(); clipDepth -= 1 }
            case 10:
                // Map tile: 256x256 image with affine (a b c d e f), clipped in tile space to a triangle
                // (u0v0 u1v1 u2v2) or, if quad, the parallelogram on those three corners.
                let idx = Int(num()); let quad = num() != 0
                let u0 = num(), v0 = num(), u1 = num(), v1 = num(), u2 = num(), v2 = num()
                let a = num(), b = num(), cc = num(), d = num(), e = num(), f = num()
                let url = (idx < strs.count ? strs[idx] as? String : nil) ?? ""
                if let img = tileImage(url) {
                    g.saveGState()
                    g.concatenate(CGAffineTransform(a: a, b: b, c: cc, d: d, tx: e, ty: f))
                    var pts = [CGPoint(x: u0, y: v0), CGPoint(x: u1, y: v1)]
                    if quad { pts.append(CGPoint(x: u1 + u2 - u0, y: v1 + v2 - v0)) }
                    pts.append(CGPoint(x: u2, y: v2))
                    g.addLines(between: pts); g.closePath(); g.clip()
                    g.translateBy(x: 0, y: 256); g.scaleBy(x: 1, y: -1)   // CG draws images bottom-up
                    g.interpolationQuality = .medium
                    g.draw(img, in: CGRect(x: 0, y: 0, width: 256, height: 256))
                    g.restoreGState()
                }
            case 11:
                // Map label: centred, rotated text with a halo.
                let idx = Int(num()); let x = num(), y = num(), size = num()
                let v = rgba()
                let bold = num() != 0; let ang = num()
                let hv = rgba()
                let s = (idx < strs.count ? strs[idx] as? String : nil) ?? ""
                let f = Self.font(bold, Double(size))
                let w = (s as NSString).size(withAttributes: [.font: f]).width
                let at = CGPoint(x: -w / 2, y: -f.lineHeight / 2)
                g.saveGState(); g.translateBy(x: x, y: y); g.rotate(by: ang)
                (s as NSString).draw(at: at, withAttributes: [.font: f, .strokeColor: Self.uiColor(hv), .strokeWidth: 30])
                (s as NSString).draw(at: at, withAttributes: [.font: f, .foregroundColor: Self.uiColor(v)])
                g.restoreGState()
            default: navLog("script: unknown draw op \(op) — stopping frame"); return
            }
        }
        while clipDepth > 0 { g.restoreGState(); clipDepth -= 1 }
    }

    private static func font(_ bold: Bool, _ size: Double) -> UIFont {
        bold ? .boldSystemFont(ofSize: CGFloat(size)) : .systemFont(ofSize: CGFloat(size))
    }

    private static func httpGet(_ url: URL) -> Data? {
        var out: Data?
        let sem = DispatchSemaphore(value: 0)
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 10)
        req.httpMethod = "GET"
        URLSession.shared.dataTask(with: req) { d, r, _ in
            if let h = r as? HTTPURLResponse, h.statusCode == 200 { out = d }
            sem.signal()
        }.resume()
        _ = sem.wait(timeout: .now() + 12)
        return out
    }

    // Web screens bridge state (the bridge itself is in the extension below; extensions can't hold stored properties)
    var onBridgeCallback: ((Int, String) -> Void)?
    private var bridgeFn: JSValue?
    private var bridgeMk: JSValue?
    private weak var bridgeCtx: JSContext?
}

// MARK: - Files for the script (offline map pack)
// Generic on purpose: the script decides what to download and how to read it, so map format changes
// arrive with "Reload script" instead of a new app build.
extension ScriptEngine {
    /// Application Support/maps: kept across launches, excluded from iCloud backup.
    static var mapsDir: URL {
        let d = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("maps")
        if !FileManager.default.fileExists(atPath: d.path) {
            try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
            var u = d; var v = URLResourceValues(); v.isExcludedFromBackup = true; try? u.setResourceValues(v)
        }
        return d
    }

    /// Only plain file names inside mapsDir (no paths).
    static func mapFile(_ name: String) -> URL? {
        guard !name.isEmpty, name.count < 100, !name.hasPrefix("."),
              name.allSatisfy({ $0.isASCII && ($0.isLetter || $0.isNumber || "._-".contains($0)) }) else { return nil }
        return mapsDir.appendingPathComponent(name)
    }

    static func mapFileSize(_ name: String) -> Double {
        guard let u = mapFile(name), let a = try? FileManager.default.attributesOfItem(atPath: u.path),
              let s = a[.size] as? NSNumber else { return -1 }
        return s.doubleValue
    }

    fileprivate func installFileHost(_ host: JSValue) {
        let fileSize: @convention(block) (String) -> Double = { Self.mapFileSize($0) }
        let deleteFile: @convention(block) (String) -> Bool = { name in
            guard let u = Self.mapFile(name) else { return false }
            return (try? FileManager.default.removeItem(at: u)) != nil
        }
        // readChunk(name, offset, length, inflate) -> UTF-8 text or null. inflate = raw DEFLATE blob.
        let readChunk: @convention(block) (String, Double, Double, Bool) -> Any = { name, off, len, inflate in
            guard let u = Self.mapFile(name), off >= 0, len > 0, len < 64_000_000,
                  let h = try? FileHandle(forReadingFrom: u) else { return NSNull() }
            defer { try? h.close() }
            do {
                try h.seek(toOffset: UInt64(off))
                guard let d = try h.read(upToCount: Int(len)), d.count == Int(len) else { return NSNull() }
                let out: Data = try (inflate ? (d as NSData).decompressed(using: .zlib) as Data : d)
                return String(data: out, encoding: .utf8) ?? NSNull()
            } catch { return NSNull() }
        }
        // download(url, name, cb(done, bytes, error)): progress calls (done = false) about twice a second,
        // then one final call. The file only appears under `name` when complete.
        let download: @convention(block) (String, String, JSValue) -> Void = { [weak self] urlString, name, cb in
            guard let self = self, let url = URL(string: urlString), let dst = Self.mapFile(name) else {
                cb.call(withArguments: [true, 0, "bad URL or file name"]); return
            }
            let id = self.hold(cb)
            var finished = false
            var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 60)
            req.setValue("WaypointNMAX/0.1 (personal navigation test)", forHTTPHeaderField: "User-Agent")
            let task = URLSession.shared.downloadTask(with: req) { tmp, r, err in
                let code = (r as? HTTPURLResponse)?.statusCode ?? 0
                var msg: String?
                if let tmp = tmp, code == 200 {
                    try? FileManager.default.removeItem(at: dst)
                    do { try FileManager.default.moveItem(at: tmp, to: dst) } catch { msg = "save failed: \(error.localizedDescription)" }
                } else { msg = err?.localizedDescription ?? "HTTP \(code)" }
                let size = Self.mapFileSize(name)
                self.queue.async {
                    finished = true
                    self.release(id)?.call(withArguments: [true, max(size, 0), msg ?? NSNull()])
                }
            }
            task.resume()
            func tick() {
                self.queue.asyncAfter(deadline: .now() + 0.5) {
                    guard !finished else { return }
                    self.pending[id]?.call(withArguments: [false, Double(task.countOfBytesReceived), NSNull()])
                    tick()
                }
            }
            tick()
        }
        host.setObject(fileSize, forKeyedSubscript: "fileSize" as NSString)
        host.setObject(deleteFile, forKeyedSubscript: "deleteFile" as NSString)
        host.setObject(readChunk, forKeyedSubscript: "readChunk" as NSString)
        host.setObject(download, forKeyedSubscript: "download" as NSString)
    }

    // Offline map controls for the app panel (implemented in the script). Call on `queue`.
    func downloadMap() { nav?.invokeMethod("downloadMap", withArguments: []) }
    func deleteMap() { nav?.invokeMethod("deleteMap", withArguments: []) }
    var mapStatus: String { nav?.forProperty("mapStatus")?.toString().replacingOccurrences(of: "undefined", with: "") ?? "" }
    /// Offline download progress 0...1, or -1 when none is running (or the script is older than the property).
    var downloadProgress: Double {
        guard let v = nav?.forProperty("downloadProgress"), v.isNumber else { return -1 }
        let d = v.toDouble()
        return d.isFinite ? d : -1
    }
    /// "Did you mean?" choices after an unsure share (JSON, see PhoneNav.shareChoices); "" when none.
    var shareChoices: String { nav?.forProperty("shareChoices")?.toString().replacingOccurrences(of: "undefined", with: "") ?? "" }

    // MARK: Web screens bridge (WebShell.swift, phonejs/appbridge.js)
    /// Callbacks the page passed in (args {"__wpcb": id}), with the JSON array of their arguments. Engine queue.
    /// Same code as fakeNative in phonejs/appbridge.js (the browser test of this bridge): keep them identical.
    static let bridgeJS = """
    (function (nav, mk, s) {
      try {
        var q = JSON.parse(s), v;
        if (q.op === 'get') { v = nav[q.k]; return JSON.stringify(typeof v === 'function' ? { fn: true } : { v: v === undefined ? null : v }); }
        if (q.op === 'set') { nav[q.k] = q.v; return '{}'; }
        if (q.op === 'call') {
          var a = (q.args || []).map(function (x) { return x && typeof x === 'object' && x.__wpcb != null ? mk(x.__wpcb) : x; });
          v = nav[q.k].apply(nav, a); return JSON.stringify({ v: v === undefined ? null : v });
        }
        return JSON.stringify({ err: 'bad op ' + q.op });
      } catch (e) { return JSON.stringify({ err: String(e) }); }
    })
    """
    /// Engine queue. One page request ({op: get|set|call, k, v, args}) against the script's PhoneNav; JSON answer.
    func bridge(_ json: String) -> String {
        guard let ctx = ctx, let nav = nav else { return "{\"err\":\"script not loaded\"}" }
        if bridgeCtx !== ctx || bridgeFn == nil || bridgeMk == nil {
            bridgeFn = ctx.evaluateScript(Self.bridgeJS)
            let send: @convention(block) (Int, String) -> Void = { [weak self] id, args in self?.onBridgeCallback?(id, args) }
            bridgeMk = ctx.evaluateScript("(function (send) { return function (id) { return function () { send(id, JSON.stringify(Array.prototype.slice.call(arguments))); }; }; })")?
                .call(withArguments: [unsafeBitCast(send, to: AnyObject.self)])
            bridgeCtx = ctx
        }
        guard let fn = bridgeFn, let mk = bridgeMk else { return "{\"err\":\"bridge failed\"}" }
        return fn.call(withArguments: [nav, mk, json])?.toString() ?? "{\"err\":\"no answer\"}"
    }
}

/// Plain values copied off a CLLocation on the main thread, safe to hand to the script queue.
/// One Google short-link lookup (docs/GOOGLE_SHARE_REVIEW.md §5): a single GET in an ephemeral session (no cookies,
/// no cache, no retries) with the app's own User-Agent. Redirects are followed only between short-link hosts (at
/// most 3 hops); at the first redirect to anything else the target URL is taken from the redirect (the Location
/// header) and the request is stopped, so the target page is never loaded. A target that is not a Google Maps page
/// (e.g. a consent page) counts as "not opened": the share then falls back to its text / "type the place".
/// Coordinates in the target are never logged (ShareLinks.redactURL) and never used (MapLinks takes text only).
final class ShortLinkResolver: NSObject, URLSessionTaskDelegate {
    static let userAgent = "Waypoint/1.0 (personal navigation; github.com/mattxslv/pillion)"
    /// Shared with navcore (Prefs "resolveShortLinks" = UserDefaults "nativenav.script.resolveShortLinks"); "0" = off.
    static let prefKey = "nativenav.script.resolveShortLinks"
    static var enabled: Bool { UserDefaults.standard.string(forKey: prefKey) != "0" }

    private var target: URL?      // delegate queue
    private var hops = 0          // delegate queue

    /// `done` runs on a URLSession queue with the target URL string, "" (opened, but not a Google Maps place) or
    /// nil (no answer: offline, timeout, DNS - retryable).
    static func resolve(_ url: URL, done: @escaping (String?) -> Void) {
        let r = ShortLinkResolver()
        let cfg = URLSessionConfiguration.ephemeral
        cfg.httpCookieAcceptPolicy = .never
        cfg.httpShouldSetCookies = false
        cfg.httpCookieStorage = nil
        cfg.urlCache = nil
        cfg.requestCachePolicy = .reloadIgnoringLocalCacheData
        cfg.timeoutIntervalForRequest = 12
        cfg.timeoutIntervalForResource = 15
        cfg.waitsForConnectivity = false
        let session = URLSession(configuration: cfg, delegate: r, delegateQueue: nil)
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.setValue(userAgent, forHTTPHeaderField: "User-Agent")
        session.dataTask(with: req) { _, response, error in
            let http = response as? HTTPURLResponse
            var final = r.target
            if final == nil, let h = http, (300..<400).contains(h.statusCode),
               let loc = h.value(forHTTPHeaderField: "Location") {
                final = URL(string: loc, relativeTo: url)?.absoluteURL
            }
            if let f = final, !ShareLinks.isMapsTarget(f) { final = nil }
            let result: String?
            let outcome: String
            if let f = final {
                result = f.absoluteString; outcome = ShareLinks.redactURL(f.absoluteString)
            } else if http == nil {
                result = nil; outcome = "no answer (\(error?.localizedDescription ?? "unknown error")), retryable"
            } else {
                result = ""; outcome = "opened, but not a Google Maps place (HTTP \(http?.statusCode ?? 0))"
            }
            navLog("share: short link \(url.host ?? "") -> \(outcome)")
            done(result)
        }.resume()
        session.finishTasksAndInvalidate()
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        hops += 1
        guard let next = request.url else { completionHandler(nil); return }
        if let h = next.host, ShareLinks.isShortLinkHost(h), hops <= 3 {
            var again = request
            again.setValue(Self.userAgent, forHTTPHeaderField: "User-Agent")
            completionHandler(again)        // one more short-link hop
            return
        }
        target = next
        completionHandler(nil)              // stop here: the target page is not downloaded
    }
}

struct CLLocationLike {
    let timeMs: Double, lat: Double, lon: Double, speed: Double, course: Double, accuracy: Double
    /** Compass (true heading when available), degrees, or -1. */
    var compass: Double = -1
}

// MARK: - Destination confirmation (docs/DESTINATION_MODEL.md, docs/CONFIRM_SCREEN.md)
// The JS API may be older than the app: every call checks that PhoneNav has the function and otherwise
// reports "missing" so the caller can fall back (DestinationController). All: call on `queue`.
extension ScriptEngine {
    /// True when the loaded script's PhoneNav has a function `name`.
    func has(_ name: String) -> Bool {
        guard let n = nav, let f = n.objectForKeyedSubscript(name) else { return false }
        return !f.isUndefined && !f.isNull
    }

    /// Calls PhoneNav.`name`(args) if the script has it; nil (and a log line) when it does not.
    @discardableResult
    func callIfPresent(_ name: String, _ args: [Any]) -> JSValue? {
        guard has(name) else { navLog("script: \(name) not in this script (older navcore.js)"); return nil }
        return timed(name) { nav?.invokeMethod(name, withArguments: args) }
    }

    struct ConfirmRender {
        let image: CGImage?
        /// JSON status from ConfirmMap.frame: {ok, loading, data, zoom, lat, lon, ms, hits}.
        let status: String
        let jsMs: Double
        let drawMs: Double
    }

    /// The interactive confirmation map at `width` x `height` points, rasterised at `scale`. nil when the
    /// script has no confirmFrame (older script: use renderOverview). NaN centre = "on the destination".
    func renderConfirm(width: Int, height: Int, scale: CGFloat, lat: Double, lon: Double, zoom: Double,
                       dark: Bool, nowMs: Double, inset: CGSize = .zero) -> ConfirmRender? {
        guard let n = nav, has("confirmFrame") else { return nil }
        n.setValue(dark, forProperty: "confirmDark")
        // Older scripts ignore these (they then draw attribution in the hidden margin; harmless).
        n.setValue(Double(inset.width), forProperty: "confirmInsetX")
        n.setValue(Double(inset.height), forProperty: "confirmInsetY")
        let t0 = CFAbsoluteTimeGetCurrent()
        let st = n.invokeMethod("confirmFrame", withArguments: [nowMs, width, height, lat, lon, zoom])?.toString() ?? ""
        let t1 = CFAbsoluteTimeGetCurrent()
        guard !st.isEmpty, st != "undefined" else { return ConfirmRender(image: nil, status: "", jsMs: (t1 - t0) * 1000, drawMs: 0) }
        let img = rasterize(width: width, height: height, scale: scale)
        let t2 = CFAbsoluteTimeGetCurrent()
        let r = ConfirmRender(image: img, status: st, jsMs: (t1 - t0) * 1000, drawMs: (t2 - t1) * 1000)
        if r.jsMs + r.drawMs > 150 { navLog("SLOW confirm map: js \(Int(r.jsMs)) ms, draw \(Int(r.drawMs)) ms, \(cmds.count) numbers") }
        return r
    }

    func setPersonalPlaces(_ json: String) {
        guard has("setPersonalPlaces") else { return }
        timed("setPersonalPlaces") { nav?.invokeMethod("setPersonalPlaces", withArguments: [json]) }
    }

    /// DEBUG demo destination (`-WaypointDemoConfirm`): kept across script reloads.
    static var confirmDemoJSON: String?

    /// Hands the demo destinationInfo JSON to the confirmation map (ConfirmMap.kt `confirmSetDemoInfo`).
    func setConfirmDemo(_ json: String) {
        guard let c = ctx, let f = c.evaluateScript("navcore.app.pillion.nav.js.confirmSetDemoInfo"), !f.isUndefined else { return }
        f.call(withArguments: [json])
    }
}
