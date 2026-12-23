import java.io.StringReader
import java.time.Duration
import java.util.Properties
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent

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

// The app version. versionCode is derived from it as major * 10000 + minor * 100 + patch, so
// 1.0.0 is 10000 and 1.2.3 is 10203; the release workflow tags releases v<sousVersion>.
val sousVersion = "2.4.2"
val sousVersionCode: Int = run {
    val parts = sousVersion.split(".").map { it.toIntOrNull() }
    require(parts.size == 3 && parts.all { it != null && it >= 0 } && parts[1]!! < 100 && parts[2]!! < 100) {
        "sousVersion must be major.minor.patch with minor and patch below 100, was $sousVersion"
    }
    val (major, minor, patch) = parts.map { it!! }
    major * 10000 + minor * 100 + patch
}

// Release signing. The user-level Gradle property SOUS_RELEASE_KEYSTORE_PROPERTIES (e.g. in
// ~/.gradle/gradle.properties) points at a properties file outside the repo with storeFile,
// storePassword, keyAlias and keyPassword. Without the property or the file (CI, other machines)
// the release build is unsigned rather than failing. Never print the file's values.
val releaseSigningKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
val releaseSigning: Properties? = run {
    val path = providers.gradleProperty("SOUS_RELEASE_KEYSTORE_PROPERTIES").orNull?.takeIf { it.isNotBlank() }
    val text = path?.let { providers.fileContents(layout.projectDirectory.file(it)).asText.orNull }
    when {
        path == null -> logger.lifecycle("Release build unsigned: SOUS_RELEASE_KEYSTORE_PROPERTIES is not set.")
        text == null -> logger.lifecycle("Release build unsigned: the SOUS_RELEASE_KEYSTORE_PROPERTIES file doesn't exist.")
    }
    text?.let { Properties().apply { load(StringReader(it)) } }?.also { props ->
        val missing = releaseSigningKeys.filter { props.getProperty(it).isNullOrBlank() }
        require(missing.isEmpty()) { "The SOUS_RELEASE_KEYSTORE_PROPERTIES file is missing: ${missing.joinToString()}" }
        require(file(props.getProperty("storeFile")).isFile) {
            "The keystore named by storeFile in the SOUS_RELEASE_KEYSTORE_PROPERTIES file doesn't exist."
        }
    }
}

android {
    namespace = "com.asmahood.sous"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.asmahood.sous"
        minSdk = 34
        targetSdk = 37
        versionCode = sousVersionCode
        versionName = sousVersion

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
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
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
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
    compilerOptions {
        // The build stays warning-free: a new warning fails it.
        allWarningsAsErrors = true
    }
}

// Robolectric's SDK 35+ sandboxes need a Java 21 runtime; code still compiles for 17.
tasks.withType<Test>().configureEach {
    javaLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(21)
    }
    // Robolectric tests are slow to start but independent, so spread the test classes across
    // forks (each its own JVM and sandbox): 2 on a 4-core CI runner, 4 on an 8-core machine.
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)

    // Hangs fail fast and name the test (docs/TESTING.md, rule 7). Robolectric tests have a 60 s
    // limit each (SousTestRunner); runTest gives up after 30 s instead of its default 60 s; and the
    // task itself stops after 20 minutes, as a backstop for a hang neither can interrupt. A full
    // local run with 2 forks can take over 10 minutes; CI's job limit is tighter.
    systemProperty("kotlinx.coroutines.test.default_timeout", "30s")
    timeout = Duration.ofMinutes(20)

    // Print each failed or skipped test with its full stack trace, so a CI log names it.
    testLogging {
        events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
    }

    // After the run, print the slowest tests, to spot one creeping towards its limit. One listener
    // holds the durations: the configuration cache would give separate closures separate copies.
    addTestListener(object : TestListener {
        private val durations = mutableListOf<Pair<String, Long>>()

        override fun beforeSuite(suite: TestDescriptor) = Unit

        override fun beforeTest(testDescriptor: TestDescriptor) = Unit

        override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {
            synchronized(durations) {
                durations += "${testDescriptor.className}.${testDescriptor.name}" to result.endTime - result.startTime
            }
        }

        override fun afterSuite(suite: TestDescriptor, result: TestResult) {
            if (suite.parent != null) return
            val slowest = synchronized(durations) { durations.sortedByDescending { it.second }.take(10) }
            if (slowest.isEmpty()) return
            println("Slowest tests:")
            slowest.forEach { (name, millis) -> println("  %6d ms  %s".format(millis, name)) }
        }
    })
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(project(":engine"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.browser)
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
    implementation(libs.mlkit.genai.prompt)
    // Gemini through Firebase AI Logic (#341). No google-services plugin: Firebase is started at
    // runtime from values the user sets up on the phone, so no Firebase key is in the repo or APK.
    // App Check's debug provider is the per-phone allowlist (see GeminiProvider).
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.ai)
    implementation(libs.firebase.appcheck.debug)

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
