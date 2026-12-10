plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
}

// Device-check install: `./gradlew installDebug -PsousCheck` builds the debug app as
// com.asmahood.sous.check, labelled "Sous Check", so branch builds can be checked on a phone next
// to Sous Dev without touching its data (separate package, so separate database, settings and
// backup). Everything else about the debug build (deep links, schema assets, BuildConfig.DEBUG)
// stays the same. Without the property (CI, normal debug and release builds) nothing changes.
// -PsousCheck=false also leaves it off.
val sousCheck = providers.gradleProperty("sousCheck").map { it != "false" }.getOrElse(false)

android {
    namespace = "com.asmahood.sous"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.asmahood.sous"
        minSdk = 34
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            // Installs alongside the real app as "Sous Dev" so development builds never touch
            // real data; -PsousCheck makes it "Sous Check" instead (see sousCheck above).
            applicationIdSuffix = if (sousCheck) ".check" else ".debug"
            resValue("string", "app_name", if (sousCheck) "Sous Check" else "Sous Dev")
            // The launcher icon's background (and splash disc): plum for Sous Dev, green for Sous
            // Check, so neither is mistaken for the release app's indigo on the home screen.
            resValue("color", "ic_launcher_bg_top", if (sousCheck) "#FF3F7A5E" else "#FF86617F")
            resValue("color", "ic_launcher_bg_bottom", if (sousCheck) "#FF24523C" else "#FF5B3D58")
            resValue("color", "ic_launcher_bg", if (sousCheck) "#FF326649" else "#FF745470")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    // MigrationTestHelper reads the exported schemas from the assets. Robolectric only sees the
    // tested variant's merged assets (test source set assets aren't packaged for unit tests), so
    // they go in the debug build; release builds don't carry them.
    sourceSets.getByName("debug").assets.directories.add("$projectDir/schemas")
}

kotlin {
    jvmToolchain(17)
}

// Robolectric's SDK 35+ sandboxes need a Java 21 runtime; code still compiles for 17.
tasks.withType<Test>().configureEach {
    javaLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(project(":engine"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.room.testing)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
