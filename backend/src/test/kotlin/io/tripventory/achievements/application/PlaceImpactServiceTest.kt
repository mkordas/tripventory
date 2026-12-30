package io.tripventory.achievements.application

import io.tripventory.collections.application.CollectionProgressReader
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.shared.domain.achievements.KeyedAward
import io.tripventory.shared.domain.achievements.KeyedAwardFamily
import io.tripventory.footprint.application.FootprintProjection
import io.tripventory.collections.application.SetProgress
import io.tripventory.collections.application.SetState
import io.tripventory.footprint.application.NonFlightFootprintFacts
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementFamily
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.AchievementSet
import io.tripventory.shared.domain.achievements.AchievementTier
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
import io.tripventory.shared.domain.achievements.TpScoreCalculator
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anySet
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class PlaceImpactServiceTest {
    private val userId = UUID.randomUUID()
    private val place = UUID.randomUUID()
    private val secondPlace = UUID.randomUUID()
    private val country = UUID.randomUUID()
    private val secondCountry = UUID.randomUUID()
    private val collectionId = UUID.randomUUID()

    private val nodes = mapOf(
        place.toString() to attraction(place.toString(), listOf(country.toString())),
        secondPlace.toString() to attraction(secondPlace.toString(), listOf(secondCountry.toString())),
        country.toString() to countryNode(country.toString()),
        secondCountry.toString() to countryNode(secondCountry.toString()),
    )

    @Test
    fun `predicted score matches the projection after an equivalent actual visit`() {
        val facts = UserFootprintFacts(emptyList(), emptyList(), emptyList(), 360)
        val service = service(facts)
        val predicted = service.evaluate(userId, listOf(PlaceImpactSelection(place)))

        val actualFacts = facts.copy(
            visits = listOf(DirectVisitFact("actual-visit", place.toString(), country.toString()))
        )
        val actualProjection = UserFootprintService(repository(facts, nodes)).projection(userId, actualFacts)
        val actualMembership = membership().resolve(
            AchievementInputs(
                countryIds = actualProjection.result.countedCountries.map(UUID::fromString).toSet(),
                placeIds = actualProjection.result.places.keys.map(UUID::fromString).toSet(),
            )
        )
        val actualTp = TpScoreCalculator.score(
            actualMembership.tpEntities,
            AchievementEvaluator.evaluate(manifest(), actualMembership.collected),
        )

        assertEquals(actualTp.total, predicted.travelPoints.afterTotal)
        assertEquals(actualTp.total - 0, predicted.travelPoints.totalDelta)
        assertEquals(listOf(PlaceImpactTrophyTier("test-family", "test.family", RarityTier.COMMON)), predicted.newlyUnlockedTrophyTiers)
    }

    @Test
    fun `what if preserves actual flight facts and measured cabinet counts`() {
        val facts = UserFootprintFacts(emptyList(), emptyList(), emptyList(), 360)
        val flight = CompletedFlightFact(UUID.randomUUID(), UUID.randomUUID(), "A320", distanceKm = 150.0)
        val base = membership(setOf("TEST_SET", "MISSING_SET", "DISTANCE_SET"))
        val inputsSeen = mutableListOf<AchievementInputs>()
        val source = object : AchievementMembershipSource by base {
            override fun resolve(inputs: AchievementInputs): ResolvedMembership {
                inputsSeen += inputs
                return base.resolve(inputs).copy(measuredCounts = mapOf("DISTANCE_SET" to 150))
            }
        }
        val realManifest = manifest().let {
            it.copy(
                sets = it.sets + AchievementSet("DISTANCE_SET", "Distance", null,
                    io.tripventory.shared.domain.achievements.AchievementMeasure.DISTANCE_KM),
                families = it.families + AchievementFamily(
                    id = "distance-family", titleKey = "test.distance", setId = "DISTANCE_SET",
                    tiers = listOf(AchievementTier(RarityTier.COMMON, 100)), oneShot = true,
                ),
            )
        }
        val predicted = service(facts, membershipSource = source, achievementManifest = realManifest, flights = listOf(flight))
            .evaluate(userId, listOf(PlaceImpactSelection(place)))
        assertEquals(2, inputsSeen.size)
        assertTrue(inputsSeen.all { it.completedFlightFacts == listOf(flight) && it.footprint != null && it.countryPresenceYears != null })
        assertTrue(inputsSeen.all { it.airportIds == setOf(flight.originAirportId, flight.destinationAirportId) })
        assertEquals(RarityTier.COMMON.trophyBonusTp, predicted.travelPoints.beforeTotal)
        assertEquals(listOf(PlaceImpactTrophyTier("test-family", "test.family", RarityTier.COMMON)), predicted.newlyUnlockedTrophyTiers)
    }

    @Test
    fun `an already collected place predicts no change and needs no side selection`() {
        val facts = UserFootprintFacts(
            emptyList(), emptyList(),
            listOf(DirectVisitFact("existing", place.toString(), country.toString())),
            360,
        )
        var membershipCalls = 0
        val base = membership()
        val countedMembership = object : AchievementMembershipSource by base {
            override fun resolve(inputs: AchievementInputs): ResolvedMembership {
                membershipCalls++
                return base.resolve(inputs)
            }
        }
        val result = service(facts, membershipSource = countedMembership).evaluate(userId, listOf(PlaceImpactSelection(place)))

        assertEquals(1, membershipCalls)
        assertTrue(result.places.single().alreadyBeen)
        assertEquals(false, result.places.single().requiresCountrySide)
        assertEquals(0, result.travelPoints.totalDelta)
        assertTrue(result.setProgress.isEmpty())
        assertTrue(result.newlyUnlockedTrophyTiers.isEmpty())
    }

    @Test
    fun `overlapping selected places are unioned rather than summed`() {
        val facts = UserFootprintFacts(emptyList(), emptyList(), emptyList(), 360)
        val result = service(facts).evaluate(
            userId,
            listOf(PlaceImpactSelection(place), PlaceImpactSelection(secondPlace)),
        )

        assertEquals(1, result.setProgress.size)
        assertEquals(0, result.setProgress.single().beforeCollected)
        assertEquals(2, result.setProgress.single().afterCollected)
        assertEquals(1, result.newlyUnlockedTrophyTiers.size)
    }

    @Test
    fun `a transboundary place requires an explicit side before claiming a delta`() {
        val transboundary = UUID.randomUUID()
        val facts = UserFootprintFacts(emptyList(), emptyList(), emptyList(), 360)
        val fullNodes = nodes + (
            transboundary.toString() to attraction(
                transboundary.toString(),
                listOf(country.toString(), secondCountry.toString()),
            )
            )
        val service = service(facts, nodes = fullNodes)

        val unresolved = service.evaluate(userId, listOf(PlaceImpactSelection(transboundary)))
        assertEquals(true, unresolved.places.single().requiresCountrySide)
        assertNull(unresolved.travelPoints.totalDelta)
        assertTrue(unresolved.setProgress.isEmpty())
        assertTrue(unresolved.newlyUnlockedTrophyTiers.isEmpty())

        val oneSide = service.evaluate(
            userId,
            listOf(PlaceImpactSelection(transboundary, setOf(country))),
        )
        assertEquals(false, oneSide.places.single().requiresCountrySide)
        assertEquals(listOf(country), oneSide.places.single().selectedCountrySideIds)
        assertEquals(RarityTier.COMMON.entityTp, oneSide.travelPoints.entityDelta)

        val resolved = service.evaluate(
            userId,
            listOf(PlaceImpactSelection(transboundary, setOf(country, secondCountry))),
        )
        assertEquals(false, resolved.places.single().requiresCountrySide)
        assertEquals(setOf(country, secondCountry), resolved.places.single().selectedCountrySideIds.toSet())
        // The fixture awards TP for countries, not a count of country sides.
        assertEquals(2 * RarityTier.COMMON.entityTp, resolved.travelPoints.entityDelta)
        assertEquals(RarityTier.COMMON.entityTp, resolved.travelPoints.entityDelta!! - oneSide.travelPoints.entityDelta!!)
    }

    @Test
    fun `unresolved families are reported instead of being treated as zero`() {
        val facts = UserFootprintFacts(emptyList(), emptyList(), emptyList(), 360)
        val result = service(facts, resolvedSets = setOf("TEST_SET")).evaluate(userId, listOf(PlaceImpactSelection(place)))

        assertEquals(listOf("missing-family"), result.unavailableFamilyIds)
        assertEquals(false, result.travelPoints.resolved)
        assertNull(result.travelPoints.trophyDelta)
        assertNull(result.travelPoints.totalDelta)
    }

    @Test
    fun `more than twenty places are rejected before evaluation`() {
        val facts = UserFootprintFacts(emptyList(), emptyList(), emptyList(), 360)
        val selections = (0..20).map { PlaceImpactSelection(UUID.randomUUID()) }

        val error = kotlin.runCatching {
            service(facts).evaluate(userId, selections)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message?.contains("at most 20") == true)
    }

    @Test
    fun `unknown collection progress is not reported as zero`() {
        val facts = UserFootprintFacts(emptyList(), emptyList(), emptyList(), 360)
        val result = service(facts, unknownBefore = true).evaluate(userId, listOf(PlaceImpactSelection(place)))
        assertTrue(result.setProgress.isEmpty())
    }

    @Test
    fun `fixed seal awards match cabinet totals without counting undeclared keys`() {
        val facts = UserFootprintFacts(emptyList(), emptyList(), emptyList(), 360)
        val catalogue = mock(CountryCatalogService::class.java)
        `when`(catalogue.canonicalVisitedCountryIds(userId)).thenReturn(setOf(secondCountry))
        `when`(catalogue.canonicalVisitedCountryIds(org.mockito.ArgumentMatchers.eq(userId) ?: userId, any<FootprintProjection>()))
            .thenReturn(setOf(secondCountry, country))
        val baselineAward = KeyedAward("country_seals", "held", RarityTier.RARE)
        val newAward = KeyedAward("country_seals", "new", RarityTier.RARE)
        val unauthorised = KeyedAward("unknown", "unknown", RarityTier.MYTHIC)
        val base = membership()
        val source = object : AchievementMembershipSource by base {
            override fun resolve(inputs: AchievementInputs): ResolvedMembership {
                val canonical = requireNotNull(inputs.canonicalCountryIds)
                assertTrue(secondCountry in canonical)
                return base.resolve(inputs).copy(keyedAwards = listOf(baselineAward, unauthorised) +
                    if (country in canonical) listOf(newAward, newAward) else emptyList())
            }
        }
        val manifest = manifest().copy(keyedFamilies = listOf(KeyedAwardFamily("country_seals", "test.seals", "TEST_SET")))
        val result = service(facts, membershipSource = source, achievementManifest = manifest, countries = catalogue)
            .evaluate(userId, listOf(PlaceImpactSelection(place)))
        assertEquals(RarityTier.RARE.trophyBonusTp, result.travelPoints.beforeTotal)
        assertEquals(RarityTier.RARE.trophyBonusTp + RarityTier.COMMON.trophyBonusTp, result.travelPoints.trophyDelta)
        assertEquals(result.travelPoints.beforeTotal + result.travelPoints.totalDelta!!, result.travelPoints.afterTotal)
    }

    private fun service(
        facts: UserFootprintFacts,
        nodes: Map<String, GeoNode> = this.nodes,
        resolvedSets: Set<String> = setOf("TEST_SET", "MISSING_SET"),
        unknownBefore: Boolean = false,
        membershipSource: AchievementMembershipSource = membership(resolvedSets),
        achievementManifest: AchievementManifest = manifest(),
        flights: List<CompletedFlightFact> = emptyList(),
        countries: CountryCatalogService = mock(CountryCatalogService::class.java),
    ): PlaceImpactService {
        val repository = repository(facts, nodes)
        val reader = mock(CollectionProgressReader::class.java)
        `when`(reader.progress(anySet<UUID>(), any())).thenAnswer { invocation ->
            val collected = invocation.getArgument<Set<UUID>>(0)
            val requested = invocation.getArgument<List<UUID>?>(1)
            if (requested == null) {
                listOf(SetProgress(collectionId, "TEST_SET", 1, 2, collected.count { it == place || it == secondPlace }, SetState.AVAILABLE))
            } else {
                listOf(
                    SetProgress(
                        collectionId = collectionId,
                        systemCode = "TEST_SET",
                        editionToken = 1,
                        total = 2,
                        collected = if (unknownBefore && collected.isEmpty()) null else collected.count { it == place || it == secondPlace },
                        state = if (unknownBefore && collected.isEmpty()) SetState.UNAVAILABLE else SetState.AVAILABLE,
                    )
                )
            }
        }
        return PlaceImpactService(
            footprint = UserFootprintService(repository),
            collectionProgress = reader,
            achievementManifest = achievementManifest,
            achievementMembership = membershipSource,
            flightAchievementFacts = { flights },
            countries = countries,
        )
    }

    private fun repository(facts: UserFootprintFacts, nodes: Map<String, GeoNode>) =
        object : UserFootprintRepository {
            override fun loadFacts(userId: UUID) = facts
            override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) =
                NonFlightFootprintFacts(emptyList(), emptyList(), emptySet())

            override fun loadNodes(userId: UUID, entityIds: Set<String>) = nodes.filterKeys { it in entityIds || entityIds.any { root -> it in nodes[root]?.territorialUnitIds.orEmpty() } }
            override fun describeSources(userId: UUID, factIds: Set<String>) = emptyMap<String, SourceLabel>()
        }

    private fun membership(resolvedSets: Set<String> = setOf("TEST_SET", "MISSING_SET")) =
        object : AchievementMembershipSource {
            override fun collectedBySet(userId: UUID) = emptyMap<String, Set<String>>()
            override fun tpEntities(userId: UUID) = emptyList<CanonicalTpEntity>()
            override fun resolve(inputs: AchievementInputs) = ResolvedMembership(
                collected = mapOf("TEST_SET" to inputs.placeIds.mapTo(linkedSetOf(), UUID::toString)),
                tpEntities = inputs.countryIds.map { CanonicalTpEntity(it.toString(), RarityTier.COMMON) },
            )
            override fun resolvedSets() = resolvedSets
        }

    private fun manifest() = AchievementManifest(
        version = 1,
        sets = listOf(AchievementSet("TEST_SET", "Test set", 2), AchievementSet("MISSING_SET", "Missing set", 2)),
        families = listOf(
            AchievementFamily(
                id = "test-family",
                titleKey = "test.family",
                setId = "TEST_SET",
                tiers = listOf(AchievementTier(RarityTier.COMMON, 1)),
                oneShot = true,
            ),
            AchievementFamily(
                id = "missing-family",
                titleKey = "missing.family",
                setId = "MISSING_SET",
                tiers = listOf(AchievementTier(RarityTier.COMMON, 1)),
                oneShot = true,
            ),
        ),
    )

    private fun attraction(id: String, territorialUnitIds: List<String>) =
        GeoNode(id, GeoType.ATTRACTION, territorialUnitIds = territorialUnitIds)

    private fun countryNode(id: String) =
        GeoNode(id, GeoType.TERRITORIAL_UNIT, countsAsCountry = true)
}
