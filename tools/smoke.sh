#!/usr/bin/env bash
# LexiForge ADB smoke gate (audit #5 §S9, draft in track-q4-device-release.md §2.3).
#
# Glenn-side: run against the attached Moto G (or BLU) after building the APK.
# Fails (non-zero exit) on any FATAL crash, any failed launch, or any missing
# readiness signal. NEVER run the handbook's com.app/.MainActivity placeholder
# — the real component is com.sovereign.lexiforge/.MainActivity.
#
# Usage:
#   tools/smoke.sh <apk>            # install + run all four legs
#   SKIP_INSTALL=1 tools/smoke.sh <apk>   # APK path still required (identifies
#                                         # the build under test), install skipped
#   SERIAL=7040016025040287 tools/smoke.sh <apk>   # BLU instead of Moto G
#
# Legs: (1) cold start, (2) rotation, (3) am-kill process-death relaunch (R4),
# (4) background return. Legs 2–4 assert what ADB can observe (no FATAL,
# process identity, no splash re-show); what only eyes can confirm (same word
# / same tab visible after rotation and after the kill) is printed as an
# OPERATOR checkpoint and recorded in docs/benchmarks/process_death.md — the
# script never claims a visual result it did not observe.
#
# Readiness signal: the app logs `TTFD: <n>ms (splash hidden)` on tag
# LexiForgeStartup when the splash is gone (MainActivity.kt, ReportDrawnWhen).
# The draft's `SplashReadiness.*Ready` grep was TBD because no such log line
# exists — TTFD is the real, verified signal, so this script polls for it.
# Do not assert on a log tag that does not exist.
set -euo pipefail

SERIAL="${SERIAL:-ZT4222BMWN}"
APK="${1:?usage: tools/smoke.sh <apk>}"
PKG="com.sovereign.lexiforge"
ACT="$PKG/.MainActivity"
READY_DEADLINE_S=60

fail() { echo "SMOKE FAIL: $*" >&2; exit 1; }
note() { echo "SMOKE: $*"; }

command -v adb >/dev/null || fail "adb not on PATH"
[ -f "$APK" ] || fail "APK not found: $APK"
[ "$(adb -s "$SERIAL" get-state 2>/dev/null)" = "device" ] || fail "device $SERIAL not connected (adb -s $SERIAL get-state)"

# Restore auto-rotate on exit, whatever happens mid-rotation-leg.
restore_rotation() {
  adb -s "$SERIAL" shell settings put system user_rotation 0 >/dev/null 2>&1 || true
  adb -s "$SERIAL" shell settings put system accelerometer_rotation 1 >/dev/null 2>&1 || true
}
trap restore_rotation EXIT

pid_of() { adb -s "$SERIAL" shell pidof "$PKG" 2>/dev/null | tr -d '[:space:]'; }

# Any FATAL EXCEPTION in the (freshly cleared) logcat buffer fails the run.
assert_no_fatal() {
  if adb -s "$SERIAL" logcat -d -s AndroidRuntime:E 2>/dev/null | grep -q "FATAL EXCEPTION"; then
    adb -s "$SERIAL" logcat -d -s AndroidRuntime:E 2>/dev/null | grep "FATAL EXCEPTION" | head -5 >&2
    fail "FATAL EXCEPTION in logcat"
  fi
}

ttfd_count() { adb -s "$SERIAL" logcat -d -s LexiForgeStartup 2>/dev/null | grep -c "TTFD:" || true; }
ttfd_line() { adb -s "$SERIAL" logcat -d -s LexiForgeStartup 2>/dev/null | grep "TTFD:" | tail -1 || true; }

# HONEST WAIT (not `sleep 3`): poll logcat until the TTFD line appears or a
# FATAL appears, with a hard deadline. Fixed sleeps flake on slow cold starts
# (first-run bundled-asset copy, low-end storage); a deadline-bound poll fails
# loudly instead of passing silently or flaking.
wait_for_ttfd() {
  local deadline=$((SECONDS + READY_DEADLINE_S))
  while (( SECONDS < deadline )); do
    assert_no_fatal
    if [ "$(ttfd_count)" -ge 1 ]; then return 0; fi
    sleep 2
  done
  fail "no TTFD readiness signal within ${READY_DEADLINE_S} s"
}

