// SPDX-License-Identifier: GPL-3.0-or-later
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val fructusVersion = providers.gradleProperty("fructus.versionName").get()
// Set for a local build beside the installed app; such a build is "Fructus Dev" with the icon colours inverted (src/dev/res).
val appIdSuffix = providers.gradleProperty("fructus.appIdSuffix").orNull

// 2_030_000_000 + MAJOR * 1_000_000 + MINOR * 1_000 + PATCH: above every date-based code released up to 2026121601,
// so installed copies update, and within Google Play's limit. tools/check-release.sh repeats the formula.
fun versionCodeOf(version: String): Int {
    fun reject(reason: String): Nothing = throw GradleException("fructus.versionName '$version' $reason")
    val number = "(0|[1-9][0-9]*)"
    val parts = Regex("$number\\.$number\\.$number").matchEntire(version)?.destructured?.toList()?.map { it.toBigInteger() }
        ?: reject("is not MAJOR.MINOR.PATCH, for example 0.3.0 (no pre-release or build suffix, no leading zeros).")
    val (major, minor, patch) = parts
    val thousand = 1_000.toBigInteger()
    if (minor >= thousand || patch >= thousand) reject("has a MINOR or PATCH above 999.")
    val code = 2_030_000_000.toBigInteger() + major * thousand * thousand + minor * thousand + patch
    if (code > 2_100_000_000.toBigInteger()) reject("gives versionCode $code, above the limit 2100000000.")
    return code.toInt()
}

android {
    namespace = "de.wg.fructus"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    ndkVersion = providers.gradleProperty("fructus.ndkVersion").get()
    androidResources {
        // The app's languages, listed once in res/xml/locales_config.xml; without this the APK carries about 80 more
        // from the libraries.
        val locales = providers.fileContents(layout.projectDirectory.file("src/main/res/xml/locales_config.xml")).asText.get()
        localeFilters += Regex("<locale android:name=\"([^\"]+)\"").findAll(locales).map { it.groupValues[1] }
    }
    defaultConfig {
        applicationId = "de.wg.fructus"
        // A local build beside the installed app, for the phone: -Pfructus.appIdSuffix=.dev (docs/development/building.md).
        appIdSuffix?.let { applicationIdSuffix = it }
        minSdk = 37
        targetSdk = 37
        versionName = fructusVersion
        versionCode = versionCodeOf(fructusVersion)
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures {
        compose = true
    }
    // The release key is never in the repository: CI passes it through the environment (docs/development/release.md).
    // Without it the release APK stays unsigned; -Pfructus.debugSignRelease=true signs it with the debug key
    // for a local smoke test of the shrunk build.
    val releaseKeystore = providers.environmentVariable("FRUCTUS_KEYSTORE").orNull
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("FRUCTUS_KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("FRUCTUS_KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("FRUCTUS_KEY_PASSWORD").orNull
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = when {
                releaseKeystore != null -> signingConfigs.getByName("release")
                providers.gradleProperty("fructus.debugSignRelease").orNull == "true" -> signingConfigs.getByName("debug")
                else -> null
            }
        }
        // The release build made measurable: same R8 output, signed with the debug key and open to the shell's
        // profilers (src/benchmark/AndroidManifest.xml). The frame-time gate runs against it (make test-frames).
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    // A build beside the installed app shows its own name and swapped icon colours, so the two are easy to tell apart.
    if (appIdSuffix != null) {
        buildTypes.forEach { sourceSets.getByName(it.name).res.srcDir("src/dev/res") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // Screenshots of the views for the render check (house HIG); see "Screenshots of the views" in docs/development/building.md.
                it.systemProperty("roborazzi.test.record", "true")
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            }
        }
    }
    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

dependencies {
    implementation(project(":core:edit"))
    implementation(project(":core:render"))
    implementation(project(":core:codec"))
    implementation(project(":core:io"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    testImplementation(libs.androidx.exifinterface)
    testImplementation(libs.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.exifinterface)
}

// Robolectric needs Java 21 or newer for API 37; the build itself stays on JDK 17.
providers.environmentVariable("FRUCTUS_TEST_JDK").orNull?.let { jdk ->
    tasks.withType<Test>().configureEach { executable = "$jdk/bin/java" }
}

