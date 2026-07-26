#!/usr/bin/env bash
# Build the Cross Android debug APK.
set -euo pipefail
cd "$(dirname "$0")"
if [[ -x ./gradlew ]]; then
  ./gradlew assembleDebug
elif command -v gradle >/dev/null 2>&1; then
  gradle assembleDebug
else
  echo "Gradle is unavailable. Open android/ in Android Studio or install Gradle 8.10.2." >&2
  exit 2
fi
