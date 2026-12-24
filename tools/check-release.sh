#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Check a release APK: no network or storage permission, the version of gradle.properties, the native
# codec packaged without debug data, and a signature that is not the debug key (unless --debug-key is given). With
# --cert-sha256 FILE the signing certificate must also match the fingerprint in FILE.
set -euo pipefail

prog=${0##*/}
usage() {
  cat <<EOF
Usage: $prog [--debug-key | --cert-sha256 FILE] APK
Check a release APK before it is published.

  --debug-key         accept the debug signature (local smoke test of the shrunk build)
  --cert-sha256 FILE  the certificate SHA-256 must equal the fingerprint in FILE
                      (tools/release-cert-sha256.txt; colons and case do not matter)
  -h, --help          show this help

Example: $prog app/build/outputs/apk/release/app-release.apk
EOF
}

debug_key=false
cert_file=
apk=
while [ $# -gt 0 ]; do
  case $1 in
    -h | --help) usage; exit 0 ;;
    --debug-key) debug_key=true ;;
    --cert-sha256)
      [ $# -ge 2 ] || { printf '%s: error: --cert-sha256 needs a file\n' "$prog" >&2; usage >&2; exit 2; }
      cert_file=$2; shift ;;
    -*) printf '%s: error: unknown option %s\n' "$prog" "$1" >&2; usage >&2; exit 2 ;;
    *) [ -z "$apk" ] || { usage >&2; exit 2; }; apk=$1 ;;
  esac
  shift
done
[ -n "$apk" ] || { usage >&2; exit 2; }
if $debug_key && [ -n "$cert_file" ]; then
  printf '%s: error: --debug-key and --cert-sha256 exclude each other\n' "$prog" >&2; usage >&2; exit 2
fi
expected=
if [ -n "$cert_file" ]; then
  [ -f "$cert_file" ] || { printf '%s: error: %s not found\n' "$prog" "$cert_file" >&2; exit 1; }
  expected=$(head -n 1 "$cert_file" | tr -d ':[:space:]' | tr '[:upper:]' '[:lower:]')
  case $expected in
    *[!0-9a-f]* | "") expected= ;;
  esac
  [ "${#expected}" -eq 64 ] || { printf '%s: error: %s does not hold a SHA-256 fingerprint (64 hex digits)\n' "$prog" "$cert_file" >&2; exit 1; }
fi

root=$(cd "$(dirname "$0")/.." && pwd)
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
# The build-tools listed in sdk-packages.txt, so a CI image with newer ones gives the same tools as here.
pinned=$(sed -n 's/^build-tools;//p' "$(dirname "$0")/sdk-packages.txt" | head -n 1)
if [ -n "$pinned" ] && [ -d "$sdk/build-tools/$pinned" ]; then
  tools=$sdk/build-tools/$pinned
else
  tools=$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -n 1 || true)
fi
[ -f "$apk" ] || { printf '%s: error: %s not found\nBuild it first: make release\n' "$prog" "$apk" >&2; exit 1; }
[ -n "$tools" ] || { printf '%s: error: no build-tools in %s\nRun: tools/setup-android-sdk.sh\n' "$prog" "$sdk" >&2; exit 1; }

fail=0
ok() { printf 'PASS  %s\n' "$1"; }
bad() { printf 'FAIL  %s\n' "$1"; fail=1; }

if "$root/tools/check-manifest.sh" "$apk" >/dev/null; then
  ok "no network or storage permission"
else
  bad "a network or storage permission, or the APK could not be read (see the message above)"
fi

version=$(sed -n 's/^fructus\.versionName=//p' "$root/gradle.properties")
# The versionCode formula of app/build.gradle.kts, computed here on its own so that the two check each other.
number='(0|[1-9][0-9]{0,2})'
code=
if [[ $version =~ ^$number\.$number\.$number$ ]]; then
  code=$((2030000000 + BASH_REMATCH[1] * 1000000 + BASH_REMATCH[2] * 1000 + BASH_REMATCH[3]))
fi
if [ -z "$code" ] || [ "$code" -gt 2100000000 ]; then
  printf "%s: error: fructus.versionName '%s' in gradle.properties gives no versionCode\nUse MAJOR.MINOR.PATCH, for example 0.3.0: MAJOR up to 70, MINOR and PATCH up to 999.\n" "$prog" "$version" >&2
  exit 1
fi
badging=$("$tools/aapt2" dump badging "$apk")
case $badging in
  *"versionName='$version'"*"versionCode='$code'"* | *"versionCode='$code'"*"versionName='$version'"*) ok "version $version, code $code" ;;
  *) bad "the APK is not version $version (code $code): rebuild with make release" ;;
esac
case $badging in
  *application-debuggable*) bad "the APK is debuggable: build the release type (make release)" ;;
  *) ok "not debuggable" ;;
esac

entries=$(unzip -Z1 "$apk")
if grep -qx 'lib/arm64-v8a/libfructus_native.so' <<<"$entries"; then
  ok "native codec for arm64-v8a is packaged"
else
  bad "libfructus_native.so for arm64-v8a is missing from the APK"
fi
unstripped=
while IFS= read -r lib; do
  # The section name stands as plain text in the library. Read to the end: grep -q would break the pipe.
  if unzip -p "$apk" "$lib" | grep -a -F -c '.debug_info' >/dev/null; then unstripped+=" ${lib##*/}"; fi
done < <(grep '^lib/.*\.so$' <<<"$entries" || true)
if [ -z "$unstripped" ]; then
  ok "no debug data in the native libraries"
else
  bad "debug data in$unstripped: install the NDK of fructus.ndkVersion in gradle.properties (tools/setup-android-sdk.sh) and build again"
fi

if certs=$("$tools/apksigner" verify --print-certs "$apk" 2>/dev/null); then
  if grep -qi 'Android Debug' <<<"$certs"; then
    if [ -n "$expected" ]; then bad "signed with the debug key, not the release certificate: build with FRUCTUS_KEYSTORE set"
    elif $debug_key; then ok "signed with the debug key (accepted by --debug-key)"; else bad "signed with the debug key: build with FRUCTUS_KEYSTORE set"; fi
  else
    fingerprint=$(printf '%s\n' "$certs" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | head -n 1)
    if [ -z "$expected" ]; then
      ok "signed; certificate SHA-256 $fingerprint"
    elif [ "$fingerprint" = "$expected" ]; then
      ok "signed with the release certificate, SHA-256 $fingerprint"
    else
      if [ -z "$fingerprint" ]; then
        bad "apksigner printed no certificate SHA-256 (${tools##*/}); its signer lines follow"
        printf '%s\n' "$certs" | grep -i 'signer' | sed 's/^/      /'
      else
        bad "certificate SHA-256 is $fingerprint, expected $expected from ${cert_file##*/}: wrong keystore"
      fi
    fi
  fi
else
  bad "the APK is not signed or its signature is broken (set FRUCTUS_KEYSTORE for a release)"
fi

[ $fail -eq 0 ] || printf '%s: error: %s did not pass; see the FAIL lines\n' "$prog" "${apk##*/}" >&2
exit $fail
