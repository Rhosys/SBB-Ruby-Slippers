plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

android {
    namespace = "ch.rhosys.sbb"
    compileSdk = 36

    defaultConfig {
        applicationId = "ch.rhosys.sbb"
        minSdk = 29
        targetSdk = 36
        // Derived in the root build.gradle.kts from -PversionName and -PbuildNumber.
        versionCode = rootProject.extra["phoneVersionCode"] as Int
        versionName = rootProject.extra["appVersionName"] as String
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("sharedDebug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sign release with the shared debug key so the shrunk release build is
            // installable on a local emulator (npm run start:release) to catch
            // crashes caused by the release shrinker (R8) removing code still needed, before they reach CI. The Play Store upload is
            // signed separately — this config does not affect the published artifact.
            signingConfig = signingConfigs.getByName("sharedDebug")
        }
        debug {
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("sharedDebug")
        }
    }

    testBuildType = "release"

    testOptions {
        unitTests {
            // Lets the UI tests that run on a stand-in Android system (Robolectric) see app
            // resources/themes (needed for checking screens without an emulator).
            isIncludeAndroidResources = true
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)

    implementation(libs.navigation.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.play.services.wearable)
    implementation(libs.datastore.preferences)
    implementation(libs.posthog.android)

    // Room — Android's on-device database library (places, saved routes, history)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // WorkManager — Android's scheduler for background jobs (calendar sync + journey monitoring)
    implementation(libs.work.runtime.ktx)
    implementation(libs.hilt.work)
    ksp(libs.hilt.ext.compiler)

    // Location — GPS for multi-origin origin resolution
    implementation(libs.play.services.location)

    // Glance — Android's library for home-screen widgets
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)

    // Image loading — place tile photos
    implementation(libs.coil.compose)

    // MapLibre — "Choose on map" stop picker on OpenFreeMap vector tiles (no API key needed)
    implementation(libs.maplibre.android)

    // Archive extraction — GTFS feed may arrive as zip, tar, tar.gz, or tar.xz
    implementation(libs.commons.compress)
    implementation(libs.xz.java)

    // Networking — direct calls to transport.opendata.ch (public, no auth)
    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)

    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.kotlinx.serialization.json)

    // Screen tests, run as ordinary unit tests on a stand-in Android system (Robolectric), no emulator.
    testImplementation(platform(libs.compose.bom))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.14.1")

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
