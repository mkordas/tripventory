package io.tripventory.compose.art

import java.io.File
import java.nio.file.Files
import kotlin.test.assertFalse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaceArtOriginalGoldenReviewTest {
    private val golden = setOf("sight-colosseum")
    private val features = listOf(
        "broken elliptical amphitheatre outer wall",
        "three arched tiers below a solid attic level"
    )

    @Test
    fun originalGoldenReadyBriefAndOwnerReviewPassWithoutLicensedSources() {
        val brief = goldenBrief()
        val place = goldenPlace()
        assertEquals(
            emptyList(),
            BriefAndFactualReviewValidator.validateReadyBrief(brief, place, emptySet(), golden)
        )
        val review = Files.createTempFile("original-golden-review", ".json").toFile()
        try {
            review.writeText(ownerReviewJson(brief, place), Charsets.UTF_8)
            assertEquals(
                emptyList(),
                BriefAndFactualReviewValidator.validateFactualReview(review, place, brief, golden)
            )
        } finally {
            review.delete()
        }
    }

    @Test
    fun sourceFreeGoldenReviewRejectsMissingOwnerAttestation() {
        val brief = goldenBrief()
        val place = goldenPlace()
        val review = Files.createTempFile("original-golden-review-bad", ".json").toFile()
        try {
            review.writeText(
                ownerReviewJson(brief, place).replace("\"originalWork\":true", "\"originalWork\":false"),
                Charsets.UTF_8
            )
            val errors = BriefAndFactualReviewValidator.validateFactualReview(review, place, brief, golden)
            assertTrue(errors.any { "original-work attestation" in it }, errors.toString())
        } finally {
            review.delete()
        }
    }

    @Test
    fun onlyTheApprovedTajMahalCanExceedTheOccupancyBudget() {
        PlaceArtSkikoBootstrap.ensureInitialized()
        val key = "sight-taj-mahal"
        val original = generateSequence(File(".").canonicalFile) { it.parentFile }
            .map { File(it, "catalogue-art/places/production/unesco-0252.svg") }.first { it.isFile }
        val sha = sha256Hex(original)
        val measured = PlaceArtG1Gate.evaluate(key, original).second
        assertTrue(measured.passed, measured.errors.toString())
        val ratio = requireNotNull(measured.metrics).occupancyRatio
        assertEquals(0.9284420289855072, ratio)
        assertFalse(PlaceArtG1Gate.acceptsOccupancy(key, sha, 0.90))
        assertFalse(PlaceArtG1Gate.acceptsOccupancy(key, sha, 0.929))
        assertFalse(PlaceArtG1Gate.acceptsOccupancy(key, sha, 0.69))
        assertFalse(PlaceArtG1Gate.acceptsOccupancy("sight-other", sha, ratio))
        assertTrue(PlaceArtG1Gate.acceptsOccupancy("sight-other", sha, 0.92))
        val root = Files.createTempDirectory("g1-test").toFile()
        try {
            val changed = File(root, "places/production/unesco-0252.svg")
            changed.parentFile.mkdirs()
            changed.writeBytes(original.readBytes() + byteArrayOf(10))
            val rejected = PlaceArtG1Gate.evaluate(key, changed).second
            assertTrue(rejected.errors.any { "bounding-box occupancy" in it }, rejected.errors.toString())
        } finally {
            root.deleteRecursively()
        }
    }

    private fun goldenBrief() = ArtBriefRow(
        "sight-colosseum",
        mapOf(
            "art_key" to "sight-colosseum",
            "subject" to "Colosseum",
            "viewpoint" to "three-quarter exterior showing the broken outer ring",
            "must_show_features" to features.joinToString("|"),
            "accents" to "ochre|terracotta",
            "references" to "",
            "notes" to "Owner-reviewed original golden drawing.",
            "candidate_features" to features.joinToString("|"),
            "brief_review_status" to "READY",
            "signature_feature" to features.first(),
            "representative_component" to "Historic Centre of Rome (91-001)",
            "composition" to "Broken outer ring at 24 dp.",
            "visual_story" to "",
            "avoid" to "No reconstructed intact roof.",
            "lookalikes" to "City of Verona (unesco-797)",
            "distinguishing_features" to "Broken elliptical ring with stacked arcades.",
            "cultural_sensitivity" to "",
            "reviewer" to "mkordas"
        )
    )

    private fun goldenPlace() = ArtPlaceRecord(
        artKey = "sight-colosseum",
        canonicalId = "colosseum",
        group = "unesco-cultural",
        unescoRegion = "Europe and North America",
        primaryCountry = "ITA",
        countries = listOf("ITA"),
        nameEn = "Colosseum",
        descriptionEn = "Roman amphitheatre",
        category = "LANDMARK",
        worldIconsRank = 1,
        unescoRef = "91",
        unescoCategory = "Cultural",
        wikidataId = "Q10285",
        componentCount = 3,
        latitude = "41.89022",
        longitude = "12.49231",
        components = listOf(
            listOf("91-001", "41.89022", "12.49231"),
            listOf("91-002", "41.90033", "12.45889"),
            listOf("91-003", "41.85806", "12.47611")
        )
    )

    private fun ownerReviewJson(brief: ArtBriefRow, place: ArtPlaceRecord): String {
        val verified = features.joinToString(",") { "\"$it\"" }
        return """
            {"schemaVersion":2,"artKey":"sight-colosseum","placeSha256":"${place.placeSha256()}","briefSha256":"${brief.briefSha256()}","author":"tv-890-golden-author","reviewer":"mkordas","reviewedOn":"2026-12-29","method":"ORIGINAL_GOLDEN","ownerReviewUrl":"https://github.com/mkordas/tripventory/pull/992","originalWork":true,"verifiedFeatures":[$verified],"componentSelection":{"scope":"COMPONENT","componentRef":"91-001","rationale":"Pinned Rome historic-centre component for the Colosseum."},"sources":[]}
        """.trimIndent() + "\n"
    }
}
