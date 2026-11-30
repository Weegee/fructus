# Device probe results

Result: 11 of 22 points verified, 1 refuted, 10 open. Measured on Pixel 8 Pro, API 37, build CP4A.261105.040.A1, 2026-11-30.

| Point | Claim | Result | Evidence |
| --- | --- | --- | --- |
| M0b-START | The empty app starts on the phone | VERIFIED | status_ok=true pid_found=true |
| M0b-NATIVE | The NDK library is packaged and loads | VERIFIED | version=fructus-native 1 model=Pixel 8 Pro sdk=37 build_id=CP4A.261105.040.A1 |
| M1-HEIC | HEIC decodes with ImageDecoder and BitmapRegionDecoder | VERIFIED | mime=image/heif width=512 height=384 region_ok=true |
| M1-EXIF | JPEG decoding applies EXIF orientations 1 to 8 | VERIFIED | ok_orientations=1+2+3+4+5+6+7+8 failed_orientations= |
| M1-GAINMAP | ImageDecoder exposes the gainmap of a camera Ultra HDR JPEG | VERIFIED | width=3840 height=2160 has_gainmap=true gainmap_width=960 gainmap_height=540 xmp_markers=hdrgm: mpf=true |
| 10.4-1a | Bitmap.compress(JPEG) writes the gainmap | VERIFIED | source=camera decoded_has_gainmap=true xmp_markers=hdrgm: mpf=true |
| M1-CROP | Cropping and scaling keep the gainmap | VERIFIED | source=camera crop_has_gainmap=true crop_gainmap_width=480 scaled_has_gainmap=true after_compress_has_gainmap=true |
| 10.4-1b | libultrahdr: license, state and NDK build | UNVERIFIED (SKIP: measured in M4b) |  |
| 10.4-2 | GL_MAX_TEXTURE_SIZE is known and RGBA16F rendering works on the Mali driver | VERIFIED | gl_version=OpenGL ES 3.2 v1.r54p3-00eac0.3b2383583c05a191e2a44038212e020d renderer=Mali-G715 max_texture_size=65536 m... |
| 10.4-3 | Platform encoders embed the ICC profile in JPEG, PNG and WebP | VERIFIED | jpeg_icc=true jpeg_p3=true png_icc=true png_p3=true webp_icc=true webp_p3=true |
| M1-CLIP | The app can put an image URI on the clipboard and read it back | VERIFIED | focused=true uri_equal=true mime_png=true |
| M1-RECV | VIEW, EDIT and SEND from Aves, Ente and the screenshot preview reach the probe | VERIFIED | action=android.intent.action.VIEW intent_type=image/* flags_hex=0x10000001 authority=media uri_kind=media resolver_ty... |
| 10.4-4 | What Ente hands over for Live Photos | UNVERIFIED (waits for the acceptance test) |  |
| 10.4-5 | A temporary read grant survives the end of the process | REFUTED | error=java.lang.SecurityException |
| 10.4-6 | The screenshot write grant allows replace and trash without a prompt | UNVERIFIED (waits for the acceptance test) |  |
| M1-REPLACE | Replacing an Aves image works after one system prompt | UNVERIFIED (waits for the acceptance test) |  |
| 10.4-7 | Which apps accept an image from the clipboard | UNVERIFIED (result per app in the acceptance test) |  |
| 10.4-8 | Photo picker and SAF work with Storage Scopes | UNVERIFIED (waits for the acceptance test) |  |
| 10.4-9 | jpegli builds with the NDK; encode times on ARM | UNVERIFIED (SKIP: measured in M4) |  |
| 10.4-10 | Curves, order and working space of the iOS sliders | UNVERIFIED (SKIP: measured in M3) |  |
| 10.4-11 | The same GLSL files give the same images on Mesa and Mali | UNVERIFIED (SKIP: measured in M2) |  |
| 10.4-12 | Legal assessment of the binary analysis | UNVERIFIED (SKIP: measured in M3b) |  |

## Open points

- 10.4-1b: SKIP: measured in M4b
- 10.4-4: waits for the acceptance test
- 10.4-6: waits for the acceptance test
- M1-REPLACE: waits for the acceptance test
- 10.4-7: result per app in the acceptance test
- 10.4-8: waits for the acceptance test
- 10.4-9: SKIP: measured in M4
- 10.4-10: SKIP: measured in M3
- 10.4-11: SKIP: measured in M2
- 10.4-12: SKIP: measured in M3b

## Repeat

Run `make probe`, then `tools/probe.sh report`. Raw lines: [device-probe-evidence.jsonl](device-probe-evidence.jsonl).
