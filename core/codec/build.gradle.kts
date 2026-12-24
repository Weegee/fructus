// SPDX-License-Identifier: GPL-3.0-or-later
plugins {
    alias(libs.plugins.android.library)
}
android {
    namespace = "de.wg.fructus.core.codec"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    ndkVersion = providers.gradleProperty("fructus.ndkVersion").get()
    defaultConfig {
        minSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += "arm64-v8a"
            // x86_64 only for emulator runs such as the README screenshots.
            if (providers.gradleProperty("fructus.emulator").isPresent) {
                abiFilters += "x86_64"
            }
        }
        externalNativeBuild {
            cmake {
                // Only the JNI library; the bundled projects bring tools and fuzzers.
                targets += "fructus_native"
                arguments += "-DANDROID_STL=c++_static"
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = file("../../native/CMakeLists.txt")
            version = "3.31.5"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation(libs.androidx.exifinterface)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
}
