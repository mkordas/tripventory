package io.tripventory.compose.imports

import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.AchievementTierDto
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryAttribution
import io.tripventory.shared.api.DiscoveryDto
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.reveal.ConfirmedChangeFixtures
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfirmedChangeRevealLogicTest {
    @AfterTest
    fun clearSession() {
        BatchReviewSession.clear()
    }

    @Test
    fun `first stamp result leads with discoveries and keeps one session key`() {
        val change = ConfirmedChangeFixtures.firstStamp()
        assertTrue(ConfirmedChangeRevealLogic.shouldPresent(change))
        assertTrue(ConfirmedChangeRevealLogic.firstStamp(change))
        assertEquals(ConfirmedChangeNextAction.DISCOVERIES, ConfirmedChangeRevealLogic.nextAction(change))
        assertEquals(listOf("FIRST_ITEM:FIRST_STAMP"), ConfirmedChangeRevealLogic.sessionKeys(change))
    }

    @Test
    fun `pending confirmations win the single next action`() {
        val change = ConfirmedChangeFixtures.zeroAvailable(accepted = 0, pending = 3)
        assertEquals(ConfirmedChangeNextAction.PENDING, ConfirmedChangeRevealLogic.nextAction(change))
        assertTrue(ConfirmedChangeRevealLogic.shouldPresent(change))
    }

    @Test
    fun `unavailable and zero discoveries stay factual and open the atlas`() {
        val unavailable = ConfirmedChangeFixtures.unavailable(accepted = 4)
        assertEquals(ConfirmedChangeNextAction.ATLAS, ConfirmedChangeRevealLogic.nextAction(unavailable))
        assertTrue(ConfirmedChangeRevealLogic.sessionKeys(unavailable).isEmpty())
        val zero = ConfirmedChangeFixtures.zeroAvailable(accepted = 2)
        assertEquals(ConfirmedChangeNextAction.ATLAS, ConfirmedChangeRevealLogic.nextAction(zero))
        assertFalse(ConfirmedChangeRevealLogic.firstStamp(zero))
    }

    @Test
    fun `retry with no transition does not present a second result`() {
        assertFalse(ConfirmedChangeRevealLogic.shouldPresent(ConfirmedChangeDto()))
    }

    @Test
    fun `more than 100 discoveries overflow the session review bound`() {
        val discoveries = (1..100).map { index ->
            DiscoveryDto("NEW_ENTITY:id-$index", DiscoveryKind.NEW_ENTITY, "id-$index")
        }
        val change = ConfirmedChangeDto(
            accepted = 100,
            discoveries = discoveries,
            totalDiscoveries = 120,
            attribution = DiscoveryAttribution.AVAILABLE,
        )
        assertTrue(ConfirmedChangeRevealLogic.overflow(change))
        assertEquals(100, ConfirmedChangeRevealLogic.sessionKeys(change).size)
    }

    @Test
    fun `twelve trophy tiers and eight completed sets are twenty discoveries`() {
        val discoveries = (1..12).map { index ->
            DiscoveryDto("TROPHY_TIER:family-$index:COMMON", DiscoveryKind.TROPHY_TIER, "family-$index", "COMMON")
        } + (1..8).map { index ->
            DiscoveryDto("SET_COMPLETED:set-$index", DiscoveryKind.SET_COMPLETED, "set-$index")
        }
        val change = ConfirmedChangeDto(
            accepted = 100,
            discoveries = discoveries,
            totalDiscoveries = 20,
            attribution = DiscoveryAttribution.AVAILABLE,
        )
        assertEquals(20, change.totalDiscoveries)
        assertEquals(20, ConfirmedChangeRevealLogic.sessionKeys(change).size)
        assertEquals(ConfirmedChangeNextAction.DISCOVERIES, ConfirmedChangeRevealLogic.nextAction(change))
        assertFalse(ConfirmedChangeRevealLogic.overflow(change))
    }

    @Test
    fun `cabinet revalidation drops withdrawn trophies and duplicate keys`() {
        val families = listOf(
            AchievementFamilyDto(
                familyId = "un193",
                titleKey = "achievement.family.un193",
                setId = "set-un193",
                resolved = true,
                collected = 1,
                total = 193,
                tiers = listOf(AchievementTierDto(RarityTier.COMMON, 1, unlocked = false)),
            ),
        )
        val highlights = ConfirmedChangeRevealLogic.revalidate(
            keys = listOf("TROPHY_TIER:un193:COMMON", "TROPHY_TIER:un193:COMMON", "FIRST_ITEM:FIRST_STAMP"),
            families = families,
            completedSetIds = emptySet(),
            collectedEntityIds = emptySet(),
            firstStampStillValid = true,
        )
        assertEquals(2, highlights.size)
        assertFalse(highlights.first { it.kind == DiscoveryKind.TROPHY_TIER }.present)
        assertTrue(highlights.first { it.kind == DiscoveryKind.FIRST_ITEM }.present)
        val withdrawn = ConfirmedChangeRevealLogic.revalidate(
            keys = listOf("SET_COMPLETED:set-un193", "NEW_ENTITY:airport-1"),
            families = families,
            completedSetIds = emptySet(),
            collectedEntityIds = emptySet(),
            firstStampStillValid = true,
        )
        assertTrue(withdrawn.none { it.present })
        val kept = ConfirmedChangeRevealLogic.revalidate(
            keys = listOf("NEW_ENTITY:airport-1"),
            families = families,
            completedSetIds = emptySet(),
            collectedEntityIds = setOf("airport-1"),
            firstStampStillValid = true,
        )
        assertTrue(kept.single().present)
    }

    @Test
    fun `first stamp why falls back to a present trophy when the First Stamp family is absent`() {
        val families = listOf(
            AchievementFamilyDto(
                familyId = "airport_completion_pl",
                titleKey = "achievement.family.airport_completion_pl.title",
                setId = "AIRPORT_COMPLETION_PL",
                resolved = true,
                collected = 1,
                total = 15,
                tiers = listOf(AchievementTierDto(RarityTier.COMMON, 1, unlocked = true)),
            ),
        )
        val highlights = ConfirmedChangeRevealLogic.revalidate(
            keys = listOf("FIRST_ITEM:FIRST_STAMP", "TROPHY_TIER:airport_completion_pl:COMMON", "NEW_ENTITY:airport-1"),
            families = families,
            completedSetIds = emptySet(),
            collectedEntityIds = setOf("airport-1"),
            firstStampStillValid = true,
        )
        assertEquals(null, ConfirmedChangeRevealLogic.firstStampFamilyId(families))
        assertEquals("airport_completion_pl", ConfirmedChangeRevealLogic.firstStampFallbackHighlight(highlights)?.refId)
    }

    @Test
    fun `session keys stay on one account and clear on switch`() {
        BatchReviewSession.remember("account-a", listOf("FIRST_ITEM:FIRST_STAMP"), 1, overflow = false)
        assertEquals(listOf("FIRST_ITEM:FIRST_STAMP"), BatchReviewSession.snapshot("account-a")?.keys)
        assertNull(BatchReviewSession.snapshot("account-b"))
        BatchReviewSession.remember("account-a", listOf("FIRST_ITEM:FIRST_STAMP"), 1, overflow = false)
        BatchReviewSession.clear("account-a")
        assertNull(BatchReviewSession.snapshot("account-a"))
    }
}
