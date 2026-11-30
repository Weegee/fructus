// SPDX-License-Identifier: GPL-3.0-or-later
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val fructusVersion = providers.gradleProperty("fructus.versionName").get()

android {
    namespace = "de.wg.fructus"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    defaultConfig {
        applicationId = "de.wg.fructus"
        minSdk = 37
        targetSdk = 37
        versionName = fructusVersion
        versionCode = fructusVersion.replace(".", "").toInt()
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
    testImplementation(libs.junit)
}
