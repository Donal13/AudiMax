#!/usr/bin/env bash
# Installs the debug app and its tests on the connected device and runs them.
#   tools/device-test.sh [FormatsTest#playerSeeksExactlyInEveryFormat [file-name-part]]
set -euo pipefail
cd "$(dirname "$0")/.."
ADB=${ADB:-$(command -v adb || echo "${LOCALAPPDATA:-}/Android/Sdk/platform-tools/adb.exe")}
FILTER=(); [ $# -gt 0 ] && FILTER=(-e class "com.donnydon.audimax.$1")
[ $# -gt 1 ] && FILTER+=(-e file "$2")
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -q --console=plain
"$ADB" install -r -t app/build/outputs/apk/debug/app-debug.apk > /dev/null
"$ADB" install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk > /dev/null
"$ADB" logcat -c
"$ADB" shell am instrument -w "${FILTER[@]}" com.donnydon.audimax.debug.test/androidx.test.runner.AndroidJUnitRunner | grep -vE '^\s+at '
