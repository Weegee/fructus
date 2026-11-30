# Fructus

Lean Android photo editor in Kotlin and Jetpack Compose, package `de.wg.fructus`, GPL-3.0-or-later.

- Gates: `make build`, `make test`, `make lint`; `make check` runs all. JDK 17 and `~/Android/Sdk` come from `tools/setup-android-sdk.sh`.
- Language: code, docs, messages and commit subjects in English. App texts only in `res/values*/strings.xml`: English default plus German (`values-de`).
- Commit subjects: English, imperative, at most 72 characters, for example `Add EGL probe test`.
- Versions: `YYYYMMDD.NN` in `gradle.properties` (`fructus.versionName`); versionCode is the same digits without the dot; tags `vYYYYMMDD.NN`.
- Never commit `reference-video.mp4`, `frames/`, `screenshots/`, `contact-sheet.jpg`, the owner's working papers or photos from a device.
- Device work on voyager (Pixel 8 Pro): only when it is unlocked; `adb shell svc power stayon usb` before, `adb shell svc power stayon false` after, also on abort.
- p94-hig: parts mobile (app screens), text (script and Makefile output) and doku (README, CHANGELOG, docs/) apply.

claude-post: lokal startet es von selbst; ohne Hook-Ausgabe `claude-post start`. In der Cloud zuerst `add_repo Weegee/claude-post` und
`add_repo Weegee/claude-tools`, dann `CLAUDE_POST_DIR=<Klon von claude-post> python3 -I <Klon von claude-tools>/post/claude_post_main.py start`. Regeln: Skill claude-post.
