package io.tripventory.compose.art

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaceArtFeaturedEditionTest {
    private val prettyJson = Json { prettyPrint = true }

    @Test
    fun featuredGatePassesWhenAllTwentyFourReviewedOriginalsArePresent() {
        val root = locateRepoRoot()
        val edition = PlaceArtEditionLoader.load(root, File(root, "catalogue-art"))
        val report = PlaceArtValidator.validate(edition, ValidateMode.Featured)
        assertTrue(report.passed, "Expected featured edition to pass, got: ${report.errors}")
        assertEquals(PlaceArtFeaturedEdition.DENOMINATOR, report.totalTargetRows)
        assertEquals(PlaceArtFeaturedEdition.DENOMINATOR, report.reviewedCount)
        assertEquals(0, report.drawnCount)
        assertEquals(0, report.briefedCount)
        assertEquals("featured", report.modeLabel)
    }

    @Test
    fun featuredGateFailsWhenOneKeyIsReplacedEvenIfTwentyFourRemain() {
        withCopiedEdition { root, artRoot ->
            rewriteFeaturedKeys(artRoot) { keys ->
                keys.toMutableList().also { it[it.indexOf("sight-eiffel-tower")] = "unesco-0252" }
            }
            val edition = PlaceArtEditionLoader.load(root, artRoot)
            val report = PlaceArtValidator.validate(edition, ValidateMode.Featured)
            assertFalse(report.passed)
            assertEquals(24, featuredKeyCount(artRoot))
            assertTrue(report.errors.any { "fixed golden 24" in it || "missing=" in it }, report.errors.toString())
        }
    }

    @Test
    fun featuredGateFailsOnDuplicateMissingNonCanonicalOrStaleEvidence() {
        withCopiedEdition { root, artRoot ->
            rewriteFeaturedKeys(artRoot) { keys -> keys + keys.first() }
            var edition = PlaceArtEditionLoader.load(root, artRoot)
            var report = PlaceArtValidator.validate(edition, ValidateMode.Featured)
            assertFalse(report.passed)
            assertTrue(report.errors.any { "duplicate" in it }, report.errors.toString())
        }
        withCopiedEdition { root, artRoot ->
            rewriteFeaturedKeys(artRoot) { keys -> keys.dropLast(1) }
            val edition = PlaceArtEditionLoader.load(root, artRoot)
            val report = PlaceArtValidator.validate(edition, ValidateMode.Featured)
            assertFalse(report.passed)
            assertTrue(report.errors.any { "exactly 24" in it }, report.errors.toString())
        }
        withCopiedEdition { root, artRoot ->
            rewriteFeaturedKeys(artRoot) { keys ->
                keys.toMutableList().also { it[0] = "not-a-canonical-place" }
            }
            val edition = PlaceArtEditionLoader.load(root, artRoot)
            val report = PlaceArtValidator.validate(edition, ValidateMode.Featured)
            assertFalse(report.passed)
            assertTrue(report.errors.any { "not-a-canonical-place" in it || "non" in it || "fixed golden 24" in it }, report.errors.toString())
        }
        withCopiedEdition { root, artRoot ->
            val svg = File(artRoot, "places/non-unesco/05/sight-notre-dame-paris.svg")
            svg.appendText("<!-- stale featured original -->\n")
            val edition = PlaceArtEditionLoader.load(root, artRoot)
            val report = PlaceArtValidator.validate(edition, ValidateMode.Featured)
            assertFalse(report.passed)
            assertTrue(
                report.errors.any { "sight-notre-dame-paris" in it && ("source_hash" in it || "svgSha256" in it || "REVIEWED" in it) },
                report.errors.toString()
            )
        }
    }

    @Test
    fun featuredGateDoesNotCountCategoryEmblemsAndLeavesFinalUnchanged() {
        val root = locateRepoRoot()
        val edition = PlaceArtEditionLoader.load(root, File(root, "catalogue-art"))
        val featured = PlaceArtValidator.validate(edition, ValidateMode.Featured)
        assertTrue(featured.passed, featured.errors.toString())
        assertEquals(24, featured.reviewedCount)

        val finalReport = PlaceArtValidator.validate(edition, ValidateMode.Final)
        assertFalse(finalReport.passed, "--final must still require the whole active catalogue")
        assertTrue(finalReport.errors.any { "--final requires REVIEWED" in it }, finalReport.errors.toString())
        assertTrue(finalReport.totalTargetRows > PlaceArtFeaturedEdition.DENOMINATOR)
    }

    @Test
    fun cliFeaturedModePrintsTheDenominator() {
        val root = locateRepoRoot()
        assertEquals(0, runPlaceArtCli(listOf("validate", "--featured"), root))
        assertEquals(2, runPlaceArtCli(listOf("validate", "--featured", "--final"), root))
        assertEquals(2, runPlaceArtCli(listOf("validate", "--featured", "--shard", "golden"), root))
    }

    private fun withCopiedEdition(block: (File, File) -> Unit) {
        val root = locateRepoRoot()
        val tmp = Files.createTempDirectory("place-art-featured").toFile()
        try {
            val artRoot = File(tmp, "catalogue-art")
            check(File(root, "catalogue-art").copyRecursively(artRoot))
            block(root, artRoot)
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun rewriteFeaturedKeys(artRoot: File, transform: (List<String>) -> List<String>) {
        val file = File(artRoot, PlaceArtFeaturedEdition.MANIFEST_NAME)
        val obj = prettyJson.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject
        val keys = obj.getValue("artKeys").jsonArray.map { it.jsonPrimitive.content }
        val updated = buildJsonObject {
            obj.forEach { (key, value) ->
                if (key == "artKeys") put(key, JsonArray(transform(keys).map { JsonPrimitive(it) }))
                else put(key, value)
            }
        }
        file.writeText(prettyJson.encodeToString(JsonObject.serializer(), updated) + "\n")
    }

    private fun featuredKeyCount(artRoot: File): Int {
        val obj = prettyJson.parseToJsonElement(
            File(artRoot, PlaceArtFeaturedEdition.MANIFEST_NAME).readText(Charsets.UTF_8)
        ).jsonObject
        return obj.getValue("artKeys").jsonArray.size
    }

    private fun locateRepoRoot(): File =
        listOf(File("."), File("..")).firstOrNull { File(it, "catalogue-art/manifest.json").isFile }
            ?: error("Could not locate repository root from ${File(".").absolutePath}")
}
