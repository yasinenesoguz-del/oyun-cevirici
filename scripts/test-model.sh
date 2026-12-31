#!/usr/bin/env bash
set -euo pipefail
trap 'adb logcat -d -s TozProbe:I TestRunner:E AndroidRuntime:E' EXIT
./gradlew -PemulatorTest connectedDebugAndroidTest
