plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        // The build stays warning-free: a new warning fails it.
        allWarningsAsErrors = true
    }
}

dependencies {
    api(libs.kotlinx.serialization.core)
    // Recipe import: HTML parsing and JSON-LD reading. Both pure JVM; no network code here.
    implementation(libs.jsoup)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(platform(libs.junit5.bom))
    testImplementation(libs.junit5.jupiter)
    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit5.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

// The engine is the riskiest logic, so CI fails under 90% line coverage. The model package
// is left out: it's mostly data classes and init checks, which have their own tests.
kover {
    reports {
        filters {
            excludes {
                packages("com.asmahood.sous.engine.model")
            }
        }
        verify {
            rule {
                minBound(90)
            }
        }
    }
}
