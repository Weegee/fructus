#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Fail if an APK requests a network or storage permission. Fructus works offline
# and reaches images through grants, the photo picker and SAF; only READ_MEDIA_IMAGES (and the
# "selected photos" part of it) is allowed, for a gallery that hands over a photo without a read grant.
set -euo pipefail

prog=${0##*/}
usage() { printf 'Usage: %s APK\nFail if APK requests a network or storage permission.\n' "$prog"; }
case ${1:-} in -h | --help) usage; exit 0 ;; esac
[ $# -eq 1 ] || { usage >&2; exit 2; }
apk=$1
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
# The build-tools listed in sdk-packages.txt, so a CI image with newer ones gives the same tools as here.
pinned=$(sed -n 's/^build-tools;//p' "$(dirname "$0")/sdk-packages.txt" | head -n 1)
if [ -n "$pinned" ] && [ -d "$sdk/build-tools/$pinned" ]; then
  tools=$sdk/build-tools/$pinned
else
  tools=$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d 2>/dev/null | sort -V | tail -n 1 || true)
fi
aapt2=$tools/aapt2
[ -f "$apk" ] || { printf '%s: error: %s not found\nBuild it first: make build\n' "$prog" "$apk" >&2; exit 1; }
[ -x "$aapt2" ] || { printf '%s: error: aapt2 not found at %s\nRun: tools/setup-android-sdk.sh\n' "$prog" "$aapt2" >&2; exit 1; }
forbidden='android\.permission\.(INTERNET|ACCESS_NETWORK_STATE|READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE|MANAGE_EXTERNAL_STORAGE|READ_MEDIA_VIDEO|READ_MEDIA_AUDIO|MANAGE_MEDIA)'
permissions=$("$aapt2" dump permissions "$apk") || {
  printf '%s: error: aapt2 could not read %s\nBuild it again: make build\n' "$prog" "${apk##*/}" >&2
  exit 1
}
found=$(printf '%s\n' "$permissions" | grep -oE "$forbidden" | sort -u || true)
if [ -n "$found" ]; then
  printf '%s: error: %s requests %s\n' "$prog" "${apk##*/}" "$(printf '%s' "$found" | paste -sd, -)" >&2
  printf 'Remove the permission or the library that adds it.\n' >&2
  exit 1
fi
printf '%s: no network or storage permission\n' "${apk##*/}"
