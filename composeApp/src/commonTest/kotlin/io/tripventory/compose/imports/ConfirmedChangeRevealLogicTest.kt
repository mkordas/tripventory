package io.tripventory.compose.imports

import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryAttribution
import io.tripventory.shared.api.DiscoveryDto
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.domain.reveal.ConfirmedChangeFixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConfirmedChangeRevealLogicTest {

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
    fun `authoritative cabinet drops duplicate keys and only marks actual present proof`() {
        val keys = listOf("TROPHY_TIER:un193:COMMON", "TROPHY_TIER:un193:COMMON", "FIRST_ITEM:FIRST_STAMP")
        val statuses = mapOf(
            keys[0] to io.tripventory.shared.api.DiscoveryReviewStatus.ABSENT,
            keys[2] to io.tripventory.shared.api.DiscoveryReviewStatus.PRESENT,
        )
        val highlights = ConfirmedChangeRevealLogic.authoritativeHighlights(keys, statuses)
        assertEquals(2, highlights.size)
        assertFalse(highlights.first { it.kind == DiscoveryKind.TROPHY_TIER }.present)
        assertTrue(highlights.first { it.kind == DiscoveryKind.FIRST_ITEM }.present)
    }

    @Test
    fun `unknown or denied proof cannot become a present discovery`() {
        val keys = listOf("FIRST_ITEM:FIRST_STAMP", "NEW_ENTITY:airport-1", "SET_COMPLETED:set-un193")
        val highlights = ConfirmedChangeRevealLogic.authoritativeHighlights(keys, mapOf(
            keys[0] to io.tripventory.shared.api.DiscoveryReviewStatus.PRESENT,
            keys[2] to io.tripventory.shared.api.DiscoveryReviewStatus.ABSENT,
        ))
        assertTrue(highlights[0].present)
        assertFalse(highlights[1].present)
        assertEquals(io.tripventory.shared.api.DiscoveryReviewStatus.UNKNOWN, highlights[1].status)
        assertFalse(highlights[2].present)
        assertEquals(io.tripventory.shared.api.DiscoveryReviewStatus.ABSENT, highlights[2].status)
    }

    @Test
    fun `stale cabinet only acknowledges observed keys and its durable union survives restart with overflow`() = runTest {
        val dto = ConfirmedChangeDto(trophyToastSuppressionKeys = (1..111).map { "family-$it:EPIC" })
        val pending = ConfirmedChangeRevealLogic.trophyUnlockKeys(dto)
        val families = (1..111).map { number ->
            io.tripventory.shared.api.AchievementFamilyDto(
                familyId = "family-$number", titleKey = "family-$number", setId = "set-$number",
                resolved = true, collected = 1, total = 1,
                tiers = listOf(io.tripventory.shared.api.AchievementTierDto(io.tripventory.shared.domain.RarityTier.EPIC, 1, unlocked = true)),
            )
        }
        val freshActual = io.tripventory.compose.achievements.AchievementsLogic.unlockedKeys(families)
        val staleActual = io.tripventory.compose.achievements.AchievementsLogic.unlockedKeys(
            families.mapIndexed { index, family -> if (index == 0) family else
                family.copy(tiers = family.tiers.map { it.copy(unlocked = false) }) },
        )
        val session = BatchReviewSession("owner") { true }
        session.suppress("owner", pending)
        // Refused storage must not acknowledge anything.
        assertFalse(session.publishCabinetSeen("owner", staleActual) { false })
        assertEquals(pending, session.suppressionKeys("owner"))
        var durable = emptySet<String>()
        assertTrue(session.publishCabinetSeen("owner", staleActual) { durable = it; true })
        assertEquals(pending - "family-1:EPIC", session.suppressionKeys("owner"))
        assertEquals(staleActual + pending, durable)
        // Restart discards the in-memory pending set but the exact durable seen
        // baseline suppresses the actual high-tier fresh response.
        val reopened = BatchReviewSession("owner") { true }
        assertTrue(reopened.suppressionKeys("owner").isEmpty())
        assertTrue(io.tripventory.compose.achievements.AchievementsLogic.newHighUnlocks(durable, families).isEmpty())
        // The original session still acknowledges all observed only once a fresh copy is confirmed.
        assertTrue(session.publishCabinetSeen("owner", freshActual) { durable = it; true })
        assertTrue(session.suppressionKeys("owner").isEmpty())
        assertEquals(freshActual, durable)
    }

    @Test
    fun `same subject replacement retires payload and pending navigation`() {
        var current = true
        val session = ConfirmedChangeRevealSession("account-a", { current }, { it })
        session.batch.remember("account-a", listOf("FIRST_ITEM:FIRST_STAMP"), 1, false)
        session.batch.requestFamily("account-a", "FIRST_STAMP")
        val receipt = session.dismiss()
        assertTrue(session.navigationCurrent(receipt))
        current = false
        assertFalse(session.navigationCurrent(receipt))
        assertNull(session.batch.snapshot("account-a"))
        assertNull(session.batch.consumeFamily("account-a"))
        session.retire()
        current = true // even a broken upstream boolean cannot resurrect a retired scope
        assertFalse(session.current())
        assertNull(session.payload())
        val replacement = ConfirmedChangeRevealSession("account-a", { true }, { it })
        assertNull(replacement.batch.snapshot("account-a"))
        assertNull(replacement.batch.consumeFamily("account-a"))
    }

    @Test
    fun `session keys stay on one account and clear on switch`() {
        val session = BatchReviewSession("account-a") { true }
        session.remember("account-a", listOf("FIRST_ITEM:FIRST_STAMP"), 1, overflow = false)
        assertEquals(listOf("FIRST_ITEM:FIRST_STAMP"), session.snapshot("account-a")?.keys)
        assertNull(session.snapshot("account-b"))
        session.remember("account-a", listOf("FIRST_ITEM:FIRST_STAMP"), 1, overflow = false)
        session.clear("account-a")
        assertNull(session.snapshot("account-a"))
    }
}
