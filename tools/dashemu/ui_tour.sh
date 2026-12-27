#!/usr/bin/env bash
# UI tour of the new home screen in the iOS Simulator (advisory, .github/workflows/ios-nativenav-ipa.yml):
# the app is started with `-WaypointUITour` (HomeTour.swift) and walks through search suggestions, results,
# place card, route choice, the navigation view (3-D and 2-D, simulated ride), dropped pin, Home saved, the
# picker, Settings and dark mode. Each step writes Documents/tour_step.txt; this script takes a screenshot
# whenever it changes. Uses the Debug simulator build from run_sim_e2e.sh (builds it when missing).
# Output: <out>/tour-NN-<step>.png, <out>/app.log
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
OUT="${1:-ui-tour}"
mkdir -p "$OUT"

APP=$(find iosApp/build/sim/Build/Products -maxdepth 2 -name 'iosApp.app' -path '*simulator*' 2>/dev/null | head -1)
UDID=$(xcrun simctl list devices booted -j | python3 -c "
import json,sys
d=json.load(sys.stdin)['devices']
b=[x for l in d.values() for x in l if x.get('state')=='Booted']
print(b[0]['udid'] if b else '')")
if [ -z "$UDID" ]; then
  UDID=$(xcrun simctl list devices available -j | python3 -c "
import json,sys
d=json.load(sys.stdin)['devices']
c=[x for r,l in d.items() if 'iOS' in r for x in l if x['name'].startswith('iPhone')]
print(c[-1]['udid'] if c else '')")
  [ -n "$UDID" ] || { echo "no iPhone simulator"; exit 1; }
  xcrun simctl boot "$UDID" 2>/dev/null || true
  xcrun simctl bootstatus "$UDID" -b
fi
if [ -z "$APP" ]; then
  pushd iosApp >/dev/null
  [ -f Signing.xcconfig ] || printf 'CODE_SIGN_STYLE = Manual\nCODE_SIGNING_ALLOWED = NO\nDEVELOPMENT_TEAM =\n' > Signing.xcconfig
  xcodegen generate >/dev/null
  xcodebuild -project iosApp.xcodeproj -scheme iosApp -configuration Debug -destination "id=$UDID" \
    -derivedDataPath build/sim -clonedSourcePackagesDirPath build/spm CODE_SIGNING_ALLOWED=NO build > ../"$OUT"/xcodebuild.log 2>&1 \
    || { tail -60 ../"$OUT"/xcodebuild.log; exit 1; }
  popd >/dev/null
  APP=$(find iosApp/build/sim/Build/Products -maxdepth 2 -name 'iosApp.app' -path '*simulator*' | head -1)
fi
[ -n "$APP" ] || { echo "no simulator app"; exit 1; }
BUNDLE=$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' "$APP/Info.plist")

xcrun simctl terminate "$UDID" "$BUNDLE" 2>/dev/null || true
xcrun simctl install "$UDID" "$APP"
xcrun simctl privacy "$UDID" grant location-always "$BUNDLE" || xcrun simctl privacy "$UDID" grant location "$BUNDLE" || true
xcrun simctl location "$UDID" set 14.6518,121.0493 || true
xcrun simctl ui "$UDID" appearance light 2>/dev/null || true
xcrun simctl spawn "$UDID" defaults write com.apple.Preferences DidShowContinuousPathIntroduction -bool true 2>/dev/null || true
xcrun simctl spawn "$UDID" defaults write com.apple.keyboard.preferences DidShowContinuousPathIntroduction -bool true 2>/dev/null || true
DATA=$(xcrun simctl get_app_container "$UDID" "$BUNDLE" data)
rm -f "$DATA/Documents/tour_step.txt"

xcrun simctl spawn "$UDID" log stream --style compact --predicate 'subsystem == "app.pillion.nativenav"' > "$OUT/app.log" 2>&1 &
LOGPID=$!
xcrun simctl launch "$UDID" "$BUNDLE" -WaypointUITour
LAST=""
for i in $(seq 1 600); do            # up to 10 min (the Intel runner is slow)
  sleep 1
  STEP=$(cat "$DATA/Documents/tour_step.txt" 2>/dev/null || true)
  if [ -n "$STEP" ] && [ "$STEP" != "$LAST" ]; then
    LAST="$STEP"
    N=$(printf '%02d' "${STEP%% *}"); NAME="${STEP#* }"
    sleep 1.5                         # let the screen settle (animations, tiles)
    xcrun simctl io "$UDID" screenshot "$OUT/tour-$N-$NAME.png" >/dev/null 2>&1 || true
    echo "$(date +%T) step $STEP"
    [ "$NAME" = "done" ] && break
  fi
done
sleep 2
kill $LOGPID 2>/dev/null
grep -E "UITOUR|home map|SLOW|error|JS exception" "$OUT/app.log" | tail -80 > "$OUT/summary.txt" || true
ls "$OUT"/*.png 2>/dev/null | wc -l | xargs echo "screenshots:"
