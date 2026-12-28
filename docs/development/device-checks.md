# Checks on the phone before a release

What no JVM test can show: memory on the real device, the shrunk release APK, Android's own
prompts. Connect the phone by adb, unlocked, with the screen kept on (`adb shell svc power stayon usb`).
If that setting was off before, give the screen back afterwards (`adb shell svc power stayon false`).

When you start Fructus with an `am start` intent, force-stop it first and do not call it right after
`adb install -r`: Android then restarts the old task with its old intent, without the read grant, and that
replaces your new intent. The photo does not open and the start view shows the draft.

## Automatic part

1. `make test-device` runs the codec, export, large-image and smoke tests.
   Expected: all tests pass. `LargeImageDeviceTest` builds a 50 megapixel JPEG on the phone, so no
   photo has to be copied over; it takes a few minutes.

## Release APK by hand

2. Install the release APK from `make release` (or `make release-smoke`): `adb install -r app/build/outputs/apk/release/app-release.apk`.
   Expected: `Success`.
3. Open a photo from the picker, move Exposure, Contrast and Saturation, tap **Done**, **Save as copy**.
   Expected: the message "Saved as a copy in Pictures/Fructus." and the copy keeps date and camera in Files or Photos. It keeps the location only when Fructus may read locations (step 12a); before that Android hides it and the copy has none.
4. Open a camera photo with HDR, save a copy with **Keep HDR** on.
   Expected: the copy still shows the bright areas glowing, as the original does.

4a. Tap the gear, **Save copies to**, pick or create a folder such as Pictures/Trips, go back, save a copy twice.
   Expected: the message "Saved as a copy in Pictures/Trips."; both copies are in that folder and in the gallery, the second with a number. Delete the folder and save again: "Saved as a copy in Pictures/Fructus, because Pictures/Trips is unavailable.", and the settings show the folder as not available.

4b. Tap the gear, **Language**, choose **Deutsch**. Then open Android's app settings for Fructus, **Language**.
   Expected: Fructus is German at once and keeps the photo; Android shows Deutsch. The draft date and the file sizes are German too.

## Large photos (T-MEM-1, T-MEM-2)

5. Copy a 50 megapixel photo to the phone, or use a large panorama. Open it, move three sliders, save a copy.
   Expected: no crash and no "not enough memory" message; the copy has the full size.
6. Open the same photo, move a slider, press Home, open five other apps, return to Fructus.
   Expected: the photo and your edits are back; Fructus may reload the image for a moment.
   Then open a photo without moving a slider, press Home and return through the recent apps: the picture is back at once.
7. With the photo open and edited, swipe Fructus away from the recent apps, then start it again.
   Expected: **Continue draft** is offered and opens with all edits.
8. During **Save as copy** of the 50 megapixel photo swipe the app away, then start it again.
   Expected: the draft is offered, no half-written file appears in Pictures/Fructus, and the next save works.

## Errors

9. Open a text file renamed to `x.jpg` with **Open file**.
   Expected: "Can't open the image: the format is not supported..." and the start view.
10. Open a JPEG cut off in the middle (`head -c 100000 photo.jpg > cut.jpg`, copy to the phone).
    Expected: "Can't open the image: the file is damaged or incomplete..." and the old draft is still offered.
11. Fill the phone's storage until under 50 MB are free, then save a copy of a large photo.
    Expected: "Not enough free space to save this photo. Free some space and try again." No partial file remains.
## Replace the original

12. Take a screenshot, choose **Edit** in the preview, change something, tap **Done**, **Replace original**.
    Expected: at most one Android prompt; the screenshot in Photos shows the edit; **Undo** in the message brings the original back.
13. Start **Replace original** on a large photo and swipe the app away during the save, then start Fructus.
    Expected: either the original is back as it was, or the message says the unedited image is in the draft. No photo is lost.

12a. Open a photo with a location from Aves or Files (`am start` with a content URI and a read grant works too), tap **Done**.
    Expected: the line under **Replace original** says "Asks once for access to the location". Tap it: the dialog "Allow location access?" explains the question; **Not now** closes it and the line reads "Android hides the location; replacing would erase it". Tap again, **Continue**: Android asks "Allow Fructus to access photos and videos on this device?" (on the Pixel 8 Pro the location belongs to that group): **Allow all** grants it, **Allow limited access** opens the photo picker and grants nothing, so the line stays at "Android hides the location". After **Allow all** the photo is replaced (one more prompt from Android at most), the photo in Photos still shows its location, and a saved copy has it too.

## Privacy

14. Settings, Apps, Fructus, Permissions, before and after step 12a.
    Expected: before, nothing allowed; after, Android lists only "Photos and videos" as allowed (on the Pixel 8 Pro the location of photos belongs to that group; it does not give Fructus the photos, which it gets from the picker or from the app that opens it). No network, camera, microphone or storage access appears.
15. Turn on airplane mode and do steps 3 and 12.
    Expected: nothing changes; Fructus works the same.
16. Allow the location access (step 12a), open a photo with a location, tap **Done**, **Format and size**, switch on **Remove location**, save a copy; look at its details.
    Expected: no location on the copy, still on the original.
17. Trash a screenshot with **Copy and delete screenshot**, then check the trash in Photos.
    Expected: the screenshot is in the trash and can be restored from there.

16a. Take the location access away again, switch on **Remove location** in the settings and open a photo with a location, tap **Done**.
    Expected: "Location removed" in the line **Format and size**, and **Replace original** asks nothing about the location. Switch **Remove location** off under **Format and size**: the row asks for the access again.

## Accessibility

18. Settings, Display, Font size and Display size to the largest; open Fructus and visit start view, all three tabs and the save sheet.
    Expected: no text is cut off and every button can be reached by scrolling.

## Debug log

19. Open a photo, save a copy, tap the gear, scroll to the end, **Save debug log**, pick a folder; open the file.
    Expected: "Debug log saved"; one JSON object per line, among them `run.header`, `app.start`, `photo.opened` and `export.saved`, and no file name or folder of the photo.
20. **Share debug log**, pick an app that shows the file.
    Expected: the same lines arrive as `fructus-debug.jsonl`.
21. `adb shell am crash de.wg.fructus` while Fructus is open, start it again and save the log.
    Expected: a `run.previous_exit` line with the reason `crash` and, before it, a `crash` line.
22. **Delete debug log**, **Cancel**; then **Delete debug log**, **Delete**; save the log again.
    Expected: after **Cancel** nothing changes; after **Delete** "Debug log deleted", and the file holds no older line.