# --- Leg 1: cold start -------------------------------------------------------
note "leg 1/4 cold start: $APK on $SERIAL"
adb -s "$SERIAL" shell am force-stop "$PKG"
if [ "${SKIP_INSTALL:-0}" != "1" ]; then
  adb -s "$SERIAL" install -r "$APK" || fail "install failed"
fi
adb -s "$SERIAL" logcat -c
# Cold launch with timing; am start -W waits for first frame and reports it.
START_OUT="$(adb -s "$SERIAL" shell am start -W --activity-clear-top -n "$ACT" --es word vigilant)"
echo "$START_OUT" | grep -E "TotalTime" || true
wait_for_ttfd
assert_no_fatal
note "leg 1 PASS: $(ttfd_line)"
COLD_PID="$(pid_of)"
[ -n "$COLD_PID" ] || fail "no process after cold launch"

# --- Leg 2: rotation ---------------------------------------------------------
# Rotation is the highest-value leg and the least covered (T4-M4): K3/K4 bite
# exactly here. Script asserts no FATAL, same process, no splash re-show
# (no second TTFD line); the visible same-tab/same-word check is the
# operator's, in docs/qa/smoke-gate-checklist.md.
note "leg 2/4 rotation"
TTFD_BEFORE="$(ttfd_count)"
adb -s "$SERIAL" shell settings put system accelerometer_rotation 0
adb -s "$SERIAL" shell settings put system user_rotation 1
for _ in 1 2 3; do sleep 2; assert_no_fatal; done
[ "$(pid_of)" = "$COLD_PID" ] || fail "process changed across rotation (was $COLD_PID, now $(pid_of))"
adb -s "$SERIAL" shell settings put system user_rotation 0
adb -s "$SERIAL" shell settings put system accelerometer_rotation 1
sleep 2; assert_no_fatal
[ "$(ttfd_count)" = "$TTFD_BEFORE" ] || fail "splash re-shown on rotation (TTFD logged again)"
note "leg 2 PASS: same PID $COLD_PID, no FATAL, no splash re-show"
note "OPERATOR: confirm the dossier still shows 'vigilant' on the same tab"

# --- Leg 3: am-kill process-death relaunch (R4) ------------------------------
# Home first (am kill only kills background processes), then kill, then
# relaunch WITHOUT --es word and WITHOUT --activity-clear-top: the task
# restore path is what must bring the word back (P4: SavedStateHandle
# restore-before-WOTD + rememberSaveable chrome). Record the actual word/tab
# in docs/benchmarks/process_death.md — do not assert the fixed behaviour
# from the script; the script cannot read the UI word.
note "leg 3/4 am-kill relaunch (R4)"
adb -s "$SERIAL" shell input keyevent KEYCODE_HOME
sleep 1
adb -s "$SERIAL" shell am kill "$PKG"
sleep 1
[ -z "$(pid_of)" ] || fail "am kill did not kill the process (still $(pid_of))"
adb -s "$SERIAL" logcat -c
adb -s "$SERIAL" shell am start -W -n "$ACT" >/dev/null
wait_for_ttfd
assert_no_fatal
KILL_PID="$(pid_of)"
[ -n "$KILL_PID" ] || fail "no process after am-kill relaunch"
[ "$KILL_PID" != "$COLD_PID" ] || fail "PID unchanged after am kill — relaunch did not start a new process"
note "leg 3 PASS: new PID $KILL_PID, no FATAL, TTFD logged"
note "OPERATOR: confirm the dossier still shows 'vigilant' (post-P4 expectation);"
note "  if it shows the Word of the Day instead, record the fallback in"
note "  docs/benchmarks/process_death.md — that is a real result, not a pass"

# --- Leg 4: background return ------------------------------------------------
note "leg 4/4 background return"
adb -s "$SERIAL" shell input keyevent KEYCODE_HOME
sleep 5
[ "$(pid_of)" = "$KILL_PID" ] || fail "process died while backgrounded (was $KILL_PID, now $(pid_of))"
adb -s "$SERIAL" shell am start -W -n "$ACT" >/dev/null
sleep 2; assert_no_fatal
[ "$(pid_of)" = "$KILL_PID" ] || fail "process changed on background return"
note "leg 4 PASS: same PID $KILL_PID, no FATAL"

trap - EXIT
restore_rotation
echo "SMOKE PASS: $APK on $SERIAL — cold start, rotation, am-kill relaunch, background return, zero FATAL"
