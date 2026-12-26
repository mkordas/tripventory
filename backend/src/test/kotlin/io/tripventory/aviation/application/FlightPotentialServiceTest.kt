package io.tripventory.aviation.application

import io.tripventory.achievements.application.AchievementInputs
import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.achievements.application.FlightAchievementFacts
import io.tripventory.achievements.application.ResolvedMembership
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
import io.tripventory.collections.application.CollectionProgressReader
import io.tripventory.collections.application.SetProgress
import io.tripventory.collections.application.SetState
import io.tripventory.footprint.application.NonFlightFootprintFacts
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.geography.domain.Airport
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.geography.domain.AirportCountryFlag
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.AchievementFamily
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.AchievementSet
import io.tripventory.shared.domain.achievements.AchievementTier
import io.tripventory.shared.domain.footprint.AirportState
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingOverride
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import io.tripventory.common.ConflictException
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anySet
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.UUID

class FlightPotentialServiceTest {
    private val userId = UUID.randomUUID()
    private val tpe = id("01")
    private val ror = id("02")
    private val cdg = id("03")
    private val origin = id("04")
    private val taiwan = id("aa")
    private val france = id("bb")
    private val lukla = id("05")
    private val nepal = id("cc")
    private val collectionId = UUID.randomUUID()

    private val nodes = mapOf(
        tpe to airport(tpe, taiwan),
        ror to airport(ror, france),
        cdg to airport(cdg, france),
        origin to airport(origin, france),
        taiwan to country(taiwan),
        france to country(france),
    )

    @Test
    fun `a timed plan with a timed onward flight is calculated once and unselected plans add no facts`() {
        val selected = plannedFlight("plan", tpe, ror, arrivalUtcMs = 10 * HOUR)
        val unselected = plannedFlight("unselected", ror, cdg, departUtcMs = 11 * HOUR, arrivalUtcMs = 12 * HOUR)
        val facts = facts(listOf(selected, unselected))
        val service = service(facts)

        val result = service.evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        assertEquals(listOf(FlightPotentialAssumption.CALCULATED), result.variants.map { it.assumption })
        val variant = result.variants.single()
        assertEquals(setOf(tpe, ror), variant.airports.map { it.airportId }.toSet())
        assertTrue(variant.airports.all { it.afterStates == setOf(AirportState.FLOWN_TRANSIT) })
        assertTrue(variant.countries.isEmpty())
    }

