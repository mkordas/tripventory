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
require(!(webOnly && backendOnly)) {
    "Pass either -Ptripventory.webOnly=true or -Ptripventory.backendOnly=true, not both"
}
if (backendOnly) {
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
}

rootProject.name = "tripventory"
if (backendOnly) {
    include(":backend", ":shared")
} else if (webOnly) {
    include(":backend", ":shared", ":composeApp")
} else {
    include(":backend", ":shared", ":composeApp", ":androidApp", ":e2eTest")
}
