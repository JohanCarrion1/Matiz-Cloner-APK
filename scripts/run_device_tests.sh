#!/usr/bin/env bash
set -eu
capture() {
  mkdir -p artifacts/screenshots
  adb pull /sdcard/Download/apk-cloner-test artifacts/screenshots || true
  adb logcat -d > artifacts/device-logcat.txt || true
}
trap capture EXIT
if [[ "${1:-debug}" == release ]]; then
  bash ./gradlew --no-daemon -PtestRelease=true connectedReleaseAndroidTest
else
  bash ./gradlew --no-daemon connectedDebugAndroidTest
fi
