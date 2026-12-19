#!/usr/bin/env sh
# Pillion NMAX native-navigation simulator (Linux/macOS/Git Bash). Usage: ./run-simulator.sh [--help]
set -e
cd "$(dirname "$0")"
./gradlew -q :navsim:installDist
exec navsim/build/install/navsim/bin/navsim "$@"
