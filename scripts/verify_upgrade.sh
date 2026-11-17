#!/usr/bin/env bash
set -eu
previous_apk=previous-apk/APKCloner-v1.1.4.apk
new_apk=app/build/outputs/apk/release/app-release.apk
test_apk=app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
adb install "$previous_apk"
adb install -t "$test_apk"
adb shell am instrument -w -r -e class 'com.apkcloner.app.UpgradeDataTest#writeMarker' com.apkcloner.app.test/androidx.test.runner.AndroidJUnitRunner | tee /tmp/upgrade-before.txt
grep -q 'OK (1 test)' /tmp/upgrade-before.txt
# -r updates in place. No uninstall or downgrade flags are allowed here.
adb install -r "$new_apk"
adb shell am instrument -w -r -e expectedVersion "$APP_VERSION" -e class 'com.apkcloner.app.UpgradeDataTest#assertMarkerAfterUpdate' com.apkcloner.app.test/androidx.test.runner.AndroidJUnitRunner | tee /tmp/upgrade-after.txt
grep -q 'OK (1 test)' /tmp/upgrade-after.txt
echo 'Actualización verificada: firma compatible, misma instalación y Mis APK conservado.'
