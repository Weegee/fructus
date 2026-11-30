# SPDX-License-Identifier: GPL-3.0-or-later
# Native codecs for core/codec: jpegli (JPEG) and libwebp (WebP), linked statically into
# libfructus_native.so. Sources are pinned tarballs, checked by SHA-256 and unpacked once
# into FRUCTUS_DEPS_DIR (default native/.deps, ignored by Git).
cmake_minimum_required(VERSION 3.22)
project(fructus_native C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
# Bundled projects call option(); let our cache settings win (libwebp sets an old policy).
set(CMAKE_POLICY_DEFAULT_CMP0077 NEW)

# Debug builds keep their debug info but are optimised as well: unoptimised, the bundled codecs
# encode 30 to 60 times slower and the encode times on the phone mean nothing.
string(APPEND CMAKE_C_FLAGS_DEBUG " -O2")
string(APPEND CMAKE_CXX_FLAGS_DEBUG " -O2")

set(FRUCTUS_DEPS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/.deps" CACHE PATH
    "Where the pinned third-party sources are unpacked")
include(deps.cmake)

# jpegli: core library only, no tools, tests, docs or JNI.
fructus_fetch(jpegli
  https://github.com/google/jpegli/archive/c7d342c25d3587ac0110c915989ad94f414b6c8d.tar.gz
  ba9ffab3d55b75c853c385b01ec1b1537845263267ca3094f3ecc8e86c5d0c32
  "${FRUCTUS_DEPS_DIR}/jpegli")
# Same commits as the submodules of that jpegli commit.
fructus_fetch(highway
  https://github.com/google/highway/archive/271a9a0ed9de1232d9117f1572c3fe28f8542ec1.tar.gz
  c42bcfe44d100223ea0043acb3da6de703103ca44bfb1d46b577c90939177f5f
  "${FRUCTUS_DEPS_DIR}/jpegli/third_party/highway")
fructus_fetch(skcms
  https://github.com/google/skcms/archive/96d9171c94b937a1b5f0293de7309ac16311b722.tar.gz
  9bb4b5bba0b7c04f6c2bce9ff713d61e23c9a20c4945161ae16290498ad74627
  "${FRUCTUS_DEPS_DIR}/jpegli/third_party/skcms")
fructus_fetch(libjpeg-turbo
  https://github.com/libjpeg-turbo/libjpeg-turbo/archive/8ecba3647edb6dd940463fedf38ca33a8e2a73d1.tar.gz
  ed729127097af5000bfeddc6b3e679c4363bb1618ebfc07efb6b47f576471b4b
  "${FRUCTUS_DEPS_DIR}/jpegli/third_party/libjpeg-turbo")
fructus_fetch(libwebp
  https://github.com/webmproject/libwebp/archive/refs/tags/v1.6.0.tar.gz
  93a852c2b3efafee3723efd4636de855b46f9fe1efddd607e1f42f60fc8f2136
  "${FRUCTUS_DEPS_DIR}/libwebp")

set(BUILD_SHARED_LIBS OFF)
set(BUILD_TESTING OFF)
foreach(opt TOOLS DEVTOOLS JPEGLI_LIBJPEG DOXYGEN MANPAGES BENCHMARK JNI SJPEG OPENEXR
            TCMALLOC FUZZERS)
  set(JPEGLI_ENABLE_${opt} OFF CACHE BOOL "" FORCE)
endforeach()
set(JPEGLI_ENABLE_SKCMS ON CACHE BOOL "" FORCE)
set(HWY_ENABLE_TESTS OFF CACHE BOOL "" FORCE)
set(HWY_ENABLE_EXAMPLES OFF CACHE BOOL "" FORCE)
set(HWY_ENABLE_CONTRIB OFF CACHE BOOL "" FORCE)
add_subdirectory("${FRUCTUS_DEPS_DIR}/jpegli" jpegli EXCLUDE_FROM_ALL)

foreach(opt ANIM_UTILS CWEBP DWEBP GIF2WEBP IMG2WEBP VWEBP WEBPINFO WEBPMUX EXTRAS)
  set(WEBP_BUILD_${opt} OFF CACHE BOOL "" FORCE)
endforeach()
set(WEBP_BUILD_LIBWEBPMUX ON CACHE BOOL "" FORCE)
add_subdirectory("${FRUCTUS_DEPS_DIR}/libwebp" libwebp EXCLUDE_FROM_ALL)

add_library(fructus_native SHARED
  src/fructus_native.c
  src/bitmap_pixels.c
  src/jpeg_encoder.cc
  src/webp_encoder.c)
target_include_directories(fructus_native PRIVATE
  "${FRUCTUS_DEPS_DIR}/libwebp/src"
  "${FRUCTUS_DEPS_DIR}/jpegli"
  "${CMAKE_CURRENT_BINARY_DIR}/jpegli/lib/include")
target_link_libraries(fructus_native PRIVATE jpegli-static webp libwebpmux jnigraphics log)
target_compile_options(fructus_native PRIVATE -Wall -Wextra -Werror -fvisibility=hidden)
# Keep the bundled libraries' symbols private; only the JNI entry points are exported.
target_link_options(fructus_native PRIVATE -Wl,--exclude-libs,ALL)
