# Fructus

Fructus is a lean photo editor for Android that works offline: it adjusts, filters, crops and
straightens a photo, then saves a copy, replaces the original, shares it or copies it. It asks for no
permissions, has no network access and no account.

It needs Android 17 or newer.

## Install

1. Open the [latest release](https://github.com/Weegee/fructus/releases/latest) and download `fructus-*.apk`.
2. Open the file and allow your browser or file manager to install apps when Android asks.

To get updates, add this address to [Obtainium](https://obtainium.imranr.dev/) as an app source:

```text
https://github.com/Weegee/fructus
```

The releases are signed with a key whose SHA-256 fingerprint is
`CE:25:F2:19:27:0F:D3:DC:3A:E9:B3:3C:20:8A:B6:3D:C4:AF:A9:11:25:3F:F7:84:2E:C6:BA:FD:80:40:95:2E`;
compare it with `apksigner verify --print-certs`.

## Use

1. Tap **Choose photo**, or use **Edit** or **Share** on a photo in another app.
2. Move a slider on the **Adjust** tab, pick a look on **Filters**, or frame the photo on **Crop**.
3. Tap **Done**, then **Save as copy**. The edited photo is in Pictures/Fructus.

Closing the app keeps your edits as a draft for 7 days.

## Read on

- [Open a photo](docs/open.md), including drafts and what to do when a photo does not open
- [Adjust a photo](docs/adjust.md)
- [Apply a filter](docs/filters.md)
- [Crop, rotate and straighten](docs/crop.md)
- [Save, share or copy](docs/export.md), including format and size
- [Replace the original](docs/replace-original.md)
- [What changed](CHANGELOG.md)

## Build from source

You need Linux, JDK 17 (on Arch: `sudo pacman -S jdk17-openjdk`), GNU Make, curl,
unzip and network access. The setup script installs the Android SDK packages into
`~/Android/Sdk` without root.

```sh
tools/setup-android-sdk.sh --accept-licenses
make build
```

The debug APK is then in `app/build/outputs/apk/debug/app-debug.apk`. Tests, lint, the
release build and the modules are in [docs/development/building.md](docs/development/building.md);
how a release is made is in [docs/development/release.md](docs/development/release.md).

License: GPL-3.0-or-later, see [LICENSE](LICENSE).
