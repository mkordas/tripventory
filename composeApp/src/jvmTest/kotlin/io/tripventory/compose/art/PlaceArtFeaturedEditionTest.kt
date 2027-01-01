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

    /** Drawings of the Living Atlas edition approved in #1269. This number only ever grows. */
    private val APPROVED_EDITION = 1474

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
        // The catalogue may grow before its drawings. The approved edition stays complete, and --final names every place that still waits.
        val waiting = edition.shards.values.flatMap { it.registryRows }.filter { it.status == "BRIEFED" }.map { it.artKey }
        assertEquals(waiting.isEmpty(), finalReport.passed)
        assertEquals(waiting.map { "$it: --final requires REVIEWED, found BRIEFED" }.sorted(), finalReport.errors.sorted())
        assertEquals(APPROVED_EDITION, finalReport.reviewedCount)
        assertEquals(edition.placesByKey.size, finalReport.totalTargetRows)
        assertEquals(finalReport.totalTargetRows, finalReport.reviewedCount + waiting.size)

        // Removing a review outside the golden set must affect only the full gate.
        val incomplete = edition.copy(
            shards = edition.shards.mapValues { (_, shard) ->
                shard.copy(registryRows = shard.registryRows.map { row ->
                    if (row.artKey == "sight-svalbard") row.copy(status = "DRAWN") else row
                })
            }
        )
        val stillFeatured = PlaceArtValidator.validate(incomplete, ValidateMode.Featured)
        assertTrue(stillFeatured.passed, stillFeatured.errors.toString())
        val rejected = PlaceArtValidator.validate(incomplete, ValidateMode.Final)
        assertFalse(rejected.passed)
        assertTrue(
            rejected.errors.any { "sight-svalbard: --final requires REVIEWED, found DRAWN" in it },
            rejected.errors.toString()
        )
    }

    @Test
    fun cliFeaturedModePrintsTheDenominator() {
        val root = locateRepoRoot()
        assertEquals(0, runPlaceArtCli(listOf("validate", "--featured"), root))
        assertEquals(2, runPlaceArtCli(listOf("validate", "--featured", "--final"), root))
        assertEquals(2, runPlaceArtCli(listOf("validate", "--featured", "--shard", "golden"), root))
    }

    @Test
    fun featuredManifestRejectsMalformedJsonShapesWithoutThrowing() {
        withCopiedEdition { root, artRoot ->
            val file = File(artRoot, PlaceArtFeaturedEdition.MANIFEST_NAME)
            val original = prettyJson.parseToJsonElement(file.readText()).jsonObject
            val malformed = listOf("[]",
                JsonObject(original + ("schemaVersion" to JsonArray(emptyList()))).toString(),
                JsonObject(original + ("denominator" to JsonPrimitive("24"))).toString(),
                JsonObject(original + ("artKeys" to JsonArray(listOf(JsonObject(emptyMap()))))).toString())
            for (raw in malformed) {
                file.writeText(raw)
                val edition = PlaceArtEditionLoader.load(root, artRoot)
                assertTrue(PlaceArtFeaturedEdition.identityErrors(edition).isNotEmpty(), raw)
            }
        }
    }

    @Test
    fun productionCoverageNeverMistakesSourceReviewForRuntimeRelease() {
        val root = locateRepoRoot()
        val edition = PlaceArtEditionLoader.load(root, File(root, "catalogue-art"))
        val actual = PlaceArtFeaturedEdition.runtimeCoverage(edition)
        assertTrue(actual.errors.isEmpty(), actual.errors.toString())
        assertEquals(if (actual.releaseReady) 0 else 1, runPlaceArtCli(listOf("validate", "--featured-release"), root))
        assertEquals(2, runPlaceArtCli(listOf("validate", "--featured-release", "--featured"), root))
    }

    @Test
    fun runtimeCoverageDistinguishesPartialFullAndTamperedPacks() {
        val root = locateRepoRoot()
        val original = PlaceArtEditionLoader.load(root, File(root, "catalogue-art"))
        val tmp = Files.createTempDirectory("featured-runtime").toFile()
        try {
            val artRoot = File(tmp, "catalogue-art")
            val edition = original.copy(repoRoot = tmp, artRoot = artRoot)
            val prod = File(artRoot, "places/production").apply { mkdirs() }
            val pack = File(tmp, "composeApp/src/commonMain/composeResources/files/art").apply { mkdirs() }
            fun write(keys: List<String>) {
                prod.listFiles()?.forEach { it.delete() }
                pack.listFiles()?.forEach { it.delete() }
                val drawings = keys.map { key ->
                    val shard = requireNotNull(original.findShardForArtKey(key))
                    val reviewed = original.svgFile(shard, key).readText(Charsets.UTF_8)
                    val target = edition.shardSvgFile(shard, key)
                    target.parentFile.mkdirs()
                    target.writeText(reviewed, Charsets.UTF_8)
                    val packKey = if (key == "sight-taj-mahal") "unesco-0252" else key
                    File(prod, "$packKey.svg").writeText(reviewed, Charsets.UTF_8)
                    io.tripventory.shared.art.PlaceArtAuthoring.parse(packKey, reviewed)
                }
                val compiled = io.tripventory.shared.art.PlaceArtPack.write(drawings)
                File(pack, "places-index.bin").writeBytes(compiled.indexBytes)
                compiled.chunks.forEach { File(pack, it.fileName).writeBytes(it.bytes) }
            }
            val three = listOf("sight-eiffel-tower", "sight-matterhorn", "sight-taj-mahal")
            write(three)
            val partial = PlaceArtFeaturedEdition.runtimeCoverage(edition)
            assertTrue(partial.errors.isEmpty(), partial.errors.toString())
            assertEquals(three.toSet(), partial.verifiedKeys)
            assertEquals(21, partial.missingKeys.size)
            assertFalse(partial.releaseReady)
            write(PlaceArtFeaturedEdition.CANONICAL_KEYS)
            assertTrue(PlaceArtFeaturedEdition.runtimeCoverage(edition).releaseReady)
            File(pack, "places-00.bin").appendBytes(byteArrayOf(1))
            val tampered = PlaceArtFeaturedEdition.runtimeCoverage(edition)
            assertFalse(tampered.releaseReady)
            assertTrue(tampered.errors.isNotEmpty())
        } finally {
            tmp.deleteRecursively()
        }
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
