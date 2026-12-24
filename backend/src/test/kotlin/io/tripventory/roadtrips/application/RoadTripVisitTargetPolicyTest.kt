package io.tripventory.roadtrips.application

import io.tripventory.shared.api.CityEquivalentDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

class RoadTripVisitTargetPolicyTest {
    private val city = UUID.randomUUID()
    private val target = UUID.randomUUID()
    private val equivalent = CityEquivalentDto(
        cityGeoEntityId = city.toString(), cityName = "Siena",
        attractionGeoEntityId = target.toString(), attractionName = "Historic Centre of Siena",
        unescoRef = "717", rationale = "Reviewed", historicalFromYear = 1300,
    )

    @Test
    fun `only explicit exact mapping is credited and town or omitted stay town`() {
        assertEquals(target, resolve(target))
        assertNull(resolve(city))
        assertNull(resolve(null))
        assertThrows(IllegalArgumentException::class.java) { resolve(UUID.randomUUID()) }
        assertThrows(IllegalArgumentException::class.java) { resolve(target, reviewed = emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { resolve(target, reviewed = listOf(equivalent, equivalent)) }
    }

    @Test
    fun `transit and pre-existence cannot gain attraction credit`() {
        assertThrows(IllegalArgumentException::class.java) { resolve(target, transit = true) }
        assertThrows(IllegalArgumentException::class.java) { resolve(target, arrival = LocalDate.of(1299, 12, 31)) }
        assertThrows(IllegalArgumentException::class.java) { resolve(target, departure = LocalDate.of(1299, 12, 31)) }
        assertEquals(target, resolve(target, arrival = LocalDate.of(1300, 1, 1)))
        assertNull(resolve(city, transit = true))
    }

    @Test
    fun `updates preserve reviewed targets by occurrence and never transfer credit between repeats`() {
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        val old = listOf(
            RoadTripCityStop(first, 0, city, "Siena", null, null, null, emptyList(), visitTargetId = target),
            RoadTripCityStop(second, 1, city, "Siena", null, null, null, emptyList()),
        )
        val reordered = RoadTripVisitTargetPolicy.preserveOccurrences(
            listOf(HistoricalCityStopInput(city, stopId = second), HistoricalCityStopInput(city, stopId = first)), old
        )
        assertEquals(listOf(second, first), reordered.map { it.stopId })
        assertEquals(listOf(null, target), reordered.map { it.visitTargetId })
        assertThrows(IllegalArgumentException::class.java) {
            RoadTripVisitTargetPolicy.preserveOccurrences(listOf(HistoricalCityStopInput(city), HistoricalCityStopInput(city)), old)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RoadTripVisitTargetPolicy.preserveOccurrences(listOf(HistoricalCityStopInput(city, stopId = UUID.randomUUID())), old)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RoadTripVisitTargetPolicy.preserveOccurrences(listOf(HistoricalCityStopInput(city, stopId = first), HistoricalCityStopInput(city, stopId = first)), old)
        }
        val legacy = RoadTripVisitTargetPolicy.preserveOccurrences(listOf(HistoricalCityStopInput(city)), old.take(1)).single()
        assertEquals(first, legacy.stopId)
        assertEquals(target, legacy.visitTargetId)
        val town = RoadTripVisitTargetPolicy.preserveOccurrences(listOf(HistoricalCityStopInput(city, stopId = first, visitTargetId = city)), old).single()
        assertEquals(city, town.visitTargetId)
        val transit = RoadTripVisitTargetPolicy.preserveOccurrences(listOf(HistoricalCityStopInput(city, stopId = first, transit = true)), old).single()
        assertNull(transit.visitTargetId)
    }

    private fun resolve(
        targetId: UUID?, transit: Boolean = false,
        arrival: LocalDate? = null, departure: LocalDate? = null,
        reviewed: List<CityEquivalentDto> = listOf(equivalent),
    ) = RoadTripVisitTargetPolicy.resolve(city, targetId, transit, arrival, departure, LocalDate.of(2026, 1, 1), reviewed)
}
