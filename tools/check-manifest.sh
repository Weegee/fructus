#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Fail if an APK requests a network or storage permission. Fructus works offline
# and reaches images only through grants, the photo picker and SAF.
set -euo pipefail

prog=${0##*/}
if [ $# -ne 1 ] || [ "$1" = -h ] || [ "$1" = --help ]; then
  printf 'Usage: %s APK\nFail if APK requests a network or storage permission.\n' "$prog"
  [ $# -eq 1 ] && exit 0
  exit 2
fi
apk=$1
aapt2=${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools/36.0.0/aapt2
[ -f "$apk" ] || { printf '%s: error: %s not found\nBuild it first: make build\n' "$prog" "$apk" >&2; exit 1; }
[ -x "$aapt2" ] || { printf '%s: error: aapt2 not found at %s\nRun: tools/setup-android-sdk.sh\n' "$prog" "$aapt2" >&2; exit 1; }
forbidden='android\.permission\.(INTERNET|ACCESS_NETWORK_STATE|READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE|MANAGE_EXTERNAL_STORAGE|READ_MEDIA_IMAGES|READ_MEDIA_VIDEO|READ_MEDIA_VISUAL_USER_SELECTED|MANAGE_MEDIA)'
found=$("$aapt2" dump permissions "$apk" | grep -oE "$forbidden" | sort -u || true)
if [ -n "$found" ]; then
  printf '%s: error: %s requests %s\n' "$prog" "${apk##*/}" "$(printf '%s' "$found" | paste -sd, -)" >&2
  printf 'Remove the permission or the library that adds it.\n' >&2
  exit 1
fi
printf '%s: no network or storage permission\n' "${apk##*/}"
