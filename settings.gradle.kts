pluginManagement {
    resolutionStrategy {
        eachPlugin {
            // Resolve the Kotlin JVM plugin implementation from Maven Central directly.
            // This avoids relying on the plugin-marker redirect during fresh CI bootstraps.
            if (requested.id.id == "org.jetbrains.kotlin.jvm") {
                useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:${requested.version}")
            }
        }
    }
    repositories {
        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        mavenCentral()
    }
}

rootProject.name = "tripventory"
include(":backend", ":shared", ":composeApp", ":androidApp", ":e2eTest")
