# Fructus

Fructus is a lean photo editor for Android that works offline.

It is in early development: there is no release to install yet. The debug build opens a
photo from the picker, a file or another app, adjusts, filters, crops and straightens it with undo,
keeps the draft, and saves, replaces, shares or copies the result.

## Build from source

You need Linux, JDK 17 (on Arch: `sudo pacman -S jdk17-openjdk`), GNU Make, curl,
unzip and network access. The setup script installs the Android SDK packages into
`~/Android/Sdk` without root.

```sh
tools/setup-android-sdk.sh --accept-licenses
make build
```

`make build` finds JDK 17 and `~/Android/Sdk` by itself, even when another JDK is the
system default; the first run downloads Gradle. The debug APK is then in
`app/build/outputs/apk/debug/app-debug.apk`.

## More

- Tests, lint, SDK packages and modules: [docs/entwicklung/building.md](docs/entwicklung/building.md)
- License: GPL-3.0-or-later, see [LICENSE](LICENSE)
