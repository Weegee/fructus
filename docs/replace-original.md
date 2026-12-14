# Replace the original

Replace overwrites the photo you opened with the edited one. Fructus keeps a backup of the original while it writes, so an interrupted replace can be put right.

1. Tap **Done**.
2. Look at the line under **Replace original**. It says whether Android asks once, replaces directly, or does not allow it.
3. Tap **Replace original**. If Android asks, confirm the one prompt. With a photo whose location Android hides, Fructus first explains why it needs the location access (see below).
4. Fructus says **Original replaced**. Tap **Undo** in that message to get the original back. The message stays until your next action or until you close it; after that Undo is no longer offered, so save a copy first if you are unsure.

## When Android hides the location

Android shows an app the photo without its location unless the app may read locations. Writing such a photo back would erase the location, so the line under **Replace original** says "Asks once for access to the location".

1. Tap **Replace original**. Fructus explains why it asks: it only keeps the location in the file, nothing leaves the phone.
2. Tap **Continue**. Android asks whether Fructus may read the location of your photos; allow it.
3. Fructus reads the photo again, with its location, and replaces it. If Android asks to change the photo, confirm that too.

With **Not now**, or if you refuse, the line reads "Android hides the location; replacing would erase it" and **Save as copy** still works. You can take the permission back in the phone's settings under Apps, Fructus, Permissions.

## When replacing is not offered

The line under the button says why. Use **Save as copy** instead.

| Line | Reason |
| --- | --- |
| This photo is in the cloud, not on this phone. Use Save as copy. | The photo from the picker is only stored online, so there is no file on the phone to replace. |
| The app it came from only allows reading | That app gives Fructus no write access. |
| The file is gone or access was revoked | Use **Save as copy**, or open the photo again. |
| Original no longer available. Use Save as copy. | The photo was deleted or moved after you opened it. |
| Source unknown, open the image again | Open the photo again from the picker or its app. |
| Android hides the location; replacing would erase it | You said no to the location access, or Android still shows the photo without its location. |
| HEIC is saved as JPEG | A replace would change the format; use Save as copy. |

## If replacing is interrupted

If the app or the phone stops in the middle, Fructus checks at the next start. Either the original is back as it was, or the unedited image stays in the draft and Fructus tells you so. In that case tap **Continue draft**, then **Done**, then **Save as copy**.
