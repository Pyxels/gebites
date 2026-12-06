plugins {
    // AGP 9 compiles Kotlin itself (built-in Kotlin); no kotlin-android plugin
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // sync.json (SyncData) is the one @Serializable class of the app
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
        // Phones only (no emulator is used): MapLibre's x86 libraries would add 10 to 15 MB
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // The server prefilled on First start: -Pgebites.serverUrl=https://... (empty: the player types it)
        val serverUrl = providers.gradleProperty("gebites.serverUrl").orNull.orEmpty()
        buildConfigField("String", "SERVER_URL", "\"$serverUrl\"")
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

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
