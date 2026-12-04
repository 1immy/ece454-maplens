import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "edu.wisc.maplens.tracking"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core:model"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.serialization.json)
}

tasks.withType<Test>().configureEach {
    // Lets replay tests read data/fixtures (maps, recorded traces) without fragile relative paths.
    systemProperty("maplens.fixtures", rootProject.file("data/fixtures").absolutePath)
    // ...and reruns them when a fixture changes: without this a test run after editing only a
    // map (a .graph.json) reports the old pass, since Gradle sees no input of the test change.
    inputs.dir(rootProject.file("data/fixtures"))
        .withPropertyName("fixtures")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // Optional: a folder of scans pulled from the phone, replayed by OrientScanReplayTest.
    System.getenv("MAPLENS_SCANS")?.let { systemProperty("maplens.scans", it) }
}
