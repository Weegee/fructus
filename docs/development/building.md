# Build and test Fructus

This page shows how to set up a Linux machine, build the APKs and run the gates.

## Set up

1. Install JDK 17 for the build, JDK 21 or newer for the Compose tests, actionlint, and Mesa with Python packages for the shader tests (Arch and
   CachyOS; on other systems take the same packages from the distribution):

   ```sh
   sudo pacman -S --needed jdk17-openjdk jdk21-openjdk actionlint mesa python-opengl python-numpy python-pillow
   ```

2. Install the Android SDK packages into `~/Android/Sdk`, without root:

   ```sh
   tools/setup-android-sdk.sh --accept-licenses
   ```

3. Build the debug APKs:

   ```sh
   make build
   ```

To try a build on a phone that already has the signed release, add `-Pfructus.appIdSuffix=.dev` to the Gradle call
(`./gradlew assembleDebug -Pfructus.appIdSuffix=.dev`): it installs beside the release as `de.wg.fructus.dev`, so the
signatures do not clash and the release keeps its draft. It appears as **Fructus Dev** with the former icon,
a dark mark on pink, so you can tell it from the release.

The Makefile sets `JAVA_HOME=/usr/lib/jvm/java-17-openjdk` and `ANDROID_HOME=~/Android/Sdk`
when they are not set; the system's default Java stays as it is. For the tests it picks the
newest `/usr/lib/jvm/java-NN-openjdk` from 21 up as `FRUCTUS_TEST_JDK`.

## Gates

| Command | What it checks |
| --- | --- |
| `make build` | debug APKs of all apps |
| `make test` | JVM unit tests of all modules; Compose tests and screenshots of the views under Robolectric; manifest check: no network or storage permission; shaders against the reference images on Mesa |
| `make lint` | Android lint, shellcheck |
| `make lint-workflows` | GitHub Actions workflow (actionlint) |
| `make release-smoke` | the shrunk (R8) release APK, signed with the debug key; `tools/check-release.sh` checks permissions, version, native codec and signature |
| `make release` | the release APK signed with the release key (CI only) and checked against its fingerprint, see [release.md](release.md) |
| `make check` | build, test, lint, workflow lint and `release-smoke`; build, tests and lint in one Gradle run |

## Jobs and memory

- `JOBS=N make check` sets the Gradle workers; without it the Makefile asks `claude-jobs`, else `nproc`.
- To cap the memory of a run, start it with `systemd-run --user --collect --wait --pipe -p MemoryMax=…` and call
  `./gradlew --no-daemon`: a Gradle daemon that is already running builds outside the cap.
- Run at most four bench renderers (`bench/fructus_render.py`) on the GPU at once; more do not render faster and
  push memory into swap.

## Screenshots of the views

`make test` renders the start view and the editor in light, dark and with text at 200 %, at
448 and 360 dp wide, into `app/build/screenshots/`. Look at them after every change to a
view; the tests in `app/src/test/.../ScreenshotTest.kt` list the states.

## CI

Pushes are not built at GitHub: run `make check` before you push. `.github/workflows/build.yml` runs `make build`,
`make test`, `make lint` and `make release-smoke` on every pull request and when started by hand, and
`make lint-workflows` in a second job. It installs the SDK packages with the same setup script. `.github/workflows/release.yml` signs and attaches the APK when a release is published (see
[release.md](release.md)). Every action is pinned to a commit SHA with its tag as a comment; look a new one up with
`gh api repos/OWNER/REPO/git/ref/tags/TAG`, and resolve annotated tags to their commit.

## Device probe

The probe measures on the phone what the plan could not check by adb. It needs the phone
connected by adb, unlocked, with USB debugging allowed.

```sh
make probe
tools/probe.sh report
```

The result is in `docs/development/device-probe.md`. The probe never copies photos to the
computer; result lines hold no file names or URIs.

## Bundled codecs

`native/` builds jpegli and libwebp into `libfructus_native.so`. The first build downloads the
sources as tarballs with fixed versions, checks their SHA-256 and unpacks them into
`native/.deps/`; later builds work offline. Versions and checksums are in
`native/CMakeLists.txt`.

## Device tests on the phone

