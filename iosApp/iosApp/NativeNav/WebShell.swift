import SwiftUI
import WebKit

/// The app's screens as one hot-updated web page (phonejs/home.html + appbridge.js): screen changes ship like
/// the navigation script (pushed to the branch, downloaded at launch), with no new IPA. The page drives the same
/// ScriptEngine that draws the dash, so guidance keeps running with the phone locked. Protocol: appbridge.js.
/// Tested in the browser with home.html?appsim (the same bridge against a script in the page).
/// Off (Settings › Screens) or no page at all: the built-in SwiftUI screens (WaypointHome).
enum WebUI {
    static let enabledKey = "nativenav.webUI"
    /// Files the page needs; downloaded at launch next to navcore.js (ScriptEngine.baseURL).
    static let files = ["home.html", "appbridge.js", "host.js", "map-style2-day.json", "map-style2-night.json"]

    static var dir: URL {
        let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("webui")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    /// Newest downloaded copy, else the copy bundled in the app (phonejs/).
    static func localFile(_ name: String) -> URL? {
        guard name.range(of: "^[A-Za-z0-9._-]+$", options: .regularExpression) != nil, !name.hasPrefix(".") else { return nil }
        let c = dir.appendingPathComponent(name)
        if FileManager.default.fileExists(atPath: c.path) { return c }
        let parts = name.split(separator: ".", maxSplits: 1).map(String.init)
        guard parts.count == 2 else { return nil }
        return Bundle.main.url(forResource: parts[0], withExtension: parts[1], subdirectory: "phonejs")
    }

    /// Downloads the page files (blocking, off the main thread). True when anything changed.
    static func download() -> Bool {
        var base = ScriptEngine.shared.baseURL.trimmingCharacters(in: .whitespaces)
        if !base.hasSuffix("/") { base += "/" }
        var got: [String: Data] = [:]
        for f in files {
            guard let url = URL(string: base + f + "?t=\(Int(Date().timeIntervalSince1970))"), let d = get(url), !d.isEmpty else {
                navLog("web screens: download failed \(f)"); return false   // keep the old set together
            }
            got[f] = d
        }
        var changed = false
        for (f, d) in got {
            let u = dir.appendingPathComponent(f)
            if (try? Data(contentsOf: u)) != d { try? d.write(to: u, options: .atomic); changed = true }
        }
        navLog("web screens: downloaded\(changed ? " (new version)" : ", unchanged")")
        return changed
    }

    private static func get(_ url: URL) -> Data? {
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 12)
        req.setValue(ShortLinkResolver.userAgent, forHTTPHeaderField: "User-Agent")
        let sem = DispatchSemaphore(value: 0)
        var out: Data?
        URLSession.shared.dataTask(with: req) { d, r, _ in
            if (r as? HTTPURLResponse)?.statusCode == 200 { out = d }
            sem.signal()
        }.resume()
        _ = sem.wait(timeout: .now() + 15)
        return out
    }
}

/// Serves waypoint://app/<file> from WebUI.localFile, so the page's own fetches (map styles) work.
final class WebUISchemeHandler: NSObject, WKURLSchemeHandler {
    func webView(_ webView: WKWebView, start task: WKURLSchemeTask) {
        guard let url = task.request.url else { return }
        let name = url.lastPathComponent
        guard let f = WebUI.localFile(name), let data = try? Data(contentsOf: f) else {
            task.didReceive(HTTPURLResponse(url: url, statusCode: 404, httpVersion: "HTTP/1.1", headerFields: [:])!)
            task.didFinish(); return
        }
        let ext = f.pathExtension.lowercased()
        let mime = ext == "html" ? "text/html; charset=utf-8" : ext == "js" ? "text/javascript; charset=utf-8"
            : ext == "json" ? "application/json" : ext == "css" ? "text/css; charset=utf-8"
            : ext == "woff2" ? "font/woff2" : ext == "png" ? "image/png" : "text/plain; charset=utf-8"
        task.didReceive(HTTPURLResponse(url: url, statusCode: 200, httpVersion: "HTTP/1.1",
                                        headerFields: ["Content-Type": mime, "Content-Length": "\(data.count)", "Cache-Control": "no-store"])!)
        task.didReceive(data)
        task.didFinish()
    }
    func webView(_ webView: WKWebView, stop task: WKURLSchemeTask) {}
}

/// Root of the app: the web screens, or the built-in ones when they are off.
struct AppScreens: View {
    @AppStorage(WebUI.enabledKey) private var webUI = true
    /// The CI simulator tours drive the built-in screens.
    private static let builtinForced = ProcessInfo.processInfo.arguments.contains { ["-WaypointUITour", "-autotest", "-WaypointBuiltinScreens"].contains($0) }
    var body: some View {
        if webUI && !Self.builtinForced { WebShell() } else { WaypointHome() }
    }
}

