package io.tripventory.compose.achievements

import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.AchievementTierDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AchievementsLogicTest {
    private fun family(id: String, unlockedUpTo: RarityTier?, resolved: Boolean = true) = AchievementFamilyDto(
        familyId = id, titleKey = "achievement.family.$id.title", setId = id.uppercase(), resolved = resolved,
        tiers = if (!resolved) emptyList() else RarityTier.entries.map {
            AchievementTierDto(it, threshold = it.ordinal + 1, unlocked = unlockedUpTo != null && it <= unlockedUpTo)
        }
    )

    @Test
    fun `a place checklist requires a complete edition consistent with the achievement`() {
        val places = listOf("a", "b").mapIndexed { index, id ->
            SightCatalogItemDto(id, id, index + 1, "LANDMARK", id, visited = index == 0)
        }
        val badge = family("world_icons", RarityTier.COMMON).copy(
            setId = "WORLD_ICONS_250", total = 2, collected = 1,
            tiers = listOf(AchievementTierDto(RarityTier.COMMON, 1, true, listOf("a"))),
        )
        assertEquals(listOf(true, false), matchingSights(badge, places).map { it.collected })
        assertTrue(matchingSights(badge, places.take(1)).isEmpty())
        assertTrue(matchingSights(badge, places.map { it.copy(visited = !it.visited) }).isEmpty())
        assertTrue(matchingSights(badge, listOf(places.first(), places.first())).isEmpty())
        assertTrue(matchingSights(badge.copy(setId = "UNESCO_SITES"), places).isEmpty())
    }

    @Test
    fun `vault keeps only epic or better families grouped by domain best tier first`() {
        val vault = AchievementsLogic.vault(listOf(
            family("un193", RarityTier.LEGENDARY), family("iso249", RarityTier.RARE),
            family("capitals", RarityTier.EPIC), family("fleet_collector", null),
            family("unesco", RarityTier.MYTHIC, resolved = false)
        ))
        assertEquals(setOf(VaultDomain.COUNTRIES, VaultDomain.CAPITALS), vault.keys)
        assertEquals(listOf("un193"), vault.getValue(VaultDomain.COUNTRIES).map { it.family.familyId })
        assertEquals(RarityTier.LEGENDARY, vault.getValue(VaultDomain.COUNTRIES).single().tier)
    }

    @Test
    fun `any unlocked vaulted family is a vault entry flagged vaulted`() {
        val entry = AchievementsLogic.vault(listOf(family("vaulted_time_traveller", RarityTier.COMMON))).getValue(VaultDomain.AIRPORTS).single()
        assertTrue(entry.vaulted)
    }

    @Test
    fun `cabinet hides unresolved families filters by tier and lists unlocked first`() {
        val families = listOf(family("un193", RarityTier.UNCOMMON), family("unesco", null, resolved = false))
        assertEquals(6, AchievementsLogic.cabinet(families, null).size)
        assertEquals(1, AchievementsLogic.untrackedCount(families))
        val rare = AchievementsLogic.cabinet(families, RarityTier.RARE)
        assertEquals(listOf(RarityTier.RARE), rare.map { it.tier.tier })
        assertEquals(true, AchievementsLogic.cabinet(families, null).first().tier.unlocked)
    }

    @Test
    fun `cabinet progress and rarity filters intersect without treating unknown as progress`() {
        val families = listOf(
            family("un193", RarityTier.UNCOMMON).copy(collected = 2),
            family("iso249", null).copy(collected = 0),
            family("capitals", null),
            family("unesco", null, resolved = false),
        )

        val earned = AchievementsLogic.cabinet(families, null, CabinetProgress.EARNED)
        assertEquals(listOf(RarityTier.UNCOMMON, RarityTier.COMMON), earned.map { it.tier.tier })
        val inProgress = AchievementsLogic.cabinet(families, RarityTier.RARE, CabinetProgress.IN_PROGRESS)
        assertEquals(listOf("un193" to RarityTier.RARE), inProgress.map { it.family.familyId to it.tier.tier })
        assertEquals(3, AchievementsLogic.cabinet(families, RarityTier.RARE).size)
    }

    @Test
    fun `family grouping keeps all filtered milestone keys and highlights earned or next`() {
        val families = listOf(family("un193", RarityTier.UNCOMMON), family("airline_passport", null),
            family("unesco", null, resolved = false))
        val all = AchievementsLogic.cabinet(families, null)
        val groups = AchievementsLogic.cabinetGroups(all)
        assertEquals(2, groups.size)
        assertEquals(RarityTier.UNCOMMON, groups.single { it.primary.family.familyId == "un193" }.primary.tier.tier)
        assertEquals(RarityTier.COMMON, groups.single { it.primary.family.familyId == "airline_passport" }.primary.tier.tier)
        val flattened = groups.flatMap { listOf(it.primary) + it.others }
        assertEquals(all.size, flattened.size)
        assertEquals(all.map { it.key }.toSet(), flattened.map { it.key }.toSet())
        val filtered = AchievementsLogic.cabinetGroups(AchievementsLogic.cabinet(families, RarityTier.RARE))
        assertTrue(filtered.all { it.others.isEmpty() })
    }

    @Test
    fun `unearned family groups sort closest to unlock before distant milestones`() {
        val near = family("airline_passport", null).copy(
            collected = 4,
            tiers = listOf(
                AchievementTierDto(RarityTier.COMMON, threshold = 5, unlocked = false),
                AchievementTierDto(RarityTier.RARE, threshold = 20, unlocked = false),
            ),
        )
        val far = family("flight_timeline", null).copy(
            collected = 1,
            tiers = listOf(
                AchievementTierDto(RarityTier.COMMON, threshold = 10, unlocked = false),
                AchievementTierDto(RarityTier.MYTHIC, threshold = 500, unlocked = false),
            ),
        )
        val earned = family("un193", RarityTier.UNCOMMON)
        val sorted = AchievementsLogic.cabinetGroups(AchievementsLogic.cabinet(listOf(far, near, earned), null))
        assertEquals(listOf("un193", "airline_passport", "flight_timeline"), sorted.map { it.primary.family.familyId })
    }

    @Test
    fun `toast announces only new epic or better unlocks and never on the first load`() {
        val families = listOf(family("un193", RarityTier.LEGENDARY))
        assertTrue(AchievementsLogic.newHighUnlocks(null, families).isEmpty())
        val before = AchievementsLogic.unlockedKeys(listOf(family("un193", RarityTier.EPIC)))
        assertEquals(listOf(RarityTier.LEGENDARY), AchievementsLogic.newHighUnlocks(before, families).map { it.tier.tier })
        val commonOnly = AchievementsLogic.unlockedKeys(listOf(family("un193", null)))
        assertEquals(listOf(RarityTier.LEGENDARY, RarityTier.EPIC), AchievementsLogic.newHighUnlocks(commonOnly, families).map { it.tier.tier })
        assertTrue(AchievementsLogic.newHighUnlocks(AchievementsLogic.unlockedKeys(families), families).isEmpty())
    }

    @Test
    fun `a family that was not tracked before is not announced retroactively`() {
        val before = AchievementsLogic.unlockedKeys(listOf(family("un193", null), family("capitals", null, resolved = false)))
        val now = listOf(family("un193", null), family("capitals", RarityTier.LEGENDARY))
        assertTrue(AchievementsLogic.newHighUnlocks(before, now).isEmpty())
    }
}
