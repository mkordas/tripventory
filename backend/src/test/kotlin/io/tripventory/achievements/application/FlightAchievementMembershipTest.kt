package io.tripventory.achievements.application

import io.tripventory.aviation.application.AircraftTypeService
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.TpScoreCalculator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.UUID

class FlightAchievementMembershipTest {
    private val userId = UUID.randomUUID()
    private val small = airport("SML", passengers = 100_000, hub = false)
    private val big = airport("BIG", passengers = 40_000_000, hub = false)
    private val closed = airport("OLD", passengers = null, hub = null, vaulted = "LEGENDARY", status = "CLOSED")
    private val estimated = airport("EST", passengers = null, hub = false, enplanements = 50_000)
    private val superseded = airport("SUP", passengers = 40_000_000, hub = false, enplanements = 50_000)

    private fun airport(
        iata: String, passengers: Long?, hub: Boolean?, vaulted: String? = null, status: String = "ACTIVE",
        enplanements: Long? = null,
    ) = Airport(
        geoEntityId = UUID.randomUUID(), iataCode = iata, icaoCode = null, name = iata, cityName = null, countryName = null,
        latitude = 0.0, longitude = 0.0, lifecycleStatus = status, annualPassengers = passengers, scheduledService = true,
        within150kmMajorHub = hub, vaultedHistoricTier = vaulted, annualEnplanements = enplanements,
    )

    private fun membership(facts: List<CompletedFlightFact>): FlightAchievementMembership =
        membershipOver(listOf(small, big, closed, estimated, superseded), facts)

