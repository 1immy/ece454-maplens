import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "edu.wisc.maplens"
    compileSdk = 35

    defaultConfig {
        applicationId = "edu.wisc.maplens"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        // Debug-signed but not debuggable: ART runs the parser's pixel loops about 1.5 times
        // faster than in a debug build (Pixel 7a, Nov 14). Install with :app:installFast.
        create("fast") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            matchingFallbacks += "release"
        }
    }

    // The same app on two devices: the phone, and the temi guide robot's own screen (a kiosk by
    // the elevators, docs/temi-integration.md). Only the temi build carries temi's SDK.
    flavorDimensions += "device"
    productFlavors {
        create("phone") {
            dimension = "device"
            isDefault = true
        }
        create("temi") {
            dimension = "device"
            applicationIdSuffix = ".temi"
            versionNameSuffix = "-temi"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets {
        getByName("main") {
            // Verified map graphs + straightened images, loaded with MapAssets.
            assets.srcDir(rootProject.file("data/fixtures/maps"))
        }
    }
}

// temi is installed from a laptop in debug; its fast and release builds would only slow CI.
androidComponents {
    beforeVariants(selector().withFlavor("device" to "temi")) { variant ->
        variant.enable = variant.buildType == "debug"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":mapparse"))
    implementation(project(":tracking"))
    implementation(project(":routing"))
    implementation(project(":guidance"))

    // Poster capture and scan-to-orient (ADR 0006).
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.text.recognition)
    // JSON lines to the temi companion app (robot/RobotProtocol.kt); same library as core/model.
    implementation(libs.kotlinx.serialization.json)
    // QR codes: temi shows one to pair, the phone reads it (pure Java, no model download).
    implementation(libs.zxing.core)
    // temi's robot SDK, in the temi build only (it adds a content provider and appcompat).
    "temiImplementation"(libs.temi.sdk)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}

tasks.withType<Test>().configureEach {
    // Lets replay tests read data/fixtures (recorded traces) without fragile relative paths.
    systemProperty("maplens.fixtures", rootProject.file("data/fixtures").absolutePath)
    // ...and reruns them when a fixture changes: without this a test run after editing only a
    // map (a .graph.json) reports the old pass, since Gradle sees no input of the test change.
    inputs.dir(rootProject.file("data/fixtures"))
        .withPropertyName("fixtures")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // Optional: a live walk pulled from the phone, replayed by LiveWalkReplayTest.
    System.getenv("MAPLENS_WALK")?.let { systemProperty("maplens.walk", it) }
    System.getenv("MAPLENS_WALK_FACING")?.let { systemProperty("maplens.walk.facing", it) }
    System.getenv("MAPLENS_WALK_ROOM")?.let { systemProperty("maplens.walk.room", it) }
    testLogging.showStandardStreams = System.getenv("MAPLENS_WALK") != null
}
