#!/usr/bin/env bash
set -eu
APP_VERSION="${APP_VERSION:-$(sed -n 's/^versionName=//p' version.properties)}"
export APP_VERSION
# Reports stay in the job log. The only downloadable artifact remains the release APK.
capture() {
  adb logcat -d -s TestRunner AndroidRuntime ApkClonerInstall || true
}
trap capture EXIT
bash ./gradlew --no-daemon -PappVersion="${APP_VERSION:-$(sed -n 's/^versionName=//p' version.properties)}" -PtestRelease=true assembleReleaseAndroidTest testReleaseUnitTest
bash scripts/verify_upgrade.sh
bash ./gradlew --no-daemon -PappVersion="$APP_VERSION" -PtestRelease=true connectedReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.apkcloner.app.LibraryDeviceTest#cloneCanBeInstalledAndLaunchedAlongsideOriginal,com.apkcloner.app.LibraryDeviceTest#sessionInstallationShowsOpenAndClose,com.apkcloner.app.LibraryDeviceTest#cancelledInstallationShowsAResultAndAlternative,com.apkcloner.app.LibraryDeviceTest#libraryDisplaysTheApkIconInsteadOfClonerBranding,com.apkcloner.app.LibraryDeviceTest#compatibilityModeFixesHardcodedPackageAndProviderAtLaunch
