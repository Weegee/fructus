# HDR gainmap (M4b)

Fructus keeps the gainmap of Ultra HDR JPEGs: it reads it, moves it with the geometry and
writes it on export. This page holds the decisions and the evidence.

Marks: VERIFIED was measured or read in the source; INFERRED is derived; OPEN is not decided.

## In the code

| Step | Where | What |
| --- | --- | --- |
| Read | `Codec.decode` (core/codec) | keeps `Bitmap.getGainmap()` in `DecodedImage.gainmap` |
| Carry | `GainmapCarry.carry` (core/render) | same turns, mirror and crop at gainmap resolution; metadata copied with `Gainmap(Gainmap, Bitmap)` |
| Write | `Codec.export(..., keepHdr)` (core/codec) | JPEG with gainmap through `Bitmap.compress`; `keepHdr = false` writes SDR with jpegli |

minSdk is 37, so every supported device has the gainmap API; there is no export path without
it. WebP and PNG exports drop the gainmap. HEIF sources export as JPEG and keep it.

The **Keep HDR** switch in **Format and size** of the export sheet sets `keepHdr`; it is on by default.

## Writer: platform (decided 2026-11-30, provisional)

Ultra HDR exports use the platform: `Bitmap.setGainmap`, then `Bitmap.compress(JPEG)`.

| Path | For | Against |
| --- | --- | --- |
| Platform (chosen) | no native code; writes the gainmap (VERIFIED, device probe 10.4-1a) with XMP `hdrgm` and, from Android 15, ISO 21496-1 (Android docs) | main image from the platform encoder: 4:2:0, no "Optimal" level from jpegli |
| libultrahdr, scenario 4 | keeps the jpegli main image byte for byte (VERIFIED, host build) | Adobe notice (OPEN, below); more native code; a second JPEG encode for the gainmap |

Why the platform for now:

- M4 chose jpegli for JPEG, so only libultrahdr would keep "Optimal" for HDR exports.
- libultrahdr ships an Adobe notice whose meaning for an app is not known. The platform path
  uses the gain map support that ships with Android and raises no such question.
- Writing the container in Fructus itself would face the same open question as libultrahdr.

What this costs: an HDR export uses the quality value of the chosen level (97 for "Optimal")
with 4:2:0 chroma; its SSIMULACRA2 score is not measured. Turning "Keep HDR" off gives the
jpegli export.

Revisit when the Adobe notice is cleared: then libultrahdr scenario 4 with a jpegli main image.

## libultrahdr (10.4-1b)

Checked on 2026-11-30 with tag v2.0.2 (2026-08-13, commit `e5f5a02`).

| Point | Finding | Mark |
| --- | --- | --- |
| Licence | Apache-2.0 or MIT, at the user's option (`LICENSE`); compatible with GPL-3.0-or-later | VERIFIED (text), compatibility INFERRED |
| Bundled code | `third_party/image_io`: Apache-2.0; libjpeg-turbo 3.1.0 (IJG, BSD-3-Clause, zlib; needs the IJG attribution) fetched with `UHDR_BUILD_DEPS`; libheif only with `UHDR_ENABLE_HEIF` (switch it off) | VERIFIED |
| Adobe notice | `adobe-hdr-gain-map-license/NOTICE`: "This product includes Gain Map technology under license by Adobe." AOSP marks it `legacy_by_exception_only`. What this asks of an app that ships it is not known | OPEN |
| Maintenance | Google org, commits until 2026-11-19, releases 2.0.0 to 2.0.2 in August 2026; the AOSP copy stays at 1.4.0 | VERIFIED |
| Platform use | the platform writes gainmaps with Skia (`SkJpegGainmapEncoder`), not with libultrahdr | VERIFIED (hwui source) |
| NDK build | builds with NDK 30.0.16248370 for arm64-v8a, API 34, in 10 s on the build machine; `libuhdr.so` is 1.7 MB after `llvm-strip` | VERIFIED |
| Scenario 4 | takes a finished main JPEG, a gainmap JPEG and metadata; the bytes of both images stay unchanged, so a jpegli main image survives as it is | VERIFIED (host build, ImageMagick JPEGs) |
| Metadata | the build switches `UHDR_WRITE_XMP` (default off) and `UHDR_WRITE_ISO` (default on) choose what is written; with both on, the result carries `hdrgm` XMP, ISO 21496-1 and MPF | VERIFIED |

