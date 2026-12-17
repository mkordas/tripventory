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
// CI builds the same production Wasm as the full project, without configuring native hosts.
val ciWebOnly = providers.gradleProperty("tripventory.ciWebOnly").map(String::toBoolean).getOrElse(false)
val backendOnly = providers.gradleProperty("tripventory.backendOnly").map(String::toBoolean).getOrElse(false)
val iosSimOnly = providers.gradleProperty("tripventory.iosSimOnly").map(String::toBoolean).getOrElse(false)
val jvmOnly = providers.gradleProperty("tripventory.jvmOnly").map(String::toBoolean).getOrElse(false)
require(listOf(webOnly, ciWebOnly, backendOnly, iosSimOnly, jvmOnly).count { it } <= 1) {
    "Pass at most one of -Ptripventory.webOnly=true, -Ptripventory.ciWebOnly=true, -Ptripventory.backendOnly=true, -Ptripventory.iosSimOnly=true, or -Ptripventory.jvmOnly=true"
}
if (backendOnly) {
    val excluded = listOf(":composeApp", ":androidApp", ":e2eTest", ":iosApp")
    val requested = gradle.startParameter.taskNames.filter { name -> excluded.any { name.startsWith("$it:") } }
    require(requested.isEmpty()) {
        "-Ptripventory.backendOnly=true excludes :composeApp, :androidApp and :e2eTest; drop the flag to run $requested"
    }
} else if (webOnly || ciWebOnly) {
    val excluded = listOf(":androidApp", ":e2eTest", ":iosApp")
    val requested = gradle.startParameter.taskNames.filter { name -> excluded.any { name.startsWith("$it:") } }
    require(requested.isEmpty()) {
        "Web-only builds exclude :androidApp, :iosApp and :e2eTest; drop the flag to run $requested"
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
if (backendOnly) {
    include(":backend", ":shared")
} else if (webOnly || ciWebOnly) {
    include(":backend", ":shared", ":composeApp")
} else if (iosSimOnly) {
    include(":shared", ":composeApp")
} else if (jvmOnly) {
    include(":backend", ":shared", ":composeApp")
} else {
    include(":backend", ":shared", ":composeApp", ":androidApp", ":e2eTest")
}
