// Unit test for iosApp/Shared/FramePacer.swift (no Xcode project needed; runs on the macOS CI runner):
//   swiftc -o /tmp/pacer-test iosApp/Shared/FramePacer.swift tools/swift/pacer/main.swift && /tmp/pacer-test
import Foundation

var failures = 0
func check(_ ok: Bool, _ name: String) { print(ok ? "PASS  \(name)" : "FAIL  \(name)"); if !ok { failures += 1 } }

let t0 = Date(timeIntervalSinceReferenceDate: 0)   // small magnitude: Double arithmetic on ms offsets is exact to far below 1 µs
func at(_ ms: Double) -> Date { t0.addingTimeInterval(ms / 1000) }

// 8 fps: 125 ms apart.
var p = FramePacer(fps: 8)
check(p.delay(now: at(0)) == 0, "first frame goes out at once")
p.sent(at: at(0))
check(abs(p.delay(now: at(50)) - 0.075) < 1e-6, "50 ms later: wait 75 ms more")
check(p.delay(now: at(125)) == 0, "125 ms later: send")

// The old schedule's bug: a frame 60 ms late (sent at 185 ms instead of 125) made the next one go out at
// 250 ms, only 65 ms later. The pacer measures from the frame actually sent.
p.sent(at: at(185))
check(abs(p.delay(now: at(250)) - 0.060) < 1e-6, "after a late frame: still 125 ms from it (no catch-up burst)")

// Simulated stream: Bluetooth time per frame varies 60..200 ms; frames written as soon as allowed.
var q = FramePacer(fps: 8)
var iv = FrameIntervals()
var now = 0.0
var rng = SystemRandomNumberGenerator()
for _ in 0..<2000 {
    now += q.delay(now: at(now)) * 1000          // wait as told
    q.sent(at: at(now)); iv.add(at(now), targetInterval: q.minInterval)
    now += Double.random(in: 60...200, using: &rng)   // ACK / render time before the next frame is ready
}
check(iv.minMs >= 125 - 1e-6, String(format: "2000 frames with a jittery link: shortest gap %.1f ms >= 125", iv.minMs))
check(iv.early == 0, "no early frames counted")

// The OLD pacing (fixed tick schedule, catch up when less than one period late), same jittery link: it does
// send frames closer than 125 ms. Kept here as the evidence for the change.
var nextTick = 0.0, oldNow = 0.0, oldLast = -1.0, oldShort = 0, oldMin = Double.infinity
for _ in 0..<2000 {
    let period = 125.0
    if nextTick - oldNow < -period { nextTick = oldNow }
    oldNow += max(0, nextTick - oldNow)
    nextTick += period
    if oldLast >= 0 { let g = oldNow - oldLast; oldMin = min(oldMin, g); if g < period * 0.9 { oldShort += 1 } }
    oldLast = oldNow
    oldNow += Double.random(in: 60...200, using: &rng)
}
check(oldShort > 0, String(format: "old schedule reproduces the bug: %d gaps < 112 ms (shortest %.0f ms)", oldShort, oldMin))

// No limit (fps 0): never waits.
var free = FramePacer(fps: 0); free.sent(at: at(0))
check(free.delay(now: at(1)) == 0, "fps 0 never waits")

// Reset on a new connection.
var r = FramePacer(fps: 8); r.sent(at: at(0)); r.reset()
check(r.delay(now: at(10)) == 0, "reset: next frame at once")

// Interval statistics.
var s = FrameIntervals()
for ms in [0.0, 125, 250, 300, 425] { s.add(at(ms), targetInterval: 0.125) }
check(s.count == 4 && abs(s.minMs - 50) < 1e-6 && abs(s.maxMs - 125) < 1e-6, "interval min/max")
check(s.early == 1, "a 50 ms gap at 8 fps counts as early")

print(failures == 0 ? "all passed" : "\(failures) failed")
exit(failures == 0 ? 0 : 1)