/// The web screens plus the native sheets the page opens (Settings, screen mirroring).
struct WebShell: View {
    @StateObject private var bridge = BroadcastBridge()
    @StateObject private var host = WebShellHost()
    @State private var showMirroring = false
    var body: some View {
        WebShellView(host: host)
            .ignoresSafeArea()
            .background(Color.black)
            .sheet(isPresented: $host.showSettings, onDismiss: { host.settingsClosed() }) { WaypointSettings(showMirroring: $showMirroring) }
            .fullScreenCover(isPresented: $showMirroring) { MirroringScreen(bridge: bridge) }
            .onAppear { host.start() }
    }
}

/// The bridge between the page and the app. JS -> app: window.prompt("wp", json), answered synchronously
/// (WKUIDelegate text input panel), so the page can read the script like a local object. App -> JS (callbacks):
/// WP.cb(id, [args]).
final class WebShellHost: NSObject, ObservableObject, WKUIDelegate, WKNavigationDelegate, WKScriptMessageHandler {
    @Published var showSettings = false
    weak var web: WKWebView?
    private var started = false

    func start() {
        guard !started else { return }
        started = true
        let e = ScriptEngine.shared
        e.onBridgeCallback = { [weak self] id, json in
            DispatchQueue.main.async { self?.web?.evaluateJavaScript("WP.cb(\(id), \(json))", completionHandler: nil) }
        }
        NativeNavPanel.onScript { _ in }   // load the script now if the session has not
        // Newest page at launch; a new version is offered to the page, which reloads when no trip is on screen.
        DispatchQueue.global(qos: .utility).async {
            if WebUI.download() {
                DispatchQueue.main.async { self.web?.evaluateJavaScript("window.WP && WP.updated && WP.updated()", completionHandler: nil) }
            }
        }
    }

    /// Settings may have changed the look, the phone map, the key or the route options: the page applies them.
    func settingsClosed() { web?.evaluateJavaScript("window.WP && WP.settingsClosed && WP.settingsClosed()", completionHandler: nil) }

    // presence of the "wp" handler tells the page it runs in the app
    // and carries the page's own log lines and errors into the ride log (navLog -> Documents/Logs)
    func userContentController(_ c: WKUserContentController, didReceive message: WKScriptMessage) {
        if let d = message.body as? [String: Any], let s = d["log"] as? String { navLog("web: \(s.prefix(600))") }
    }

    func webView(_ webView: WKWebView, runJavaScriptTextInputPanelWithPrompt prompt: String, defaultText: String?,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (String?) -> Void) {
        guard prompt == "wp", let req = defaultText else { completionHandler(nil); return }
        completionHandler(handle(req))
    }

