#!/usr/bin/env bash
# End-to-end test of the REAL iOS app in the iOS Simulator against the headless NMAX dash emulator.
# Runs on a GitHub macOS runner (see .github/workflows/ios-nativenav-ipa.yml, job "sim-e2e").
#
#   1. builds the app (Debug, simulator) — DEBUG builds talk to a TCP dash at 127.0.0.1:7220
#   2. boots a simulator, sets a location in Quezon City, grants location permission
#   3. starts tools/dashemu/dash_emulator.py (handshake, image ACKs, scripted handlebar presses)
#   4. launches the app with -autotest (demo ride, then a destination search)
#   5. shares a Google Maps place via pillionnav:// (same path as the share extension)
#   6. ends the app, shares a dropped pin while it is closed, relaunches it (the share must arrive, the
#      dash must reconnect)
#   7. collects the dash frames, the app log and a screenshot; checks.py decides pass/fail
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
OUT="${1:-e2e}"
rm -rf "$OUT"; mkdir -p "$OUT"

pushd iosApp >/dev/null
[ -f Signing.xcconfig ] || printf 'CODE_SIGN_STYLE = Manual\nCODE_SIGNING_ALLOWED = NO\nDEVELOPMENT_TEAM =\n' > Signing.xcconfig
xcodegen generate >/dev/null
UDID=$(xcrun simctl list devices available -j | python3 -c "
import json,sys
d=json.load(sys.stdin)['devices']
c=[x for r,l in d.items() if 'iOS' in r for x in l if x['name'].startswith('iPhone')]
print(c[-1]['udid'] if c else '')")
[ -n "$UDID" ] || { echo "no iPhone simulator available"; exit 1; }
echo "simulator $UDID"
# The advisory UI tour before this step can time out with its xcodebuild still running; that build holds the
# build database ("database is locked", 2026-12-30: this test never ran). End it first.
pkill -f xcodebuild 2>/dev/null && sleep 5 || true
xcodebuild -project iosApp.xcodeproj -scheme iosApp -configuration Debug \
  -destination "id=$UDID" -derivedDataPath build/sim -clonedSourcePackagesDirPath build/spm \
  CODE_SIGNING_ALLOWED=NO build > ../"$OUT"/xcodebuild.log 2>&1 || { tail -60 ../"$OUT"/xcodebuild.log; exit 1; }
APP=$(find build/sim/Build/Products -maxdepth 2 -name 'iosApp.app' -path '*simulator*' | head -1)
popd >/dev/null
[ -n "$APP" ] || { echo "no simulator app built"; exit 1; }
APP="iosApp/$APP"
BUNDLE=$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' "$APP/Info.plist")

xcrun simctl boot "$UDID" 2>/dev/null || true
xcrun simctl bootstatus "$UDID" -b
xcrun simctl install "$UDID" "$APP"
xcrun simctl privacy "$UDID" grant location-always "$BUNDLE" || xcrun simctl privacy "$UDID" grant location "$BUNDLE" || true
xcrun simctl location "$UDID" set 14.6518,121.0493 || true

# App log (os_log subsystem app.pillion.nativenav).
xcrun simctl spawn "$UDID" log stream --style compact --predicate 'subsystem == "app.pillion.nativenav"' > "$OUT/app.log" 2>&1 &
LOGPID=$!

# Dash emulator. Times are seconds after the dash authenticates the app:
#   8/10 zoom +/-, 14 double + (satellite), 20 double + (3D), 26 double - (map), 32 double - (2D),
#   38 unmapped switch (BUG MARK), 58 zoom - in route choice, 64 double + (start route),
#   98 double + (start the shared place's route)
#   72-84: the dash stops answering pictures but keeps sending speed (bike, ride logs 2026-12-29/30)
python3 tools/dashemu/dash_emulator.py --out "$OUT" --duration 420 --every 3 --stall 72:12 \
  --script "8:51,10:52,14:51,14.2:51,20:51,20.2:51,26:52,26.2:52,32:52,32.2:52,38:99,58:52,64:51,64.2:51,98:51,98.2:51" \
  > "$OUT/emulator.txt" 2>&1 &
EMUPID=$!
sleep 2

touch "$OUT/.t0"   # crash reports newer than this are the app's (emulator.txt keeps changing)
xcrun simctl launch --stdout="$OUT/stdout1.txt" --stderr="$OUT/stderr1.txt" "$UDID" "$BUNDLE" -autotest
sleep 25; xcrun simctl io "$UDID" screenshot "$OUT/app-25s.png" || true
sleep 60
# Share a place the way the share extension does: drop the shared text, then post its Darwin notification
# (the app is running in the background, connected to the dash). `simctl openurl` would stop at an
# "Open in Pillion?" prompt the test can't tap.
DATA=$(xcrun simctl get_app_container "$UDID" "$BUNDLE" data)
mkdir -p "$DATA/Documents"
printf 'H4PJ+5P2 CYA Industries Inc. - Cainta, Finch Cor, Suburban Dr, Cainta, 1900 Rizal' > "$DATA/Documents/navshare.txt"
xcrun simctl spawn "$UDID" notifyutil -p app.pillion.navshare || true
sleep 45; xcrun simctl io "$UDID" screenshot "$OUT/app-shared.png" || true
# Share while the app is CLOSED: end it, drop a Google Maps dropped-pin share (the extension writes the file
# and asks iOS to open the app), launch it. The pending share must be picked up and the dash reconnect.
xcrun simctl terminate "$UDID" "$BUNDLE" || true
printf 'Dropped pin\nhttps://www.google.com/maps/search/14.653100,+121.049000?entry=tts' > "$DATA/Documents/navshare.txt"
echo "app restarted with a pending share at $(date +%T)" >> "$OUT/emulator.txt"
date +%T > "$OUT/restart_at"
xcrun simctl launch --stdout="$OUT/stdout2.txt" --stderr="$OUT/stderr2.txt" "$UDID" "$BUNDLE"
sleep 35; xcrun simctl io "$UDID" screenshot "$OUT/app-end.png" || true

wait $EMUPID
kill $LOGPID 2>/dev/null
mkdir -p "$OUT/crashes"; find ~/Library/Logs/DiagnosticReports -newer "$OUT/.t0" -iname "iosApp*" -exec cp {} "$OUT/crashes/" \; 2>/dev/null; ls "$OUT/crashes"
python3 tools/dashemu/checks.py "$OUT"