    private fun membershipOver(airports: List<Airport>, facts: List<CompletedFlightFact>): FlightAchievementMembership {
        val catalog = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AirportCatalog::class.java)) { _, method, args ->
            // Airports are looked up by touched ID; the full snapshot listing must never be read (TV-330).
            if (method.name == "findByIds") airports.filter { it.geoEntityId in (args!![0] as Set<*>) }
            else error("unexpected ${method.name}")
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

    @Test
    fun `equal supplied inputs give the same membership as the user's flights and a removed input revokes it`() {
        val m = membership(listOf(CompletedFlightFact(small.geoEntityId, closed.geoEntityId, null)))
        val loaded = m.load(userId)
        assertEquals(setOf(small.geoEntityId, closed.geoEntityId), loaded.airportIds)

        assertEquals(m.resolve(userId), m.resolve(loaded))

        val withoutClosed = m.resolve(loaded.copy(airportIds = setOf(small.geoEntityId)))
        assertEquals(emptySet<String>(), withoutClosed.collected.getValue("AIRPORTS_VAULTED"))
        assertEquals(setOf(small.geoEntityId.toString()), withoutClosed.collected.getValue("AIRPORTS_RARE_OR_BETTER"))
    }

    @Test
    fun `supplied aircraft types are normalized and unknown ones never score`() {
        val m = membership(emptyList())
        val resolved = m.resolve(AchievementInputs(aircraftTypeIds = setOf(" zzzz ", "")))
        assertEquals(emptyList<Any>(), resolved.tpEntities)
    }

    @Test
    fun `an enplanement-only airport earns its estimated tier and rare-or-better credit`() {
        val resolved = membership(listOf(CompletedFlightFact(estimated.geoEntityId, small.geoEntityId, null))).resolve(userId)
        val assessed = AirportSnapshotService.assess(estimated)

        assertTrue(assessed.passengerFigureEstimated)
        val tier = assessed.tier ?: error("an estimated airport with boardings must have a tier")
        assertEquals(tier, resolved.tpEntities.single { it.id == estimated.geoEntityId.toString() }.tier)
        assertTrue(tier >= RarityTier.RARE)
        assertTrue(estimated.geoEntityId.toString() in resolved.collected.getValue("AIRPORTS_RARE_OR_BETTER"))
    }

    @Test
    fun `a verified total supersedes the enplanement estimate for tier and credit`() {
        val assessed = AirportSnapshotService.assess(superseded)
        assertFalse(assessed.passengerFigureEstimated)
        assertEquals(RarityTier.COMMON, assessed.tier)

        val resolved = membership(listOf(CompletedFlightFact(superseded.geoEntityId, small.geoEntityId, null))).resolve(userId)
        assertFalse(superseded.geoEntityId.toString() in resolved.collected.getValue("AIRPORTS_RARE_OR_BETTER"))
    }

    @Test
    fun `repeated flights through one estimated airport credit it once`() {
        val once = membership(listOf(CompletedFlightFact(estimated.geoEntityId, small.geoEntityId, null))).resolve(userId)
        val repeated = membership(
            listOf(
                CompletedFlightFact(estimated.geoEntityId, small.geoEntityId, null),
                CompletedFlightFact(small.geoEntityId, estimated.geoEntityId, null),
                CompletedFlightFact(estimated.geoEntityId, small.geoEntityId, null),
            )
        ).resolve(userId)

        assertEquals(1, repeated.tpEntities.count { it.id == estimated.geoEntityId.toString() })
        assertEquals(
            TpScoreCalculator.score(once.tpEntities, emptyList()).entityTp,
            TpScoreCalculator.score(repeated.tpEntities, emptyList()).entityTp,
        )
        assertEquals(once.collected, repeated.collected)
    }

    @Test
    fun `a verified total with more traffic than the estimate revokes the credit it no longer justifies`() {
        val flights = listOf(CompletedFlightFact(estimated.geoEntityId, small.geoEntityId, null))
        val estimatedTier = AirportSnapshotService.assess(estimated).tier
        assertTrue(AirportSnapshotService.assess(estimated).passengerFigureEstimated)
        val before = membershipOver(listOf(estimated, small, big), flights).resolve(userId)
        assertTrue(estimated.geoEntityId.toString() in before.collected.getValue("AIRPORTS_RARE_OR_BETTER"))
        assertEquals(estimatedTier, before.tpEntities.single { it.id == estimated.geoEntityId.toString() }.tier)

        val verifiedBusier = estimated.copy(annualPassengers = 40_000_000)
        val after = membershipOver(listOf(verifiedBusier, small, big), flights).resolve(userId)
        assertFalse(estimated.geoEntityId.toString() in after.collected.getValue("AIRPORTS_RARE_OR_BETTER"))
        assertEquals(RarityTier.COMMON, after.tpEntities.single { it.id == estimated.geoEntityId.toString() }.tier)
        assertTrue(after.tpEntities.single { it.id == estimated.geoEntityId.toString() }.tier < estimatedTier!!)
    }

    @Test
    fun `a verified total with less traffic than the estimate raises the tier and grants the credit it now justifies`() {
        val commonEstimate = airport("ECM", passengers = null, hub = false, enplanements = 20_000_000)
        val flights = listOf(CompletedFlightFact(commonEstimate.geoEntityId, small.geoEntityId, null))
        val before = membershipOver(listOf(commonEstimate, small), flights).resolve(userId)
        assertFalse(commonEstimate.geoEntityId.toString() in before.collected.getValue("AIRPORTS_RARE_OR_BETTER"))
        assertEquals(RarityTier.COMMON, before.tpEntities.single { it.id == commonEstimate.geoEntityId.toString() }.tier)

        val verifiedQuieter = commonEstimate.copy(annualPassengers = 100_000)
        val after = membershipOver(listOf(verifiedQuieter, small), flights).resolve(userId)
        val tier = after.tpEntities.single { it.id == commonEstimate.geoEntityId.toString() }.tier
        assertEquals(AirportSnapshotService.assess(verifiedQuieter).tier, tier)
        assertTrue(tier > RarityTier.COMMON)
        assertTrue(commonEstimate.geoEntityId.toString() in after.collected.getValue("AIRPORTS_RARE_OR_BETTER"))
    }
}
