package io.tripventory.compose.art

import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaceArtContactSheetTest {
    @Test
    fun sheetGenerationIsByteForByteDeterministicForFixtureShard() {
        val repoRoot = locateRepoRoot()
        val edition = PlaceArtEditionLoader.load(repoRoot, File(repoRoot, "catalogue-art/fixtures"))
        val (title, items) = PlaceArtContactSheetGenerator.collectItems(edition, "fixtures/01")
        assertEquals(3, items.size)

        val tmpDir = Files.createTempDirectory("place-art-sheet").toFile()
        try {
            val outA = File(tmpDir, "sheet-a.png")
            val outB = File(tmpDir, "sheet-b.png")
            PlaceArtContactSheetGenerator.generate(title, items, outA)
            PlaceArtContactSheetGenerator.generate(title, items, outB)

            val bytesA = outA.readBytes()
            val bytesB = outB.readBytes()
            assertTrue(bytesA.isNotEmpty())
            assertTrue(bytesA.contentEquals(bytesB), "Contact sheet PNG output must be byte-for-byte deterministic")

            // Verify valid PNG magic header + decoded dimensions.
            assertEquals(0x89.toByte(), bytesA[0])
            assertEquals('P'.code.toByte(), bytesA[1])
            assertEquals('N'.code.toByte(), bytesA[2])
            assertEquals('G'.code.toByte(), bytesA[3])
            val decoded = ImageIO.read(outA)
            assertTrue(decoded.width > 800)
            assertTrue(decoded.height > 400)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun pilotShardRendersThreeDirectionsDeterministically() {
        val tmpDir = Files.createTempDirectory("place-art-pilot-sheet").toFile()
        try {
            val repoRoot = locateRepoRoot()
            val artRoot = File(tmpDir, "art")
            File(artRoot, "pilot/engraved").mkdirs()
            File(artRoot, "pilot/poster").mkdirs()
            val eiffel = File(repoRoot, "catalogue-art/fixtures/places/fixtures/01/sight-eiffel-tower.svg").readText(Charsets.UTF_8)
            val horn = File(repoRoot, "catalogue-art/fixtures/places/fixtures/01/sight-matterhorn.svg").readText(Charsets.UTF_8)
            File(artRoot, "pilot/engraved/sight-eiffel-tower.svg").writeText(eiffel, Charsets.UTF_8)
            File(artRoot, "pilot/poster/sight-matterhorn.svg").writeText(horn, Charsets.UTF_8)

            val edition = LoadedEdition(repoRoot, artRoot, emptySet(), emptySet(), emptyMap(), emptyMap())
            val (title, items) = PlaceArtContactSheetGenerator.collectItems(edition, "pilot")
            assertEquals("pilot", title)
            assertEquals(listOf("engraved/sight-eiffel-tower", "poster/sight-matterhorn"), items.map { it.key })

            val out1 = File(tmpDir, "pilot-1.png")
            val out2 = File(tmpDir, "pilot-2.png")
            PlaceArtContactSheetGenerator.generate(title, items, out1)
            PlaceArtContactSheetGenerator.generate(title, items, out2)
            assertTrue(out1.readBytes().contentEquals(out2.readBytes()))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun canonicalReviewUsesTheSameApprovedDrawingsAsTheBundledPack() {
        val repoRoot = locateRepoRoot()
        val edition = PlaceArtEditionLoader.load(repoRoot, File(repoRoot, "catalogue-art"))
        val store = PlaceArtStore(BundledPlaceArtByteSource)
        val references = mapOf("non-unesco/05" to listOf("sight-eiffel-tower", "sight-matterhorn"),
            "unesco-cultural/07" to listOf("sight-taj-mahal"))
        for ((shard, keys) in references) {
            val (_, items) = PlaceArtContactSheetGenerator.collectItems(edition, shard)
            for (key in keys) {
                val item = items.single { it.key == key }
                val bundled = requireNotNull(store.getSyncOrNull(key))
                assertEquals(bundled.copy(artKey = key), item.drawing)
                val registryRow = edition.shards.getValue(shard).registryRows.single { it.artKey == key }
                assertEquals("OWNER APPROVED / ${registryRow.status}", item.statusLabel)
            }
        }
    }

    private fun locateRepoRoot(): File =
        listOf(File("."), File("..")).firstOrNull { File(it, "catalogue-art/manifest.json").isFile }
            ?: error("Could not locate repository root from ${File(".").absolutePath}")
}