    func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping () -> Void) {
        navLog("web screens: alert \(message.prefix(200))"); completionHandler()
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) { failed(error) }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) { failed(error) }
    private func failed(_ error: Error) {
        navLog("web screens: page failed (\(error.localizedDescription)), using the built-in screens")
        UserDefaults.standard.set(false, forKey: WebUI.enabledKey)
    }
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { navLog("web screens: page process ended, reloading"); webView.reload() }

    /// Links (Google attribution, terms) open in Safari, not inside the app's page.
    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        if let u = action.request.url, action.targetFrame?.isMainFrame != false, u.scheme == "https" || u.scheme == "http",
           action.navigationType == .linkActivated {
            UIApplication.shared.open(u); decisionHandler(.cancel); return
        }
        decisionHandler(.allow)
    }
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for action: WKNavigationAction,
                 windowFeatures: WKWindowFeatures) -> WKWebView? {
        if let u = action.request.url { UIApplication.shared.open(u) }
        return nil
    }

    /// Page settings shared with the app's own Settings (same values: auto/light/dark, google/ours).
    private static func webKey(_ k: String) -> String {
        switch k {
        case "wpTheme": return "waypoint.appearance"
        case "wpPhoneMap": return "nativenav.phoneMap"
        default: return "nativenav.web.\(k)"
        }
    }

    private static func json(_ o: Any) -> String {
        guard JSONSerialization.isValidJSONObject(["v": o]), let d = try? JSONSerialization.data(withJSONObject: ["v": o]) else { return "{\"v\":null}" }
        return String(data: d, encoding: .utf8) ?? "{\"v\":null}"
    }

    /// Main thread. App-side ops here; everything else goes to the script (ScriptEngine.bridge, engine queue).
    private func handle(_ req: String) -> String {
        guard let d = req.data(using: .utf8), let o = (try? JSONSerialization.jsonObject(with: d)) as? [String: Any],
              let op = o["op"] as? String else { return "{\"err\":\"bad request\"}" }
        let k = o["k"] as? String ?? ""
        let v = o["v"] as? String
        let ud = UserDefaults.standard
        let s = NativeNavSession.shared
        switch op {
        case "pref": return Self.json(ud.string(forKey: "nativenav.script.\(k)").map { $0 as Any } ?? NSNull())
        case "setpref":
            guard k.count < 40, (v ?? "").count < 2000 else { return "{}" }
            ud.set(v, forKey: "nativenav.script.\(k)"); return "{}"
        case "webpref": return Self.json(ud.string(forKey: Self.webKey(k)).map { $0 as Any } ?? NSNull())
        case "setwebpref":
            guard k.count < 60, (v ?? "").count < 200_000 else { return "{}" }
            if let v = v { ud.set(v, forKey: Self.webKey(k)) } else { ud.removeObject(forKey: Self.webKey(k)) }
            return "{}"
        case "native":
            switch k {
            case "settings": showSettings = true
            case "builtin": ud.set(false, forKey: WebUI.enabledKey)
            case "reload": web?.reload()
            case "openurl": if let v = v, let u = URL(string: v), u.scheme == "https" { UIApplication.shared.open(u) }
            case "haptic": UIImpactFeedbackGenerator(style: .light).impactOccurred()
            case "routeopts":
                return Self.json(["tolls": s.avoidTolls, "highways": s.avoidHighways])
            case "setrouteopts":
                if let v = v, let dd = v.data(using: .utf8), let ro = (try? JSONSerialization.jsonObject(with: dd)) as? [String: Bool] {
                    if let t = ro["tolls"] { s.avoidTolls = t }
                    if let h = ro["highways"] { s.avoidHighways = h }
                }
            case "places":
                var saved: Any = []
                if let sd = ud.data(forKey: "waypoint.saved"), let a = try? JSONSerialization.jsonObject(with: sd) { saved = a }
                return Self.json(["home": s.home, "homeLabel": ud.string(forKey: "waypoint.homeLabel") ?? "",
                                  "work": s.work, "workLabel": ud.string(forKey: "waypoint.workLabel") ?? "", "saved": saved] as [String: Any])
            case "saveplaces":
                guard let v = v, let dd = v.data(using: .utf8), let p = (try? JSONSerialization.jsonObject(with: dd)) as? [String: Any] else { break }
                s.home = p["home"] as? String ?? ""; s.work = p["work"] as? String ?? ""
                ud.set(p["homeLabel"] as? String ?? "", forKey: "waypoint.homeLabel")
                ud.set(p["workLabel"] as? String ?? "", forKey: "waypoint.workLabel")
                if let a = p["saved"], JSONSerialization.isValidJSONObject(a), let sd = try? JSONSerialization.data(withJSONObject: a) {
                    ud.set(sd, forKey: "waypoint.saved")
                }
            case "status": return Self.json(["running": s.running, "status": s.status] as [String: Any])
            case "start": s.start()
            case "stop": s.stop()
            default: return "{\"err\":\"unknown native op \(k)\"}"
            }
            return "{}"
        default:
            // Never freeze the screen on the engine: at launch it may be downloading the script (seconds with a
            // weak signal). The page retries "busy" (appbridge.js / home.html boot).
            let e = ScriptEngine.shared
            final class Box { let lock = NSLock(); var v: String? }
            let box = Box(), sem = DispatchSemaphore(value: 0)
            e.queue.async {
                let r = e.isReady ? e.bridge(req) : "{\"err\":\"script not loaded\"}"
                box.lock.lock(); box.v = r; box.lock.unlock()
                sem.signal()
            }
            if sem.wait(timeout: .now() + 2) == .timedOut { return "{\"err\":\"script busy\"}" }
            box.lock.lock(); defer { box.lock.unlock() }
            return box.v ?? "{\"err\":\"no answer\"}"
        }
    }
}

struct WebShellView: UIViewRepresentable {
    let host: WebShellHost
    func makeUIView(context: Context) -> WKWebView {
        let cfg = WKWebViewConfiguration()
        cfg.setURLSchemeHandler(WebUISchemeHandler(), forURLScheme: "waypoint")
        cfg.userContentController.add(host, name: "wp")
        cfg.allowsInlineMediaPlayback = true
        let w = WKWebView(frame: .zero, configuration: cfg)
        w.uiDelegate = host
        w.navigationDelegate = host
        w.isOpaque = false
        w.backgroundColor = .black
        w.scrollView.isScrollEnabled = false
        w.scrollView.bounces = false
        w.scrollView.contentInsetAdjustmentBehavior = .never
        if #available(iOS 16.4, *) { w.isInspectable = true }
        host.web = w
        w.load(URLRequest(url: URL(string: "waypoint://app/home.html")!))
        return w
    }
    func updateUIView(_ w: WKWebView, context: Context) {}
}
