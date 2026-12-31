plugins {
    id("org.jetbrains.kotlin.jvm")
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // Tessera's own backup format (app.tessera.logic.backup); the same library the app uses
    implementation(libs.serialization.json)
    testImplementation(libs.junit)
    // only for NeoRealBackupTest (reads the launcher DB of a private backup if present)
    testImplementation("org.xerial:sqlite-jdbc:3.53.4.0")
}
