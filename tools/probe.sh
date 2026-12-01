#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Run the Fructus device probe on the phone connected by adb.
set -euo pipefail

prog=${0##*/}
cd "$(dirname "$0")/.."
export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
adb=${ADB:-$ANDROID_HOME/platform-tools/adb}
pkg=de.wg.fructus.probe
app=de.wg.fructus
remote_tmp=/data/local/tmp/fructus-probe
modes="observe write trash write-request p09"

usage() {
  cat <<EOF
Usage: $prog COMMAND [ARG]

Run the Fructus device probe on the phone connected by adb.

Commands:
  run              install probe and app, run the automatic probes, fetch results
  mode MODE        what the probe does with the next image it receives:
                   observe, write, trash, write-request, p09
  clip             put a test image on the phone's clipboard
  pick KIND        open the photo picker (picker) or the file picker (saf)
  recheck          check whether the image from mode p09 is still readable
  pull             fetch the results into build/probe/results.jsonl
  report           write docs/development/device-probe.md from build/probe/

Examples:
  tools/probe.sh run
  tools/probe.sh mode trash
  tools/probe.sh report
EOF
}

fail() {
  printf '%s: error: %s\n' "$prog" "$1" >&2
  printf '%s\n' "$2" >&2
  exit 1
}

usage_error() {
  printf '%s: error: %s\n' "$prog" "$1" >&2
  printf '%s\n' "$2" >&2
  exit 2
}

need_phone() {
  local count
  count=$("$adb" devices 2>/dev/null | awk 'NR > 1 && $2 == "device"' | wc -l)
  [ "$count" -eq 1 ] || fail "no phone connected by adb" "Connect the phone and allow USB debugging."
}

need_unlocked() {
  if "$adb" shell dumpsys window | grep -q 'isKeyguardShowing=true'; then
    fail "the phone is locked" "Unlock it and run again."
  fi
}

results_text() {
  "$adb" exec-out run-as "$pkg" cat files/probe/results.jsonl 2>/dev/null || true
}

# wait_for_point POINT: up to 10 s until the results hold a line for POINT.
wait_for_point() {
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    if results_text | grep -q "\"point\":\"$1\""; then return 0; fi
    sleep 1
  done
  return 1
}

# count_point POINT: number of result lines for POINT.
count_point() {
  results_text | grep -c "\"point\":\"$1\"" || true
}

# wait_for_new_point POINT BEFORE: up to PROBE_WAIT seconds (default 10) until POINT has more lines than BEFORE.
wait_for_new_point() {
  local now i
  for ((i = 0; i < ${PROBE_WAIT:-10}; i++)); do
    now=$(count_point "$1")
    if [ "$now" -gt "$2" ]; then return 0; fi
    sleep 1
  done
  return 1
}

set_mode() {
  "$adb" shell "run-as $pkg sh -c 'mkdir -p files/probe && echo $1 > files/probe/mode'"
}

start_task() {
  "$adb" shell am start -W -n "$pkg/.ProbeActivity" --es task "$1" >/dev/null
}

# run_task TASK POINT: start TASK and fail unless the probe wrote a new line for POINT.
# Sets task_outcome to the outcome of that line.
run_task() {
  local before line
  before=$(count_point "$2")
  start_task "$1"
  wait_for_new_point "$2" "$before" ||
    fail "the probe wrote no new $2 line in time" "Check that the phone is unlocked and run again."
  line=$(results_text | grep "\"point\":\"$2\"" | tail -n 1)
  task_outcome=$(printf '%s\n' "$line" | sed -n 's/.*"outcome":"\([A-Z]*\)".*/\1/p')
}

pull() {
  mkdir -p build/probe
  results_text > build/probe/results.jsonl
  printf 'Fetched %s lines into build/probe/results.jsonl\n' "$(grep -c . build/probe/results.jsonl || true)"
}

cleanup_run() {
  "$adb" shell svc power stayon false >/dev/null 2>&1 || true
  "$adb" shell rm -rf "$remote_tmp" >/dev/null 2>&1 || true
}

copy_camera_image() {
  local name
  name=$("$adb" shell ls -t /sdcard/DCIM/Camera/ 2>/dev/null | tr -d '\r' | grep -iE '\.jpe?g$' | head -n 1 || true)
  if [ -z "$name" ]; then
    printf 'no camera JPEG found; gainmap probes on camera images will be BLOCKED\n' >&2
    return 0
  fi
  "$adb" shell mkdir -p "$remote_tmp"
  "$adb" shell cp "/sdcard/DCIM/Camera/$name" "$remote_tmp/camera.jpg"
}

measure_p09() {
  local id pid
  id=$("$adb" shell content query --uri content://media/external/images/media --projection _id --sort "'_id DESC'" 2>/dev/null |
    tr -d '\r' | sed -n '1s/^Row: 0 _id=\([0-9]*\).*/\1/p')
  [ -n "$id" ] || { printf 'P09 not measured automatically: media query failed\n' >&2; return 0; }
  set_mode p09
  "$adb" shell am start -W -a android.intent.action.VIEW -d "content://media/external/images/media/$id" \
    -t "'image/*'" --grant-read-uri-permission -n "$pkg/.ReceiveActivity" >/dev/null 2>&1 ||
    { printf 'P09 not measured automatically: start failed\n' >&2; return 0; }
  wait_for_point P09-received || { printf 'P09 not measured automatically: receive failed\n' >&2; return 0; }
  pid=$("$adb" shell pidof "$pkg" | tr -d '\r')
  [ -n "$pid" ] || { printf 'P09 not measured automatically: pidof failed\n' >&2; return 0; }
  "$adb" shell run-as "$pkg" kill -9 "$pid" >/dev/null 2>&1 || { printf 'P09 not measured automatically: kill failed\n' >&2; return 0; }
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    [ -z "$("$adb" shell pidof "$pkg" | tr -d '\r')" ] && break
    sleep 1
  done
  start_task recheck || { printf 'P09 not measured automatically: recheck failed\n' >&2; return 0; }
  wait_for_point P09-recheck || printf 'P09 not measured automatically: recheck failed\n' >&2
}

measure_app_start() {
  local out status_ok=false pid_found=false outcome=REFUTED
  out=$("$adb" shell am start -W -n "$app/.MainActivity" 2>&1 | tr -d '\r' || true)
  if printf '%s\n' "$out" | grep -q 'Status: ok'; then status_ok=true; fi
  if [ -n "$("$adb" shell pidof "$app" | tr -d '\r')" ]; then pid_found=true; fi
  if [ "$status_ok" = true ] && [ "$pid_found" = true ]; then outcome=VERIFIED; fi
  printf '{"point":"APP-START","outcome":"%s","time":"%s","detail":{"status_ok":%s,"pid_found":%s}}\n' \
    "$outcome" "$(date --iso-8601=seconds)" "$status_ok" "$pid_found" > build/probe/app-start.jsonl
}

run() {
  need_phone
  need_unlocked
  "$adb" shell svc power stayon usb
  trap cleanup_run EXIT
  ./gradlew --console=plain :probe:installDebug :probe:installDebugAndroidTest :app:installDebug >&2
  "$adb" shell run-as "$pkg" rm -rf files/probe
  copy_camera_image
  mkdir -p build/probe
  "$adb" shell am instrument -w "$pkg.test/androidx.test.runner.AndroidJUnitRunner" > build/probe/instrument.txt || true
  grep -q '^OK (' build/probe/instrument.txt || fail "probe tests failed" "See build/probe/instrument.txt"
  measure_p09
  measure_app_start
  pull
  for outcome in VERIFIED REFUTED BLOCKED; do
    printf '%-9s %s\n' "$outcome" "$(cat build/probe/results.jsonl build/probe/app-start.jsonl | grep -c "\"outcome\":\"$outcome\"" || true)"
  done
  printf 'Next: tools/probe.sh report\n'
}

