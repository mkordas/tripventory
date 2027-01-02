import java.security.MessageDigest
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import org.gradle.api.plugins.ExtensionAware

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.jetbrains.compose)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val webOnly = providers.gradleProperty("tripventory.webOnly").map(String::toBoolean).getOrElse(false)
val funnelWireTest = providers.gradleProperty("tripventory.funnelWireTest").map(String::toBoolean).getOrElse(false)
val webOnlyPreserveWebpack = providers.gradleProperty("tripventory.webOnlyPreserveWebpack")
    .map(String::toBoolean).getOrElse(false)
val iosSimOnly = providers.gradleProperty("tripventory.iosSimOnly").map(String::toBoolean).getOrElse(false)
val jvmOnly = providers.gradleProperty("tripventory.jvmOnly").map(String::toBoolean).getOrElse(false)
val motionDeviceTests = providers.gradleProperty("tripventory.motionDeviceTests").map(String::toBoolean).getOrElse(false)
val mp4Preview = providers.gradleProperty("tripventory.mp4Preview").orNull == "true"
val enableCoverage = providers.gradleProperty("tripventory.coverage").map(String::toBoolean).getOrElse(false) ||
    gradle.startParameter.taskNames.any { it.contains("kover", ignoreCase = true) }
if (!webOnly && !iosSimOnly && !jvmOnly) {
    apply(plugin = libs.plugins.android.kotlin.multiplatform.library.get().pluginId)
}
if (enableCoverage && !webOnly && !iosSimOnly) {
    apply(plugin = libs.plugins.kover.get().pluginId)
}

// Overview and offline routes need membership even when a Web resource fetch is unavailable.
val generateAirportCrownJewels = tasks.register("generateAirportCrownJewels") {
    val edition = layout.projectDirectory.file("src/commonMain/composeResources/files/catalogue/airport-crown-jewels-1.tsv")
    val sources = layout.buildDirectory.dir("generated/airportCrownJewels")
    val reasonLocales = listOf("en", "de", "es", "fr", "it", "pl", "pt")
    val reasonFiles = reasonLocales.associateWith { locale ->
        layout.projectDirectory.file("src/commonMain/composeResources/files/catalogue/airport-crown-jewels-1-i18n/$locale.properties")
    }
    inputs.file(edition).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(reasonFiles.values).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(sources)
    doLast {
        val lines = edition.asFile.readLines().filter(String::isNotBlank)
        require(lines.first() == "iata\treason_kind")
        val rows = lines.drop(1).map { line ->
            require(line.matches(Regex("[A-Z]{3}\\t(SETTING|APPROACH|HISTORY)")))
            line.split('\t')
        }
        require(rows.isNotEmpty() && rows.distinctBy { it.first() }.size == rows.size)
        val output = sources.get().file("AirportCrownJewelEdition.kt").asFile
        output.parentFile.mkdirs()
        output.bufferedWriter().use { writer ->
            writer.appendLine("package io.tripventory.compose")
            writer.appendLine("internal val airportCrownJewelEdition = listOf(")
            for ((iata, reason) in rows) writer.appendLine("    AirportCrownJewel(\"$iata\", \"$reason\"),")
            writer.appendLine(")")
            // Embed the exact source bytes as Kotlin text. JVM/native and a cold
            // offline Wasm airport card must resolve the same localized reasons.
            writer.appendLine("internal val airportCrownJewelReasonProperties = mapOf(")
            for ((locale, file) in reasonFiles) {
                val escaped = buildString {
                    file.asFile.readText(Charsets.UTF_8).forEach { char ->
                        when (char) {
                            '"', '\\', '$' -> append('\\').append(char)
                            '\n' -> append("\\n")
                            '\r' -> append("\\r")
                            '\t' -> append("\\t")
                            else -> if (char.code < 32) append("\\u").append(char.code.toString(16).padStart(4, '0')) else append(char)
                        }
                    }
                }
                writer.append("    \"").append(locale).append("\" to \"").append(escaped).appendLine("\",")
            }
            writer.appendLine(")")
        }
    }
}

