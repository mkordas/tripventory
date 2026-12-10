package io.tripventory.achievements.application

import io.tripventory.aviation.application.AircraftTypeService
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.RarityTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.UUID

class FlightAchievementMembershipTest {
    private val userId = UUID.randomUUID()
    private val small = airport("SML", passengers = 100_000, hub = false)
    private val big = airport("BIG", passengers = 40_000_000, hub = false)
    private val closed = airport("OLD", passengers = null, hub = null, vaulted = "LEGENDARY", status = "CLOSED")

    private fun airport(
        iata: String, passengers: Long?, hub: Boolean?, vaulted: String? = null, status: String = "ACTIVE",
    ) = Airport(
        geoEntityId = UUID.randomUUID(), iataCode = iata, icaoCode = null, name = iata, cityName = null, countryName = null,
        latitude = 0.0, longitude = 0.0, lifecycleStatus = status, annualPassengers = passengers, scheduledService = true,
        within150kmMajorHub = hub, vaultedHistoricTier = vaulted,
    )

    private fun membership(facts: List<CompletedFlightFact>): FlightAchievementMembership {
        val catalog = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AirportCatalog::class.java)) { _, method, _ ->
            if (method.name == "listIataAirports") listOf(small, big, closed) else error("unexpected ${method.name}")
        } as AirportCatalog
        return FlightAchievementMembership({ facts }, AirportSnapshotService(catalog), AircraftTypeService())
    }

    @Test
    fun `airport sets only hold touched airports and vaulted ones are kept apart from rare-or-better`() {
        val sets = membership(listOf(CompletedFlightFact(small.geoEntityId, closed.geoEntityId, null))).resolve(userId).collected

        assertEquals(setOf(small.geoEntityId.toString()), sets.getValue("AIRPORTS_RARE_OR_BETTER"))
        assertEquals(setOf(closed.geoEntityId.toString()), sets.getValue("AIRPORTS_VAULTED"))
    }

    @Test
    fun `a common airport earns TP but is not rare-or-better`() {
        val m = membership(listOf(CompletedFlightFact(big.geoEntityId, small.geoEntityId, null)))

        assertTrue(big.geoEntityId.toString() !in m.resolve(userId).collected.getValue("AIRPORTS_RARE_OR_BETTER"))
        val tiers = m.resolve(userId).tpEntities.associate { it.id to it.tier }
        assertEquals(RarityTier.COMMON, tiers[big.geoEntityId.toString()])
    }

    @Test
    fun `unknown aircraft types are ignored and no flights means empty sets`() {
        val unknown = membership(listOf(CompletedFlightFact(big.geoEntityId, small.geoEntityId, "ZZZZ")))
        assertEquals(emptySet<String>(), unknown.resolve(userId).collected.getValue("AIRCRAFT_RARE_OR_BETTER"))

        val none = membership(emptyList())
        assertEquals(emptyList<Any>(), none.resolve(userId).tpEntities)
    }

    @Test
    fun `a vaulted airport counts for its set but earns no entity TP`() {
        val m = membership(listOf(CompletedFlightFact(small.geoEntityId, closed.geoEntityId, null)))

        assertTrue(m.resolve(userId).tpEntities.none { it.id == closed.geoEntityId.toString() })
    }
}
