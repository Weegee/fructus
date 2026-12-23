# Fructus

Lean Android photo editor in Kotlin and Jetpack Compose, package `de.wg.fructus`, GPL-3.0-or-later.

- Gates: `make build`, `make test`, `make lint`; `make check` runs all. JDK 17 and `~/Android/Sdk` come from `tools/setup-android-sdk.sh`.
- Language: code, docs, messages and commit subjects in English. App texts only in `res/values*/strings.xml`: English default plus German (`values-de`).
- Commit subjects: English, imperative, at most 72 characters, for example `Add EGL probe test`.
- Versions: SemVer `MAJOR.MINOR.PATCH` in `gradle.properties` (`fructus.versionName`); versionCode is `2_030_000_000 + MAJOR*1_000_000 + MINOR*1_000 + PATCH`; tags `vMAJOR.MINOR.PATCH`.
- Never commit `reference-video.mp4`, `frames/`, `screenshots/`, `contact-sheet.jpg`, the owner's working papers or photos from a device.
- Device work on voyager (Pixel 8 Pro): only when it is unlocked. Leave `svc power stayon` as it is: the owner keeps it on (2026-12-16).
- PyTorch on the GPU (ROCm, `~/.local/share/venvs/torch-rocm`) is allowed, but must not crash the desktop. On 2026-12-22 a neural network run froze the PC after three minutes (`amdgpu: device lost from bus!`) with the card undervolted by 30 mV. The cause is not established (the kernel log shows only that the card left the PCIe bus), so the rules below hold whatever it was.
  - Before each run read `OD_VDDGFX_OFFSET` in `/sys/class/drm/card*/device/pp_od_clk_voltage`. Use ROCm only at an offset that passed a stability test. Passed: none. Failed: -30 mV. Allowed by the owner for a trial under the rules below: -25 mV; enter the result here. At any other offset compute on the CPU. Never change the offset yourself.
  - One ROCm process at a time and no other GPU job beside it. Work in chunks of at most 60 seconds under `timeout`, write the results to disk after each chunk, and stop for good at the first new `amdgpu` error in `journalctl -k`.
  - Before the first run save open work outside the scratchpad, which a reboot clears.
- p94-hig: parts mobile (app screens), text (script and Makefile output) and doku (README, CHANGELOG, docs/) apply.
- Introduction tour (house HIG): every new visible control or view brings its step in `TourStep` (`app/src/main/kotlin/de/wg/fructus/ui/Tour.kt`) with English and German text, in the same change. A step id is never reused; at most five steps. Tools that drive the UI start the app with the boolean extra `de.wg.fructus.extra.NO_TOUR`.

claude-post: lokal startet es von selbst; ohne Hook-Ausgabe `claude-post start`. In der Cloud zuerst `add_repo Weegee/claude-post` und
`add_repo Weegee/claude-tools`, dann `CLAUDE_POST_DIR=<Klon von claude-post> python3 -I <Klon von claude-tools>/post/claude_post_main.py start`. Regeln: Skill claude-post.
