# Measure speed and energy on the phone

`tools/measure-phone.py` answers what a computer cannot: how fast Fructus starts, follows a slider and exports on the
real GPU, and what the open editor costs without a touch. It drives only the build beside the release
(`de.wg.fructus.dev`), so your draft stays, and it opens only synthetic pictures. It installs and uninstalls nothing.

## Measure

1. Build both test apps:

   ```sh
   ./gradlew -Pfructus.appIdSuffix=.dev :app:assembleBenchmark :framegate:assembleBenchmark
   ```

2. Connect the phone by USB, unlock it and install them:

   ```sh
   adb install -r app/build/outputs/apk/benchmark/app-benchmark.apk
   adb install -r -t framegate/build/outputs/apk/benchmark/framegate-benchmark.apk
   ```

3. Look at the commands without sending any: `tools/measure-phone.py --dry-run`
4. Measure, about 20 minutes, and leave the phone alone meanwhile: `tools/measure-phone.py --json result.json`

With several devices connected, name one in `ANDROID_SERIAL`. The script touches the screen only while the editor is in
front, waits while the battery is at 38 °C or more, and skips a part it cannot measure. `tools/measure-phone.py slider`
runs one part alone.

## What the numbers decide

| Part | Question | Measured | Limit | Above it |
| --- | --- | --- | --- | --- |
| `start` | How long until the first frame? | 10 cold starts, median | 700 ms | record a trace of the start; try a baseline profile of the app |
| `open` | How long from the gallery to the first preview? | 10 times a 12 megapixel picture, median | 1500 ms | look at decoding and at building the shader programs |
| `slider` | Does the preview follow the finger, also with Noise or Athletic set and with a Display P3 photo? | 6 edits, 6 drags of 2.5 s each, median time per preview | 33 ms | Noise or Athletic: keep the results of the stages in the pass cache. Display P3: give the preview surface that colour space |
| `idle` | Does the open editor rest? | 3 times 60 s, start view and editor in turns | 5 frames, 50 mW more than the start view | ask for the high frame rate only while something moves |
| `export` | What does the second export on **Format and size** cost? | 12 and 50 megapixels, processor time until both sizes show | 1 s | keep finished exports and use them again |
| `back` | How long until the picture is back after the home screen? | 10 times, median | 700 ms | keep the shader programs while the app is hidden |

The limits are choices, not measured values. The export part waits for the sizes in the sheet; that wait is tested on
made-up screens only, not yet on a phone. The power rails are added up as the phone prints them, so read them only as a
comparison between two parts of the same run. Phones that do not let the shell read them give no energy figure.