    @Test
    fun `a planned A380 is marked as a first aircraft type without writing`() {
        val selected = plannedFlight("plan", tpe, ror, departUtcMs = 0, arrivalUtcMs = 12 * HOUR)
        val facts = facts(listOf(selected))
        val footprint = RecordingFootprintRepository(facts, nodes)
        val flights = FakeFlightRepository()
        val service = service(facts, footprint = footprint, flights = flights)

        val result = service.evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan("A388")))

        assertEquals(FlightPotentialBriefingState.KNOWN, result.briefing.firstAircraftType.state)
        assertEquals(true, result.briefing.firstAircraftType.value)
        assertEquals(FlightPotentialBriefingState.KNOWN, result.briefing.scheduledDurationMinutes.state)
        assertEquals(720L, result.briefing.scheduledDurationMinutes.value)
        assertEquals(0, flights.saveCalls)
        assertEquals(0, footprint.loadFactsCalls)
    }

    @Test
    fun `a planned Lukla flight carries rarity passengers and its special approach`() {
        val selected = plannedFlight("plan", origin, lukla, departUtcMs = 0, arrivalUtcMs = 10 * HOUR)
        val facts = facts(listOf(selected))
        val fullNodes = nodes + (lukla to airport(lukla, nepal)) + (nepal to country(nepal))
        val service = service(
            facts,
            nodes = fullNodes,
            airports = listOf(
                endpoint(origin, latitude = 25.0, longitude = 86.0, timeZoneId = "Asia/Kathmandu"),
                endpoint(
                    lukla,
                    latitude = 27.6869,
                    longitude = 86.7298,
                    timeZoneId = "Asia/Kathmandu",
                    annualPassengers = 300_000L,
                    scheduledService = true,
                    elevationMeters = 2_846,
                    shortestCommercialRunwayMeters = 527,
                    specialApproachCode = "STEEP_MOUNTAIN_STRIP",
                    countryId = UUID.fromString(nepal),
                ),
            ),
        )

        val briefing = service.evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan())).briefing

        assertEquals(FlightPotentialBriefingState.KNOWN, briefing.destinationRarityTier.state)
        assertEquals("EPIC", briefing.destinationRarityTier.value)
        assertEquals(FlightPotentialBriefingState.KNOWN, briefing.destinationAnnualPassengers.state)
        assertEquals(300_000L, briefing.destinationAnnualPassengers.value)
        assertEquals(FlightPotentialBriefingState.KNOWN, briefing.destinationSpecialApproach.state)
        assertEquals("STEEP_MOUNTAIN_STRIP", briefing.destinationSpecialApproach.value)
    }

    @Test
    fun `an equator crossing is explicit and a date-only plan has no clock change`() {
        val selected = plannedFlight(
            "plan", tpe, ror,
            departUtcMs = null,
            arrivalUtcMs = null,
            precision = FlightPrecision.DATE_ONLY,
        )
        val facts = facts(listOf(selected))
        val service = service(
            facts,
            airports = listOf(
                endpoint(tpe, latitude = 10.0, longitude = 0.0, timeZoneId = "UTC"),
                endpoint(ror, latitude = -10.0, longitude = 1.0, timeZoneId = "UTC"),
            ),
        )

        val briefing = service.evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan())).briefing

        assertEquals(FlightPotentialBriefingState.KNOWN, briefing.crossesEquator.state)
        assertEquals(true, briefing.crossesEquator.value)
        assertEquals(FlightPotentialBriefingState.KNOWN, briefing.crossesDateLine.state)
        assertEquals(false, briefing.crossesDateLine.value)
        assertEquals(FlightPotentialBriefingState.NOT_APPLICABLE, briefing.clockChangeMinutes.state)
    }

    @Test
    fun `a qualifying timed stay gains the landing country`() {
        val selected = plannedFlight("plan", tpe, ror, arrivalUtcMs = 10 * HOUR)
        val onward = plannedFlight("onward", ror, cdg, departUtcMs = 17 * HOUR, arrivalUtcMs = 18 * HOUR)
        val facts = facts(listOf(selected, onward))
        val result = service(facts).evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        val variant = result.variants.single()
        assertEquals(FlightPotentialAssumption.CALCULATED, variant.assumption)
        assertEquals(listOf(FlightPotentialCountry(france, beforeCounted = false, afterCounted = true)), variant.countries)
        assertEquals(setOf(AirportState.FLOWN_GATEWAY), variant.airports.single { it.airportId == ror }.afterStates)
    }

    @Test
    fun `mixed date-only and timed onward context yields distinct transit and stay assumptions`() {
        val selected = plannedFlight(
            "plan", tpe, ror,
            arrivalUtcMs = null,
            precision = FlightPrecision.DATE_ONLY,
        )
        val onward = plannedFlight(
            "onward", ror, cdg,
            departUtcMs = null,
            arrivalUtcMs = null,
            precision = FlightPrecision.DATE_ONLY,
        )
        val facts = facts(listOf(selected, onward))
        val result = service(facts).evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        assertEquals(
            listOf(FlightPotentialAssumption.TRANSIT_ASSUMED, FlightPotentialAssumption.STAY_ASSUMED),
            result.variants.map { it.assumption },
        )
        assertTrue(result.variants[0].countries.isEmpty())
        assertEquals(listOf(FlightPotentialCountry(france, false, true)), result.variants[1].countries)
    }

    @Test
    fun `a ground-only airport upgrades without duplicating an independently visited country`() {
        val selected = plannedFlight("plan", tpe, ror, arrivalUtcMs = 10 * HOUR)
        val airportVisit = DirectVisitFact("airport-visit", ror)
        val countryVisit = DirectVisitFact("country-visit", france)
        val facts = facts(listOf(selected), visits = listOf(airportVisit, countryVisit))
        val result = service(facts).evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        val variant = result.variants.single()
        assertTrue(variant.countries.isEmpty())
        assertEquals(
            FlightPotentialAirport(ror, setOf(AirportState.GROUND_VISITED), setOf(AirportState.GROUND_VISITED, AirportState.FLOWN_GATEWAY)),
            variant.airports.single { it.airportId == ror },
        )
    }

    @Test
    fun `an earlier landing can be lost while an equal net count changes canonical country ids`() {
        val earlier = flight("earlier", origin, ror, arrivalUtcMs = 9 * HOUR)
        val selected = plannedFlight("plan", ror, tpe, departUtcMs = 10 * HOUR, arrivalUtcMs = 11 * HOUR, cancelled = true)
        val facts = facts(listOf(earlier, selected))
        val result = service(facts).evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        val variant = result.variants.single()
        assertEquals(
            listOf(
                FlightPotentialCountry(taiwan, beforeCounted = false, afterCounted = true),
                FlightPotentialCountry(france, beforeCounted = true, afterCounted = false),
            ),
            variant.countries,
        )
    }

    @Test
    fun `recorded override produces one variant and applies its mode`() {
        val selected = plannedFlight("plan", tpe, ror, arrivalUtcMs = 10 * HOUR, landingOverride = LandingOverride.TRANSIT)
        val facts = facts(listOf(selected))
        val result = service(facts).evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        assertEquals(listOf(FlightPotentialAssumption.RECORDED_OVERRIDE), result.variants.map { it.assumption })
        assertTrue(result.variants.single().countries.isEmpty())
    }

    @Test
    fun `scenario reports affected set progress and supported trophy tiers without TP`() {
        val selected = plannedFlight("plan", tpe, ror, arrivalUtcMs = 10 * HOUR)
        val facts = facts(listOf(selected))
        val reader = mock(CollectionProgressReader::class.java)
        `when`(reader.progress(anySet<UUID>(), any())).thenAnswer { invocation ->
            val collected = invocation.getArgument<Set<UUID>>(0)
            listOf(SetProgress(collectionId, "TEST_SET", 1, 2, if (UUID.fromString(ror) in collected) 1 else 0, SetState.AVAILABLE))
        }
        val membership = object : AchievementMembershipSource {
            override fun collectedBySet(userId: UUID) = emptyMap<String, Set<String>>()
            override fun tpEntities(userId: UUID): List<CanonicalTpEntity> = emptyList()
            override fun resolve(inputs: AchievementInputs) = ResolvedMembership(
                collected = if (UUID.fromString(france) in inputs.countryIds) {
                    mapOf("TEST_SET" to setOf(ror))
                } else {
                    emptyMap()
                },
                tpEntities = emptyList(),
            )
            override fun resolvedSets() = setOf("TEST_SET")
        }
        val service = service(facts, reader = reader, membership = membership)
        val result = service.evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        val variant = result.variants.single()
        assertEquals(listOf(FlightPotentialSetProgress(collectionId, "TEST_SET", 1, 0, 1, 2, SetState.AVAILABLE)), variant.setProgress)
        assertEquals(listOf(FlightPotentialTrophyTier("TEST_FAMILY", "COMMON", false, true)), variant.trophyTiers)
        verify(reader, times(3)).progress(anySet<UUID>(), any())
    }

    @Test
    fun `large fact histories use one footprint read and one node read per request`() {
        val selected = plannedFlight("plan", tpe, ror, arrivalUtcMs = 10 * HOUR)
        val history = (0 until 100).map { index ->
            flight("history-$index", origin, cdg, arrivalUtcMs = (index + 1) * HOUR)
        }
        val facts = facts(history + selected)
        val footprint = RecordingFootprintRepository(facts, nodes)
        val service = service(facts, footprint = footprint)

        service.evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        assertEquals(0, footprint.loadFactsCalls)
        assertEquals(1, footprint.loadNodesCalls)
    }

    @Test
    fun `actual diversion facts remain unchanged by the selected plan scenario`() {
        val divertedArrival = id("cc")
        val divertedCountry = id("dd")
        val diverted = flight("diverted", origin, divertedArrival, arrivalUtcMs = 8 * HOUR)
        val selected = plannedFlight("plan", tpe, ror, arrivalUtcMs = 20 * HOUR)
        val facts = facts(listOf(diverted, selected))
        val fullNodes = nodes + (divertedArrival to airport(divertedArrival, divertedCountry)) + (divertedCountry to country(divertedCountry))
        val service = service(facts, nodes = fullNodes)

        val result = service.evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        assertTrue(result.variants.single().countries.none { it.countryId == divertedCountry })
    }

    @Test
    fun `mixed stay assumptions preserve conditional first-country provenance`() {
        val selected = plannedFlight("plan", tpe, ror, arrivalUtcMs = null, precision = FlightPrecision.DATE_ONLY)
        val onward = plannedFlight("onward", ror, cdg, arrivalUtcMs = null, precision = FlightPrecision.DATE_ONLY)
        val facts = facts(listOf(selected, onward))
        val result = service(facts).evaluateScenario(userId, facts, listOf(selected), emptySet(), listOf(plan()))

        assertEquals(FlightPotentialBriefingState.CONDITIONAL, result.briefing.firstCountry.state)
        assertEquals(true, result.briefing.firstCountry.value)
    }

    @Test
    fun `one combined scenario counts the connection once and onward transit removes the earlier gain`() {
        val inbound = plannedFlight("in", tpe, ror, 0, 9 * HOUR)
        val onward = plannedFlight("out", ror, tpe, 10 * HOUR, 15 * HOUR)
        val actual = flight("actual", cdg, origin, -10 * HOUR, -9 * HOUR)
            .copy(landingOverride = LandingOverride.TRANSIT)
        val before = facts(listOf(actual, inbound))
        val single = service(before).evaluateScenario(userId, before, listOf(inbound), emptySet(), listOf(plan()))
        assertEquals(listOf(france), single.variants.single().countries.map { it.countryId })

        val both = facts(listOf(actual, inbound, onward))
        val result = service(both).evaluateScenario(userId, both, listOf(inbound, onward), emptySet(), listOf(plan(), plan()))
        val variant = result.variants.single()
        assertEquals(listOf(taiwan), variant.countries.map { it.countryId })
        assertEquals(listOf(tpe, ror), variant.airports.map { it.airportId })
        assertEquals(setOf(AirportState.FLOWN_TRANSIT), variant.airports.single { it.airportId == ror }.afterStates)
        assertEquals(actual, both.flights.first())
    }

    @Test
    fun `mixed assumptions only affect uncertain landings and never replace recorded decisions`() {
        val recorded = plannedFlight("in", tpe, ror, 0, HOUR, landingOverride = LandingOverride.TRANSIT)
        val uncertain = plannedFlight("out", ror, tpe, null, null, FlightPrecision.DATE_ONLY)
        val selected = listOf(recorded, uncertain)
        val facts = facts(selected)
        val variants = service(facts).evaluateScenario(userId, facts, selected, emptySet(), listOf(plan(), plan())).variants
        assertEquals(listOf(emptyList(), listOf(taiwan)), variants.map { variant -> variant.countries.map { it.countryId } })
    }

    @Test
    fun `overlaps and shared slots conflict but touching ranges do not`() {
        val first = plannedFlight("one", tpe, ror, 0, 2 * HOUR)
        val next = plannedFlight("two", ror, cdg, 2 * HOUR, 3 * HOUR)
        validatePotentialSelection(userId, listOf(first, next))
        assertThrows(ConflictException::class.java) {
            validatePotentialSelection(userId, listOf(first, next.copy(departUtcMs = HOUR)))
        }
        assertThrows(ConflictException::class.java) {
            validatePotentialSelection(userId, listOf(first, next.copy(departUtcMs = 0)))
        }
        val untimed = plannedFlight("date", tpe, cdg, null, null, FlightPrecision.DATE_ONLY)
        assertThrows(ConflictException::class.java) { validatePotentialSelection(userId, listOf(first, untimed)) }
        validatePotentialSelection(userId, listOf(next, untimed))
    }

    @Test
    fun `eight legs need one batch read and one footprint and node load`() {
        val plans = List(8) { plan() }
        val facts = facts(plans.mapIndexed { i, plan ->
            plannedFlight(plan.id.toString(), tpe, ror, 2 * i * HOUR, (2 * i + 1) * HOUR)
        })
        val repository = RecordingFootprintRepository(facts, nodes)
        val ids = plans.map { it.id }
        var reads = 0
        val reader = FlightPotentialPlanReader { owner, selected ->
            reads++
            assertEquals(userId, owner)
            assertEquals(ids.toSet(), selected)
            plans.reversed()
        }
        val service = service(facts, footprint = repository, flights = reader)
        assertThrows(IllegalArgumentException::class.java) { service.evaluateSelection(userId, emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { service.evaluateSelection(userId, ids + UUID.randomUUID()) }
        assertEquals(ids.first(), service.evaluateSelection(userId, ids).flightId)
        assertEquals(1, reads)
        assertEquals(1, repository.loadFactsCalls)
        assertEquals(1, repository.loadNodesCalls)
    }

    private fun plan(aircraft: String? = null) = PotentialPlan(UUID.randomUUID(), FlightStatus.PLANNED, 7, aircraft)

    private fun service(
        facts: UserFootprintFacts,
        nodes: Map<String, GeoNode> = this.nodes,
        footprint: UserFootprintRepository = RecordingFootprintRepository(facts, nodes),
        flights: FlightPotentialPlanReader = FakeFlightRepository(),
        airports: List<Airport> = listOf(
            endpoint(tpe, latitude = 25.0777, longitude = 121.2328, timeZoneId = "Asia/Taipei", countryId = UUID.fromString(taiwan)),
            endpoint(ror, latitude = -17.5538, longitude = -149.607, timeZoneId = "Pacific/Tahiti", countryId = UUID.fromString(france)),
        ),
        reader: CollectionProgressReader = mock(CollectionProgressReader::class.java).also { reader ->
            `when`(reader.progress(anySet<UUID>(), any())).thenReturn(emptyList())
        },
        membership: AchievementMembershipSource = object : AchievementMembershipSource {
            override fun collectedBySet(userId: UUID) = emptyMap<String, Set<String>>()
            override fun tpEntities(userId: UUID): List<CanonicalTpEntity> = emptyList()
            override fun resolve(inputs: AchievementInputs) = ResolvedMembership(emptyMap(), emptyList())
            override fun resolvedSets(): Set<String> = emptySet()
        },
    ) = FlightPotentialService(
        flights = flights,
        footprintRepository = footprint,
        collectionProgress = reader,
        achievementManifest = manifest(),
        achievementMembership = membership,
        flightAchievementFacts = FlightAchievementFacts { emptyList() },
        airportSnapshot = AirportSnapshotService(FakeAirportCatalog(airports)),
    )

    private fun endpoint(
        airportId: String,
        latitude: Double,
        longitude: Double,
        timeZoneId: String,
        annualPassengers: Long? = 5_000_000L,
        scheduledService: Boolean? = true,
        elevationMeters: Int? = null,
        shortestCommercialRunwayMeters: Int? = null,
        specialApproachCode: String? = null,
        countryId: UUID? = null,
    ) = Airport(
        geoEntityId = UUID.fromString(airportId),
        iataCode = "TPE",
        icaoCode = "RCTP",
        name = "Fixture Airport",
        cityName = null,
        countryName = null,
        latitude = latitude,
        longitude = longitude,
        lifecycleStatus = "ACTIVE",
        timeZoneId = timeZoneId,
        annualPassengers = annualPassengers,
        passengersYear = 2026,
        scheduledService = scheduledService,
        elevationMeters = elevationMeters,
        shortestCommercialRunwayMeters = shortestCommercialRunwayMeters,
        specialApproachCode = specialApproachCode,
        countryFlag = countryId?.let { AirportCountryFlag(it, "Fixture Country", "fixture", "FC", null) },
    )

    private fun manifest() = AchievementManifest(
        version = 1,
        sets = listOf(AchievementSet("TEST_SET", "Test set", 2)),
        families = listOf(
            AchievementFamily(
                id = "TEST_FAMILY",
                titleKey = "test.family",
                setId = "TEST_SET",
                tiers = listOf(AchievementTier(RarityTier.COMMON, 1)),
                oneShot = true,
            ),
        ),
    )

    private fun flight(
        id: String,
        departureAirportId: String,
        arrivalAirportId: String,
        departUtcMs: Long? = null,
        arrivalUtcMs: Long?,
        precision: FlightPrecision = FlightPrecision.TIMED,
    ) = FlightSegmentFact(
        id = id,
        departureAirportId = departureAirportId,
        arrivalAirportId = arrivalAirportId,
        precision = precision,
        departLocalDate = DATE,
        arriveLocalDate = DATE,
        departUtcMs = departUtcMs,
        arriveUtcMs = arrivalUtcMs,
        contextOnly = false,
    )

    private fun plannedFlight(
        id: String,
        departureAirportId: String,
        arrivalAirportId: String,
        departUtcMs: Long? = null,
        arrivalUtcMs: Long?,
        precision: FlightPrecision = FlightPrecision.TIMED,
        landingOverride: LandingOverride? = null,
        cancelled: Boolean = false,
    ) = FlightSegmentFact(
        id = id,
        departureAirportId = departureAirportId,
        arrivalAirportId = arrivalAirportId,
        precision = precision,
        departLocalDate = DATE,
        arriveLocalDate = DATE,
        departUtcMs = departUtcMs,
        arriveUtcMs = arrivalUtcMs,
        landingOverride = landingOverride,
        cancelled = cancelled,
        contextOnly = true,
    )

    private fun airport(airportId: String, countryId: String) = GeoNode(
        id = airportId,
        type = GeoType.AIRPORT,
        territorialUnitIds = listOf(countryId),
    )

    private fun country(countryId: String) = GeoNode(
        id = countryId,
        type = GeoType.TERRITORIAL_UNIT,
        countsAsCountry = true,
    )

    private fun id(suffix: String) = "00000000-0000-4000-8000-" + suffix.padStart(12, '0')

    private fun facts(
        flights: List<FlightSegmentFact>,
        visits: List<DirectVisitFact> = emptyList(),
    ) = UserFootprintFacts(
        flights = flights,
        stops = emptyList(),
        visits = visits,
        transitThresholdMinutes = 360,
    )

    private class RecordingFootprintRepository(
        private val facts: UserFootprintFacts,
        private val nodes: Map<String, GeoNode>,
    ) : UserFootprintRepository {
        var loadFactsCalls = 0
        var loadNodesCalls = 0

        override fun loadFacts(userId: UUID): UserFootprintFacts {
            loadFactsCalls++
            return facts
        }

        override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) =
            NonFlightFootprintFacts(facts.stops, facts.visits, airportIds ?: emptySet())

        override fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, GeoNode> {
            loadNodesCalls++
            val direct = nodes.filterKeys { it in entityIds }
            val ancestorIds = direct.values.flatMapTo(mutableSetOf()) { it.territorialUnitIds }
            return direct + nodes.filterKeys { it in ancestorIds }
        }

        override fun describeSources(userId: UUID, factIds: Set<String>) = emptyMap<String, SourceLabel>()
    }

    private class FakeFlightRepository : FlightActivityRepository, FlightPotentialPlanReader {
        override fun loadPlans(userId: UUID, ids: Set<UUID>) = emptyList<PotentialPlan>()
        var saveCalls = 0
        override fun lockUserTimeline(userId: UUID) = Unit
        override fun findByProviderCandidate(userId: UUID, providerCode: String, candidateId: String) = null
        override fun findActiveTimelineIntervals(userId: UUID) = emptyList<io.tripventory.shared.domain.ActivityInterval>()
        override fun findRelationsForUser(userId: UUID) = emptyList<io.tripventory.shared.domain.ActivityRelation>()
        override fun save(activity: io.tripventory.aviation.domain.FlightActivity): io.tripventory.aviation.domain.FlightActivity {
            saveCalls++
            return activity
        }
        override fun findAllForUser(userId: UUID) = emptyList<io.tripventory.aviation.domain.FlightActivity>()
        override fun findByIdForUser(userId: UUID, flightId: UUID) = null
    }

    private class FakeAirportCatalog(private val airports: List<Airport>) : AirportCatalog {
        override fun findByIataCode(iataCode: String) = airports.firstOrNull { it.iataCode == iataCode }
        override fun search(query: String, limit: Int, languageTag: String) = emptyList<Airport>()
        override fun findByIds(ids: Set<java.util.UUID>) = airports.filter { it.geoEntityId in ids }
    }

    private companion object {
        const val HOUR = 3_600_000L
        val DATE = kotlinx.datetime.LocalDate(2026, 1, 1)
    }
}