cmd=${1:-}
case $cmd in
  -h|--help) usage; exit 0 ;;
  '') usage_error "no command given" "Try: tools/probe.sh --help" ;;
  run|clip|recheck|pull|report) [ $# -eq 1 ] || usage_error "$cmd takes no argument" "Try: tools/probe.sh --help" ;;
  mode)
    [ $# -eq 2 ] || usage_error "mode needs one of: ${modes// /, }" "Try: tools/probe.sh --help"
    case " $modes " in
      *" $2 "*) ;;
      *) usage_error "unknown mode $2" "Use one of: ${modes// /, }" ;;
    esac ;;
  pick)
    if [ $# -ne 2 ] || { [ "$2" != picker ] && [ "$2" != saf ]; }; then
      usage_error "pick needs picker or saf" "Try: tools/probe.sh pick picker"
    fi ;;
  *) usage_error "unknown command $cmd" "Try: tools/probe.sh --help" ;;
esac

case $cmd in
  run) run ;;
  mode)
    need_phone
    set_mode "$2"
    printf 'Mode %s is set. Now send an image to Fructus Probe.\n' "$2" ;;
  clip)
    need_phone
    run_task clip P14-clip-set
    [ "$task_outcome" = VERIFIED ] ||
      fail "the probe could not put the test image on the clipboard ($task_outcome)" "See P14-clip-set in: tools/probe.sh pull"
    printf 'The test image is on the clipboard. Paste it in another app.\n' ;;
  pick)
    need_phone
    start_task "$2"
    printf 'Pick an image on the phone.\n' ;;
  recheck)
    need_phone
    run_task recheck P09-recheck
    printf 'P09-recheck: %s. The probe shows it on the phone.\n' "$task_outcome" ;;
  pull)
    need_phone
    pull ;;
  report)
    python3 -I tools/probe_report.py build/probe/*.jsonl \
      --out docs/development/device-probe.md --evidence docs/development/device-probe-evidence.jsonl ;;
esac
