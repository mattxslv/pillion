import Foundation
import UIKit

/// "Black box" for bug reports: keeps the last ~5 minutes of what the dash showed (one frame every 2 s,
/// with the engine's status line) in memory. "Report bug" bundles those frames, the debug log, the
/// navigation state and an optional note into one zip, saved in Files (On My iPhone > Pillion >
/// BugReports) and offered in the share sheet, so a bug never needs a photo or video of the dash.
final class BugReport {
    static let shared = BugReport()

    private struct Frame { let time: Date; let jpeg: [UInt8]; let status: String }
    private let lock = NSLock()
    private var frames: [Frame] = []
    private var lastAt = Date.distantPast
    private let interval: TimeInterval = 2
    private let keep = 150                      // 150 x 2 s = 5 min

    /// Called from the push loop with every frame sent to the dash; keeps one every 2 s.
    func record(_ jpeg: [UInt8], status: String) {
        let now = Date()
        lock.lock(); defer { lock.unlock() }
        guard now.timeIntervalSince(lastAt) >= interval else { return }
        lastAt = now
        frames.append(Frame(time: now, jpeg: jpeg, status: status))
        if frames.count > keep { frames.removeFirst(frames.count - keep) }
    }

    /// In-memory copy of the app's nav log. The file log lives in the App Group, which sideloaded
    /// installs often don't get, so the report must not depend on it.
    private var logLines: [String] = []
    private let logStamp: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "HH:mm:ss.SSS"; return f
    }()

    func addLog(_ line: String) {
        lock.lock(); defer { lock.unlock() }
        logLines.append("\(logStamp.string(from: Date())) \(line)")
        if logLines.count > 4000 { logLines.removeFirst(logLines.count - 4000) }
    }

    var frameCount: Int { lock.lock(); defer { lock.unlock() }; return frames.count }

    /// Writes the report folder, zips it, and returns the zip (also kept in Documents/BugReports).
    func export(note: String, state: String) -> URL? {
        lock.lock(); let snap = frames; let memLog = logLines.joined(separator: "\n"); lock.unlock()
        let fm = FileManager.default
        guard let docs = fm.urls(for: .documentDirectory, in: .userDomainMask).first else { return nil }
        let stampFmt = DateFormatter(); stampFmt.locale = Locale(identifier: "en_US_POSIX"); stampFmt.dateFormat = "yyyyMMdd-HHmmss"
        let timeFmt = DateFormatter(); timeFmt.locale = Locale(identifier: "en_US_POSIX"); timeFmt.dateFormat = "HH:mm:ss"
        let name = "bug-\(stampFmt.string(from: Date()))"
        let base = docs.appendingPathComponent("BugReports", isDirectory: true)
        let dir = fm.temporaryDirectory.appendingPathComponent(name, isDirectory: true)
        try? fm.removeItem(at: dir)
        try? fm.createDirectory(at: dir.appendingPathComponent("frames"), withIntermediateDirectories: true)
        try? fm.createDirectory(at: base, withIntermediateDirectories: true)

        let device = "\(UIDevice.current.model) iOS \(UIDevice.current.systemVersion)"
        try? "\(note.isEmpty ? "(no note)" : note)\n\nreported \(Date())\n\(device)\n".write(
            to: dir.appendingPathComponent("note.txt"), atomically: true, encoding: .utf8)
        try? state.write(to: dir.appendingPathComponent("state.json"), atomically: true, encoding: .utf8)
        var log = ""
        for u in [DebugLog.previous, DebugLog.current].compactMap({ $0 }) {
            if let s = try? String(contentsOf: u, encoding: .utf8) { log += s }
        }
        if log.isEmpty { log = memLog + "\n" }
        try? log.write(to: dir.appendingPathComponent("log.txt"), atomically: true, encoding: .utf8)

        // Frames + a flip-book page (frames.html) with time and status under each frame.
        var html = "<!doctype html><meta charset=utf-8><title>\(name)</title><body style='background:#111;color:#ddd;font:13px monospace'>"
        html += "<h3>\(name)</h3><p>\(note.isEmpty ? "(no note)" : note.replacingOccurrences(of: "<", with: "&lt;"))</p>"
        var lines = ""
        for (i, f) in snap.enumerated() {
            let file = String(format: "f%03d_%@.jpg", i + 1, timeFmt.string(from: f.time).replacingOccurrences(of: ":", with: ""))
            try? Data(f.jpeg).write(to: dir.appendingPathComponent("frames/\(file)"))
            let st = f.status.replacingOccurrences(of: "<", with: "&lt;")
            html += "<div style='margin:8px 0'><img src='frames/\(file)' width=480><br>\(timeFmt.string(from: f.time))  \(st)</div>"
            lines += "\(file)\t\(timeFmt.string(from: f.time))\t\(f.status)\n"
        }
        try? (html + "</body>").write(to: dir.appendingPathComponent("frames.html"), atomically: true, encoding: .utf8)
        try? lines.write(to: dir.appendingPathComponent("frames.txt"), atomically: true, encoding: .utf8)

        // Zip the folder (NSFileCoordinator's .forUploading produces a zip of a directory).
        var zipURL: URL?
        var err: NSError?
        NSFileCoordinator().coordinate(readingItemAt: dir, options: .forUploading, error: &err) { tmp in
            let dest = base.appendingPathComponent("\(name).zip")
            try? fm.removeItem(at: dest)
            if (try? fm.copyItem(at: tmp, to: dest)) != nil { zipURL = dest }
        }
        try? fm.removeItem(at: dir)
        navLog("bug report: \(zipURL?.lastPathComponent ?? "FAILED") (\(snap.count) frames)\(err.map { " \($0)" } ?? "")")
        return zipURL
    }

    /// Exports and opens the share sheet (AirDrop, Drive, Messenger, Save to Files, …).
    func exportAndShare(note: String, state: String) {
        DispatchQueue.global(qos: .userInitiated).async {
            let url = self.export(note: note, state: state)
            DispatchQueue.main.async {
                guard let url = url, let top = DebugLogShare.topViewController() else { return }
                let sheet = UIActivityViewController(activityItems: [url], applicationActivities: nil)
                sheet.popoverPresentationController?.sourceView = top.view
                sheet.popoverPresentationController?.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.midY, width: 0, height: 0)
                sheet.popoverPresentationController?.permittedArrowDirections = []
                top.present(sheet, animated: true)
            }
        }
    }
}
