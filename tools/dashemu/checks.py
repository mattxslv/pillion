"""Pass/fail for the simulator end-to-end test (see run_sim_e2e.sh). Writes summary.md and exits non-zero
when a check fails. Also appends the summary to the GitHub job summary when running on Actions."""
import json
import os
import re
import sys

out = sys.argv[1] if len(sys.argv) > 1 else "e2e"
rep = json.load(open(os.path.join(out, "report.json")))
log = open(os.path.join(out, "app.log"), encoding="utf-8", errors="replace").read() if os.path.exists(os.path.join(out, "app.log")) else ""


def has(pattern):
    return re.search(pattern, log) is not None


def clock_s(hms):
    h, m, s = (int(x) for x in hms.strip().split(":"))
    return h * 3600 + m * 60 + s


# The app is ended and relaunched on purpose (restart_at, written by run_sim_e2e.sh): that gap is not a freeze.
restart_s = None
try:
    restart_s = clock_s(open(os.path.join(out, "restart_at")).read()) - clock_s(rep["t0_clock"])
    if restart_s < 0:
        restart_s += 86400
except (OSError, KeyError, ValueError):
    pass
gap_at = rep["longest_gap_at_s"]
gap_is_restart = restart_s is not None and restart_s - 8 <= gap_at <= restart_s + 60
# A frame gap during which the app's own 10 s heartbeat ("alive Ns") also stopped is the whole simulator
# process being paused by the host (seen on the Intel runner: 22 s without frames, heartbeat or timers), not
# an app freeze: a frozen app keeps logging heartbeats while its frames stop.
alive_t = [clock_s(l[11:19]) for l in log.splitlines() if re.search(r"\] alive \d+s ", l)]
host_stalls = [(a, b) for a, b in zip(alive_t, alive_t[1:]) if b - a > 15]
gap_clock = clock_s(rep["t0_clock"]) + gap_at if "t0_clock" in rep else None
gap_is_host_stall = gap_clock is not None and any(a - 2 <= gap_clock <= b + 2 for a, b in host_stalls)
# GitHub's Intel macOS runners draw and encode 5-10x slower than the arm ones and the phone (SLOW_RUNNER=1 in
# the workflow): a longer stall is tolerated and a UI block during the first 30 s (script + map loading) ignored.
slow = os.environ.get("SLOW_RUNNER") == "1"
max_gap = 30.0 if slow else 3.0   # slow runner: hang detection only (it cannot judge smoothness)
blocked_lines = [l for l in log.splitlines() if "MAIN THREAD BLOCKED" in l]
log_start = next((l[:19] for l in log.splitlines() if re.match(r"\d{4}-\d\d-\d\d \d\d:", l)), None)
if slow and log_start:
    blocked_lines = [l for l in blocked_lines if clock_s(l[11:19]) - clock_s(log_start[11:19]) > 30]
# Pacing is enforced in the app (FramePacer): its perf lines count "early" pictures. The emulator's receive
# times can look closer when the Python side stalls (saving a frame), so they only confirm, never fail alone.
perf_early = re.findall(r"early (\d+)", log)
app_paced = bool(perf_early) and all(e == "0" for e in perf_early)

