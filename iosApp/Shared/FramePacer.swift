import Foundation

/// Spacing of image frames sent to the dash.
///
/// Bike tests (2026-12-22): the NMAX TFT flashes its map area black for 30–70 ms now and then when pictures
/// arrive faster than about 8 per second (Max / 10 / 12 fps flickered, 5 and 8 fps did not, at any frame
/// size), so the dash, not the phone, sets the limit. The old even pacing kept a tick schedule and, after a
/// late frame (less than one period late), sent the next one at once to catch up: two pictures closer than the
/// period, the very thing that flickers. This pacer never does that: every image goes out at least
/// `minInterval` after the previous one, whatever happened before.
struct FramePacer {
    /// Shortest allowed time between two image frames (seconds); 0 = no limit.
    var minInterval: TimeInterval
    private(set) var lastSent: Date?

    init(fps: Int) { minInterval = fps > 0 ? 1.0 / Double(fps) : 0 }

    /// Seconds to wait before the next image may be written (0 = now).
    func delay(now: Date) -> TimeInterval {
        guard let last = lastSent, minInterval > 0 else { return 0 }
        return max(0, minInterval - now.timeIntervalSince(last))
    }

    mutating func sent(at t: Date) { lastSent = t }

    /// Forget the last frame (a new connection: the first image goes out at once).
    mutating func reset() { lastSent = nil }
}

/// Image-frame timing for the 10-second performance line: intervals between writes, early frames.
struct FrameIntervals {
    private(set) var count = 0
    private(set) var minMs = Double.infinity
    private(set) var maxMs = 0.0
    private var sum = 0.0, sumSq = 0.0
    /// Intervals shorter than 90 % of the target (should stay 0 with the pacer).
    private(set) var early = 0
    private var last: Date?

    mutating func add(_ t: Date, targetInterval: TimeInterval) {
        defer { last = t }
        guard let l = last else { return }
        let ms = t.timeIntervalSince(l) * 1000
        count += 1; sum += ms; sumSq += ms * ms
        minMs = min(minMs, ms); maxMs = max(maxMs, ms)
        if targetInterval > 0 && ms < targetInterval * 1000 * 0.9 { early += 1 }
    }

    var avgMs: Double { count > 0 ? sum / Double(count) : 0 }
    /// Standard deviation of the intervals (jitter).
    var jitterMs: Double { count > 1 ? max(0, sumSq / Double(count) - avgMs * avgMs).squareRoot() : 0 }

    /// Start a new 10-second window (keeps the last write time so the first interval is still measured).
    mutating func newWindow() { let l = last; self = FrameIntervals(); last = l }

    var summary: String {
        count == 0 ? "gaps -" : String(format: "gaps %.0f/%.0f/%.0f ms (min/avg/max) jitter %.0f early %d", minMs, avgMs, maxMs, jitterMs, early)
    }
}
