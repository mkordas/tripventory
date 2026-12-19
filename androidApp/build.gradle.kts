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

android {
    namespace = "io.tripventory.android"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.tripventory.app"
        minSdk = 24
        targetSdk = 36
        versionCode = 12
        versionName = "0.10.2"
        val escapedGoogleClientId = googleWebClientId.replace("\\", "\\\\").replace("\"", "\\\"")
        val escapedWebBaseUrl = webBaseUrl.replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$escapedGoogleClientId\"")
        buildConfigField("String", "TRIPVENTORY_WEB_BASE_URL", "\"$escapedWebBaseUrl\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // R8 shrinks and optimizes Kotlin/Compose/Ktor code and drops unused resources.
            // Library consumer rules cover reflection-based code; app-specific keeps live in proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures { compose = true; buildConfig = true }

    testOptions {
        animationsDisabled = true
    }
}

dependencies {
    implementation(project(":composeApp"))
    implementation(libs.androidx.activity.compose)

    androidTestImplementation(project(":shared"))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
