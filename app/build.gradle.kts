import java.security.KeyStore

plugins {
    // AGP 9 compiles Kotlin itself (built-in Kotlin); no kotlin-android plugin
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // The app's own @Serializable classes: sync.json (SyncData) and whats-new.json (WhatsNewEntry)
    alias(libs.plugins.kotlin.serialization)
}

// One version for the app: version.txt at the repository root, which release-please bumps
val gebitesVersion: String =
    providers
        .fileContents(rootProject.layout.projectDirectory.file("version.txt"))
        .asText.orNull
        ?.trim() ?: "0.1.0"
val gebitesVersionCode: Int =
    Regex("""(\d+)\.(\d+)\.(\d+)""")
        .matchEntire(gebitesVersion)
        .let { requireNotNull(it) { "version.txt holds no major.minor.patch version: $gebitesVersion" } }
        .destructured
        .let { (major, minor, patch) ->
            val (ma, mi, pa) = listOf(major, minor, patch).map(String::toInt)
            // Two digits each for minor and patch, and the code stays within Android's limit
            require(mi < 100 && pa < 100 && ma <= 2099) { "version $gebitesVersion does not fit the versionCode" }
            (ma * 10_000 + mi * 100 + pa).also { require(it > 0) { "version $gebitesVersion gives versionCode 0" } }
        }

// Release key: named by four Gradle properties kept outside the repository (~/.gradle/gradle.properties
// or ORG_GRADLE_PROJECT_<name> environment variables). With none set the release build signs with the
// debug key; with only some set, or a key that does not open, it fails before it signs
// (checkReleaseKey). Debug builds and tests never check it.
val releaseKeyProperties =
    listOf("gebites.keystore", "gebites.keystore.password", "gebites.key.alias", "gebites.key.password")
        .associateWith { providers.gradleProperty(it).orNull?.takeIf(String::isNotEmpty) }
val releaseKeySet = releaseKeyProperties.values.all { it != null }

// CI sets -Pgebites.requireReleaseKey=true: a key it cannot see then fails the build instead of signing with the
// debug key (a phone only installs an update signed with the key of the installed app)
val releaseKeyRequired = providers.gradleProperty("gebites.requireReleaseKey").orNull == "true"

android {
    namespace = "de.gebites.app"
    // Keep compileSdk and buildToolsVersion in sync with nix/android.nix
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "de.gebites.app"
        minSdk = 29
        targetSdk = 37
        versionCode = gebitesVersionCode
        versionName = gebitesVersion
        // Phones: MapLibre's x86 libraries would add 10 to 15 MB to the release APK
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // The server prefilled on First start: -Pgebites.serverUrl=https://... (empty: the player types it)
        val serverUrl = providers.gradleProperty("gebites.serverUrl").orNull.orEmpty()
        buildConfigField("String", "SERVER_URL", "\"$serverUrl\"")
        // Instrumented tests (app/src/androidTest), run by hand on a device or emulator: not part of `just check`
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseKeySet) {
            create("release") {
                storeFile = file(releaseKeyProperties.getValue("gebites.keystore")!!)
                storePassword = releaseKeyProperties.getValue("gebites.keystore.password")
                keyAlias = releaseKeyProperties.getValue("gebites.key.alias")
                keyPassword = releaseKeyProperties.getValue("gebites.key.password")
            }
        }
    }

    buildTypes {
        debug {
            // Also the emulator (`just emulator`, x86_64)
            ndk { abiFilters += "x86_64" }
        }
        release {
            // Not minified: R8 trouble (kotlinx.serialization in core, JTS, MapLibre's JNI) would only show on a
            // phone, and MapLibre's native libraries dominate the size anyway. A later switch needs at least
            // -dontwarn java.awt.**, javax.xml.stream.** and org.locationtech.jts.awt.**, plus keep rules for core's
            // @Serializable classes (checked through GebitesJson round trips)
            signingConfig = signingConfigs.getByName(if (releaseKeySet) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        warningsAsErrors = true
        // Version checks depend on the day the build runs, not on the code
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        // Phones only: the ABI filter drops x86 on purpose, ChromeOS is no target
        disable += "ChromeOsAbiSupport"
    }
}

// Fails a release build whose key is set only in part or does not open, before AGP's own checks, whose
// messages would name the keystore's path and the alias
val checkReleaseKey =
    tasks.register("checkReleaseKey") {
        val anySet = releaseKeyProperties.values.any { it != null }
        val missing = releaseKeyProperties.filterValues { it == null }.keys.joinToString()
        val keystore = releaseKeyProperties.getValue("gebites.keystore")?.let(::file)
        val storePassword = releaseKeyProperties.getValue("gebites.keystore.password")
        val alias = releaseKeyProperties.getValue("gebites.key.alias")
        val keyPassword = releaseKeyProperties.getValue("gebites.key.password")
        val required = releaseKeyRequired
        // Says which key signs the release APK, never its path or alias. Logged here, as this task runs on every
        // release build, also when the APK itself is up to date
        val line = "Release APK signed with the ${if (anySet) "release key" else "debug key"}"
        doLast {
            if (!anySet) {
                if (required) throw GradleException("Release key: required, but none of the four properties is set")
                logger.lifecycle(line)
                return@doLast
            }
            if (missing.isNotEmpty()) {
                throw GradleException("Release key: set all four properties or none; missing: $missing")
            }
            if (!keystore!!.isFile) throw GradleException("Release key: gebites.keystore names no file")
            val store =
                runCatching { KeyStore.getInstance(keystore, storePassword!!.toCharArray()) }.getOrNull()
                    ?: throw GradleException("Release key: the keystore does not open with gebites.keystore.password")
            runCatching { store.getKey(alias, keyPassword!!.toCharArray()) }.getOrNull()
                ?: throw GradleException(
                    "Release key: gebites.key.alias with gebites.key.password names no key in the keystore",
                )
            logger.lifecycle(line)
        }
    }

tasks
    .matching { it.name == "preReleaseBuild" || it.name == "validateSigningRelease" }
    .configureEach { dependsOn(checkReleaseKey) }

// WhatsNewTest and BoardStyleTest read these themselves: a change to them alone runs the tests again
tasks.withType<Test>().configureEach {
    inputs
        .files(
            "src/main/assets/whats-new.json",
            "src/main/assets/board-style.json",
            rootProject.file("version.txt"),
        ).withPropertyName("filesOfTests")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.maplibre.android)
    // Import from Health Connect (best effort; pulls in guava, about 3 to 4 MB)
    implementation(libs.androidx.health.connect)
    // The QR code of "Add a device" (MIT, pure Java, about 30 KB)
    implementation(libs.qrcodegen)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlin.test.junit)
}
