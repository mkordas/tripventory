// TV-1005: owner-approved security pins for build-only tooling (Dependabot alerts).
// Remove an entry once the owning plugin (AGP, Kover, Kotlin) ships a fixed version.
buildscript {
    configurations.classpath {
        resolutionStrategy.eachDependency {
            val pin = mapOf(
                "com.google.guava:guava" to "33.7.2-jre",
                "org.bouncycastle:bcprov-jdk18on" to "1.85",
                "org.bouncycastle:bcpkix-jdk18on" to "1.85",
                "org.bouncycastle:bcutil-jdk18on" to "1.85",
                "org.freemarker:freemarker" to "2.3.35",
                "org.bitbucket.b_c:jose4j" to "0.9.6",
                "org.jdom:jdom2" to "2.0.6.1",
                "org.apache.httpcomponents:httpclient" to "4.5.14",
                "org.apache.commons:commons-lang3" to "3.18.0",
            )["${requested.group}:${requested.name}"]
            if (pin != null) useVersion(pin)
        }
    }
}

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.spring) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.jetbrains.compose) apply false
    alias(libs.plugins.kover) apply false
}

allprojects {
    group = "io.tripventory"
    version = "0.10.2-SNAPSHOT"

    // Tooling-only configurations (Android lint, Swift export worker); never the app runtime.
    val toolingPins = mapOf(
        "com.google.guava:guava" to "33.7.2-jre",
        "org.bouncycastle:bcprov-jdk18on" to "1.85",
        "org.bouncycastle:bcpkix-jdk18on" to "1.85",
        "org.bouncycastle:bcutil-jdk18on" to "1.85",
        "org.apache.httpcomponents:httpclient" to "4.5.14",
        "org.apache.commons:commons-lang3" to "3.18.0",
        "io.opentelemetry:opentelemetry-api" to "1.67.0",
        "io.opentelemetry:opentelemetry-context" to "1.67.0",
    )
    configurations.matching { it.name == "androidLintTool" || it.name == "swiftExportClasspathResolvable" }.configureEach {
        resolutionStrategy.eachDependency {
            toolingPins["${requested.group}:${requested.name}"]?.let { useVersion(it) }
        }
    }
}

tasks.register("verifyKotlinOnly") {
    group = "verification"
    val forbiddenSources = layout.projectDirectory.asFileTree.matching {
        include("**/*.java", "**/*.ts", "**/*.tsx", "**/pom.xml")
        exclude("**/build/**", "**/.gradle/**")
    }
    doLast {
        val forbidden = forbiddenSources.files
        check(forbidden.isEmpty()) { "Unexpected non-Kotlin product source/build files: $forbidden" }
    }
}


