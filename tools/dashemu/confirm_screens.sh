#!/usr/bin/env bash
# Screenshots of the destination confirmation screen in the iOS Simulator (advisory, see
# .github/workflows/ios-nativenav-ipa.yml). Uses the Debug simulator build that run_sim_e2e.sh made
# (iosApp/build/sim); builds it when missing. The app is started with `-WaypointDemoConfirm <scene>`, which
# shows the screen with a sample destination (DemoDestinations.swift) on the bundled navcore.js; no ride,
# no network. Output: <out>/confirm-<scene>-<light|dark>.png
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
OUT="${1:-confirm-shots}"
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
    || { tail -40 ../"$OUT"/xcodebuild.log; exit 1; }
  popd >/dev/null
  APP=$(find iosApp/build/sim/Build/Products -maxdepth 2 -name 'iosApp.app' -path '*simulator*' | head -1)
fi
[ -n "$APP" ] || { echo "no simulator app"; exit 1; }
BUNDLE=$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' "$APP/Info.plist")
xcrun simctl install "$UDID" "$APP"
xcrun simctl privacy "$UDID" grant location-always "$BUNDLE" 2>/dev/null || xcrun simctl privacy "$UDID" grant location "$BUNDLE" 2>/dev/null || true
xcrun simctl status_bar "$UDID" override --time 9:41 2>/dev/null || true

xcrun simctl spawn "$UDID" log stream --style compact --predicate 'subsystem == "app.pillion.nativenav"' > "$OUT/app.log" 2>&1 &
LOGPID=$!
shot() {   # scene appearance
  xcrun simctl ui "$UDID" appearance "$2" 2>/dev/null || true
  xcrun simctl terminate "$UDID" "$BUNDLE" 2>/dev/null || true
  xcrun simctl launch "$UDID" "$BUNDLE" -WaypointDemoConfirm "$1" >/dev/null
  sleep "${WAIT:-25}"   # script load + first map frames (slow Intel runners)
  xcrun simctl io "$UDID" screenshot "$OUT/confirm-$1-$2.png" && echo "saved confirm-$1-$2.png"
}
shot conflict light
shot branches light
shot sources light
shot area light
shot verified dark
shot error light
xcrun simctl ui "$UDID" appearance light 2>/dev/null || true
xcrun simctl terminate "$UDID" "$BUNDLE" 2>/dev/null || true
kill $LOGPID 2>/dev/null
grep -E "confirm|SLOW|JS exception" "$OUT/app.log" | tail -40 || true
ls -la "$OUT"
