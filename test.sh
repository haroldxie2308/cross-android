#!/usr/bin/env bash
# Run JVM unit tests for framing, protocol, and rules.
set -euo pipefail
cd "$(dirname "$0")"
if [[ -x ./gradlew ]]; then
  ./gradlew testDebugUnitTest
elif command -v gradle >/dev/null 2>&1; then
  gradle testDebugUnitTest
else
  echo "Gradle is unavailable. Run this from Android Studio or install Gradle 8.10.2." >&2
  exit 2
fi
