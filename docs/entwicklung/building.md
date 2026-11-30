# Build and test Fructus

This page shows how to set up a Linux machine, build the APKs and run the gates.

## Set up

1. Install JDK 17 and actionlint (Arch and CachyOS; on other systems take JDK 17 from the
   distribution):

   ```sh
   sudo pacman -S --needed jdk17-openjdk actionlint
   ```

2. Install the Android SDK packages into `~/Android/Sdk`, without root:

   ```sh
   tools/setup-android-sdk.sh --accept-licenses
   ```

3. Build the debug APKs:

   ```sh
   make build
   ```

The Makefile sets `JAVA_HOME=/usr/lib/jvm/java-17-openjdk` and `ANDROID_HOME=~/Android/Sdk`
when they are not set; the system's default Java stays as it is.

## Gates

| Command | What it checks |
| --- | --- |
| `make build` | debug APKs of all apps |
| `make test` | JVM unit tests of all modules; manifest check: no network or storage permission |
| `make lint` | Android lint, shellcheck |
| `make lint-workflows` | GitHub Actions workflow (actionlint) |
| `make check` | all of the above |

## CI

`.github/workflows/build.yml` runs `make build`, `make test` and `make lint` on every push to
`master` and every pull request. It installs the SDK packages with the same setup script.

## Device probe

The probe measures on the phone what the plan could not check by adb. It needs the phone
connected by adb, unlocked, with USB debugging allowed.

```sh
make probe
tools/probe.sh report
```

The result is in `docs/entwicklung/device-probe.md`. The probe never copies photos to the
computer; result lines hold no file names or URIs.

## Modules

| Module | Holds |
| --- | --- |
| `app` | screens, activities, intent filters |
| `core/edit` | edit state, undo, drafts; plain Kotlin |
| `core/render` | GLES pipeline, shaders |
| `core/codec` | decode, encode, metadata; JNI to `native/` |
| `core/io` | URIs, grants, MediaStore, SAF, clipboard |
| `native` | CMake build of bundled codecs |

The modules are placeholders until the milestones that fill them.

## Troubleshooting

| If | Then |
| --- | --- |
| `JDK 17 not found` | `sudo pacman -S jdk17-openjdk` |
| Gradle cannot find the SDK | `tools/setup-android-sdk.sh --accept-licenses` or set `ANDROID_HOME` |
| `check-manifest.sh` reports a permission | remove the permission or the dependency that adds it |
