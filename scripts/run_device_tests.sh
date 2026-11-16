#!/usr/bin/env bash
set -eu
capture() {
  mkdir -p artifacts/screenshots
  adb pull /sdcard/Android/data/com.apkcloner.app/files/screenshots artifacts/screenshots || true
  adb logcat -d > artifacts/device-logcat.txt || true
}
trap capture EXIT
bash ./gradlew --no-daemon connectedDebugAndroidTest
