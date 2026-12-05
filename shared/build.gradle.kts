import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
}

abstract class GenerateTopSightsCatalogTask : DefaultTask() {
    @get:InputDirectory
    abstract val resourcesDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    private fun md5Uuid(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }

    private fun loadProperties(file: File): Properties {
        require(file.isFile) { "Missing sights properties file: ${file.absolutePath}" }
        return Properties().apply {
            InputStreamReader(file.inputStream(), StandardCharsets.UTF_8).use { load(it) }
        }
    }

    private fun kotlinString(value: String): String =
        "\"" + value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("$", "\\$")
            .replace("\n", "\\n")
            .replace("\r", "") + "\""

    @TaskAction
    fun generate() {
        val dir = resourcesDir.get().asFile
        val catalogProps = loadProperties(File(dir, "sights_catalog.properties"))
        val languages = listOf("en", "pl", "de", "es", "fr", "it", "pt")
        val langProps = languages.associateWith { lang -> loadProperties(File(dir, "sights_$lang.properties")) }

        val slugs = catalogProps.getProperty("sights")
            ?.split(",")
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?: error("sights key missing in sights_catalog.properties")

        val allCountryCodes = linkedSetOf<String>()
        val targetPackageDir = File(outputDir.get().asFile, "io/tripventory/shared/catalog")
        targetPackageDir.mkdirs()
        val outFile = File(targetPackageDir, "GeneratedTopSightsCatalogData.kt")

        val sb = StringBuilder()
        sb.appendLine("package io.tripventory.shared.catalog")
        sb.appendLine()
        sb.appendLine("internal object GeneratedTopSightsCatalogData {")
        sb.appendLine("    val entries: List<TopSightDefinition> = listOf(")

        slugs.forEachIndexed { idx, slug ->
            val rank = catalogProps.getProperty("$slug.rank")?.trim()?.toIntOrNull()
                ?: error("Invalid or missing rank for sight '$slug'")
            val category = catalogProps.getProperty("$slug.category")?.trim()
                ?.takeIf { it == "CULTURAL" || it == "NATURAL" }
                ?: error("Invalid or missing category for sight '$slug'")
            val countries = catalogProps.getProperty("$slug.countries")
                ?.split(",")?.map(String::trim)?.filter(String::isNotEmpty)
                ?.takeIf { it.isNotEmpty() }
                ?: error("Missing countries for sight '$slug'")
            allCountryCodes.addAll(countries)
            val lat = catalogProps.getProperty("$slug.lat")?.trim()?.toDoubleOrNull()
                ?: error("Invalid or missing lat for sight '$slug'")
            val lon = catalogProps.getProperty("$slug.lon")?.trim()?.toDoubleOrNull()
                ?: error("Invalid or missing lon for sight '$slug'")
            val asset = catalogProps.getProperty("$slug.asset")?.trim()?.takeIf { it.isNotEmpty() }
                ?: error("Missing asset for sight '$slug'")

            val geoId = md5Uuid("TRIPVENTORY_SIGHT:$slug")
            val entryId = md5Uuid("TRIPVENTORY_TOP_1000:$slug")

            val namesLiteral = languages.joinToString(", ") { lang ->
                val v = langProps.getValue(lang).getProperty("$slug.name")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: error("Missing $slug.name in sights_$lang.properties")
                "${kotlinString(lang)} to ${kotlinString(v)}"
            }
            val descLiteral = languages.joinToString(", ") { lang ->
                val v = langProps.getValue(lang).getProperty("$slug.description")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: error("Missing $slug.description in sights_$lang.properties")
                "${kotlinString(lang)} to ${kotlinString(v)}"
            }
            val countriesLiteral = countries.joinToString(", ") { kotlinString(it) }
            val comma = if (idx < slugs.lastIndex) "," else ""
            sb.appendLine("        TopSightDefinition(")
            sb.appendLine("            slug = ${kotlinString(slug)},")
            sb.appendLine("            geoEntityId = ${kotlinString(geoId)},")
            sb.appendLine("            catalogEntryId = ${kotlinString(entryId)},")
            sb.appendLine("            rank = $rank,")
            sb.appendLine("            categoryCode = ${kotlinString(category)},")
            sb.appendLine("            countryCodes = listOf($countriesLiteral),")
            sb.appendLine("            latitude = $lat,")
            sb.appendLine("            longitude = $lon,")
            sb.appendLine("            illustrationAssetKey = ${kotlinString(asset)},")
            sb.appendLine("            localizedNames = mapOf($namesLiteral),")
            sb.appendLine("            localizedDescriptions = mapOf($descLiteral)")
            sb.appendLine("        )$comma")
        }
        sb.appendLine("    )")
        sb.appendLine()
        sb.appendLine("    val countryNamesByLanguage: Map<String, Map<String, String>> = mapOf(")
        languages.forEachIndexed { lIdx, lang ->
            val props = langProps.getValue(lang)
            val entriesLiteral = allCountryCodes.joinToString(", ") { code ->
                val name = props.getProperty("country.$code")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: error("Missing country.$code in sights_$lang.properties")
                "${kotlinString(code)} to ${kotlinString(name)}"
            }
            val comma = if (lIdx < languages.lastIndex) "," else ""
            sb.appendLine("        ${kotlinString(lang)} to mapOf($entriesLiteral)$comma")
        }
        sb.appendLine("    )")
        sb.appendLine("}")
        outFile.writeText(sb.toString(), StandardCharsets.UTF_8)
    }
}

val generateTopSightsCatalog = tasks.register<GenerateTopSightsCatalogTask>("generateTopSightsCatalog") {
    resourcesDir.set(layout.projectDirectory.dir("src/commonMain/resources/sights"))
    outputDir.set(layout.buildDirectory.dir("generated/sights/commonMain/kotlin"))
}

kotlin {
    jvmToolchain(21)
    jvm()

    android {
        namespace = "io.tripventory.shared"
        compileSdk = 36
        minSdk = 24
    }

    iosArm64()
    iosSimulatorArm64()

    wasmJs {
        browser()
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generateTopSightsCatalog.flatMap { it.outputDir })
            dependencies {
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.multiplatform.settings.no.arg)
                implementation(libs.kotlinx.coroutines.core)
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotest.property)
            implementation(libs.kotest.framework.engine)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test.junit5)
            implementation(libs.junit.jupiter.api)
            implementation(libs.kotest.runner.junit5)
            runtimeOnly(libs.junit.jupiter.engine)
            runtimeOnly(libs.junit.platform.launcher)
        }
    }
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
