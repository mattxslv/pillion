import UIKit

/// Share extension -> app hand-off for installs WITHOUT a working App Group (2026-12-27: Sideloadly with a free
/// Apple ID strips it, and the share sheet said "Couldn't save to Waypoint"). The extension adds the request to
/// a private named pasteboard; the app takes it out when it drains its queue (Darwin notification, app opened,
/// every second while a request waits) and saves it into its own queue (PendingQueue), so everything after that
/// is the normal flow (docs/SHARE_LIFECYCLE.md).
///
/// Named pasteboards are a public API (UIPasteboard(name:create:)); iOS shares them only between apps and
/// extensions signed by the same team, which the app and its extension always are. Not the general pasteboard:
/// the rider's clipboard is never touched and no paste prompt is shown. Unverified on a device so far.
enum ShareInbox {
    static let name = UIPasteboard.Name("app.waypoint.share-inbox")
    static let type = "app.waypoint.pending-request"

    /// Extension side: appends [r]. false = the pasteboard is unavailable.
    static func post(_ r: PendingRequest) -> Bool {
        guard let pb = UIPasteboard(name: name, create: true),
              let data = try? JSONEncoder().encode(r) else { return false }
        pb.addItems([[type: data]])
        return pb.changeCount > 0
    }

    /// App side: every request waiting, oldest first, and the inbox emptied. Main thread.
    static func take() -> [PendingRequest] {
        guard let pb = UIPasteboard(name: name, create: false), pb.numberOfItems > 0 else { return [] }
        let dec = JSONDecoder()
        for _ in 0..<3 {
            let before = pb.changeCount
            let out = (pb.data(forPasteboardType: type, inItemSet: nil) ?? []).compactMap { try? dec.decode(PendingRequest.self, from: $0) }
            // Emptied only if no share arrived while reading (else read again, so none is lost).
            if pb.changeCount == before { pb.items = []; return PendingRequest.ordered(out) }
        }
        return []
    }
}
