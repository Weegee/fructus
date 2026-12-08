#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Install the Android SDK packages Fructus needs into $ANDROID_HOME.
set -euo pipefail

prog=${0##*/}
here=$(cd "$(dirname "$0")" && pwd)
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
zip_name=commandlinetools-linux-15859902_latest.zip
zip_sha256=4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583
zip_url=https://dl.google.com/android/repository/$zip_name
dry_run=0
accept=0

usage() {
  cat <<EOF
Usage: $prog [--accept-licenses] [-n|--dry-run]

Install the Android SDK packages listed in tools/sdk-packages.txt into
\$ANDROID_HOME (now: $sdk). Downloads the command-line tools first if
they are missing. Needs JDK 17 (JAVA_HOME or /usr/lib/jvm/java-17-openjdk).

Options:
      --accept-licenses  accept the Android SDK licenses without asking
  -n, --dry-run          show what would be installed, change nothing
  -h, --help             show this help

Examples:
  $prog --dry-run
  $prog --accept-licenses
EOF
}

die() {
  printf '%s: error: %s\n' "$prog" "$1" >&2
  if [ $# -gt 1 ]; then printf '%s\n' "$2" >&2; fi
  exit 1
}

while [ $# -gt 0 ]; do
  case $1 in
    --accept-licenses) accept=1 ;;
    -n|--dry-run) dry_run=1 ;;
    -h|--help) usage; exit 0 ;;
    *) printf '%s: error: unknown option %s\n' "$prog" "$1" >&2
       printf 'Try: %s --help\n' "$prog" >&2
       exit 2 ;;
  esac
  shift
done

mapfile -t pkgs < <(grep -Ev '^[[:space:]]*(#|$)' "$here/sdk-packages.txt")
sm=$sdk/cmdline-tools/latest/bin/sdkmanager

if [ "$dry_run" = 1 ]; then
  [ -x "$sm" ] || printf 'would download %s into %s/cmdline-tools/latest\n' "$zip_name" "$sdk"
  printf 'would install into %s:\n' "$sdk"
  printf '  %s\n' "${pkgs[@]}"
  exit 0
fi

export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk}
grep -q 'version "17' < <("$JAVA_HOME/bin/java" -version 2>&1) ||
  die "JDK 17 not found at $JAVA_HOME" "Install it with: sudo pacman -S jdk17-openjdk"

if [ ! -x "$sm" ]; then
  tmp=$(mktemp -d)
  trap 'rm -rf "$tmp"' EXIT
  printf 'Downloading %s\n' "$zip_name" >&2
  curl -fsSL --retry 3 -o "$tmp/$zip_name" "$zip_url" ||
    die "download failed: $zip_url" "Check the network and run again."
  printf '%s  %s\n' "$zip_sha256" "$tmp/$zip_name" | sha256sum -c --quiet - ||
    die "checksum mismatch for $zip_name" "The file was not installed. Check the URL and the checksum in this script."
  unzip -q "$tmp/$zip_name" -d "$tmp"
  mkdir -p "$sdk/cmdline-tools"
  mv "$tmp/cmdline-tools" "$sdk/cmdline-tools/latest"
fi

if [ "$accept" = 1 ]; then
  ( set +o pipefail; yes | "$sm" --sdk_root="$sdk" --licenses >/dev/null )
elif [ -t 0 ]; then
  "$sm" --sdk_root="$sdk" --licenses
else
  printf '%s: error: SDK licenses need an answer, but there is no terminal\n' "$prog" >&2
  printf 'Run again with --accept-licenses\n' >&2
  exit 2
fi

"$sm" --sdk_root="$sdk" --install "${pkgs[@]}" >&2
printf 'Installed into %s: %s\n' "$sdk" "${pkgs[*]}" >&2
printf 'Next: make build\n' >&2
