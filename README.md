# Fructus

Fructus is a lean photo editor for Android 17 or newer that works offline: adjust, filter, crop and straighten a
photo, then save a copy, replace the original, share it or copy it. It has no network access and no account, and
asks for a permission [only in two cases](docs/open.md).

## Install

With [Obtainium](https://obtainium.imranr.dev/) on the phone, tap the badge, then **Install** in Obtainium. It keeps
Fructus up to date. There is also a way [without Obtainium](#install-without-obtainium).

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22de.wg.fructus%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FWeegee%2Ffructus%22%2C%22author%22%3A%22Weegee%22%2C%22name%22%3A%22Fructus%22%2C%22preferredApkIndex%22%3A0%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%2C%5C%22apkFilterRegEx%5C%22%3A%5C%22fructus-.%2A%5C%5C%5C%5C.apk%24%5C%22%7D%22%7D"><img src="docs/images/badge-obtainium.png" alt="Get it on Obtainium" height="48"></a>

Updating from 20261216.01 or older: Obtainium takes 0.3.0 for an older version and does not offer it. Open Fructus
in Obtainium and tap **Update** once.

## Use

1. Tap **Choose photo**, or use **Edit** or **Share** on a photo in another app.
2. Move a slider on the **Adjust** tab, pick a look on **Filters**, or frame the photo on **Crop**.
3. Tap **Done**, then **Save as copy**. The edited photo is in Pictures/Fructus, or in the
   folder you choose in the settings.

Closing the app keeps your edits as a draft for 7 days.

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_adjust.jpg" alt="Adjust tab after a tap on Auto, on a photo of an old town street" width="24%">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_filters.jpg" alt="Filters tab with the Strong filter applied to a fruit platter" width="24%">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_crop.jpg" alt="Crop tab with a 16:9 frame and the straighten dial on a mountain lake" width="24%">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_export.jpg" alt="Save and share sheet with Save as copy, Replace original, Share and Copy to clipboard" width="24%">
</p>

## Install without Obtainium

1. Open the [releases](https://github.com/Weegee/fructus/releases) and download `fructus-*.apk` from the newest one.
2. Open the file and allow your browser or file manager to install apps when Android asks.

The releases are signed with a key whose SHA-256 fingerprint is
`CE:25:F2:19:27:0F:D3:DC:3A:E9:B3:3C:20:8A:B6:3D:C4:AF:A9:11:25:3F:F7:84:2E:C6:BA:FD:80:40:95:2E`;
compare it with `apksigner verify --print-certs`.

## Read on

- [Open a photo](docs/open.md), including drafts and what to do when a photo does not open
- [Adjust a photo](docs/adjust.md)
- [Apply a filter](docs/filters.md)
- [Crop, rotate and straighten](docs/crop.md)
- [Save, share or copy](docs/export.md), including format and size
- [Replace the original](docs/replace-original.md)
- [The debug log](docs/debug-log.md): what Fructus records on your phone, and how to turn it off
- [What changed](CHANGELOG.md)
- [Report a problem or suggest an idea](https://github.com/Weegee/fructus/issues/new/choose)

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

## Made with an LLM

Claude, a large language model (LLM) from Anthropic, wrote the code, tests and documentation of
this project. The maintainer set the direction and made the decisions.

License: GPL-3.0-or-later, see [LICENSE](LICENSE).
