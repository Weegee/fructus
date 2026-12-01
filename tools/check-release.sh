#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Check a release APK: no network or storage permission, the version of gradle.properties, the native
# codec packaged, and a signature that is not the debug key (unless --debug-key is given).
set -euo pipefail

prog=${0##*/}
usage() {
  cat <<EOF
Usage: $prog [--debug-key] APK
Check a release APK before it is published.

  --debug-key   accept the debug signature (local smoke test of the shrunk build)
  -h, --help    show this help

Example: $prog app/build/outputs/apk/release/app-release.apk
EOF
}

debug_key=false
apk=
for arg in "$@"; do
  case $arg in
    -h | --help) usage; exit 0 ;;
    --debug-key) debug_key=true ;;
    -*) printf '%s: error: unknown option %s\n' "$prog" "$arg" >&2; usage >&2; exit 2 ;;
    *) [ -z "$apk" ] || { usage >&2; exit 2; }; apk=$arg ;;
  esac
done
[ -n "$apk" ] || { usage >&2; exit 2; }

root=$(cd "$(dirname "$0")/.." && pwd)
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
tools=$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -1 || true)
[ -f "$apk" ] || { printf '%s: error: %s not found\nBuild it first: make release\n' "$prog" "$apk" >&2; exit 1; }
[ -n "$tools" ] || { printf '%s: error: no build-tools in %s\nRun: tools/setup-android-sdk.sh\n' "$prog" "$sdk" >&2; exit 1; }

fail=0
bad() { printf '%s: error: %s\n' "$prog" "$1" >&2; fail=1; }
ok() { printf '  ok  %s\n' "$1"; }

"$root/tools/check-manifest.sh" "$apk" >/dev/null || fail=1
[ $fail -eq 0 ] && ok "no network or storage permission"

version=$(sed -n 's/^fructus\.versionName=//p' "$root/gradle.properties")
code=${version//./}
badging=$("$tools/aapt2" dump badging "$apk")
case $badging in
  *"versionName='$version'"*"versionCode='$code'"* | *"versionCode='$code'"*"versionName='$version'"*) ok "version $version, code $code" ;;
  *) bad "the APK is not version $version (code $code): rebuild with make release" ;;
esac

entries=$(unzip -Z1 "$apk")
if grep -qx 'lib/arm64-v8a/libfructus_native.so' <<<"$entries"; then
  ok "native codec for arm64-v8a is packaged"
else
  bad "libfructus_native.so for arm64-v8a is missing from the APK"
fi

if certs=$("$tools/apksigner" verify --print-certs "$apk" 2>/dev/null); then
  if printf '%s' "$certs" | grep -qi 'Android Debug'; then
    if $debug_key; then ok "signed with the debug key (accepted by --debug-key)"; else bad "signed with the debug key: build with FRUCTUS_KEYSTORE set"; fi
  else
    fingerprint=$(printf '%s\n' "$certs" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
    ok "signed; certificate SHA-256 $fingerprint"
  fi
else
  bad "the APK is not signed or its signature is broken (set FRUCTUS_KEYSTORE for a release)"
fi

exit $fail