// Web painterResource normally fetches each vector on first display, possibly after going offline.
val generateOfflineTrophies = tasks.register("generateOfflineTrophies") {
    val trophyDrawables = fileTree("src/commonMain/composeResources/drawable") { include("trophy_*.xml") }
    val trophySource = layout.buildDirectory.dir("generated/offlineTrophies")
    inputs.files(trophyDrawables).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(trophySource)
    doLast {
        val files = trophyDrawables.files.sortedBy { it.name }
        check(files.isNotEmpty() && files.sumOf { it.length() } <= 1_000_000L) {
            "Web trophy art must be present and fit within 1 MB"
        }
        val output = trophySource.get().file("OfflineTrophies.kt").asFile
        output.parentFile.mkdirs()
        output.bufferedWriter().use { writer ->
            writer.appendLine("package io.tripventory.compose.resources")
            writer.appendLine("import org.jetbrains.compose.resources.DrawableResource")
            writer.appendLine("internal val offlineTrophies = mapOf<DrawableResource, String>(")
            for (file in files) {
                val xml = file.readText().replace("\\", "\\\\").replace("\"", "\\\"")
                    .replace("$", "\\$").replace("\n", "\\n").replace("\r", "\\r")
                writer.appendLine("    Res.drawable.${file.nameWithoutExtension} to \"$xml\",")
            }
            writer.appendLine(")")
        }
    }
}

kotlin {
    jvmToolchain(21)

    if (!webOnly && !iosSimOnly) {
        // JVM target enables fast client/UI state tests without a device or browser.
        jvm()
    }

    if (!webOnly && !iosSimOnly && !jvmOnly) {
        (this as ExtensionAware).extensions.configure<KotlinMultiplatformAndroidLibraryExtension>("android") {
            namespace = "io.tripventory.compose"
            compileSdk {
                version = release(37) { minorApiLevel = 2 }
            }
            minSdk = 24
            androidResources.enable = true
            if (motionDeviceTests) withDeviceTest {
                instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }
        }

        val iosTargets = listOf(iosArm64(), iosSimulatorArm64())
        iosTargets.forEach { target ->
            target.binaries.framework {
                baseName = "ComposeApp"
                isStatic = true
            }
        }
    } else if (iosSimOnly) {
        iosSimulatorArm64().binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }

    if (!iosSimOnly && !jvmOnly) {
        wasmJs {
            browser {
                if (funnelWireTest) {
                    testTask {
                        useKarma {
                            useChromeHeadless()
                        }
                    }
                }
                if (webOnly) {
                    if (!webOnlyPreserveWebpack) {
                        commonWebpackConfig {
                            sourceMaps = false
                            devtool = null
                        }
                    }
                    testTask {
                        enabled = funnelWireTest
                    }
                }
            }
            binaries.executable()
        }
        // TV-1005: pin the npm `ws` used by Kotlin/Wasm tooling to a patched release (Dependabot #1, #2).
        rootProject.extensions.configure<org.jetbrains.kotlin.gradle.targets.wasm.yarn.WasmYarnRootExtension> {
            resolution("ws", "8.23.0")
        }
    }

    sourceSets {
        if (!webOnly && !iosSimOnly) {
            named("jvmMain") { kotlin.srcDir("src/androidJvm/kotlin") }
            if (!jvmOnly) named("androidMain") { kotlin.srcDir("src/androidJvm/kotlin") }
        }
        commonMain.get().kotlin.srcDir(generateAirportCrownJewels)
        commonMain.dependencies {
            implementation(project(":shared"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.material.icons.core)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.ktor.client.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.client.serialization.json)
            implementation(libs.ktor.client.engine.defaults)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.multiplatform.settings.no.arg)
        }
        if (!webOnly && !iosSimOnly && !jvmOnly) {
            if (motionDeviceTests) named("androidDeviceTest").dependencies {
                implementation(libs.androidx.test.ext.junit)
                implementation(libs.androidx.test.runner)
            }
            if (mp4Preview || motionDeviceTests) named(if (mp4Preview) "androidMain" else "androidDeviceTest") { kotlin.srcDir("src/androidMotionFixture/kotlin") }
            if (mp4Preview) named("androidMain") { kotlin.srcDir("src/mp4Preview/kotlin") }
            named("androidMain").dependencies {
                implementation(libs.androidx.activity.compose)
                implementation(libs.androidx.core)
                implementation(libs.androidx.credentials)
                implementation(libs.androidx.credentials.play.services.auth)
                implementation(libs.googleid)
            }
        }
        if (!iosSimOnly && !jvmOnly) {
            wasmJsMain.get().kotlin.srcDir(generateOfflineTrophies)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
        if (!webOnly && !iosSimOnly) {
            named("jvmTest").dependencies {
                implementation(libs.kotlin.test.junit5)
                implementation(libs.junit.jupiter.api)
                runtimeOnly(libs.junit.jupiter.engine)
                runtimeOnly(libs.junit.platform.launcher)
                implementation(libs.ktor.client.content.negotiation)
                implementation(libs.ktor.client.serialization.json)
            }
        }
    }
}


