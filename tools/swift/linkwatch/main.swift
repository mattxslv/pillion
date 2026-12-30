// Unit test for iosApp/Shared/LinkWatch.swift (no Xcode project needed; runs on the macOS CI runner):
//   swiftc -o /tmp/linkwatch-test iosApp/Shared/LinkWatch.swift tools/swift/linkwatch/main.swift && /tmp/linkwatch-test
import Foundation

var failures = 0
func check(_ ok: Bool, _ name: String) { print(ok ? "PASS  \(name)" : "FAIL  \(name)"); if !ok { failures += 1 } }
let t0 = Date(timeIntervalSinceReferenceDate: 0)
func at(_ s: Double) -> Date { t0.addingTimeInterval(s) }

// Ride log 2026-12-29 16:40: no IMAGE_ACK for 3 x 2 s while the dash still sent svc 65 every second.
var w = LinkWatch(now: at(0))
w.acked(at: at(0))
var v: [LinkWatch.Verdict] = []
var t = 0.0
for _ in 0..<10 {            // 20 s without answers to pictures
    t += 1; w.received(at: at(t))      // speed frame
    t += 1; w.received(at: at(t))
    v.append(w.missedAck(at: at(t)))
}
check(!v.contains(.dead), "dash still sending speed: link kept for 20 s of missed answers")
check(v.filter { $0 == .stalled }.count == 1, "stall reported once")
w.acked(at: at(t + 1))
check(w.missed == 0 && !w.stalled, "answers come back: counters reset")

// Ride log 2026-12-30 05:45: dash completely silent.
var s = LinkWatch(now: at(0))
s.acked(at: at(0))
var verdicts: [(Double, LinkWatch.Verdict)] = []
for i in 1...10 { verdicts.append((Double(i) * 2, s.missedAck(at: at(Double(i) * 2)))) }
let dead = verdicts.first { $0.1 == .dead }
check(dead != nil && dead!.0 >= LinkWatch.silentS && dead!.0 < LinkWatch.silentS + 2.01, "total silence: dead after ~15 s (got \(dead.map { $0.0 } ?? -1))")
check(!verdicts.prefix(while: { $0.0 < LinkWatch.silentS }).contains { $0.1 == .dead }, "not dead before 15 s of silence")

// A single missed answer (normal on the bike, timeouts=11 in a 90 min ride) is just a wait.
var n = LinkWatch(now: at(0))
check(n.missedAck(at: at(2)) == .wait, "one missed answer: wait")

print(failures == 0 ? "ALL PASS" : "\(failures) FAILED")
exit(failures == 0 ? 0 : 1)
