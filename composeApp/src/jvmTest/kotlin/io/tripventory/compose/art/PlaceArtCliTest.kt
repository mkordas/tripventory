package io.tripventory.compose.art

import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaceArtCliTest {
    private val lenientJson = Json { ignoreUnknownKeys = true }

    @Test
    fun cliSupportsValidateSheetAndRecognizeRoundTrip() {
        val repoRoot = locateRepoRoot()
        val tmpDir = Files.createTempDirectory("place-art-cli").toFile()
        try {
            assertEquals(0, runPlaceArtCli(listOf("--help"), repoRoot))
            assertEquals(2, runPlaceArtCli(listOf("unknown-cmd"), repoRoot))
            assertEquals(0, runPlaceArtCli(listOf("validate", "--shard", "fixtures/01"), repoRoot))

            val sheetOut = File(tmpDir, "fixtures-01.png")
            assertEquals(0, runPlaceArtCli(listOf("sheet", "--shard", "fixtures/01", "--out", sheetOut.absolutePath), repoRoot))
            assertTrue(sheetOut.isFile && sheetOut.length() > 0L)

            val artCopy = File(tmpDir, "fixtures")
            File(repoRoot, "catalogue-art/fixtures").copyRecursively(artCopy, overwrite = true)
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

    private fun locateRepoRoot(): File =
        listOf(File("."), File("..")).firstOrNull { File(it, "catalogue-art/manifest.json").isFile }
            ?: error("Could not locate repository root from ${File(".").absolutePath}")
}
