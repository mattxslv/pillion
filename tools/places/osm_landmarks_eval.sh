#!/bin/sh
# Offline evaluation of the landmark pack + PositionCheck (see navcore/src/jvmTest/.../LandmarkEvalTest.kt).
# Usage (from the repo root): tools/places/osm_landmarks_eval.sh <landmark pack dir> <places pack dir> [admin.txt] [report.txt]
# No network: Google's pin inside the share links is read from tools/search/share_links.tsv as the oracle only.
set -e
export LANDMARK_PACK="$(cd "$1" && pwd)" PLACES_PACK="$(cd "$2" && pwd)"
[ -n "$3" ] && export ADMIN_FILE="$(cd "$(dirname "$3")" && pwd)/$(basename "$3")"
[ -n "$4" ] && export LANDMARK_EVAL_OUT="$(cd "$(dirname "$4")" && pwd)/$(basename "$4")"
export SHARE_TSV="$(pwd)/tools/search/share_links.tsv"
rm -f "$LANDMARK_EVAL_OUT"
./gradlew :navcore:jvmTest --tests 'app.pillion.nav.LandmarkEvalTest' --rerun --no-daemon -q