stall = rep.get("stall")
unacked = stall["unacked"] if stall else 0
checks = [
    ("App connected and passed the dash's login (auth)", rep["auth_ok"]),
    ("Dash received frames (>= 100)", rep["frames"] >= 100),
    ("Every frame acknowledged (stall excluded)", rep["acks"] >= rep["frames"] - unacked - 1),
    # Default pacing is 8 fps: no two pictures closer than 125 ms at the sender; receive side within 90 ms.
    ("Frame pacing: app never sent two pictures < 125 ms apart (8 fps cap)", app_paced),
    ("All images 480x234 (no 'Connection Error')", rep["bad_size_frames"] == 0),
    (f"No freeze: longest gap between frames < {max_gap:.0f} s (restart and host stalls excluded)",
     rep["longest_gap_s"] < max_gap or gap_is_restart or gap_is_host_stall),
    ("App UI never froze (no MAIN THREAD BLOCKED" + (" after start-up)" if slow else ")"), not blocked_lines),
    ("Bike zoom + reached the app (svc 51)", has(r"dash -> phone svc=51")),
    ("Bike zoom - reached the app (svc 52)", has(r"dash -> phone svc=52")),
    ("Unmapped switch logged as BUG MARK", has(r"BUG MARK")),
    ("Destination search showed route choice", has(r"routes? to .* choose")),
    ("Route started from the bike (double +)", has(r"route: [0-9.]+ km|navigating: ")),
    ("Shared Google Maps place received", has(r"shared place:")),
    # Strip mode defaults to Auto since the 2026-12-21 bike test: "<min> min · <km> km · <arrival>" on a trip,
    # preceded by a too-wide primer ("WWW…", keeps the dash's bar left-aligned; see PhoneNav.nativeFramesHex).
    ("Dash strip: Auto trip text (time · km · arrival) after the width primer",
     any(re.fullmatch(r"\d+ min · [\d.]+ km · \d\d:\d\d", r) for r in rep["road_names"]) and "W" * 30 in rep["road_names"]),
    ("Zoom switches armed: svc 14 at setup and after presses", rep["services_seen"].get("14", rep["services_seen"].get(14, 0)) >= 3),
    ("Shared plus code decoded (no search needed)", has(r"routing to CYA Industries|found \"CYA Industries[^\"]*\": waiting for Directions")),
    ("Share sent while the app was closed arrived at launch", len(re.findall(r"shared place:", log)) >= 2),
    ("Dropped pin used its own coordinates (not searched as words)", has(r"routing to 14\.6531|found \"Dropped pin\": waiting for Directions")),
    ("Dash reconnected after the app restart", rep.get("sessions", 0) >= 2),
    ("Power mode: navigation GPS while the dash is connected", has(r"power: RIDING")),
    ("Offline map downloaded and opened", has(r"offline map ready")),
    ("Map drawn from the offline map (no download needed)", has(r"offline map \d+ roads")),
    ("Offline reroute graph loaded along the route", has(r"offline reroute ready")),
    ("Frames drawn ahead (adaptive JPEG quality reported)", has(r"jpeg=\d+B q=0\.\d\d")),
]
if stall:
    # Ride logs 2026-12-29/30: the dash stopped answering pictures while still sending speed; the app dropped the
    # link and the dash never said hello again on the new one (dash dead until the bike was switched off).
    checks += [
        (f"Dash stopped answering pictures for {stall['len']:.0f} s: app kept the link (no reconnect)",
         stall["start"] is not None and stall["reconnects"] == 0),
        ("Pictures answered again after the stall", stall["acked_after"] is not None
         and stall["acked_after"] - (stall["start"] + stall["len"]) < 5),
    ]
ok = all(v for _, v in checks)
lines = [f"## Simulator test: {'PASSED' if ok else 'FAILED'}", ""]
lines += [f"- {'✅' if v else '❌'} {name}" for name, v in checks]
lines += ["", f"frames {rep['frames']} · {rep['fps']} fps · avg {rep['avg_frame_kb']} KB · longest gap {rep['longest_gap_s']} s"
          f" (at {rep['longest_gap_at_s']} s, restart at {restart_s} s, host stalls {len(host_stalls)}) · shortest gap {rep.get('min_gap_s')} s, {rep.get('short_gaps', 0)} under 110 ms"
          f" · app early frames {sorted(set(perf_early))} · road names {rep['road_names'][:5]}"]
blocked = [l for l in log.splitlines() if any(k in l for k in ("MAIN THREAD BLOCKED", "JS exception", "SLOW FRAME", "SLOW JS"))][:15]
if blocked:
    lines += ["", "```", *blocked, "```"]
text = "\n".join(lines)
open(os.path.join(out, "summary.md"), "w", encoding="utf-8").write(text + "\n")
print(text)
if os.environ.get("GITHUB_STEP_SUMMARY"):
    open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8").write(text + "\n")
sys.exit(0 if ok else 1)
