#!/usr/bin/env bash
# Runs inside the emulator job. All output also goes to emulator.log.
set -u
PKG=app.pliko.debug
status=0
log() { echo "$@" | tee -a emulator.log; }
: > emulator.log
mkdir -p screenshots

# Right after booting, adb can drop the emulator for a few seconds ("device offline"): wait until it answers
# five times in a row, then install, trying again if the connection was lost meanwhile.
wait_adb() {
  local ok=0
  for _ in $(seq 1 90); do
    if [ "$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then ok=$((ok + 1)); else ok=0; fi
    [ $ok -ge 5 ] && return 0
    sleep 1
  done
  log "adb does not answer"; return 1
}
install_apk() {
  for _ in 1 2 3; do
    adb install -r -g "$1" > install.log 2>&1; cat install.log | tee -a emulator.log
    grep -q "^Success" install.log && return 0
    wait_adb
  done
  log "INSTALL FAILED: $1"; return 1
}

adb wait-for-device
wait_adb || exit 1
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
# Hide "Pixel Launcher isn't responding" dialogs of the slow CI emulator
adb shell settings put global hide_error_dialogs 1
# Android's own "Viewing full screen" hint would cover the video player in its tests
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true

log "== Install"
install_apk app/build/outputs/apk/debug/app-debug.apk || exit 1
install_apk app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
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
# If the emulator itself dies, this is the only trace left of what it was doing.
adb logcat -v time > logcat.txt 2>/dev/null &
logcat_pid=$!
adb shell am instrument -w -r -e notClass app.pliko.TvRemoteTest,app.pliko.SilentInstallTest -e numShards "${TEST_PARTS:-1}" -e shardIndex "${TEST_PART:-0}" $PKG.test/androidx.test.runner.AndroidJUnitRunner > instrument.log 2>&1
cat instrument.log >> emulator.log
grep -E "INSTRUMENTATION_STATUS: (test|class)=|INSTRUMENTATION_STATUS_CODE|OK \(|FAILURES|Tests run" instrument.log | tail -60
if ! grep -q "^OK (" instrument.log; then
  log "INSTRUMENTATION FAILED"
  status=1
fi
kill $logcat_pid 2>/dev/null
if ! timeout 20 adb shell true 2>/dev/null; then
  log "THE EMULATOR DIED during the UI tests"
  tail -400 logcat.txt >> emulator.log
  exit 1
fi
adb logcat -d -b crash > crash1.log || true
if grep -q "$PKG" crash1.log; then log "FATAL EXCEPTION during UI tests:"; cat crash1.log >> emulator.log; status=1; fi

log "== Pull screenshots"
adb pull /sdcard/Download/pliko-ci/. screenshots/ >/dev/null 2>&1 || true
ls screenshots | tee -a emulator.log

# The checks below are the same for every part of the tests: only the first one runs them.
if [ "${TEST_PART:-0}" != 0 ]; then log "== Done, status $status"; exit $status; fi

log "== Background update"
# Pliko installs its own APK again and is killed by it: check from outside that it worked and was announced.
updated() { adb shell dumpsys package $PKG | grep -m1 lastUpdateTime | tr -d '\r'; }
before=$(updated)
adb shell am instrument -w -e class app.pliko.SilentInstallTest $PKG.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | tail -15 | tee -a emulator.log
announced=0
for _ in $(seq 1 30); do
  adb shell dumpsys notification --noredact > notifications.log
  if grep -q "zaktualizowane do wersji" notifications.log; then announced=1; break; fi
  sleep 1
done
log "before: $before, after: $(updated), announced: $announced"
if [ "$before" = "$(updated)" ] || [ $announced = 0 ]; then
  log "BACKGROUND UPDATE FAILED"
  adb logcat -d -s PlikoUpdate PackageManager PackageInstaller AndroidRuntime | tail -60 | tee -a emulator.log
  status=1
fi
adb shell cmd statusbar expand-notifications; sleep 3
adb shell screencap -p /sdcard/274.png && adb pull /sdcard/274.png screenshots/274-04-powiadomienie.png >/dev/null 2>&1 || true
adb shell cmd statusbar collapse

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
