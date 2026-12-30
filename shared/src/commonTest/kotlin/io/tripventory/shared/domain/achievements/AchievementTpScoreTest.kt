package io.tripventory.shared.domain.achievements

import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals

class AchievementTpScoreTest {
    private val family = FamilyProgress(
        familyId = "f",
        setId = "s",
        collected = 4,
        unlocked = listOf(RarityTier.COMMON, RarityTier.UNCOMMON),
        highest = RarityTier.UNCOMMON,
        next = null,
    )

    @Test
    fun entityTpIsAwardedOncePerCanonicalIdAtTheHighestListedTier() {
        val entities = listOf(
            CanonicalTpEntity("FR", RarityTier.RARE),
            CanonicalTpEntity("FR", RarityTier.COMMON),
            CanonicalTpEntity("IT", RarityTier.COMMON),
        )
        val score = TpScoreCalculator.score(entities, emptyList())
        assertEquals(RarityTier.RARE.entityTp + RarityTier.COMMON.entityTp, score.entityTp)
        assertEquals(0, score.trophyTp)
    }

    @Test
    fun replacedEntityEarnsNothingWhileItsConstituentsDo() {
        val entities = listOf(
            CanonicalTpEntity("UK", RarityTier.COMMON, replacedBy = setOf("ENG", "SCO", "WAL", "NIR")),
            CanonicalTpEntity("ENG", RarityTier.COMMON),
            CanonicalTpEntity("SCO", RarityTier.COMMON),
        )
        val score = TpScoreCalculator.score(entities, emptyList())
        assertEquals(RarityTier.COMMON.entityTp * 2, score.entityTp)
    }

    @Test
    fun trophyTpSumsEveryUnlockedTierOfEveryFamily() {
        val score = TpScoreCalculator.score(emptyList(), listOf(family, family))
        val perFamily = RarityTier.COMMON.trophyBonusTp + RarityTier.UNCOMMON.trophyBonusTp
        assertEquals(perFamily * 2, score.trophyTp)
        assertEquals(score.entityTp + score.trophyTp, score.total)
    }

    @Test
    fun emptyInputsScoreZero() {
        assertEquals(TpScore.ZERO, TpScoreCalculator.score(emptyList(), emptyList()))
    }

    @Test
    fun keyedAwardsPayEachCompletedSealTierBonusOnceWithoutChangingEntityTp() {
        val entities = listOf(
            CanonicalTpEntity("DNK", RarityTier.COMMON),
            CanonicalTpEntity("NOR", RarityTier.COMMON),
        )
        val awards = listOf(
            KeyedAward("country_seals", "scandinavia", RarityTier.COMMON),
            KeyedAward("country_seals", "scandinavia", RarityTier.COMMON),
            KeyedAward("country_seals", "nordics", RarityTier.UNCOMMON),
        )
        val base = TpScoreCalculator.score(entities, emptyList())
        val withSeals = TpScoreCalculator.score(entities, emptyList(), awards)
        assertEquals(base.entityTp, withSeals.entityTp)
        assertEquals(RarityTier.COMMON.trophyBonusTp + RarityTier.UNCOMMON.trophyBonusTp, withSeals.trophyTp)
        assertEquals(base.entityTp + withSeals.trophyTp, withSeals.total)
    }
}