Before a release also walk through [device-checks.md](device-checks.md).

Codec tests (formats, alpha, EXIF orientation, colour profiles, metadata, encode times) and
export tests (full-size export, copy in Pictures/Fructus, safe replace, trash, share). Connect
the phone by adb, unlocked, then:

```sh
make test-device
adb pull /sdcard/Android/data/de.wg.fructus.core.codec.test/cache/fructus-codec
```

The pulled folder holds the encoded test files and `encode-times.csv`. Gradle uninstalls the
app after the run, which removes its draft. To keep it, install both APKs with `adb install -r`
and run `adb shell am instrument -w de.wg.fructus.test/androidx.test.runner.AndroidJUnitRunner`.

## Frame-time gate

Measures how smoothly the editor runs as a user gets it. `framegate/` is a test app of its own: it touches the
`benchmark` build of the editor (the R8 output of the release, signed with the debug key, open to profilers) from
outside and reads the frame times from `dumpsys gfxinfo`. Connect the phone by adb, unlocked, then:

```sh
make test-frames
adb logcat -d -s FructusPerf
```

The run takes about two minutes; do not touch the phone meanwhile. It opens a synthetic picture, drags the Exposure
slider, taps Rotate and Mirror and drags the straighten ruler. Pass marks: at most 1 % of the frames late in every
gesture, and for the Exposure drag 90 % of the frames within one refresh period (8.3 ms at 120 Hz). Gradle uninstalls the app after the run,
which removes its draft.

To test a build beside the signed release on your phone, build both with `-Pfructus.appIdSuffix=.dev` and add
`-Pandroid.testInstrumentationRunnerArguments.app=de.wg.fructus.dev`.

To profile the same build, install `app/build/outputs/apk/benchmark/app-benchmark.apk` (`./gradlew
:app:assembleBenchmark`) and use `adb shell simpleperf record --app de.wg.fructus`.

Start time, slider with heavy edits, export and energy: [measure-phone.md](measure-phone.md).

## Encoder benchmark

Measures quality against file size with SSIMULACRA2 on the build machine; the result decides the encoder
and the JPEG level of "Optimal".

```sh
make bench
```

`bench/build-tools.sh` builds `cjpegli`, `djpegli` and `ssimulacra2` from the pinned jpegli
sources into `bench/.tools/`. Images and encoders are listed in `bench/encoder.toml`; results
go to `bench/out/`. The decision is recorded in `docs/development/decisions/encoder.md`.

## Modules

| Module | Holds |
| --- | --- |
| `app` | screens, activities, intent filters |
| `core/edit` | edit state, undo, drafts; plain Kotlin |
| `core/render` | GLES pipeline, shaders ([rendering.md](rendering.md)) |
| `core/codec` | decode, encode, metadata; JNI to `native/` |
| `core/io` | intent parsing, source kinds, the replace and trash decision table, safe replace; plain logic, JVM tests |
| `native` | CMake build of bundled codecs |
| `framegate` | frame-time gate: a test app that drives the `benchmark` build on the phone |

The Android side of `core/io` (ContentResolver, MediaStore, FileProvider, clipboard) is in
`app/src/main/kotlin/de/wg/fructus/io/`.

`app/src/main/kotlin/de/wg/debuglog/DebugLog.kt` and its test are copies from Metron (the header names the commit). Fix
a fault there and copy again; in Fructus change only the calls. Log fixed event names, and only fields listed in
`Debug.FIELDS`, which never hold a file name, folder or address. After a crash of a released build, `retrace` the
stack with the `mapping.txt` of that build.

## Troubleshooting

| If | Then |
| --- | --- |
| `JDK 17 not found` | `sudo pacman -S jdk17-openjdk` |
| `no JDK 21 or newer found` | `sudo pacman -S jdk21-openjdk` or set `FRUCTUS_TEST_JDK` |
| Gradle cannot find the SDK | `tools/setup-android-sdk.sh --accept-licenses` or set `ANDROID_HOME` |
| `check-manifest.sh` reports a permission | remove the permission or the dependency that adds it |
| `EGL could not open the Mesa surfaceless display` | install Mesa with EGL (`mesa`, on Debian and Ubuntu `libegl-mesa0`) |
