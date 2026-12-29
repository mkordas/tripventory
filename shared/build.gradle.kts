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

// Project the same versioned source rows used by the server into all offline targets.
val aviationCatalogues = tasks.register("generateAviationCatalogues") {
    val source = rootProject.layout.projectDirectory.dir("backend/src/main/resources/catalogue")
    val output = layout.buildDirectory.dir("generated/aviation/commonMain")
    val carriers = source.file("airlines.tsv")
    val editions = source.file("airport-collector-editions.tsv")
    inputs.files(carriers, editions)
    outputs.dir(output)
    doLast {
        fun rows(input: File, width: Int): String = input.readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.drop(1)
            .joinToString("\n") { it.split('\t').take(width).joinToString("\t") }
            .also { require('$' !in it && '"' !in it && '\\' !in it) }
        val file = output.get().file("AviationSourceRows.kt").asFile
        file.parentFile.mkdirs()
        val quote = "\"".repeat(3)
        file.writeText("package io.tripventory.shared.flight\n" +
            "internal const val carrierRows = " + quote + rows(carriers.asFile, 6) + quote + "\n" +
            "internal const val editionRows = " + quote + rows(editions.asFile, 3) + quote + "\n")
    }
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
        commonMain.get().kotlin.srcDir(aviationCatalogues)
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
