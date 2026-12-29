#!/usr/bin/env bash
# Installs the debug app and its tests on the connected device and runs them. Each argument is a
# test to run, such as PlaybackTest#songsJoinWithoutAGap; without any, all of them.
# The app needs the music from tools/test-music in its library. SONGS=part-of-a-path limits
# everySongPlaysToItsEnd to those songs, for trying other files.
set -euo pipefail
cd "$(dirname "$0")/.."
ADB=${ADB:-$(command -v adb || echo "${LOCALAPPDATA:-}/Android/Sdk/platform-tools/adb.exe")}
FILTER=()
if [ $# -gt 0 ]; then FILTER=(-e class "$(printf 'com.donnydon.musimax.%s,' "$@" | sed 's/,$//')"); fi
if [ -n "${SONGS:-}" ]; then FILTER+=(-e songs "$SONGS"); fi
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --parallel -q --console=plain
"$ADB" install -r -t app/build/outputs/apk/debug/app-debug.apk > /dev/null
"$ADB" install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk > /dev/null
"$ADB" logcat -c
# Raw output comes test by test, so a test that hangs can be seen by name.
"$ADB" shell am instrument -w -r "${FILTER[@]}" com.donnydon.musimax.debug.test/androidx.test.runner.AndroidJUnitRunner | tr -d '\r' | awk '
    /^INSTRUMENTATION_STATUS: test=/ { name = substr($0, 30); next }
    /^INSTRUMENTATION_STATUS: stack=/ { stack = substr($0, 31) "\n"; reading = 1; next }
    /^INSTRUMENTATION_STATUS_CODE: / {
        code = $2; reading = 0
        if (code == 1) { printf "%s ... ", name; stack = "" }
        else if (code == 0) { print "ok"; ok++ }
        else if (code == -3 || code == -4) { print "skipped\n" stack; bad++ }
        else { print "FAILED\n" stack; bad++ }
        fflush(); next
    }
    /^INSTRUMENTATION_/ { if ($0 ~ /shortMsg|longMsg|FAILED/) { print; bad++ }; reading = 0; next }
    reading && !/^[ \t]+at (java|android|androidx|dalvik|kotlin|kotlinx|org\.junit)/ { stack = stack $0 "\n" }
    END { printf "%d passed, %d not\n", ok, bad; exit !(ok > 0 && bad == 0) }'
