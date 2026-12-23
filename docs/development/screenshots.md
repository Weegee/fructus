# Screenshots

The README shows four phone screenshots from
`fastlane/metadata/android/en-US/images/phoneScreenshots/`, the folder F-Droid and IzzyOnDroid read.

## Photos used

All four photos are free of rights; no credit is required, it is given here anyway.

| Screenshot | Photo | Author | License |
| --- | --- | --- | --- |
| 1_adjust | [Street and cafe in Trogir](https://commons.wikimedia.org/wiki/File:Street_and_cafe_in_Trogir.jpg) | Dudva | CC0 |
| 2_filters | [Winter Fruit Platter](https://commons.wikimedia.org/wiki/File:Winter_Fruit_Platter_(Unsplash).jpg) | Brooke Lark | CC0 |
| 3_crop | [Stanton Mountain reflected in Lake McDonald](https://commons.wikimedia.org/wiki/File:Stanton_Mountain_reflected_in_Lake_McDonald.jpg) | Glacier National Park | Public domain |
| 4_export | [Fruit Platter](https://commons.wikimedia.org/wiki/File:Fruit_Platter_(Unsplash).jpg) | Cecilia Par | CC0 |

## Take them again

The screenshots come from an emulator with the Pixel 8 Pro profile and the Android 17 image
`system-images;android-37.0;default;x86_64`, started with `-no-window -gpu host`. Over ssh, without a display,
`host` does not start: use `-gpu swangle`. Do not use `-gpu swiftshader`: that old renderer loses negative values in
half-float textures, which turns **Athletic** pink. A Pixel 8 Pro, Mesa and `swangle` show it right (2026-12-23).

1. Build the debug APK with the x86_64 codec: `./gradlew :app:assembleDebug -Pfructus.emulator`.
2. Install it, push the photos to `/sdcard/Pictures/` and scan them with the media scanner.
3. Turn on the clean status bar: `adb shell settings put global sysui_demo_allowed 1`, then the
   `com.android.systemui.demo` broadcasts `enter`, `clock -e hhmm 1000`, `battery -e level 100`
   and `network -e mobile hide`; switch to gesture navigation.
4. Open each photo with `adb shell am start -a android.intent.action.EDIT -d CONTENT_URI -t image/jpeg --grant-read-uri-permission -n de.wg.fructus/.MainActivity`,
   where CONTENT_URI is the photo's `content://media/external/images/media/ID`.
5. Set the view as on the current screenshot and take it with `adb exec-out screencap -p`.
6. Scale to 1080 px wide and save as JPEG at quality 90 with 4:4:4 chroma, for example with
   `magick IN.png -resize 1080x -strip -sampling-factor 4:4:4 -quality 90 OUT.jpg`.
