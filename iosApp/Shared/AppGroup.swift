import Foundation

/// Resolves the App Group shared by the app and the broadcast extension. Sideloaders (AltStore /
/// SideStore) re-sign with a free Apple ID and rename the group (typically appending the team ID), and
/// record the new IDs in an `ALTAppGroups` array in the app's Info.plist. We try those first, then the
/// original ID, and only accept an ID the OS actually hands a container for.
enum AppGroup {
    static let original = "group.app.waypoint"

    /// The app's own Info.plist: `Bundle.main` in the app, `.../X.app/PlugIns/Y.appex` → `.../X.app` in the extension.
    static let appInfo: [String: Any] = {
        let bundle = Bundle.main.bundleURL
        let app = bundle.pathExtension == "appex" ? bundle.deletingLastPathComponent().deletingLastPathComponent() : bundle
        return NSDictionary(contentsOf: app.appendingPathComponent("Info.plist")) as? [String: Any] ?? [:]
    }()

    static let originalBundleId = "app.waypoint"

    /// Sideloadly (2026-12-28) renames the app to "app.waypoint.<TEAMID>" and the group to
    /// "group.app.waypoint.<TEAMID>" without writing `ALTAppGroups`: the same suffix on the group.
    static let renamedGroup: String? = {
        guard let appId = appInfo["CFBundleIdentifier"] as? String,
              appId.hasPrefix(originalBundleId + "."), appId.count > originalBundleId.count + 1 else { return nil }
        return original + appId.dropFirst(originalBundleId.count)
    }()

    /// Every ID worth trying, best first: this bundle's `ALTAppGroups`, the app's, the renamed group, the original.
    static let candidates: [String] = {
        let own = Bundle.main.object(forInfoDictionaryKey: "ALTAppGroups") as? [String] ?? []
        let app = appInfo["ALTAppGroups"] as? [String] ?? []
        return own + app + [renamedGroup, original].compactMap { $0 }
    }()

    /// The usable group ID, or nil when none of the candidates has a container.
    static let id: String? = candidates.first {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) != nil
    }

    static var container: URL? {
        id.flatMap { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) }
    }

    /// Destination request queue shared by the share extension and the app (PendingQueue in
    /// PendingRequests.swift, docs/SHARE_LIFECYCLE.md). nil when the App Group is unavailable.
    static var requestsDir: URL? { container?.appendingPathComponent("requests", isDirectory: true) }
}
