#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds cjpegli, djpegli and ssimulacra2 for this machine from the jpegli sources that
# native/deps.cmake pinned (run `make build` once first). Output: bench/.tools/bin.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
src="$here/../native/.deps/jpegli"
out="$here/.tools"
jobs=${JOBS:-$(nproc)}
if [[ ! -f "$src/CMakeLists.txt" ]]; then
    echo "build-tools: error: jpegli sources missing in native/.deps; run 'make build' first" >&2
    exit 1
fi
cmake -S "$src" -B "$out/build" -G Ninja -DCMAKE_BUILD_TYPE=Release -DBUILD_TESTING=OFF \
    -DJPEGLI_ENABLE_SKCMS=ON -DJPEGLI_ENABLE_DEVTOOLS=ON -DJPEGLI_ENABLE_DOXYGEN=OFF \
    -DJPEGLI_ENABLE_MANPAGES=OFF -DJPEGLI_ENABLE_BENCHMARK=OFF -DJPEGLI_ENABLE_JNI=OFF \
    -DJPEGLI_ENABLE_SJPEG=OFF -DJPEGLI_ENABLE_OPENEXR=OFF -DJPEGLI_ENABLE_FUZZERS=OFF \
    -DJPEGLI_ENABLE_TCMALLOC=OFF -DJPEGLI_FORCE_SYSTEM_LCMS2=ON >/dev/null
ninja -C "$out/build" -j "$jobs" cjpegli djpegli ssimulacra2 >/dev/null
mkdir -p "$out/bin"
cp "$out/build/tools/cjpegli" "$out/build/tools/djpegli" "$out/build/tools/ssimulacra2" "$out/bin/"
echo "build-tools: built cjpegli, djpegli and ssimulacra2 in bench/.tools/bin" >&2
