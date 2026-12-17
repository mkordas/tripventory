import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import org.gradle.api.plugins.ExtensionAware

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

val webOnly = providers.gradleProperty("tripventory.webOnly").map(String::toBoolean).getOrElse(false)
val backendOnly = providers.gradleProperty("tripventory.backendOnly").map(String::toBoolean).getOrElse(false)
val iosSimOnly = providers.gradleProperty("tripventory.iosSimOnly").map(String::toBoolean).getOrElse(false)
val jvmOnly = providers.gradleProperty("tripventory.jvmOnly").map(String::toBoolean).getOrElse(false)
val e2eOnly = providers.gradleProperty("tripventory.e2eOnly").map(String::toBoolean).getOrElse(false)
val enableCoverage = providers.gradleProperty("tripventory.coverage").map(String::toBoolean).getOrElse(false) ||
    gradle.startParameter.taskNames.any { it.contains("kover", ignoreCase = true) }
if (!webOnly && !backendOnly && !iosSimOnly && !jvmOnly && !e2eOnly) {
    apply(plugin = libs.plugins.android.kotlin.multiplatform.library.get().pluginId)
}
if (enableCoverage && !webOnly && !backendOnly && !iosSimOnly) {
    apply(plugin = libs.plugins.kover.get().pluginId)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // expect/actual classes (PlatformBlobStorage) are still Beta in Kotlin 2.5; opt in explicitly rather than warn on every build.
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    if (!iosSimOnly) {
        jvm()
    }

    if (!webOnly && !backendOnly && !iosSimOnly && !jvmOnly && !e2eOnly) {
        (this as ExtensionAware).extensions.configure<KotlinMultiplatformAndroidLibraryExtension>("android") {
            namespace = "io.tripventory.shared"
            compileSdk = 36
            minSdk = 24
        }

        iosArm64()
        iosSimulatorArm64()
    } else if (iosSimOnly) {
        iosSimulatorArm64()
    }

    if (!backendOnly && !iosSimOnly && !jvmOnly && !e2eOnly) {
        wasmJs {
            browser()
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.multiplatform.settings.no.arg)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.kotlin.test)
            implementation(libs.kotest.property)
            implementation(libs.kotest.framework.engine)
        }
        if (!iosSimOnly) {
            jvmTest.dependencies {
                implementation(libs.kotlin.test.junit5)
                implementation(libs.junit.jupiter.api)
                implementation(libs.kotest.runner.junit5)
                runtimeOnly(libs.junit.jupiter.engine)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }
    }
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
