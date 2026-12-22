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


checks = [
    ("App connected and passed the dash's login (auth)", rep["auth_ok"]),
    ("Dash received frames (>= 100)", rep["frames"] >= 100),
    ("Every frame acknowledged", rep["acks"] >= rep["frames"] - 1),
    # Default pacing is 8 fps: no two pictures closer than 110 ms (TCP on the same Mac adds little jitter).
    ("Frame pacing: no two pictures < 110 ms apart (8 fps cap)", rep.get("short_gaps", 0) == 0),
    ("All images 480x234 (no 'Connection Error')", rep["bad_size_frames"] == 0),
    # (the app is ended and relaunched at ~135 s on purpose: that gap is not a freeze)
    ("No freeze: longest gap between frames < 3 s", rep["longest_gap_s"] < 3.0 or rep["longest_gap_at_s"] > 125),
    ("App UI never froze (no MAIN THREAD BLOCKED)", not has(r"MAIN THREAD BLOCKED")),
    ("Bike zoom + reached the app (svc 51)", has(r"dash -> phone svc=51")),
    ("Bike zoom - reached the app (svc 52)", has(r"dash -> phone svc=52")),
    ("Unmapped switch logged as BUG MARK", has(r"BUG MARK")),
    ("Destination search showed route choice", has(r"routes? to .* choose")),
    ("Route started from the bike (double +)", has(r"route: [0-9.]+ km|navigating: ")),
    ("Shared Google Maps place received", has(r"shared place:")),
    ("Dash's road strip text blank by default (svc 3 = space)", all(not r.strip() for r in rep["road_names"])),
    ("Zoom switches armed: svc 14 at setup and after presses", rep["services_seen"].get("14", rep["services_seen"].get(14, 0)) >= 3),
    ("Shared plus code decoded (no search needed)", has(r"routing to CYA Industries")),
    ("Share sent while the app was closed arrived at launch", len(re.findall(r"shared place:", log)) >= 2),
    ("Dropped pin used its own coordinates (not searched as words)", has(r"routing to 14\.6531")),
    ("Dash reconnected after the app restart", rep.get("sessions", 0) >= 2),
    ("Power mode: navigation GPS while the dash is connected", has(r"power: RIDING")),
    ("Offline map downloaded and opened", has(r"offline map ready")),
    ("Map drawn from the offline map (no download needed)", has(r"offline map \d+ roads")),
    ("Offline reroute graph loaded along the route", has(r"offline reroute ready")),
    ("Frames drawn ahead (adaptive JPEG quality reported)", has(r"jpeg=\d+B q=0\.\d\d")),
]
ok = all(v for _, v in checks)
lines = [f"## Simulator test: {'PASSED' if ok else 'FAILED'}", ""]
lines += [f"- {'✅' if v else '❌'} {name}" for name, v in checks]
lines += ["", f"frames {rep['frames']} · {rep['fps']} fps · avg {rep['avg_frame_kb']} KB · longest gap {rep['longest_gap_s']} s"
          f" (at {rep['longest_gap_at_s']} s) · shortest gap {rep.get('min_gap_s')} s, {rep.get('short_gaps', 0)} under 110 ms · road names {rep['road_names'][:5]}"]
blocked = [l for l in log.splitlines() if any(k in l for k in ("MAIN THREAD BLOCKED", "JS exception", "SLOW FRAME", "SLOW JS"))][:15]
if blocked:
    lines += ["", "```", *blocked, "```"]
text = "\n".join(lines)
open(os.path.join(out, "summary.md"), "w", encoding="utf-8").write(text + "\n")
print(text)
if os.environ.get("GITHUB_STEP_SUMMARY"):
    open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8").write(text + "\n")
sys.exit(0 if ok else 1)
