package io.tripventory.compose.art

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class PlaceArtCliTest {
    /** Without it the result depends on which test class ran before this one. */
    @BeforeTest fun setup() { registerSkikoComposeImplementation() }

    private val lenientJson = Json { ignoreUnknownKeys = true }

    @Test
    fun cliSupportsValidateSheetAndRecognizeRoundTrip() {
        val repoRoot = locateRepoRoot()
        val tmpDir = Files.createTempDirectory("place-art-cli").toFile()
        try {
            assertEquals(0, runPlaceArtCli(listOf("--help"), repoRoot))
            assertEquals(2, runPlaceArtCli(listOf("unknown-cmd"), repoRoot))
            val artCopy = copySyntheticReviewedFixtures(repoRoot, tmpDir)
            assertEquals(0, runPlaceArtCli(listOf("validate", "--shard", "fixtures/01", "--art-root", artCopy.absolutePath), repoRoot))

            val sheetOut = File(tmpDir, "fixtures-01.png")
            assertEquals(0, runPlaceArtCli(listOf("sheet", "--shard", "fixtures/01", "--out", sheetOut.absolutePath), repoRoot))
            assertTrue(sheetOut.isFile && sheetOut.length() > 0L)

            val pktDir = File(tmpDir, "pkt")
            assertEquals(
                0,
                runPlaceArtCli(
                    listOf(
                        "recognize", "prepare",
                        "--shard", "fixtures/01",
                        "--art-key", "sight-eiffel-tower",
                        "--out", pktDir.absolutePath,
                        "--seed", "cli-seed",
                        "--art-root", artCopy.absolutePath
                    ),
                    repoRoot
                )
            )
            val keyFile = File(pktDir, "answer-key.json")
            val item = lenientJson.decodeFromString<RecognitionAnswerKey>(keyFile.readText(Charsets.UTF_8)).items.single()
            val choiceNum = (item.candidates.indexOf(item.expectedAnswer) + 1).toString()
            assertEquals(
                0,
                runPlaceArtCli(
                    listOf(
                        "recognize", "record",
                        "--key", keyFile.absolutePath,
                        "--item", item.itemId,
                        "--choice", choiceNum,
                        "--reviewer", "independent-cli-reviewer",
                        "--date", "2026-12-15",
                        "--update-registry",
                        "--art-root", artCopy.absolutePath
                    ),
                    repoRoot
                )
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun syntheticSourcesCanOnlyProducePreviewPacks() {
        val repoRoot = locateRepoRoot()
        val tmpDir = Files.createTempDirectory("place-art-pack-cli").toFile()
        try {
            val fixtures = File(repoRoot, "catalogue-art/fixtures/places/fixtures/01").absolutePath
            val resources = File(tmpDir, "composeApp/src/commonMain/composeResources/files/art")
            assertEquals(2, runPlaceArtCli(listOf("pack", "--src", fixtures), tmpDir))
            assertTrue(!resources.exists(), "A refused fixture pack must leave production resources untouched")
            val preview = File(tmpDir, "preview")
            assertEquals(0, runPlaceArtCli(listOf("pack", "--src", fixtures, "--out", preview.path), tmpDir))
            assertTrue(File(preview, "places-index.bin").isFile)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun authoringPackCompilesEveryPilotWithoutTouchingProduction() {
        val root = locateRepoRoot()
        val tmp = Files.createTempDirectory("place-art-pilot-pack").toFile()
        try {
            val pilot = File(root, "catalogue-art/pilot/concept-3")
            if (!pilot.isDirectory) return // Pilot edition is optional after its lifecycle ends.
            val sources = pilot.listFiles().orEmpty().filter { it.extension == "svg" }
            assertTrue(sources.isNotEmpty())
            val preview = File(tmp, "preview")
            assertEquals(0, runPlaceArtCli(listOf("pack", "--src", pilot.absolutePath, "--out", preview.path), root))
            val index = io.tripventory.shared.art.PlaceArtPackIndex.decode(File(preview, "places-index.bin").readBytes())
            assertEquals(sources.map { it.nameWithoutExtension }.sorted(), index.artKeys())
            for (key in index.artKeys()) {
                val entry = checkNotNull(index.entryFor(key))
                val chunk = File(preview, io.tripventory.shared.art.PlaceArtPackIndex.chunkFileName(entry.chunkIndex))
                assertEquals(key, io.tripventory.shared.art.PlaceArtPack.decodeEntry(chunk.readBytes(), entry).artKey)
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun locateRepoRoot(): File =
        listOf(File("."), File("..")).firstOrNull { File(it, "catalogue-art/manifest.json").isFile }
            ?: error("Could not locate repository root from ${File(".").absolutePath}")
}
