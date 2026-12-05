#!/usr/bin/env bash
# Runs inside the emulator job. Everything goes to emulator.log for annotations.
set -u
exec > >(tee emulator.log) 2>&1
PKG=app.pliko.debug
status=0

adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

echo "== Instrumented UI tests"
./gradlew --no-daemon :app:connectedDebugAndroidTest || status=1

echo "== Pull screenshots"
mkdir -p screenshots
adb pull /sdcard/Download/pliko-ci/. screenshots/ || true
ls -la screenshots || true

echo "== Monkey stress test (random taps, looking for crashes)"
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
adb logcat -c
adb shell monkey -p $PKG --pct-syskeys 0 --pct-appswitch 0 --throttle 80 --ignore-security-exceptions -s 42 -v 3000 > monkey.log 2>&1
cat monkey.log | tail -40
if grep -q "// CRASH" monkey.log; then
  echo "Monkey found a crash"
  sed -n '/\/\/ CRASH/,/^\/\/ $/p' monkey.log
  status=1
fi
adb logcat -d -b crash > crash.log || true
if grep -q "$PKG" crash.log; then
  echo "FATAL EXCEPTION found in logcat:"
  cat crash.log
  status=1
fi
adb shell screencap -p /sdcard/after-monkey.png && adb pull /sdcard/after-monkey.png screenshots/99-after-monkey.png || true
exit $status
