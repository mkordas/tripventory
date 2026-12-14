package io.tripventory.shared.domain.achievements

import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class AchievementEvaluatorTest {
    private val tiers = listOf(
        AchievementTier(RarityTier.COMMON, 2),
        AchievementTier(RarityTier.UNCOMMON, 4),
        AchievementTier(RarityTier.RARE, 6),
        AchievementTier(RarityTier.EPIC, 8),
        AchievementTier(RarityTier.LEGENDARY, 9),
        AchievementTier(RarityTier.MYTHIC, 10),
    )

    private fun manifestJson(thresholds: List<Int> = listOf(2, 4, 6, 8, 9, 10), setTotal: Int? = 10, setId: String = "UN"): String {
        val totalPart = setTotal?.let { ", \"total\": $it" } ?: ""
        val tierPart = RarityTier.entries.zip(thresholds).joinToString(",") { (t, n) -> "{\"tier\":\"$t\",\"threshold\":$n}" }
        return """
            {"version":1,
             "sets":[{"id":"$setId","description":"test set"$totalPart}],
             "families":[{"id":"f1","titleKey":"achievement.family.f1.title","setId":"$setId","tiers":[$tierPart]}]}
        """.trimIndent()
    }

    private val manifest = AchievementManifest.parse(manifestJson())

    @Test
    fun parsesManifestAndExposesSetsById() {
        assertEquals(10, manifest.setsById.getValue("UN").total)
        assertEquals(tiers, manifest.families.single().tiers)
    }

    @Test
    fun rejectsThresholdsThatDoNotStrictlyIncrease() {
        assertFailsWith<IllegalArgumentException> {
            AchievementManifest.parse(manifestJson(thresholds = listOf(2, 4, 4, 8, 9, 10)))
        }
    }

    @Test
    fun rejectsThresholdAboveClosedSetTotal() {
        assertFailsWith<IllegalArgumentException> {
            AchievementManifest.parse(manifestJson(thresholds = listOf(2, 4, 6, 8, 9, 11), setTotal = 10))
        }
    }

    @Test
    fun rejectsFamilyReferencingUnknownSet() {
        assertFailsWith<IllegalArgumentException> {
            AchievementManifest.parse(manifestJson(setId = "UN").replace("\"setId\":\"UN\"", "\"setId\":\"MISSING\""))
        }
    }

    @Test
    fun explicitlyDeclaredOneShotAwardsOnlyItsOwnTier() {
        val award = AchievementFamily("single", "single.title", "UN", listOf(AchievementTier(RarityTier.MYTHIC, 10)), oneShot = true)
        val oneShotManifest = manifest.copy(families = listOf(award))
        oneShotManifest.validate()
        val partial = AchievementEvaluator.evaluate(oneShotManifest, mapOf("UN" to (1..9).map(Int::toString).toSet()))
        assertEquals(emptyList(), partial.single().unlocked)
        val complete = AchievementEvaluator.evaluate(oneShotManifest, mapOf("UN" to (1..10).map(Int::toString).toSet()))
        assertEquals(listOf(RarityTier.MYTHIC), complete.single().unlocked)
        assertEquals(RarityTier.MYTHIC.trophyBonusTp, TpScoreCalculator.score(emptyList(), complete).trophyTp)
        assertFailsWith<IllegalArgumentException> { oneShotManifest.copy(families = listOf(award.copy(tiers = tiers))).validate() }
    }

    @Test
    fun rejectsFamilyWithMissingTier() {
        val missingMythic = manifestJson().replace(",{\"tier\":\"MYTHIC\",\"threshold\":10}", "")
        assertFailsWith<IllegalArgumentException> { AchievementManifest.parse(missingMythic) }
    }

    @Test
    fun rejectsDuplicateTitleKeyAcrossFamilies() {
        val tierPart = RarityTier.entries.zip(listOf(2, 4, 6, 8, 9, 10)).joinToString(",") { (t, n) -> "{\"tier\":\"$t\",\"threshold\":$n}" }
        // Drop the families-array and root closers, then append a second family that reuses f1's titleKey.
        val json = manifestJson().removeSuffix("]}") +
            ",{\"id\":\"f2\",\"titleKey\":\"achievement.family.f1.title\",\"setId\":\"UN\",\"tiers\":[$tierPart]}]}"
        assertFailsWith<IllegalArgumentException> { AchievementManifest.parse(json) }
    }

    @Test
    fun rejectsCollectedMembersKeyedByUnknownSet() {
        assertFailsWith<IllegalArgumentException> {
            AchievementEvaluator.evaluate(manifest, mapOf("UNN" to setOf("FR")))
        }
    }

    @Test
    fun countsDistinctMembersAndUnlocksEveryReachedTier() {
        val progress = AchievementEvaluator.evaluate(manifest, mapOf("UN" to setOf("FR", "IT", "FR", "DE", "ES")))
        val family = progress.single()
        assertEquals(4, family.collected, "duplicates must count once")
        assertEquals(listOf(RarityTier.COMMON, RarityTier.UNCOMMON), family.unlocked)
        assertEquals(RarityTier.UNCOMMON, family.highest)
        assertEquals(AchievementTier(RarityTier.RARE, 6), family.next)
    }

    @Test
    fun emptyCollectionUnlocksNothingAndPointsAtCommon() {
        val family = AchievementEvaluator.evaluate(manifest, emptyMap()).single()
        assertEquals(0, family.collected)
        assertEquals(emptyList(), family.unlocked)
        assertNull(family.highest)
        assertEquals(AchievementTier(RarityTier.COMMON, 2), family.next)
    }

    @Test
    fun completedFamilyHasNoNextTier() {
        val family = AchievementEvaluator.evaluate(manifest, mapOf("UN" to (1..12).map { "m$it" }.toSet())).single()
        assertEquals(RarityTier.MYTHIC, family.highest)
        assertEquals(RarityTier.entries, family.unlocked)
        assertNull(family.next)
    }
}
