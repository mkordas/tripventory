package io.tripventory.achievements.application

import io.tripventory.countries.application.CountryMemberFact
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class TravelPatternMembershipTest {
    private fun id(n: Long) = UUID(0, n)

    @Test
    fun `flight connections count once by actual unordered pair, not country presence or scheduled diversion`() {
        fun event(n: Long, a: Long, b: Long, isoA: String?, isoB: String?, actual: Boolean = true) =
            CompletedFlightFact(id(a), id(b), null, segmentId = n.toString(), actualEndpointKnown = actual,
                originTerritoryIso3 = isoA, destinationTerritoryIso3 = isoB,
                originTerritoryId = if (isoA == "POL") id(100) else id(101),
                destinationTerritoryId = if (isoB == "POL") id(100) else id(101),
                originServedCityId = if (a in 1L..2L) id(200) else id(201),
                destinationServedCityId = if (b in 1L..2L) id(200) else id(201))
        val first = event(1, 1, 3, "POL", "JPN")
        val reversed = event(2, 3, 1, "JPN", "POL")
        val secondPair = event(3, 2, 4, "POL", "JPN")
        val domestic = event(4, 1, 2, "POL", "POL")
        val unknown = event(5, 1, 3, "POL", "USA", false)
        val unresolved = event(6, 1, 4, null, "JPN")
        val conflicted = listOf(event(7, 1, 4, "POL", "USA"), event(7, 1, 4, "POL", "BRA"))
        val actual = TravelPatternMembership.resolve(listOf(first, first, reversed, secondPair, domestic, unknown, unresolved) + conflicted)
        assertEquals(setOf("AS:EU"), actual.getValue(TravelPatternMembership.CONTINENT_PAIRS))
        assertEquals(setOf(id(100).toString()), actual.getValue(TravelPatternMembership.DOMESTIC_TERRITORIES))
        assertEquals(setOf("${id(200)}:${id(201)}"), actual.getValue(TravelPatternMembership.PARALLEL_CITY_ROUTES))
        val singleRoute = TravelPatternMembership.resolve(listOf(first, reversed, unknown))
        assertTrue(singleRoute.getValue(TravelPatternMembership.PARALLEL_CITY_ROUTES).isEmpty())
    }

    @Test
    fun `gateway constellation finds best individual physical gateway and deduplicates reverse foreign countries`() {
        fun event(n: Long, a: Long, b: Long, from: Long, to: Long, isoA: String, isoB: String) =
            CompletedFlightFact(id(a), id(b), null, segmentId = n.toString(),
                originTerritoryId = id(from), destinationTerritoryId = id(to),
                originTerritoryIso3 = isoA, destinationTerritoryIso3 = isoB)
        val first = event(1, 1, 3, 100, 101, "POL", "JPN")
        val inbound = event(2, 4, 1, 102, 100, "DEU", "POL")
        val reverse = event(3, 3, 1, 101, 100, "JPN", "POL")
        val otherAirport = event(4, 2, 5, 100, 103, "POL", "USA")
        val unknown = event(5, 1, 6, 100, 104, "POL", "FRA").copy(actualEndpointKnown = false)
        val domestic = event(6, 1, 7, 100, 100, "POL", "POL")
        assertEquals(setOf(id(101).toString(), id(102).toString()),
            TravelPatternMembership.resolve(listOf(first, inbound, reverse, otherAirport, unknown, domestic))
                .getValue(TravelPatternMembership.GATEWAY_COUNTRIES))
    }

    @Test
    fun `discovery streak uses first dates not repeat years and excludes uncertain firsts while decade includes known revisits`() {
        val members = (1L..7L).map { CountryMemberFact(id(it), listOf("UN_MEMBER_STATE"), null) }
        val years = mapOf(id(1) to setOf(1999, 2021), id(2) to setOf(2010), id(3) to setOf(2020),
            id(4) to setOf(2021), id(5) to setOf(2022), id(6) to setOf(2023, null), id(7) to setOf(2024))
        val sets = AnnualDiscoveryMembership.patterns(members, years)
        assertEquals(setOf("2020", "2021", "2022"), sets.getValue(AnnualDiscoveryMembership.CONSECUTIVE_SET))
        assertEquals(setOf("1990", "2010", "2020"), sets.getValue(AnnualDiscoveryMembership.DECADES_SET))
        assertTrue(AnnualDiscoveryMembership.patterns(members, null).isEmpty())
    }

    @Test
    fun `local lens handles antimeridian and distinct points without including an outside point`() {
        val points = (1..9).map { LocalLensMembership.Point("point$it", 0.0, 179.99 - it * 0.002) }
        val across = LocalLensMembership.Point("across", 0.0, -179.99)
        val far = LocalLensMembership.Point("outside", 2.0, 179.99)
        assertEquals(points.map { it.id }.toSet(), LocalLensMembership.witnesses(points + far + points.first()))
        assertEquals((points + across).map { it.id }.toSet(), LocalLensMembership.witnesses(points + far + across))
        assertEquals(9, LocalLensMembership.witnesses(points + across.copy(latitude = 91.0)).size)
    }
}