compose.resources {
    publicResClass = false
    packageOfResClass = "io.tripventory.compose.resources"
    generateResClass = always
    if (providers.gradleProperty("tripventory.airlinePreview").map(String::toBoolean).getOrElse(false)) {
        check(!providers.environmentVariable("CI").isPresent) { "Unapproved airline previews are local only" }
        check(gradle.startParameter.taskNames.none { it.contains("release", ignoreCase = true) || it.contains("publish", ignoreCase = true) }) {
            "Airline preview resources must never be published or released"
        }
        val preview = rootProject.layout.projectDirectory.dir("build/airline-brand-preview/composeResources")
        check(preview.asFile.isDirectory) { "Generate the local airline preview pack first" }
        customDirectory(sourceSetName = "commonMain", directoryProvider = provider { preview })
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

if (!webOnly && !iosSimOnly) {
    // Local Motion Studio export host (TV-542): ./gradlew :composeApp:runMotionHost --args="--handoff h.json --script s.json --out out --authorize --fake-encoder"
    // Travel film to MP4: ./gradlew :composeApp:runMotionHost --args="--film film.json --ffmpeg /path/to/ffmpeg --out out --authorize"
    // Travel Fingerprint loop to MP4: the same with --fingerprint tripventory-fingerprint-loop.json
    val jvmMain = kotlin.targets.getByName("jvm").compilations.getByName("main")
    tasks.register<JavaExec>("runMotionHost") {
        group = "application"
        description = "Runs the local Motion export host: scripts with the synthetic fake encoder (until TV-514), Travel films with the user's own FFmpeg."
        mainClass.set("io.tripventory.compose.motion.host.MotionHostMainKt")
        // Several 4K frames are drawn at the same time.
        maxHeapSize = "3g"
        javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
        classpath = files(jvmMain.output.allOutputs, jvmMain.runtimeDependencyFiles)
    }
    tasks.register("writePlaceArtClasspath") {
        group = "application"
        description = "Writes @argfile and Java launcher path so scripts/place-art.sh can launch without Gradle startup overhead."
        val runtimeFiles = files(jvmMain.output.allOutputs, jvmMain.runtimeDependencyFiles)
        val argfileOut = layout.buildDirectory.file("place-art/classpath.argfile")
        val javaBinOut = layout.buildDirectory.file("place-art/java-bin.txt")
        val javaExecutable = javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        }.map { it.executablePath.asFile.absolutePath }
        dependsOn(tasks.named("jvmMainClasses"))
        inputs.files(runtimeFiles).withPropertyName("placeArtClasspath")
        inputs.property("javaExecutable", javaExecutable)
        outputs.file(argfileOut)
        outputs.file(javaBinOut)
        doLast {
            val argFile = argfileOut.get().asFile
            argFile.parentFile.mkdirs()
            val cp = runtimeFiles.files
                .filter { it.exists() }
                .joinToString(File.pathSeparator) { it.absolutePath }
            val escaped = cp.replace("\\", "\\\\").replace("\"", "\\\"")
            argFile.writeText("-cp\n\"$escaped\"\n", Charsets.UTF_8)
            javaBinOut.get().asFile.writeText(javaExecutable.get() + "\n", Charsets.UTF_8)
        }
    }
    // Place-art pack compiler & tooling (TV-813): ./gradlew -q :composeApp:placeArt --args="pack"
    tasks.register<JavaExec>("placeArt") {
        group = "application"
        description = "Compiles and validates Tripventory place-art packs (see scripts/place-art.sh)."
        mainClass.set("io.tripventory.compose.art.PlaceArtCliMainKt")
        workingDir = rootProject.projectDir
        javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
        classpath = files(jvmMain.output.allOutputs, jvmMain.runtimeDependencyFiles)
    }
}

// Generate a complete shell for each Wasm distribution, including content-hashed binaries.
// The browser worker can only serve files from this allowlist, never arbitrary GET requests.
if (!iosSimOnly && !jvmOnly) {
    val workerTemplate = layout.projectDirectory.file("src/wasmJsMain/worker/offline.js")
    for ((dirName, taskName) in listOf(
        "developmentExecutable" to "wasmJsBrowserDevelopmentExecutableDistribution",
        "productionExecutable" to "wasmJsBrowserDistribution"
    )) {
        val distribution = layout.buildDirectory.dir("dist/wasmJs/$dirName")
        tasks.matching { it.name == taskName }.configureEach {
            val workerFile = distribution.map { it.file("tripventory-worker.js") }
            inputs.file(workerTemplate)
            outputs.file(workerFile)
            doLast {
                val root = distribution.get().asFile
                // Only allowlist and precache the core shell, country-memory and aircraft assets so the worker never
                // intercepts optional resources (such as inlined trophies, place-art packs, or basemap binaries).
                val assets = root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }
                    .filter {
                        it == "index.html" || it == "composeApp.js" || it.endsWith(".wasm") ||
                            it.contains("/files/i18n/") || it.endsWith("/files/country/choices.tsv") ||
                            // Aircraft are drawn from these small tables, so they also work without a network.
                            it.contains("/files/aircraft/") || it.matches(Regex(".*/files/catalogue/(airline-(artwork|name-exceptions|reference)\\.tsv|aircraft-(icao|types)\\.properties)")) ||
                            it.endsWith("/files/map/world_territories.bin") ||
                            it.endsWith("/files/map/offline_countries.json") || it.contains("/files/territories/") ||
                            it.contains("/font/inter_") || it.endsWith("/font/atlas_flags.ttf")
                    }.sorted().toList()
                require("index.html" in assets && "composeApp.js" in assets && assets.any { it.endsWith(".wasm") })
                val digest = MessageDigest.getInstance("SHA-256")
                digest.update(workerTemplate.asFile.readBytes())
                assets.forEach { path ->
                    digest.update(path.toByteArray())
                    root.resolve(path).inputStream().use { stream ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            val size = stream.read(buffer)
                            if (size < 0) break
                            digest.update(buffer, 0, size)
                        }
                    }
                }
                val version = digest.digest().joinToString("") { "%02x".format(it) }
                val files = assets.joinToString(",") { path ->
                    require(path.none { it in "'\\\r\n?#" })
                    "'$path'"
                }
                workerFile.get().asFile.writeText(
                    "const version = '$version', assets = [$files];\n" + workerTemplate.asFile.readText()
                )
            }
        }
    }
}
