#!/usr/bin/env bash
# Runs inside the emulator job. All output also goes to emulator.log.
set -u
PKG=app.pliko.debug
status=0
log() { echo "$@" | tee -a emulator.log; }
: > emulator.log
mkdir -p screenshots

adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
# Hide "Pixel Launcher isn't responding" dialogs of the slow CI emulator
adb shell settings put global hide_error_dialogs 1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true

log "== Install"
adb install -r -g app/build/outputs/apk/debug/app-debug.apk 2>&1 | tee -a emulator.log
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk 2>&1 | tee -a emulator.log
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow

log "== SD card for StorageTest"
# The emulator gets an SD card image (sdcard-path-or-size in ci.yml); wait until Android mounts it.
for i in $(seq 1 30); do adb shell sm list-volumes public | grep -q " mounted " && break; sleep 2; done
if ! adb shell sm list-volumes public | grep -q " mounted "; then
  # Fallback: vold's virtual disk. Turning it on resets storage, so do it before the tests.
  adb shell sm set-virtual-disk true
  for i in $(seq 1 60); do adb shell sm list-volumes public | grep -q " mounted " && break; sleep 2; done
fi
adb shell sm list-volumes all | tee -a emulator.log
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow

log "== Instrumented UI tests"
# The tests look for Polish texts; the emulator itself is English (LanguageTest covers the rest).
adb shell cmd locale set-app-locales $PKG --user 0 --locales pl-PL 2>&1 | tee -a emulator.log
adb logcat -c
# If the emulator itself dies, these are the only traces left of what it was doing.
emu=$(pgrep -f qemu-system | head -1)
emu_exe=$(readlink "/proc/$emu/exe")
mkdir -p "$HOME/cores"
sudo sysctl -q kernel.core_uses_pid=0 kernel.core_pattern="$HOME/cores/core"
sudo prlimit --pid "$emu" --core=unlimited
adb logcat -v time > logcat.txt 2>/dev/null &
logcat_pid=$!
( while true; do
    echo "$(date +%T) $(free -m | awk '/^Mem/ {print "free=" $7 "MB"}') $(ps -eo rss,comm --sort=-rss | awk '/qemu/ {print "qemu=" int($1/1024) "MB"; exit}')"
    sleep 5
  done ) > memory.txt 2>/dev/null &
memory_pid=$!
adb shell am instrument -w -r -e notClass app.pliko.TvRemoteTest $PKG.test/androidx.test.runner.AndroidJUnitRunner > instrument.log 2>&1
cat instrument.log >> emulator.log
grep -E "INSTRUMENTATION_STATUS: (test|class)=|INSTRUMENTATION_STATUS_CODE|OK \(|FAILURES|Tests run" instrument.log | tail -60
if ! grep -q "^OK (" instrument.log; then
  log "INSTRUMENTATION FAILED"
  status=1
fi
kill $logcat_pid $memory_pid 2>/dev/null
if ! timeout 20 adb shell true 2>/dev/null; then
  log "THE EMULATOR DIED during the UI tests"
  for i in $(seq 1 60); do pgrep -f qemu-system >/dev/null || break; sleep 2; done
  sudo apt-get install -y gdb >/dev/null 2>&1
  { ls -la "$HOME/cores"
    timeout 280 gdb "$emu_exe" "$HOME/cores/core" -batch -ex "bt 45" -ex "x/3i \$rip" 2>&1 | grep -vE "New LWP|warning|debuginfo" | cut -c1-260 | head -120
  } > crash.txt 2>&1
  { echo "-- memory"; tail -30 memory.txt; echo "-- kernel"; sudo dmesg | tail -30; echo "-- crash"; cat crash.txt; echo "-- frames"; grep -E "TestRunner|EGL_emulation|captureDisplay" logcat.txt | tail -1500; echo "-- logcat"; tail -400 logcat.txt; } >> emulator.log
  exit 1
fi
adb logcat -d -b crash > crash1.log || true
if grep -q "$PKG" crash1.log; then log "FATAL EXCEPTION during UI tests:"; cat crash1.log >> emulator.log; status=1; fi

log "== Pull screenshots"
adb pull /sdcard/Download/pliko-ci/. screenshots/ >/dev/null 2>&1 || true
ls screenshots | tee -a emulator.log

log "== Monkey stress test"
adb shell pm clear $PKG >/dev/null 2>&1 || true
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
adb logcat -c
adb shell monkey -p $PKG --pct-syskeys 0 --pct-appswitch 0 --throttle 80 --ignore-security-exceptions -s 42 -v 3000 > monkey.log 2>&1
tail -15 monkey.log | tee -a emulator.log
if grep -q "// CRASH" monkey.log; then
  log "Monkey found a crash"
  sed -n '/\/\/ CRASH/,/^\/\/ $/p' monkey.log | head -80 >> emulator.log
  status=1
fi
adb logcat -d -b crash > crash2.log || true
if grep -q "$PKG" crash2.log; then log "FATAL EXCEPTION during monkey:"; cat crash2.log >> emulator.log; status=1; fi
adb shell screencap -p /sdcard/after-monkey.png && adb pull /sdcard/after-monkey.png screenshots/99-after-monkey.png >/dev/null 2>&1 || true
log "== Release build (minified) smoke test"
if [ -f app/build/outputs/apk/release/app-release.apk ]; then
  adb install -r -g app/build/outputs/apk/release/app-release.apk 2>&1 | tee -a emulator.log
  adb shell appops set app.pliko MANAGE_EXTERNAL_STORAGE allow
  adb logcat -c
  adb shell monkey -p app.pliko --pct-syskeys 0 --pct-appswitch 0 --throttle 80 --ignore-security-exceptions -s 7 -v 1500 > monkey-release.log 2>&1
  tail -5 monkey-release.log | tee -a emulator.log
  if grep -q "// CRASH" monkey-release.log; then
    log "Monkey found a crash in the release build"
    sed -n '/\/\/ CRASH/,/^\/\/ $/p' monkey-release.log | head -80 >> emulator.log
    status=1
  fi
  adb logcat -d -b crash > crash3.log || true
  if grep -q "app.pliko" crash3.log; then log "FATAL EXCEPTION in release build:"; cat crash3.log >> emulator.log; status=1; fi
fi
log "== Done, status $status"
exit $status
