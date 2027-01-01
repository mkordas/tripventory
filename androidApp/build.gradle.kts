plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val googleWebClientId = providers.gradleProperty("googleWebClientId")
    .orElse(providers.environmentVariable("GOOGLE_WEB_CLIENT_ID"))
    .orElse("")
    .get()
val webBaseUrl = providers.gradleProperty("tripventoryWebBaseUrl")
    .orElse(providers.environmentVariable("TRIPVENTORY_WEB_BASE_URL"))
    .orElse("")
    .get()
// Debug builds only: lets a physical phone reach a development backend, for example through "adb reverse".
val debugApiBaseUrl = providers.gradleProperty("tripventoryDebugApiBaseUrl").orElse("").get()
val releaseKeystorePath = providers.environmentVariable("ANDROID_KEYSTORE_FILE").orElse("").get()
val releaseKeystorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orElse("").get()
val releaseKeyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orElse("").get()
val releaseKeyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orElse("").get()
val releaseSigningValues = listOf(
    releaseKeystorePath,
    releaseKeystorePassword,
    releaseKeyAlias,
    releaseKeyPassword,
)
val hasReleaseSigningInput = releaseSigningValues.any { it.isNotBlank() }
if (hasReleaseSigningInput && releaseSigningValues.any { it.isBlank() }) {
    error("Android release signing requires ANDROID_KEYSTORE_FILE, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS, and ANDROID_KEY_PASSWORD")
}
val releaseKeystore = if (hasReleaseSigningInput) file(releaseKeystorePath) else null
if (hasReleaseSigningInput && releaseKeystore?.let { it.isFile && it.canRead() } != true) {
    error("ANDROID_KEYSTORE_FILE does not point to a readable keystore")
}

val mp4Preview = providers.gradleProperty("tripventory.mp4Preview").orNull == "true"
val phoneBuild = providers.gradleProperty("phoneBuild").orNull?.toInt()
if (phoneBuild != null) {
    require(phoneBuild in 1..2_000_000_000)
    require(webBaseUrl == "https://tripventory-test-424715901681.europe-west3.run.app")
    require(googleWebClientId.matches(Regex("[0-9]+-[a-zA-Z0-9_-]+[.]apps[.]googleusercontent[.]com")))
    require(!hasReleaseSigningInput) // The phone workflow signs separately.
}

val pulseMessaging = providers.gradleProperty("tripventory.pulseMessaging").orNull == "true" && !mp4Preview

android {
    if (pulseMessaging) sourceSets.getByName("release").manifest.srcFile("src/pulse/AndroidManifest.xml")
    sourceSets.getByName("main").kotlin.srcDir(if (pulseMessaging) "src/pulse/kotlin" else "src/noPulse/kotlin")
    namespace = "io.tripventory.android"
    if (mp4Preview) {
        require(phoneBuild == null && !hasReleaseSigningInput)
        sourceSets.getByName("main").manifest.srcFile("src/mp4Preview/AndroidManifest.xml")
    }
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.tripventory.app"
        minSdk = if (mp4Preview) 29 else 24
        targetSdk = 36
        versionCode = if (mp4Preview) 13 else phoneBuild ?: 12
        versionName = "0.10.2"
        val escapedGoogleClientId = googleWebClientId.replace("\\", "\\\\").replace("\"", "\\\"")
        val escapedWebBaseUrl = webBaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$escapedGoogleClientId\"")
        buildConfigField("String", "TRIPVENTORY_WEB_BASE_URL", "\"$escapedWebBaseUrl\"")
        buildConfigField("String", "DEBUG_API_BASE_URL", "\"\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (hasReleaseSigningInput) {
        signingConfigs {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (mp4Preview) {
                applicationIdSuffix = ".mp4preview"
                versionNameSuffix = "-mp4-test.2"
            }
            val escapedApiBaseUrl = debugApiBaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")
            buildConfigField("String", "DEBUG_API_BASE_URL", "\"$escapedApiBaseUrl\"")
        }
        release {
            if (phoneBuild != null) {
                applicationIdSuffix = ".phone"
                versionNameSuffix = "-test.$phoneBuild"
                buildConfigField("String", "DEBUG_API_BASE_URL", "\"$webBaseUrl\"")
            } else if (webBaseUrl == "https://tripventory.app") {
                // Use the same HTTPS API origin as the production Web client. The
                // separately signed .phone build above always targets the test project.
                buildConfigField("String", "DEBUG_API_BASE_URL", "\"https://tripventory.app\"")
            }
            // R8 shrinks and optimizes Kotlin/Compose/Ktor code and drops unused resources.
            // Library consumer rules cover reflection-based code; app-specific keeps live in proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    buildFeatures { compose = true; buildConfig = true }

    testOptions {
        animationsDisabled = true
    }
}

dependencies {
    if (pulseMessaging) implementation("com.google.firebase:firebase-messaging:24.1.2")
    implementation(project(":composeApp"))
    implementation(libs.androidx.activity.compose)

    androidTestImplementation(project(":shared"))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

if (mp4Preview) {
    androidComponents.beforeVariants(androidComponents.selector().withBuildType("release")) { it.enable = false }
}

// Keep synthetic device captures alongside the existing Android instrumentation reports.
val collectRadarStills = tasks.register<Sync>("collectRadarStills") {
    from(layout.buildDirectory.dir("outputs/connected_android_test_additional_output/debugAndroidTest/connected")) {
        include("**/radar-*.png")
    }
    into(layout.buildDirectory.dir("reports/radar"))
}
tasks.matching { it.name == "connectedDebugAndroidTest" }.configureEach {
    finalizedBy(collectRadarStills)
}
