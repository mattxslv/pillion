import Foundation

/// Decides when the dash link is really dead.
///
/// Ride logs 2026-12-29 and 2026-12-30: the dash sometimes stops answering pictures (no IMAGE_ACK) for a few
/// seconds while it keeps sending its own frames (speed, svc 65). The app used to drop the link after 3 missed
/// answers (6 s) and open a new one, but the dash never says hello (svc 66) again on a reopened link: every retry
/// timed out until the bike was switched off and on (3 times in 2 rides, the owner restarted the app 5 times).
/// So the link is kept while the dash still sends anything; it is dropped only after [silentS] of total silence.
struct LinkWatch {
    /// Nothing at all from the dash for this long: the link is gone.
    static let silentS: TimeInterval = 15
    /// Missed answers in a row before the dash counts as "not taking pictures" (logged once per stall).
    static let stallAfter = 3

    private(set) var lastRx: Date
    private(set) var missed = 0
    private(set) var stalled = false

    init(now: Date) { lastRx = now }

    /// Any frame from the dash (an IMAGE_ACK or its own frames).
    mutating func received(at now: Date) { lastRx = now }

    /// An IMAGE_ACK came.
    mutating func acked(at now: Date) { lastRx = now; missed = 0; stalled = false }

    enum Verdict: Equatable { case wait, stalled, dead }

    /// No IMAGE_ACK within the timeout. `.stalled` once when the dash stops taking pictures but still talks
    /// (keep sending, keep the link), `.dead` when it has been silent for [silentS].
    mutating func missedAck(at now: Date) -> Verdict {
        missed += 1
        if now.timeIntervalSince(lastRx) >= Self.silentS { return .dead }
        if missed >= Self.stallAfter && !stalled { stalled = true; return .stalled }
        return .wait
    }

    func silentFor(at now: Date) -> TimeInterval { now.timeIntervalSince(lastRx) }
}
