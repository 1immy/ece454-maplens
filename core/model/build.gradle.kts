import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Tree API only (no compiler plugin needed)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}

tasks.test {
    // Lets tests check every fixture in data/fixtures without fragile relative paths.
    systemProperty("maplens.fixtures", rootProject.file("data/fixtures").absolutePath)
    // ...and reruns them when a fixture changes: without this a test run after editing only a
    // map (a .graph.json) reports the old pass, since Gradle sees no input of the test change.
    inputs.dir(rootProject.file("data/fixtures"))
        .withPropertyName("fixtures")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
