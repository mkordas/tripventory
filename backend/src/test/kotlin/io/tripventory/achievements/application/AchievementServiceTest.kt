package io.tripventory.achievements.application

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class AchievementServiceTest {
    private val userId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val manifest = AchievementManifest.parse(
        requireNotNull(javaClass.classLoader.getResource("catalogue/achievements.json")).readText()
    )

    private fun service(
        collected: Map<String, Set<String>>,
        entities: List<CanonicalTpEntity> = emptyList(),
        rankEnabled: Boolean = true,
        artwork: Map<String, TierEvidenceArt> = emptyMap(),
        requestedArtwork: MutableSet<String>? = null,
        monthlyFlights: List<Int>? = null,
    ) = AchievementService(manifest, object : AchievementMembershipSource {
        override fun resolve(userId: UUID) = ResolvedMembership(
            collected, entities, if (monthlyFlights != null) resolvedSets() + "FLIGHT_MONTHS" else resolvedSets(),
            monthlyFlights = monthlyFlights,
        )
        override fun collectedBySet(userId: UUID) = collected
        override fun tpEntities(userId: UUID) = entities
        override fun resolvedSets() = setOf("UN_193_COUNTRIES", "WORLD_ICONS_250")
    }, object : AchievementArtworkResolver {
        override fun resolve(entityIds: Set<String>): Map<String, TierEvidenceArt> {
            requestedArtwork?.addAll(entityIds)
            return artwork
        }
    }, rankEnabled)

    @Test
    fun `flight calendar exposes counts without awarding multiple credits for one month`() {
        val counts = List(12) { if (it == 0) 7 else 0 }
        val families = service(mapOf("FLIGHT_MONTHS" to setOf("1")), monthlyFlights = counts).achievements(userId).families
        val calendar = families.single { it.monthlyFlights != null }
        assertEquals("flight_calendar", calendar.familyId)
        assertEquals(counts, calendar.monthlyFlights)
        assertEquals(1, calendar.collected)
        assertNull(calendar.highest)
    }

    @Test
    fun `unlocked tiers list the first qualifying members and next tier is the lowest locked`() {
        val members = (1..5).map { "c$it" }.toSet()
        val un = service(mapOf("UN_193_COUNTRIES" to members)).achievements(userId)
        val family = un.families.single { it.setId == "UN_193_COUNTRIES" }

        assertEquals(true, family.resolved)
        assertEquals(5, family.collected)
        val first = family.tiers.first()
        assertEquals(RarityTier.COMMON, first.tier)
        assertEquals(5, first.threshold)
        assertEquals(true, first.unlocked)
        assertEquals(members.sorted(), first.evidenceIds)
        val locked = family.tiers.first { !it.unlocked }
        assertEquals(emptyList<String>(), locked.evidenceIds)
        assertEquals(locked.tier, family.next)
    }

    @Test
    fun `unresolved sets report zero progress and are flagged unresolved`() {
        val view = service(emptyMap()).achievements(userId)
        val unesco = view.families.single { it.familyId == "unesco" }

        assertEquals(false, unesco.resolved)
        assertNull(unesco.collected)
        assertNull(unesco.highest)
        assertNull(unesco.next)
        assertEquals(emptyList<TierEvidence>(), unesco.tiers)
    }

    @Test
    fun `unlocked tiers expose only a bounded member artwork strip`() {
        val members = (1..6).map { "p$it" }.toSet()
        val artworkByMember = members.associateWith { id ->
            TierEvidenceArt(id, "Place $id", "art-$id", "LANDMARK")
        }
        val requested = mutableSetOf<String>()
        val view = service(
            mapOf("WORLD_ICONS_250" to members),
            artwork = artworkByMember,
            requestedArtwork = requested
        ).achievements(userId)
        val first = view.families.single { it.setId == "WORLD_ICONS_250" }
            .tiers.first { it.unlocked }
        val expected = members.sorted().take(5)

        assertEquals(expected, first.evidenceIds)
        assertEquals(expected.map(artworkByMember::getValue), first.evidenceArt)
        assertEquals(expected.toSet(), requested)
    }

    @Test
    fun `no TP means no explorer rank`() {
        val view = service(emptyMap()).achievements(userId)

        assertNull(view.explorerRank)
        assertEquals(0, view.totalTp.entityTp)
        assertEquals(0, view.totalTp.trophyTp)
    }

    @Test
    fun `trophy TP is the sum of bonuses for every unlocked tier`() {
        val view = service(mapOf("UN_193_COUNTRIES" to setOf("c1"))).achievements(userId)
        val expected = view.families.sumOf { family -> family.tiers.filter { it.unlocked }.sumOf { it.tier.trophyBonusTp } }

        assertEquals(expected, view.totalTp.trophyTp)
    }

    @Test
    fun `explorer rank follows total TP bands`() {
        // 600 entity TP (10 x RARE) lands in VOYAGER (500..2499) before any trophy bonus is added.
        val entities = (1..10).map { CanonicalTpEntity("e$it", RarityTier.RARE) }
        val view = service(emptyMap(), entities).achievements(userId)

        assertEquals(600, view.totalTp.entityTp)
        assertEquals("VOYAGER", view.explorerRank)
    }

    @Test
    fun `explorer rank stays hidden until the owner confirms the bands`() {
        val entities = (1..10).map { CanonicalTpEntity("e$it", RarityTier.RARE) }

        assertNull(service(emptyMap(), entities, rankEnabled = false).achievements(userId).explorerRank)
    }

    @Test
    fun `supplied inputs are scored by the same membership as the user's own`() {
        val members = (1..5).map { "c$it" }.toSet()
        val inputs = AchievementInputs(countryIds = setOf(UUID.randomUUID()))
        val source = object : AchievementMembershipSource {
            override fun collectedBySet(userId: UUID) = mapOf("UN_193_COUNTRIES" to members)
            override fun tpEntities(userId: UUID) = emptyList<CanonicalTpEntity>()
            override fun load(userId: UUID) = inputs
            override fun resolve(inputs: AchievementInputs) = ResolvedMembership(mapOf("UN_193_COUNTRIES" to members), emptyList())
            override fun resolvedSets() = setOf("UN_193_COUNTRIES")
        }
        val service = AchievementService(
            manifest,
            source,
            object : AchievementArtworkResolver {
                override fun resolve(entityIds: Set<String>) = emptyMap<String, TierEvidenceArt>()
            },
            true
        )

        assertEquals(service.achievements(userId), service.achievements(source.load(userId)))
    }
}