If Fructus takes this path, build with `UHDR_WRITE_XMP=1`: older readers know only the XMP form.

## Edits and the gainmap

| Edit | Gainmap | Mark |
| --- | --- | --- |
| Crop | crop scaled to gainmap pixels and widened to whole pixels, so it covers the image crop | Android rule VERIFIED ("Edit Ultra HDR images"), rounding is ours |
| Quarter turns, mirror | same turns and mirror on the gainmap, pixel exact | VERIFIED as rule; code checked by `GainmapDeviceTest`, device run OPEN |
| Straighten | same angle at gainmap resolution, resampled bilinearly (`GainmapCarry`) | built; HDR display check OPEN |
| Exposure, contrast, colour and other per-pixel sliders | unchanged; the HDR result is the edited SDR image times the gainmap | INFERRED, check in T-HDR-2 |
| Highlights, shadows, brilliance, clarity | unchanged; keeping it or damping it by the amount the highlights are pulled in is not decided | OPEN, decide after viewing on an HDR display (risk R9) |
| Black and white filters (Classic, Dark) | unchanged, also with three channels, so such a photo may keep a colour cast in HDR; reducing the gainmap to one channel is not built | OPEN, INFERRED, not checked on a device |
| "Keep HDR" off | export without gainmap | built |

## Tests

| Test | Where | State |
| --- | --- | --- |
| Crop scaling for all turns and mirror, odd gainmap sizes | `GainmapGeometryTest` (JVM, `make test`) | passes |
| Format rule and XMP filter | `GainmapExportTest` (JVM, `make test`) | passes |
| Pixel mapping of turns, mirror and crop on ALPHA_8 and ARGB_8888 | `GainmapDeviceTest` (core/render, `./gradlew :core:render:connectedDebugAndroidTest`) | passes on the test device |
| T-HDR-1 on the phone: decode keeps the gainmap; cropped export with EXIF stays Ultra HDR; "Keep HDR" off writes SDR | `UltraHdrDeviceTest` (core/codec, `make test-device`) | passes on the test device |
| T-HDR-1 with an independent reader | `ultrahdr_app` on the build machine, below | not run yet |
| T-HDR-2: visual check on the phone's HDR display | the owner | not run yet |

`UltraHdrDeviceTest` leaves its exports in the test app's external cache under
`fructus-codec/hdr-*.jpg`.

Read an export with the probe mode of `ultrahdr_app` (`-m 1` decodes, `-j` names the file,
`-P` only prints the metadata). It prints `Ultra HDR Image: Yes` and the gainmap metadata. SRC
is a clone of libultrahdr, BUILD an empty folder, EXPORT.jpg the file to check:

```sh
cmake -S SRC -B BUILD -G Ninja -DUHDR_BUILD_DEPS=1 -DUHDR_ENABLE_HEIF=0 \
  -DUHDR_WRITE_XMP=1 -DUHDR_WRITE_ISO=1 -DCMAKE_BUILD_TYPE=Release
ninja -C BUILD -j 4
BUILD/ultrahdr_app -m 1 -j EXPORT.jpg -P
```

For the phone, add `-DCMAKE_TOOLCHAIN_FILE=SRC/cmake/toolchains/android.cmake
-DUHDR_ANDROID_NDK_PATH=$HOME/Android/Sdk/ndk/30.0.16248370 -DANDROID_ABI=arm64-v8a
-DANDROID_PLATFORM=android-34` to the first command.

## Sources

- libultrahdr: https://github.com/google/libultrahdr (LICENSE, CMakeLists.txt,
  docs/building.md, ultrahdr_api.h)
- Ultra HDR format: https://developer.android.com/media/platform/hdr-image-format
- Gainmap API: https://developer.android.com/reference/android/graphics/Gainmap
- Edit Ultra HDR images: https://developer.android.com/media/grow/ultra-hdr/edit
- hwui `Bitmap::compress`:
  https://android.googlesource.com/platform/frameworks/base/+/master/libs/hwui/hwui/Bitmap.cpp
- GPL compatibility: https://www.gnu.org/licenses/license-list.en.html
