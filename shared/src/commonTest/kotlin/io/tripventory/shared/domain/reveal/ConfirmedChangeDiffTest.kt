package io.tripventory.shared.domain.reveal

import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryAttribution
import io.tripventory.shared.api.DiscoveryDto
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.domain.RarityTier
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConfirmedChangeDiffTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun `FIRST_ITEM only on zero to eligible transition with reserved FIRST_STAMP refId`() {
        val result = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.emptyState(),
            after = ConfirmedChangeFixtures.withEligible(
                entityIds = setOf("country-pl"),
                eligibleItemCount = 1,
            ),
        )

        assertEquals(DiscoveryAttribution.AVAILABLE, result.attribution)
        assertEquals(2, result.totalDiscoveries)
        assertEquals(
            listOf(
                DiscoveryDto(
                    key = "FIRST_ITEM:FIRST_STAMP",
                    kind = DiscoveryKind.FIRST_ITEM,
                    refId = ConfirmedChangeDiff.FIRST_STAMP_REF_ID,
                ),
                DiscoveryDto(
                    key = "NEW_ENTITY:country-pl",
                    kind = DiscoveryKind.NEW_ENTITY,
                    refId = "country-pl",
                ),
            ),
            result.discoveries,
        )
    }

    @Test
    fun `no FIRST_ITEM when before already had eligible items`() {
        val result = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.withEligible(
                entityIds = setOf("a"),
                eligibleItemCount = 1,
            ),
            after = ConfirmedChangeFixtures.withEligible(
                entityIds = setOf("a", "b"),
                eligibleItemCount = 2,
            ),
        )

        assertEquals(1, result.totalDiscoveries)
        assertEquals(DiscoveryKind.NEW_ENTITY, result.discoveries.single().kind)
        assertEquals("b", result.discoveries.single().refId)
    }

    @Test
    fun `zero retry leaves AVAILABLE with empty discoveries`() {
        val before = ConfirmedChangeFixtures.withEligible(
            entityIds = setOf("a"),
            completedSetIds = setOf("set-1"),
            unlockedTrophyTiers = setOf(ConfirmedChangeFixtures.trophy("fam", RarityTier.COMMON)),
            eligibleItemCount = 3,
        )
        val result = ConfirmedChangeDiff.diff(
            before = before,
            after = before,
            accepted = 0,
            skipped = 2,
            duplicate = 1,
            pending = 4,
        )

        assertEquals(
            ConfirmedChangeDto(
                accepted = 0,
                skipped = 2,
                duplicate = 1,
                pending = 4,
                discoveries = emptyList(),
                totalDiscoveries = 0,
                attribution = DiscoveryAttribution.AVAILABLE,
            ),
            result,
        )
        assertEquals(0, ConfirmedChangeFixtures.zeroAvailable().totalDiscoveries)
    }

    @Test
    fun `UNAVAILABLE never fabricates discoveries`() {
        val result = ConfirmedChangeDiff.unavailable(accepted = 5, pending = 2)

        assertEquals(DiscoveryAttribution.UNAVAILABLE, result.attribution)
        assertEquals(emptyList(), result.discoveries)
        assertEquals(0, result.totalDiscoveries)
        assertEquals(5, result.accepted)
        assertEquals(2, result.pending)
        assertEquals(result, ConfirmedChangeFixtures.unavailable(accepted = 5, pending = 2))
    }

    @Test
    fun `multi-tier trophies and completed sets appear as distinct keys`() {
        val result = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.withEligible(
                unlockedTrophyTiers = setOf(ConfirmedChangeFixtures.trophy("fleet", RarityTier.COMMON)),
                eligibleItemCount = 1,
            ),
            after = ConfirmedChangeFixtures.withEligible(
                completedSetIds = setOf("set-unesco", "set-icons"),
                unlockedTrophyTiers = setOf(
                    ConfirmedChangeFixtures.trophy("fleet", RarityTier.COMMON),
                    ConfirmedChangeFixtures.trophy("fleet", RarityTier.UNCOMMON),
                    ConfirmedChangeFixtures.trophy("fleet", RarityTier.RARE),
                    ConfirmedChangeFixtures.trophy("countries", RarityTier.COMMON),
                ),
                eligibleItemCount = 1,
            ),
        )

        assertEquals(
            listOf(
                "SET_COMPLETED:set-icons",
                "SET_COMPLETED:set-unesco",
                "TROPHY_TIER:countries:COMMON",
                "TROPHY_TIER:fleet:RARE",
                "TROPHY_TIER:fleet:UNCOMMON",
            ),
            result.discoveries.map { it.key },
        )
        assertEquals(5, result.totalDiscoveries)
    }

    @Test
    fun `FIRST_STAMP trophy tier is not duplicated when FIRST_ITEM is present`() {
        val result = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.emptyState(),
            after = ConfirmedChangeFixtures.withEligible(
                unlockedTrophyTiers = setOf(
                    ConfirmedChangeFixtures.trophy(ConfirmedChangeDiff.FIRST_STAMP_REF_ID, RarityTier.COMMON),
                    ConfirmedChangeFixtures.trophy("other", RarityTier.COMMON),
                ),
                eligibleItemCount = 1,
            ),
        )

        assertEquals(
            listOf(
                "FIRST_ITEM:FIRST_STAMP",
                "TROPHY_TIER:other:COMMON",
            ),
            result.discoveries.map { it.key },
        )
        assertTrue(result.discoveries.none { it.kind == DiscoveryKind.TROPHY_TIER && it.refId == ConfirmedChangeDiff.FIRST_STAMP_REF_ID })
        assertEquals(listOf("FIRST_STAMP:COMMON", "other:COMMON"), result.trophyToastSuppressionKeys)
    }

    @Test
    fun `overflow retains all exact trophy suppression keys including omitted First Stamp`() {
        val trophies = (1..110).map { ConfirmedChangeFixtures.trophy("family-$it", RarityTier.COMMON) }.toSet() +
            ConfirmedChangeFixtures.trophy(ConfirmedChangeDiff.FIRST_STAMP_REF_ID, RarityTier.COMMON)
        val dto = ConfirmedChangeDiff.diff(ConfirmedChangeFixtures.emptyState(),
            ConfirmedChangeFixtures.withEligible(unlockedTrophyTiers = trophies, eligibleItemCount = 1))
        assertEquals(100, dto.discoveries.size)
        assertEquals(111, dto.trophyToastSuppressionKeys.size)
        assertTrue("FIRST_STAMP:COMMON" in dto.trophyToastSuppressionKeys)
        assertTrue("family-110:COMMON" in dto.trophyToastSuppressionKeys)
    }

    @Test
    fun `shuffled input yields deterministic stable key order within kind`() {
        val entities = listOf("z-entity", "a-entity", "m-entity")
        val sets = listOf("set-z", "set-a", "set-m")
        val trophies = listOf(
            ConfirmedChangeFixtures.trophy("fam-z", RarityTier.EPIC),
            ConfirmedChangeFixtures.trophy("fam-a", RarityTier.COMMON),
            ConfirmedChangeFixtures.trophy("fam-m", RarityTier.RARE),
        )

        val forward = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.withEligible(eligibleItemCount = 1),
            after = ConfirmedChangeFixtures.withEligible(
                entityIds = entities.toSet(),
                completedSetIds = sets.toSet(),
                unlockedTrophyTiers = trophies.toSet(),
                eligibleItemCount = 1,
            ),
        )
        val reversed = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.withEligible(eligibleItemCount = 1),
            after = ConfirmedChangeFixtures.withEligible(
                entityIds = entities.asReversed().toSet(),
                completedSetIds = sets.asReversed().toSet(),
                unlockedTrophyTiers = trophies.asReversed().toSet(),
                eligibleItemCount = 1,
            ),
        )

        assertEquals(forward, reversed)
        assertEquals(
            listOf(
                "SET_COMPLETED:set-a",
                "SET_COMPLETED:set-m",
                "SET_COMPLETED:set-z",
                "TROPHY_TIER:fam-a:COMMON",
                "TROPHY_TIER:fam-m:RARE",
                "TROPHY_TIER:fam-z:EPIC",
                "NEW_ENTITY:a-entity",
                "NEW_ENTITY:m-entity",
                "NEW_ENTITY:z-entity",
            ),
            forward.discoveries.map { it.key },
        )
    }

    @Test
    fun `100 cap keeps exact totalDiscoveries for 101 distinct keys`() {
        val entityIds = (1..101).map { "entity-${it.toString().padStart(3, '0')}" }.toSet()
        val result = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.withEligible(eligibleItemCount = 1),
            after = ConfirmedChangeFixtures.withEligible(entityIds = entityIds, eligibleItemCount = 1),
        )

        assertEquals(101, result.totalDiscoveries)
        assertEquals(ConfirmedChangeDiff.MAX_DISCOVERIES, result.discoveries.size)
        assertEquals("NEW_ENTITY:entity-001", result.discoveries.first().key)
        assertEquals("NEW_ENTITY:entity-100", result.discoveries.last().key)
        assertTrue(result.discoveries.none { it.refId == "entity-101" })
    }

    @Test
    fun `exactly 100 discoveries are not truncated`() {
        val entityIds = (1..100).map { "e-${it.toString().padStart(3, '0')}" }.toSet()
        val result = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.withEligible(eligibleItemCount = 1),
            after = ConfirmedChangeFixtures.withEligible(entityIds = entityIds, eligibleItemCount = 1),
        )

        assertEquals(100, result.totalDiscoveries)
        assertEquals(100, result.discoveries.size)
    }

    @Test
    fun `mixed-kind overflow keeps higher-priority discoveries inside the 100 cap`() {
        // 1 FIRST_ITEM + 3 sets + 3 trophies + 98 entities = 105; cap must keep FIRST_ITEM/sets/trophies.
        val entityIds = (1..98).map { "entity-${it.toString().padStart(3, '0')}" }.toSet()
        val result = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.emptyState(),
            after = ConfirmedChangeFixtures.withEligible(
                entityIds = entityIds,
                completedSetIds = setOf("set-a", "set-b", "set-c"),
                unlockedTrophyTiers = setOf(
                    ConfirmedChangeFixtures.trophy("fam-a", RarityTier.COMMON),
                    ConfirmedChangeFixtures.trophy("fam-b", RarityTier.RARE),
                    ConfirmedChangeFixtures.trophy("fam-c", RarityTier.EPIC),
                ),
                eligibleItemCount = 1,
            ),
        )

        assertEquals(105, result.totalDiscoveries)
        assertEquals(ConfirmedChangeDiff.MAX_DISCOVERIES, result.discoveries.size)
        assertEquals(
            listOf(
                "FIRST_ITEM:FIRST_STAMP",
                "SET_COMPLETED:set-a",
                "SET_COMPLETED:set-b",
                "SET_COMPLETED:set-c",
                "TROPHY_TIER:fam-a:COMMON",
                "TROPHY_TIER:fam-b:RARE",
                "TROPHY_TIER:fam-c:EPIC",
            ),
            result.discoveries.take(7).map { it.key },
        )
        assertEquals(93, result.discoveries.count { it.kind == DiscoveryKind.NEW_ENTITY })
        assertEquals("NEW_ENTITY:entity-001", result.discoveries[7].key)
        assertEquals("NEW_ENTITY:entity-093", result.discoveries.last().key)
        assertTrue(result.discoveries.none { it.refId == "entity-094" })
    }

    @Test
    fun `independently resolved snapshots with the same canonical IDs yield one discovery each`() {
        // Inputs are already-canonical (no alias table). Two resolution paths that collapse to the
        // same geo_entity_id / set id / trophy key must produce identical diffs and a single key each.
        val canonicalEntity = "geo-entity-canonical"
        val canonicalSet = "set-canonical"
        val canonicalTrophy = ConfirmedChangeFixtures.trophy("fam-canonical", RarityTier.COMMON)
        val before = ConfirmedChangeFixtures.withEligible(eligibleItemCount = 1)

        val afterFromAliasPathA = ConfirmedChangeFixtures.withEligible(
            entityIds = setOf(canonicalEntity),
            completedSetIds = setOf(canonicalSet),
            unlockedTrophyTiers = setOf(canonicalTrophy),
            eligibleItemCount = 1,
        )
        val afterFromAliasPathB = ResolvedCollectibles(
            entityIds = linkedSetOf(canonicalEntity),
            completedSetIds = linkedSetOf(canonicalSet),
            unlockedTrophyTiers = linkedSetOf(canonicalTrophy),
            eligibleItemCount = 1,
        )

        val fromA = ConfirmedChangeDiff.diff(before = before, after = afterFromAliasPathA)
        val fromB = ConfirmedChangeDiff.diff(before = before, after = afterFromAliasPathB)

        assertEquals(fromA, fromB)
        assertEquals(
            listOf(
                "SET_COMPLETED:set-canonical",
                "TROPHY_TIER:fam-canonical:COMMON",
                "NEW_ENTITY:geo-entity-canonical",
            ),
            fromA.discoveries.map { it.key },
        )
        assertEquals(3, fromA.totalDiscoveries)

        // Before already holds the canonical ID (resolved via another alias): after with the same ID is quiet.
        val alreadyCollected = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.withEligible(
                entityIds = setOf(canonicalEntity),
                completedSetIds = setOf(canonicalSet),
                unlockedTrophyTiers = setOf(canonicalTrophy),
                eligibleItemCount = 1,
            ),
            after = afterFromAliasPathB,
        )
        assertEquals(0, alreadyCollected.totalDiscoveries)
        assertEquals(emptyList(), alreadyCollected.discoveries)
    }

    @Test
    fun `serialization round trip and unknown-key compatibility`() {
        val original = ConfirmedChangeDiff.diff(
            before = ConfirmedChangeFixtures.emptyState(),
            after = ConfirmedChangeFixtures.withEligible(
                entityIds = setOf("entity-1"),
                completedSetIds = setOf("set-1"),
                unlockedTrophyTiers = setOf(ConfirmedChangeFixtures.trophy("fam", RarityTier.RARE)),
                eligibleItemCount = 1,
            ),
            accepted = 3,
            pending = 1,
        )

        val encoded = json.encodeToString(ConfirmedChangeDto.serializer(), original)
        val decoded = json.decodeFromString(ConfirmedChangeDto.serializer(), encoded)
        assertEquals(original, decoded)

        val withUnknown = json.decodeFromString(
            ConfirmedChangeDto.serializer(),
            """{"accepted":1,"skipped":0,"duplicate":0,"pending":0,"discoveries":[],"totalDiscoveries":0,
               "attribution":"AVAILABLE","futureField":true}""",
        )
        assertEquals(DiscoveryAttribution.AVAILABLE, withUnknown.attribution)
        assertEquals(1, withUnknown.accepted)

        val minimal = json.decodeFromString(ConfirmedChangeDto.serializer(), "{}")
        assertEquals(ConfirmedChangeDto(), minimal)
    }

    @Test
    fun `fixture firstStamp is a successful FIRST_ITEM-only result`() {
        val fixture = ConfirmedChangeFixtures.firstStamp()

        assertEquals(1, fixture.accepted)
        assertEquals(0, fixture.skipped)
        assertEquals(0, fixture.duplicate)
        assertEquals(0, fixture.pending)
        assertEquals(DiscoveryAttribution.AVAILABLE, fixture.attribution)
        assertEquals(1, fixture.totalDiscoveries)
        assertEquals(
            listOf(
                DiscoveryDto(
                    key = "FIRST_ITEM:FIRST_STAMP",
                    kind = DiscoveryKind.FIRST_ITEM,
                    refId = ConfirmedChangeDiff.FIRST_STAMP_REF_ID,
                ),
            ),
            fixture.discoveries,
        )
        assertEquals(
            ConfirmedChangeDiff.diff(
                before = ConfirmedChangeFixtures.emptyState(),
                after = ConfirmedChangeFixtures.withEligible(entityIds = emptySet(), eligibleItemCount = 1),
                accepted = 1,
            ),
            fixture,
        )
    }
}
