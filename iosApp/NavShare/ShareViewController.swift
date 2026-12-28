import UIKit
import UniformTypeIdentifiers

/// Share-sheet target "Waypoint Nav": Google Maps (or any app) → Share → Waypoint Nav.
///
/// Saves the shared place for the main app (docs/SHARE_LIFECYCLE.md):
///  1. waits for every representation of the share (attributed text, plain text, URL; at most `loadTimeout`,
///     then keeps what arrived),
///  2. writes ONE request file to the App Group queue (`requests/req-….json`, temp file + rename) BEFORE the
///     extension is closed, so two quick shares can't overwrite each other,
///  3. posts a Darwin notification: a running app (e.g. connected to the dash in the background) takes the
///     request at once; a suspended or closed app takes it the next time it runs or is opened.
///  4. opens Waypoint (`waypointnav://share`), which pins the place with its card. If iOS refuses, the card
///     tells the rider to open Waypoint.
final class ShareViewController: UIViewController {
    static let darwinName = "app.pillion.navshare"
    /// Item providers that don't answer by then are skipped (the rest is saved).
    static let loadTimeout: TimeInterval = 4

    private let label = UILabel()
    private var collected = false   // main thread
    private var closing = false     // main thread

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        let card = UIView()
        card.backgroundColor = UIColor(red: 0.06, green: 0.42, blue: 0.23, alpha: 1)
        card.layer.cornerRadius = 18
        card.translatesAutoresizingMaskIntoConstraints = false
        label.text = "Saving to Waypoint…"
        label.textColor = .white
        label.font = .boldSystemFont(ofSize: 17)
        label.textAlignment = .center
        label.numberOfLines = 0
        label.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(card); card.addSubview(label)
        NSLayoutConstraint.activate([
            card.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            card.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            card.widthAnchor.constraint(equalToConstant: 280),
            card.heightAnchor.constraint(greaterThanOrEqualToConstant: 90),
            label.leadingAnchor.constraint(equalTo: card.leadingAnchor, constant: 16),
            label.trailingAnchor.constraint(equalTo: card.trailingAnchor, constant: -16),
            label.topAnchor.constraint(equalTo: card.topAnchor, constant: 16),
            label.bottomAnchor.constraint(equalTo: card.bottomAnchor, constant: -16),
        ])
        collect { [weak self] parts in self?.deliver(parts) }
    }

    /// Text of every representation, in a FIXED order (attributed text, then each attachment's plain text and
    /// URL by index) whatever order the loads finish in; `done` runs once on the main thread.
    private func collect(_ done: @escaping ([String]) -> Void) {
        let items = (extensionContext?.inputItems as? [NSExtensionItem]) ?? []
        class Slots { var values: [String?] = [] }
        let slots = Slots()
        var loads: [(slot: Int, provider: NSItemProvider, type: String)] = []
        for item in items {
            if let t = item.attributedContentText?.string, !t.isEmpty { slots.values.append(t) }
            for p in item.attachments ?? [] {
                for type in [UTType.plainText.identifier, UTType.url.identifier] where p.hasItemConformingToTypeIdentifier(type) {
                    slots.values.append(nil)
                    loads.append((slot: slots.values.count - 1, provider: p, type: type))
                }
            }
        }
        let lock = NSLock()
        let group = DispatchGroup()
        for l in loads {
            group.enter()
            l.provider.loadItem(forTypeIdentifier: l.type, options: nil) { obj, _ in
                var s: String?
                if let u = obj as? URL { s = u.isFileURL ? nil : u.absoluteString }
                else if let t = obj as? String { s = t }
                else if let a = obj as? NSAttributedString { s = a.string }
                else if let d = obj as? Data { s = String(data: d, encoding: .utf8) }
                if let s = s, !s.isEmpty { lock.lock(); slots.values[l.slot] = s; lock.unlock() }
                group.leave()
            }
        }
        let finish: () -> Void = { [weak self] in
            guard let self = self, !self.collected else { return }
            self.collected = true
            lock.lock(); let parts = slots.values.compactMap { $0 }; lock.unlock()
            done(parts)
        }
        group.notify(queue: .main, execute: finish)
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.loadTimeout, execute: finish)
    }

    private func deliver(_ parts: [String]) {
        let text = ShareText.combine(parts)
        guard ShareText.isUsable(text) else {
            close("No place in this share\nShare a place from Google Maps (not a map view), or type it in Waypoint", after: 2.2)
            return
        }
        let req = PendingRequest(text: text, receivedAt: Date().timeIntervalSince1970, source: .share)
        guard let dir = AppGroup.requestsDir else {
            // No App Group (free-account sideload): the place travels in the link that opens Waypoint
            // (waypointnav://share?t=, iOSApp.onOpenURL). The pasteboard inbox never reached the app on the
            // owner's phone (2026-12-28), so it is only the fallback when iOS refuses to open Waypoint.
            openWaypoint(carrying: text) { [weak self] opened in
                guard !opened else { return }
                if ShareInbox.post(req) {
                    CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(),
                                                         CFNotificationName(Self.darwinName as CFString), nil, nil, true)
                }
            }
            return
        }
        do {
            try PendingQueue(dir: dir).save(req)
        } catch {
            close("Couldn't save to Waypoint\n\(error.localizedDescription)", after: 3)
            return
        }
        // Saved first, then the nudge: a running app reads the file the moment it gets this.
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(),
                                             CFNotificationName(Self.darwinName as CFString), nil, nil, true)
        openWaypoint()
    }

    /// Brings Waypoint forward (it then pins the shared place). Personal build: uses the responder chain to
    /// reach UIApplication's openURL:options:completionHandler:, which extensions aren't officially given.
    private func openWaypoint(carrying text: String? = nil, then: ((Bool) -> Void)? = nil) {
        label.text = "Opening Waypoint\u{2026}"
        var parts = URLComponents(string: "waypointnav://share")!
        if let t = text { parts.queryItems = [URLQueryItem(name: "t", value: t)] }
        guard let url = parts.url else {
            then?(false)
            close("Couldn't open Waypoint\nOpen it and type the place instead", after: 2)
            return
        }
        var r: UIResponder? = self
        while let cur = r, !(cur is UIApplication) { r = cur.next }
        let sel = NSSelectorFromString("openURL:options:completionHandler:")
        guard let app = r, app.responds(to: sel) else {
            then?(false)
            close("iOS blocked opening Waypoint\nOpen it to see the place", after: 1.4)
            return
        }
        typealias OpenFn = @convention(c) (AnyObject, Selector, NSURL, NSDictionary, (@convention(block) (Bool) -> Void)?) -> Void
        let open = unsafeBitCast(app.method(for: sel), to: OpenFn.self)
        let done: @convention(block) (Bool) -> Void = { [weak self] ok in
            DispatchQueue.main.async {
                then?(ok)
                if ok { self?.close("", after: 0) } else { self?.close("iOS blocked opening Waypoint\nOpen it to see the place", after: 1.4) }
            }
        }
        open(app, sel, url as NSURL, NSDictionary(), done)
    }

    /// Shows [msg], then closes the share sheet (the request is already on disk by then).
    private func close(_ msg: String, after delay: TimeInterval) {
        label.text = msg
        guard !closing else { return }
        closing = true
        DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
            self?.extensionContext?.completeRequest(returningItems: nil, completionHandler: nil)
        }
    }
}
