plugins {
    id("org.jetbrains.kotlin.jvm")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation(libs.junit)
    // only for NeoRealBackupTest (reads the launcher DB of a private backup if present)
    testImplementation("org.xerial:sqlite-jdbc:3.53.4.0")
}
