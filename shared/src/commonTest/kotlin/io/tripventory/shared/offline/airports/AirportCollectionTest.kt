package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AirportCollectionTest {
    private fun airport(iata: String, passengers: Long? = 1_000L, tier: String? = null, vaulted: Boolean = false, explanation: String? = null, traits: List<String> = emptyList()) =
        AirportSnapshotEntryDto("id-$iata", iata, null, iata, lifecycleStatus = if (vaulted) "CLOSED" else "ACTIVE", annualPassengers = passengers,
            rarityTier = tier, isVaulted = vaulted, aviationTraits = traits, rarityExplanation = explanation)

    private val hour = 3_600_000L
    private val all = listOf(airport("AAA"), airport("BBB"), airport("CCC"))

    @Test
    fun takeoffIsAGatewayAndAShortConnectionIsTransit() {
        val flights = listOf(
            FlightEndpoints("COMPLETED", "AAA", "BBB", departureUtcMillis = 0, arrivalUtcMillis = 2 * hour),
            FlightEndpoints("COMPLETED", "BBB", "CCC", departureUtcMillis = 4 * hour, arrivalUtcMillis = 6 * hour)
        )
        val counters = AirportCollection.counters(all, flights, emptyList())
        assertEquals(AirportCollectorState.FLOWN_GATEWAY, counters["id-AAA"]?.state)
        assertEquals(AirportCounters(flownTakeoffs = 1, transitLandings = 1), counters["id-BBB"])
        assertEquals(AirportCollectorState.FLOWN_TRANSIT, AirportCounters(transitLandings = 1).state)
        assertEquals(AirportCounters(qualifyingStayLandings = 1), counters["id-CCC"])
    }

    @Test
    fun longStayAndUnknownTimesCountAsStayNotTransit() {
        val flights = listOf(
            FlightEndpoints("COMPLETED", "AAA", "BBB", departureUtcMillis = 0, arrivalUtcMillis = hour),
            FlightEndpoints("COMPLETED", "BBB", "CCC", departureUtcMillis = 10 * hour, arrivalUtcMillis = 12 * hour),
            FlightEndpoints("COMPLETED", "CCC", "AAA")
        )
        val counters = AirportCollection.counters(all, flights, emptyList())
        assertEquals(1, counters["id-BBB"]?.qualifyingStayLandings)
        assertEquals(0, counters["id-BBB"]?.transitLandings)
        assertEquals(1, counters["id-AAA"]?.qualifyingStayLandings)
    }

    @Test
    fun groundVisitWinsAndPlannedFlightsAndCityVisitsDoNotCount() {
        val counters = AirportCollection.counters(all, listOf(FlightEndpoints("PLANNED", "AAA", "BBB")), listOf("id-BBB", "some-city"))
        assertEquals(setOf("id-BBB"), counters.keys)
        assertEquals(AirportCollectorState.GROUND_VISITED, counters["id-BBB"]?.state)
        assertNull(AirportCounters().state)
    }

    @Test
    fun groundVisitMembershipIndexesTheCatalogueOnce() {
        var catalogueReads = 0
        val counted = object : AbstractList<AirportSnapshotEntryDto>() {
            override val size: Int get() = all.size
            override fun get(index: Int): AirportSnapshotEntryDto {
                catalogueReads++
                return all[index]
            }
        }
        val visits = List(25) { "id-BBB" } + List(25) { "some-city" }
        val counters = AirportCollection.counters(counted, emptyList(), visits)
        assertEquals(mapOf("id-BBB" to AirportCounters(groundVisits = 25)), counters)
        assertEquals(all.size * 2, catalogueReads, "one IATA index and one airport ID index")

        catalogueReads = 0
        assertEquals(emptyMap(), AirportCollection.counters(counted, emptyList(), emptyList()))
        assertEquals(all.size, catalogueReads, "no airport ID index when there are no visits")
    }

    @Test
    fun v2SnapshotAnswersForItselfAndOldOnesFallBackToPassengers() {
        val v2 = airport("VVV", tier = "MYTHIC", vaulted = true, explanation = "VAULTED_HISTORIC", traits = listOf("SHORT_RUNWAY", "BOGUS")).displayRarity()
        assertEquals(RarityTier.MYTHIC, v2.tier)
        assertEquals(true, v2.isVaulted)
        assertEquals(listOf(AviationTrait.SHORT_RUNWAY), v2.traits)
        assertEquals(AirportRarityExplanation.VAULTED_HISTORIC, v2.explanation)
        assertNull(airport("GA", tier = null, explanation = "NOT_COMMERCIAL").displayRarity().tier)
        assertEquals(RarityTier.MYTHIC, airport("OLD", passengers = 500).displayRarity().tier)
    }

    @Test
    fun rarestVisitedOrdersByTierThenPassengers() {
        val list = listOf(airport("HUB", 9_000_000), airport("EPC", 60_000), airport("LOW", 500))
        assertEquals(listOf("LOW", "EPC", "HUB"), RarestVisitedAirports.top(list, list.map { it.geoEntityId }.toSet()).map { it.iataCode })
    }
}
