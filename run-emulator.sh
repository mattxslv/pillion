#!/usr/bin/env bash
# Build Waypoint, install it on the Android emulator and open it. Starts the emulator if needed.
# Usage: ./run-emulator.sh            (AVD "waypoint", created by: avdmanager create avd -n waypoint ...)
#        AVD=other ./run-emulator.sh
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="$SDK/platform-tools/adb"
AVD="${AVD:-waypoint}"
export ANDROID_AVD_HOME="${ANDROID_AVD_HOME:-$HOME/.android/avd}"

if ! "$ADB" devices | grep -q '^emulator-.*device$'; then
  echo "Starting emulator '$AVD'..."
  nohup "$SDK/emulator/emulator" -avd "$AVD" -no-snapshot-save -no-boot-anim >/tmp/waypoint-emulator.log 2>&1 &
  "$ADB" wait-for-device
  until [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 2; done
fi

./gradlew -q :androidApp:installDebug
"$ADB" shell am start -n app.waypoint/app.pillion.MainActivity >/dev/null
echo "Waypoint is running on the emulator."
