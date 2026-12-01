#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Compare the phone's GPU with the Mesa references (probe point 10.4-11).
set -euo pipefail

prog=probe-render.sh
adb="${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb"

usage() {
  cat <<'EOF'
usage: tools/probe-render.sh

Runs the device tests of core/render on the phone connected by adb and writes row 10.4-11
of docs/development/device-probe.md. The phone's log stays as it is; only result lines from
this run count.

Example:
  Run it through make, which sets JAVA_HOME and ANDROID_HOME:
    make probe-render

Options:
  -h, --help   show this help
EOF
}

fail() {
  printf '%s: error: %s\n%s\n' "$prog" "$1" "$2" >&2
  exit 1
}

case "${1:-}" in
  -h|--help) usage; exit 0 ;;
  "") ;;
  *) usage >&2; exit 2 ;;
esac

start=$("$adb" shell date +%s 2>/dev/null | tr -d '\r') || true
[ -n "$start" ] || fail "no phone answers adb" "Connect the phone, unlock it and allow USB debugging."

mkdir -p build/probe
gradle_ok=1
if ! ./gradlew --console=plain --max-workers="${JOBS:-1}" :core:render:connectedDebugAndroidTest; then
  gradle_ok=0
  printf '%s: the device tests failed; the report records the result line if there is one\n' "$prog" >&2
fi

"$adb" logcat -d -v raw -T "$start.000" -s FructusProbe:I | grep '^{' | tail -n 1 > build/probe/render.jsonl || true
[ -s build/probe/render.jsonl ] ||
  fail "the device test wrote no result line in this run" "See: adb logcat -d -s FructusRender AndroidRuntime"

python3 -I tools/probe_report.py build/probe/render.jsonl \
  --out docs/development/device-probe.md --evidence docs/development/device-probe-evidence.jsonl

[ "$gradle_ok" -eq 1 ] ||
  fail "the device tests failed, so row 10.4-11 is not confirmed" "See the Gradle output above, fix the test and run: make probe-render"
