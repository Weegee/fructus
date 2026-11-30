# Device probe results

Result: 17 of 22 points verified, 1 refuted, 4 open. Measured on Pixel 8 Pro, API 37, build CP4A.261105.040.A1, 2026-11-30.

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
| M1-RECV | VIEW, EDIT and SEND from Aves, Ente and the screenshot preview reach the probe | VERIFIED | action=android.intent.action.VIEW intent_type=image/jpeg flags_hex=0x10000001 authority=media uri_kind=media resolver... |
| 10.4-4 | What Ente hands over for Live Photos | VERIFIED (by hand: see Acceptance test) |  |
| 10.4-5 | A temporary read grant survives the end of the process | REFUTED | error=java.lang.SecurityException |
| 10.4-6 | The screenshot write grant allows replace and trash without a prompt | VERIFIED | write_ok=true sha_equal=true error=null direct=true |
| M1-REPLACE | Replacing an Aves image works after one system prompt | VERIFIED | write_ok=true sha_equal=true error=null prompts=1 |
| 10.4-7 | Which apps accept an image from the clipboard | VERIFIED (per app: see Acceptance test) |  |
| 10.4-8 | Photo picker and SAF work with Storage Scopes | VERIFIED | action=android.intent.action.VIEW intent_type=null flags_hex=0x0 authority=media uri_kind=picker resolver_type=image/... |
| 10.4-9 | jpegli builds with the NDK; encode times on ARM | UNVERIFIED (SKIP: measured in M4) |  |
| 10.4-10 | Curves, order and working space of the iOS sliders | UNVERIFIED (SKIP: measured in M3) |  |
| 10.4-11 | The same GLSL files give the same images on Mesa and Mali | VERIFIED | renderer=Mali-G715 renders=12 worst_output8=1 worst_linear_f16_ulp=1 |
| 10.4-12 | Legal assessment of the binary analysis | UNVERIFIED (SKIP: measured in M3b) |  |

## Acceptance test

Steps that need the phone's screen, test hqmqz6 on 2026-11-30, round 2: PASS. Steps 3 to 6, 8 and 9 ran automated by adb and uiautomator, step 7 by hand.

| Step | Result |
| --- | --- |
| 1 Aves hands an image over by Edit, Open with and Share | PASS |
| 2 Ente shares a HEIC image | PASS; Live Photo left out |
| 3 Replace a screenshot from its preview | PASS, no system prompt |
| 4 Move a screenshot to the trash | PASS, no system prompt |
| 5 Replace an image the probe does not own | PASS, one system prompt, bytes unchanged; test image made by adb, not an Aves copy |
| 6 Read grant after swiping the probe away | Holds while the process lives: swiping did not end it, a force-stop revoked the grant |
| 7 Paste the clipboard image | WhatsApp through the HeliBoard clipboard history: works. Thunderbird: does not work, neither by Paste nor by HeliBoard. Signal, Threema: not tested |
| 8 Photo picker and file picker | PASS |
| 9 Both pickers with Storage Scopes, only Pictures/Screenshots allowed | PASS |

Steps of the M6 acceptance test kgn-xqa on 2026-11-30 with the Fructus app, all run by adb and uiautomator:

| Step | Result |
| --- | --- |
| Aves: JPEG, PNG, WebP and HEIC by Edit, Open with and Share (12 ways) | PASS |
| Ente: a local image, a cloud-only image and a cloud-only Live Photo by Share | PASS |
| Photo picker and file picker list only images | PASS |
| Save a copy, seen in the running gallery app | PASS |
| Replace an Aves image after one system prompt, then Undo | PASS, bytes restored exactly |
| Replace a screenshot from its preview | PASS, no system prompt |
| Copy and delete a screenshot, prompt denied | PASS, screenshot kept, message shown |
| Source app force-stopped while editing | PASS |
| Source file deleted while editing | PASS, Replace disabled with a reason |

- 10.4-4: Ente hands over a Live Photo as one still JPEG (`ACTION_SEND`, `image/jpeg`, a UUID file name from Ente's cache), without the video and without Motion Photo metadata. Cloud-only images arrive the same way; local images keep their file name.

Pasting the clipboard image (T-CLIP-2), with HeliBoard:

| App | Result |
| --- | --- |
| WhatsApp | works: Paste opens the media preview with the image |
| Thunderbird | does not work: Paste inserts nothing, no attachment |
| Signal | not tested: not installed on the phone |
| Threema | not tested: not installed on the phone |

## Open points

- 10.4-1b: SKIP: measured in M4b
- 10.4-9: SKIP: measured in M4
- 10.4-10: SKIP: measured in M3
- 10.4-12: SKIP: measured in M3b

## Repeat

Run `make probe`, then `tools/probe.sh report`. Raw lines: [device-probe-evidence.jsonl](device-probe-evidence.jsonl).
