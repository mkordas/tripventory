package io.tripventory.compose.wrapped

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.AchievementTierDto
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.TpScoreDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedDomain
import io.tripventory.shared.domain.wrapped.WrappedSlide
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.domain.wrapped.WrappedValue
import io.tripventory.shared.domain.wrapped.WrappedLine
import io.tripventory.shared.domain.wrapped.WrappedLineKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrappedRenderModelTest {
    private val en = UiStrings(UiLanguages.supported.first { it.code == "en" })

    private fun family(id: String, upTo: RarityTier?, resolved: Boolean = true, total: Int? = 10) = AchievementFamilyDto(
        familyId = id, titleKey = "achievement.family.$id.title", setId = id, resolved = resolved, collected = 4, total = total,
        tiers = if (!resolved) emptyList() else RarityTier.entries.map { AchievementTierDto(it, it.ordinal + 1, unlocked = upTo != null && it <= upTo) }
    )

    @Test
    fun `values are formatted for the reader`() {
        assertEquals("1,234 km", WrappedValue.Kilometres(1234).format(en))
        assertEquals("2025", WrappedValue.Year(2025).format(en))
        assertEquals("Mythic", WrappedValue.Tier(RarityTier.MYTHIC).format(en))
        assertEquals("5 / 10", WrappedValue.Progress(5, 10).format(en))
        assertEquals("UN member states", WrappedValue.TextKey("achievement.family.un193.title").format(en))
    }

    @Test
    fun `a collector card puts its rarity first and its name below`() {
        val card = WrappedSlide(
            WrappedSlideKind.COLLECTOR_CARD, WrappedDomain.AIRPORT, RarityTier.LEGENDARY, vaulted = true,
            lines = listOf(WrappedLine("wrapped.line.card_name", WrappedValue.Text("Kai Tak"), WrappedLineKind.NAME), WrappedLine("wrapped.line.card_tier", WrappedValue.Tier(RarityTier.LEGENDARY), WrappedLineKind.RARITY))
        ).toRenderModel(en)
        assertEquals("Airports", card.title)
        assertEquals("Legendary", card.heroValue)
        assertEquals(listOf("Kai Tak"), card.rows.map { it.value })
        assertEquals("Vaulted", card.vaultedLabel)
    }

    @Test
    fun `a redacted card still shows what it is and its rarity`() {
        val card = WrappedSlide(
            WrappedSlideKind.COLLECTOR_CARD, WrappedDomain.LANDMARK, RarityTier.MYTHIC,
            lines = listOf(WrappedLine("wrapped.line.card_tier", WrappedValue.Tier(RarityTier.MYTHIC), WrappedLineKind.RARITY))
        ).toRenderModel(en)
        assertEquals("Mythic", card.heroValue)
        assertTrue(card.rows.isEmpty())
        assertNull(card.vaultedLabel)
    }

    @Test
    fun `a passport shows its first line as the hero figure`() {
        val model = WrappedSlide(
            WrappedSlideKind.LIFETIME_PASSPORT,
            lines = listOf(WrappedLine("wrapped.line.flights", WrappedValue.Count(1200), WrappedLineKind.FIGURE), WrappedLine("wrapped.line.airports", WrappedValue.Count(40), WrappedLineKind.FIGURE))
        ).toRenderModel(en)
        assertEquals("Lifetime passport", model.title)
        assertEquals("1,200", model.heroValue)
        assertEquals("Flights", model.heroLabel)
        assertEquals("40", model.rows.single().value)
    }

    @Test
    fun `achievements become sets and cards without inventing unknowns`() {
        val dto = AchievementsDto(
            totalTp = TpScoreDto(total = 700),
            families = listOf(
                family("un193", RarityTier.MYTHIC), family("unesco", RarityTier.RARE), family("capitals", null),
                family("mega_hubs", RarityTier.MYTHIC, resolved = false), family("remote_islands", RarityTier.EPIC, total = null),
                family("vaulted_time_traveller", RarityTier.COMMON)
            )
        )
        val (sets, cards, tp) = achievementsToWrapped(dto)
        assertEquals(700, tp)
        assertEquals(setOf("un193", "unesco", "vaulted_time_traveller"), sets.map { it.familyId }.toSet())
        assertEquals(setOf("un193", "vaulted_time_traveller", "remote_islands"), cards.map { it.id }.toSet())
        assertTrue(cards.first { it.id == "vaulted_time_traveller" }.vaulted)
        assertNull(cards.first { it.id == "vaulted_time_traveller" }.tier)
    }
}
