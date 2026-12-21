import UIKit
import UniformTypeIdentifiers

/// Share-sheet target "Waypoint Nav": Google Maps (or any app) → Share → Waypoint Nav.
///
/// Hands the shared text/link to the main app without needing it in the foreground:
///  1. writes it to the App Group container (`navshare.txt`),
///  2. posts a Darwin notification the running app listens for (it is usually already running in the
///     background, connected to the dash), and
///  3. asks iOS to open `waypointnav://share` so the app starts if it was not running.
/// The main app routes it and shows the route choice on the dash (start with double + on the bike).
final class ShareViewController: UIViewController {
    static let darwinName = "app.pillion.navshare"

    private let label = UILabel()

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor.black.withAlphaComponent(0.35)
        let card = UIView()
        card.backgroundColor = UIColor(red: 0.06, green: 0.42, blue: 0.23, alpha: 1)
        card.layer.cornerRadius = 18
        card.translatesAutoresizingMaskIntoConstraints = false
        label.text = "Sending to Waypoint…"
        label.textColor = .white
        label.font = .boldSystemFont(ofSize: 17)
        label.textAlignment = .center
        label.numberOfLines = 2
        label.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(card); card.addSubview(label)
        NSLayoutConstraint.activate([
            card.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            card.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            card.widthAnchor.constraint(equalToConstant: 260),
            card.heightAnchor.constraint(equalToConstant: 90),
            label.leadingAnchor.constraint(equalTo: card.leadingAnchor, constant: 16),
            label.trailingAnchor.constraint(equalTo: card.trailingAnchor, constant: -16),
            label.centerYAnchor.constraint(equalTo: card.centerYAnchor),
        ])
        collect { [weak self] text in self?.deliver(text) }
    }

    /// Gathers the shared text and any URL into one string ("Name\nAddress\nhttps://…").
    private func collect(_ done: @escaping (String) -> Void) {
        let items = (extensionContext?.inputItems as? [NSExtensionItem]) ?? []
        var parts: [String] = []
        let group = DispatchGroup()
        let lock = NSLock()
        for item in items {
            if let t = item.attributedContentText?.string, !t.isEmpty { parts.append(t) }
            for p in item.attachments ?? [] {
                for type in [UTType.url.identifier, UTType.plainText.identifier] where p.hasItemConformingToTypeIdentifier(type) {
                    group.enter()
                    p.loadItem(forTypeIdentifier: type, options: nil) { obj, _ in
                        var s: String?
                        if let u = obj as? URL { s = u.absoluteString } else if let t = obj as? String { s = t }
                        if let s = s, !s.isEmpty { lock.lock(); parts.append(s); lock.unlock() }
                        group.leave()
                    }
                }
            }
        }
        group.notify(queue: .main) {
            // De-duplicate (the URL often appears both in the text and as an attachment).
            var seen = Set<String>(); var lines: [String] = []
            for part in parts { for l in part.components(separatedBy: .newlines) {
                let t = l.trimmingCharacters(in: .whitespaces)
                if !t.isEmpty && !seen.contains(t) && !lines.contains(where: { $0.contains(t) }) { seen.insert(t); lines.append(t) }
            } }
            done(lines.joined(separator: "\n"))
        }
    }

    private func deliver(_ text: String) {
        guard !text.isEmpty else { finish("Nothing to send"); return }
        if let dir = AppGroup.container {
            try? text.write(to: dir.appendingPathComponent("navshare.txt"), atomically: true, encoding: .utf8)
        }
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(),
                                             CFNotificationName(Self.darwinName as CFString), nil, nil, true)
        // Escape "+", "&" and "=" too: plus codes ("H4PJ+5P2") must survive the query string.
        var allowed = CharacterSet.urlQueryAllowed; allowed.remove(charactersIn: "+&=")
        let q = text.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
        if let url = URL(string: "waypointnav://share?t=\(q)") { openContainingApp(url) }
        finish("Sent to Waypoint \u{2713}\nCheck your dash")
    }

    /// Extensions can't call UIApplication.open directly; walk the responder chain to the app object.
    private func openContainingApp(_ url: URL) {
        let sel = NSSelectorFromString("openURL:options:completionHandler:")
        var r: UIResponder? = self
        while let cur = r {
            if cur.responds(to: sel), NSStringFromClass(type(of: cur)).contains("Application") {
                typealias OpenFn = @convention(c) (AnyObject, Selector, URL, NSDictionary, Any?) -> Void
                let fn = unsafeBitCast(cur.method(for: sel), to: OpenFn.self)
                fn(cur, sel, url, NSDictionary(), nil)
                return
            }
            r = cur.next
        }
    }

    private func finish(_ msg: String) {
        label.text = msg
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.9) { [weak self] in
            self?.extensionContext?.completeRequest(returningItems: nil)
        }
    }
}
