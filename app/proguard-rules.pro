# SPDX-License-Identifier: GPL-3.0-or-later
# Rules for the release build (R8). The default Android rules keep native methods and Compose brings its own.

# Codec.ALL_TAGS lists the EXIF tags by reflection on the TAG_* constants. R8 inlines the constants and would
# drop the fields, and no EXIF tag would be copied to an export any more.
-keepclassmembers class androidx.exifinterface.media.ExifInterface {
    public static final java.lang.String TAG_*;
}

# The JNI functions of libfructus_native are bound by name.
-keep class de.wg.fructus.core.codec.NativeCodec { *; }

# Crash reports do not exist (no network), but a readable stack trace helps in `adb logcat`.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