tasks.register("verifyStaticDataPolicy") {
    group = "verification"
    description = "Enforces docs/architecture/STATIC_DATA_STORAGE.md guardrails (no large Kotlin data literals, no java.util.Properties, no committed bulk dumps)."
    val productKotlinSources = layout.projectDirectory.asFileTree.matching {
        include("*/src/*Main/**/*.kt", "*/src/main/**/*.kt")
        exclude("**/build/**", "**/.gradle/**")
    }
    val committedBulkArchives = layout.projectDirectory.asFileTree.matching {
        include("*/src/**/*.zip", "*/src/**/*.gz", "*/src/**/*.tar", "*/src/**/*.pmtiles", "*/src/**/*.sqlite", "*/src/**/*.db")
        exclude("**/build/**", "**/.gradle/**")
    }
    val srcResources = layout.projectDirectory.asFileTree.matching {
        include("*/src/*/resources/**", "*/src/*/composeResources/**")
        exclude("**/build/**", "**/.gradle/**")
    }
    val requiredResourceFiles = listOf(
        "composeApp/src/commonMain/composeResources/files/map/world_territories.bin",
        "composeApp/src/commonMain/composeResources/files/i18n/en.properties",
        "composeApp/src/commonMain/composeResources/files/i18n/pl.properties",
        "composeApp/src/commonMain/composeResources/files/i18n/de.properties",
        "composeApp/src/commonMain/composeResources/files/i18n/es.properties",
        "composeApp/src/commonMain/composeResources/files/i18n/fr.properties",
        "composeApp/src/commonMain/composeResources/files/i18n/it.properties",
        "composeApp/src/commonMain/composeResources/files/i18n/pt.properties",
        "backend/src/main/resources/catalogue/country-classifications.properties",
        "backend/src/main/resources/catalogue/special-territory-rules.json",
        "backend/src/main/resources/catalogue/sets/manifest.json",
        "backend/src/main/resources/catalogue/sets-i18n/en.properties",
        "backend/src/main/resources/catalogue/sets-i18n/pl.properties",
        "backend/src/main/resources/catalogue/sets-i18n/de.properties",
        "backend/src/main/resources/catalogue/sets-i18n/es.properties",
        "backend/src/main/resources/catalogue/sets-i18n/fr.properties",
        "backend/src/main/resources/catalogue/sets-i18n/it.properties",
        "backend/src/main/resources/catalogue/sets-i18n/pt.properties",
        "backend/src/main/resources/catalogue/iso-territories.json",
        "backend/src/main/resources/catalogue/territories-i18n/en.properties",
        "backend/src/main/resources/catalogue/territories-i18n/pl.properties",
        "backend/src/main/resources/catalogue/territories-i18n/de.properties",
        "backend/src/main/resources/catalogue/territories-i18n/es.properties",
        "backend/src/main/resources/catalogue/territories-i18n/fr.properties",
        "backend/src/main/resources/catalogue/territories-i18n/it.properties",
        "backend/src/main/resources/catalogue/territories-i18n/pt.properties",
        "composeApp/src/commonMain/composeResources/files/territories/en.properties",
        "composeApp/src/commonMain/composeResources/files/territories/pl.properties",
        "composeApp/src/commonMain/composeResources/files/territories/de.properties",
        "composeApp/src/commonMain/composeResources/files/territories/es.properties",
        "composeApp/src/commonMain/composeResources/files/territories/fr.properties",
        "composeApp/src/commonMain/composeResources/files/territories/it.properties",
        "composeApp/src/commonMain/composeResources/files/territories/pt.properties"
    ).map { layout.projectDirectory.file(it).asFile }
    val rootDir = layout.projectDirectory.asFile

    doLast {
        val maxKotlinBytes = 65_536L
        val maxResourceBytes = 524_288L

        // Early warning only (not a failure): product files above 52 KB, approaching the 64 KB hard limit above (TV-201).
        val warnKotlinBytes = 53_248L
        val nearLimitKotlin = productKotlinSources.files.filter { it.length() > warnKotlinBytes }
        if (nearLimitKotlin.isNotEmpty()) {
            logger.warn(
                "Product Kotlin sources above ${warnKotlinBytes / 1024} KB (hard limit ${maxKotlinBytes / 1024} KB): " +
                    nearLimitKotlin.sortedBy { it.relativeTo(rootDir).path }.joinToString { "${it.relativeTo(rootDir)} (${it.length()} bytes)" }
            )
        }

        val oversizedKotlin = productKotlinSources.files.filter { it.length() > maxKotlinBytes }
        check(oversizedKotlin.isEmpty()) {
            "Product Kotlin source exceeds ${maxKotlinBytes / 1024} KB static-data guardrail (see docs/architecture/STATIC_DATA_STORAGE.md): " +
                oversizedKotlin.joinToString { "${it.relativeTo(rootDir)} (${it.length()} bytes)" }
        }

        val javaPropertiesUsages = productKotlinSources.files.filter { file ->
            file.useLines(Charsets.UTF_8) { lines ->
                lines.any { line ->
                    val trimmed = line.trimStart()
                    !trimmed.startsWith("//") && !trimmed.startsWith("*") && !trimmed.startsWith("/*") &&
                        trimmed.contains("java.util.Properties")
                }
            }
        }
        check(javaPropertiesUsages.isEmpty()) {
            "Use io.tripventory.shared.resources.Utf8Properties instead of java.util.Properties: " +
                javaPropertiesUsages.joinToString { it.relativeTo(rootDir).path }
        }

        val archives = committedBulkArchives.files
        check(archives.isEmpty()) {
            "Bulk data archives must not be committed under src/ (see docs/architecture/STATIC_DATA_STORAGE.md): $archives"
        }

        val oversizedResources = srcResources.files.filter { it.length() > maxResourceBytes }
        check(oversizedResources.isEmpty()) {
            "Static resource exceeds ${maxResourceBytes / 1024} KB inline-resource guardrail (move heavy dumps/media out of git): " +
                oversizedResources.joinToString { "${it.relativeTo(rootDir)} (${it.length()} bytes)" }
        }

        val missingRequired = requiredResourceFiles.filterNot { it.isFile && it.length() > 0L }
        check(missingRequired.isEmpty()) {
            "Missing required externalized static data files: " +
                missingRequired.joinToString { it.relativeTo(rootDir).path }
        }

        val territoryLocales = listOf("en", "pl", "de", "es", "fr", "it", "pt")
        territoryLocales.forEach { lang ->
            val backendPack = rootDir.resolve("backend/src/main/resources/catalogue/territories-i18n/$lang.properties")
            val clientPack = rootDir.resolve("composeApp/src/commonMain/composeResources/files/territories/$lang.properties")
            check(backendPack.readText(Charsets.UTF_8) == clientPack.readText(Charsets.UTF_8)) {
                "Territory localization pack drifted between backend and composeApp for locale '$lang'"
            }
        }
    }
}

tasks.register("verifyJvm") {
    group = "verification"
    description = "Runs shared domain, Compose reducer/client and backend unit/integration tests."
    dependsOn(":shared:jvmTest", ":composeApp:jvmTest", ":backend:test", "verifyKotlinOnly", "verifyStaticDataPolicy")
}

tasks.register("verifyAndroidBuild") {
    group = "verification"
    description = "Builds the Android debug APK."
    dependsOn(":androidApp:assembleDebug")
}

tasks.register("verifyAndroidDevice") {
    group = "verification"
    description = "Runs Android instrumentation smoke tests on a connected emulator or device."
    dependsOn(":androidApp:connectedDebugAndroidTest")
}

tasks.register("linkIosSimulator") {
    group = "verification"
    description = "Compiles the shared Kotlin/Native framework for Apple Silicon iOS Simulator."
    dependsOn(":composeApp:linkDebugFrameworkIosSimulatorArm64")
}

tasks.register<Exec>("runLocalWebE2E") {
    group = "verification"
    description = "Starts PostGIS, the Kotlin backend and Compose Wasm UI, then runs the Playwright suite."
    commandLine("bash", layout.projectDirectory.file("scripts/run-web-e2e.sh").asFile.absolutePath)
}


tasks.register<Exec>("verifyIosXcode") {
    group = "verification"
    description = "Builds the Xcode app and runs its iOS Simulator UI launch test (macOS + Xcode 27)."
    commandLine("bash", layout.projectDirectory.file("scripts/run-ios-xcode-tests.sh").asFile.absolutePath)
}
