#!/usr/bin/env bash
set -euo pipefail
apk=Red-Game-Translate.apk
adb install "$apk"
adb shell pm path "$TEST_PACKAGE" | grep -F 'package:'
adb install -r "$apk"
adb shell am start -W -n "$TEST_PACKAGE/com.ceviri.oyun.MainActivity" | tee "$RUNNER_TEMP/launch.txt"
grep -F 'Status: ok' "$RUNNER_TEMP/launch.txt"
sleep 3
adb shell pidof "$TEST_PACKAGE" || { adb logcat -d -s AndroidRuntime:E; exit 1; }
