import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

kotlin {
    jvmToolchain(21)
}

// Release signing: a git-ignored keystore.properties in the repository root (storeFile, storePassword,
// keyAlias, keyPassword; storeFile relative to the root or absolute), or the environment variables
// TESSERA_KEYSTORE_FILE, TESSERA_KEYSTORE_PASSWORD, TESSERA_KEYSTORE_ALIAS, TESSERA_KEYSTORE_KEY_PASSWORD
// (CI). Without either, release builds are unsigned (F-Droid signs them with its own key).
val signing: Map<String, String> = run {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) {
        val p = Properties().apply { f.inputStream().use { load(it) } }
        listOf("storeFile", "storePassword", "keyAlias", "keyPassword").associateWith { p.getProperty(it).orEmpty() }
    } else mapOf(
        "storeFile" to System.getenv("TESSERA_KEYSTORE_FILE").orEmpty(),
        "storePassword" to System.getenv("TESSERA_KEYSTORE_PASSWORD").orEmpty(),
        "keyAlias" to System.getenv("TESSERA_KEYSTORE_ALIAS").orEmpty(),
        "keyPassword" to System.getenv("TESSERA_KEYSTORE_KEY_PASSWORD").orEmpty(),
    )
}

// "owner/name" of the GitHub repository that "Report on GitHub" opens issues in (gradle.properties).
val githubRepo: String = providers.gradleProperty("tessera.githubRepo").getOrElse("Jacksoor/Tessera")

android {
    namespace = "app.tessera.launcher"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.tessera.launcher"
        minSdk = 30
        targetSdk = 36
        // Set by tools/release.sh; F-Droid's update check reads these two lines.
        versionCode = 100
        versionName = "1.0.0"
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
        // Builds with a local overlay (below) are personal "Dev builds": same app and key, marked as such.
        val devBuild = rootProject.file("local-overlay").isDirectory
        buildConfigField("boolean", "DEV_BUILD", devBuild.toString())
        // Each Dev build names its commit, so shared APKs and reports can be told apart:
        // 1.0.0-dev.3+ba75e51 = 3 commits after v1.0.0 at ba75e51 (+…-dirty: uncommitted changes).
        if (devBuild) versionNameSuffix = "-dev" + devBuildId()
    }

    signingConfigs {
        if (signing.getValue("storeFile").isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(signing.getValue("storeFile"))
                storePassword = signing.getValue("storePassword")
                keyAlias = signing.getValue("keyAlias")
                keyPassword = signing.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Per-app language (Android 13+): the locale list is generated from the values-xx folders;
    // res/resources.properties names the language of the default resources.
    androidResources {
        generateLocaleConfig = true
    }
    // The dependency list AGP embeds is encrypted for Google Play only; F-Droid asks to leave it out.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// Optional, git-ignored local overlay (see CONTRIBUTING.md, "Local overlay"): when the folder
// local-overlay/ exists in the repository root, its src/main/java (Kotlin/Java) and
// src/main/AndroidManifest.xml are added to every variant. Public builds and CI don't have it.
val localOverlay = rootProject.file("local-overlay")
if (localOverlay.isDirectory) {
    logger.lifecycle("Tessera: building with the local overlay in ${localOverlay.name}/")
    androidComponents {
        onVariants { variant ->
            val java = File(localOverlay, "src/main/java")
            if (java.isDirectory) variant.sources.kotlin?.addStaticSourceDirectory(java.path)
            val manifest = File(localOverlay, "src/main/AndroidManifest.xml")
            if (manifest.isFile) variant.sources.manifests.addStaticManifestFile(manifest.path)
        }
    }
}

dependencies {
    implementation(project(":logic"))
    implementation(libs.core.ktx)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.compose)
    implementation(libs.coroutines.android)
    implementation(libs.datastore.preferences)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.serialization.json)
    implementation(libs.accompanist.drawablepainter)
    implementation(libs.graphics.shapes)
    // Installs the Compose libraries' bundled baseline profiles for sideloaded release APKs.
    implementation(libs.profileinstaller)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}

/** ".<commits since the last v* tag>+<short hash>[-dirty]" from git describe; empty when git can't tell. */
fun devBuildId(): String {
    val described = runCatching {
        providers.exec {
            commandLine("git", "describe", "--tags", "--match", "v*", "--long", "--dirty", "--abbrev=7")
            workingDir = rootDir
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim()
    }.getOrDefault("")
    val m = Regex("""-(\d+)-g([0-9a-f]+)(-dirty)?$""").find(described) ?: return ""
    val (count, hash, dirty) = m.destructured
    return ".$count+$hash$dirty"
}
