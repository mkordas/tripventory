pluginManagement {
    resolutionStrategy {
        eachPlugin {
            // Resolve the Kotlin JVM plugin implementation from Maven Central directly.
            // This avoids relying on the plugin-marker redirect during fresh CI bootstraps.
            if (requested.id.id == "org.jetbrains.kotlin.jvm") {
                useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:${requested.version}")
            }
            // Android 9 plugin marker resolution is not available consistently in fresh CI.
            // Resolve both Android plugin IDs directly to the same pinned implementation.
            if (requested.id.id == "com.android.application" ||
                requested.id.id == "com.android.kotlin.multiplatform.library"
            ) {
                useModule("com.android.tools.build:gradle:${requested.version}")
            }
        }
    }
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("android\\.arch.*")
            }
        }
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    // Kotlin's JS/Wasm Node plugin registers its Node distribution Ivy repository at project level.
    // No product module declares repositories; allow that toolchain repository while keeping
    // dependency repositories centralized below.
    repositoriesMode.set(RepositoriesMode.PREFER_PROJECT)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("android\\.arch.*")
            }
        }
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
    }
}

val webOnly = providers.gradleProperty("tripventory.webOnly").map(String::toBoolean).getOrElse(false)
val backendOnly = providers.gradleProperty("tripventory.backendOnly").map(String::toBoolean).getOrElse(false)
val iosSimOnly = providers.gradleProperty("tripventory.iosSimOnly").map(String::toBoolean).getOrElse(false)
val jvmOnly = providers.gradleProperty("tripventory.jvmOnly").map(String::toBoolean).getOrElse(false)
val androidOnly = providers.gradleProperty("tripventory.androidOnly").map(String::toBoolean).getOrElse(false)
val e2eOnly = providers.gradleProperty("tripventory.e2eOnly").map(String::toBoolean).getOrElse(false)
require(listOf(webOnly, backendOnly, iosSimOnly, jvmOnly, e2eOnly, androidOnly).count { it } <= 1) {
    "Pass at most one of -Ptripventory.webOnly=true, -Ptripventory.backendOnly=true, -Ptripventory.iosSimOnly=true, -Ptripventory.jvmOnly=true, -Ptripventory.e2eOnly=true, or -Ptripventory.androidOnly=true"
}
if (e2eOnly) {
    val excluded = listOf(":backend", ":composeApp", ":androidApp", ":iosApp")
    val requested = gradle.startParameter.taskNames.filter { name -> excluded.any { name.startsWith("$it:") } }
    require(requested.isEmpty()) {
        "-Ptripventory.e2eOnly=true requires a prebuilt backend and web distribution; drop the flag to run $requested"
    }
} else if (backendOnly) {
    val excluded = listOf(":composeApp", ":androidApp", ":e2eTest", ":iosApp")
    val requested = gradle.startParameter.taskNames.filter { name -> excluded.any { name.startsWith("$it:") } }
    require(requested.isEmpty()) {
        "-Ptripventory.backendOnly=true excludes :composeApp, :androidApp and :e2eTest; drop the flag to run $requested"
    }
} else if (webOnly) {
    val excluded = listOf(":androidApp", ":e2eTest", ":iosApp")
    val requested = gradle.startParameter.taskNames.filter { name -> excluded.any { name.startsWith("$it:") } }
    require(requested.isEmpty()) {
        "-Ptripventory.webOnly=true excludes :androidApp and :e2eTest; drop the flag to run $requested"
    }
} else if (androidOnly) {
    val excluded = listOf(":backend", ":e2eTest", ":iosApp")
    val incompatibleRoot = setOf("verifyJvm", "linkIosSimulator")
    val requested = gradle.startParameter.taskNames.filter { name ->
        name.removePrefix(":") in incompatibleRoot ||
            excluded.any { name.startsWith("$it:") || ":$name".startsWith("$it:") }
    }
    require(requested.isEmpty()) {
        "-Ptripventory.androidOnly=true excludes :backend, :e2eTest, and iOS verification; drop the flag to run $requested"
    }
} else if (iosSimOnly) {
    val excluded = listOf(":backend", ":androidApp", ":e2eTest")
    val requested = gradle.startParameter.taskNames.filter { name -> excluded.any { name.startsWith("$it:") } }
    require(requested.isEmpty()) {
        "-Ptripventory.iosSimOnly=true excludes :backend, :androidApp and :e2eTest; drop the flag to run $requested"
    }
} else if (jvmOnly) {
    val excluded = listOf(":androidApp", ":e2eTest", ":iosApp")
    val requested = gradle.startParameter.taskNames.filter { name -> excluded.any { name.startsWith("$it:") } }
    require(requested.isEmpty()) {
        "-Ptripventory.jvmOnly=true excludes :androidApp, :e2eTest and :iosApp; drop the flag to run $requested"
    }
}

rootProject.name = "tripventory"
if (e2eOnly) {
    include(":shared", ":e2eTest")
} else if (backendOnly) {
    include(":backend", ":shared")
} else if (webOnly) {
    include(":backend", ":shared", ":composeApp")
} else if (androidOnly) {
    include(":shared", ":composeApp", ":androidApp")
} else if (iosSimOnly) {
    include(":shared", ":composeApp")
} else if (jvmOnly) {
    include(":backend", ":shared", ":composeApp")
} else {
    include(":backend", ":shared", ":composeApp", ":androidApp", ":e2eTest")
}
