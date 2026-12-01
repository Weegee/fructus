// SPDX-License-Identifier: GPL-3.0-or-later
// The frame-time gate: a test app of its own that drives the release-like `benchmark` build of the editor from
// outside (touches, `dumpsys gfxinfo`) and so measures what a user gets. See docs/development/building.md.
plugins {
    alias(libs.plugins.android.test)
}

android {
    namespace = "de.wg.fructus.framegate"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        minSdk = 37
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    targetProjectPath = ":app"
    // The test runs in its own process, not inside the editor: the editor stays the shrunk build it is.
    experimentalProperties["android.experimental.self-instrumenting"] = true
    buildTypes {
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    beforeVariants(selector().all()) { it.enable = it.buildType == "benchmark" }
}

dependencies {
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.junit)
}
