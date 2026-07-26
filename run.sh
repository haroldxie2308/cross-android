#!/usr/bin/env bash
# Build, install, and launch Cross on an attached Android device/emulator.
set -euo pipefail
cd "$(dirname "$0")"
"$PWD/build.sh"
command -v adb >/dev/null 2>&1 || { echo "adb is required for run.sh" >&2; exit 2; }
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.cross.app/.MainActivity
