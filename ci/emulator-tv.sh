#!/usr/bin/env bash
# Android TV job (Google TV emulator): remote-control tests of the APK on a TV. All output also goes to emulator.log.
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
adb logcat -G 16M || true
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell settings put global hide_error_dialogs 1
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null 2>&1 || true
adb shell getprop ro.build.characteristics | tee -a emulator.log
adb shell wm size | tee -a emulator.log
adb shell wm density | tee -a emulator.log

log "== Install"
install_apk app/build/outputs/apk/debug/app-debug.apk || exit 1
install_apk app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1

log "== TV launcher entry"
if adb shell cmd package query-activities -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER | grep -q "$PKG"; then
  log "LEANBACK_LAUNCHER: ok"
else
  log "LEANBACK_LAUNCHER: MISSING"; status=1
fi
log "== All files access screen on this TV"
adb shell cmd package query-activities -a android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION | grep -iE "name=|No activities" | head -3 | tee -a emulator.log
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow

for i in $(seq 1 30); do adb shell sm list-volumes public | grep -q " mounted " && break; sleep 2; done
adb shell sm list-volumes all | tee -a emulator.log

run_tests() { # $1 = name, rest = extra instrument args
  local name=$1; shift
  log "== Instrumented tests: $name"
  adb logcat -c
  adb shell am instrument -w -r "$@" $PKG.test/androidx.test.runner.AndroidJUnitRunner > "instrument-$name.log" 2>&1
  cat "instrument-$name.log" >> emulator.log
  grep -E "INSTRUMENTATION_STATUS: (test|class)=|INSTRUMENTATION_STATUS_CODE|OK \(|FAILURES|Tests run" "instrument-$name.log" | tail -80
  if ! grep -q "^OK (" "instrument-$name.log"; then log "INSTRUMENTATION FAILED ($name)"; return 1; fi
  adb logcat -d -b crash > "crash-$name.log" || true
  if grep -q "$PKG" "crash-$name.log"; then log "FATAL EXCEPTION during $name:"; cat "crash-$name.log" >> emulator.log; return 1; fi
  return 0
}

adb shell cmd locale set-app-locales $PKG --user 0 --locales pl-PL 2>&1 | tee -a emulator.log
run_tests remote -e class app.pliko.TvRemoteTest -e numShards "${TV_PARTS:-1}" -e shardIndex "${TV_PART:-0}" || status=1
adb logcat -d -s PlikoTv:D > focus-trace.log || true
log "== Focus trace (PlikoTv)"; cat focus-trace.log >> emulator.log
# The job's own log shows the end of the walk, so a failure can be read without downloading the artifact.
if [ $status != 0 ]; then grep -E "NOT reached|focusOn\(" focus-trace.log | cut -c1-300 | tail -120; fi
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
# The phone suite (touch) on the TV: every feature must also work on a TV screen. The phone tests expect a
# tall portrait screen (files further down a list are not composed on a 540 dp TV), so they run at density
# 160 (1080 dp tall). Informational for now: tests about phone-only things (Quick Settings tile, dragging the
# split bar up in portrait, the system folder picker) cannot pass on a TV.
if [ "${TV_SKIP_SUITE:-0}" = 1 ]; then log "== Phone suite skipped (TV_SKIP_SUITE)"; else
adb shell wm density 160
run_tests suite -e notClass app.pliko.TvRemoteTest,app.pliko.SilentInstallTest || log "PHONE SUITE ON TV: some tests failed (informational)"
adb shell wm density reset
fi

log "== Pull screenshots"
adb pull /sdcard/Download/pliko-ci/. screenshots/ >/dev/null 2>&1 || true
ls screenshots | tee -a emulator.log

# The checks below are the same for every part of the tests: only the first one runs them.
if [ "${TV_PART:-0}" != 0 ]; then log "== Done, status $status"; exit $status; fi

monkey_keys() { # $1 = package, $2 = seed, $3 = events, $4 = log
  # Remote only: arrows, OK, Back, Menu (no touch).
  adb shell monkey -p "$1" --pct-touch 0 --pct-motion 0 --pct-pinchzoom 0 --pct-trackball 0 --pct-rotation 0 --pct-flip 0 \
    --pct-appswitch 0 --pct-anyevent 0 --pct-syskeys 0 --pct-nav 70 --pct-majornav 30 \
    --throttle 120 --ignore-security-exceptions -s "$2" -v "$3" > "$4" 2>&1
}

log "== Monkey with the remote (debug)"
adb shell pm clear $PKG >/dev/null 2>&1 || true
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
adb logcat -c
monkey_keys $PKG 42 3000 monkey.log
tail -15 monkey.log | tee -a emulator.log
if grep -q "// CRASH" monkey.log; then log "Monkey found a crash"; sed -n '/\/\/ CRASH/,/^\/\/ $/p' monkey.log | head -80 >> emulator.log; status=1; fi
adb logcat -d -b crash > crash-monkey.log || true
if grep -q "$PKG" crash-monkey.log; then log "FATAL EXCEPTION during monkey:"; cat crash-monkey.log >> emulator.log; status=1; fi
adb shell screencap -p /sdcard/after-monkey.png && adb pull /sdcard/after-monkey.png screenshots/99-after-monkey.png >/dev/null 2>&1 || true

log "== Release build (minified), started from the TV launcher"
REL=app/build/outputs/apk/release/app-release.apk
if [ -f $REL ]; then
  adb install -r -g $REL 2>&1 | tee -a emulator.log
  adb shell appops set app.pliko MANAGE_EXTERNAL_STORAGE allow
  adb logcat -c
  adb shell monkey -p app.pliko -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1
  sleep 6
  adb shell screencap -p /sdcard/rel.png && adb pull /sdcard/rel.png screenshots/98-release-start.png >/dev/null 2>&1 || true
  monkey_keys app.pliko 7 1500 monkey-release.log
  tail -5 monkey-release.log | tee -a emulator.log
  if grep -q "// CRASH" monkey-release.log; then log "Monkey found a crash in the release build"; sed -n '/\/\/ CRASH/,/^\/\/ $/p' monkey-release.log | head -80 >> emulator.log; status=1; fi
  adb logcat -d -b crash > crash-release.log || true
  if grep -q "Process: app.pliko," crash-release.log; then log "FATAL EXCEPTION in release build:"; cat crash-release.log >> emulator.log; status=1; fi
fi
log "== Done, status $status"
exit $status
