package io.tripventory.countries.application

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

/** Pure grouping cases mirroring `docs/product/almost-world-fixtures.json` (`TV-340`); the SQL read is covered by integration tests. */
class AirportContactRulesTest {
    private val qat = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val doh = "DOH"

    private fun contact(
        segment: UUID = UUID.randomUUID(),
        role: AirportContactRole,
        unit: UUID? = qat,
        iata: String = doh,
        on: String = "2026-03-01",
        flight: String = "QR100",
    ) = AirportContactRead(
        segmentId = segment,
        flightNumber = flight,
        role = role,
        airportIata = iata,
        unitId = unit,
        unitName = if (unit == null) null else "Qatar",
        unitIso = if (unit == null) null else "QA",
        localDate = LocalDate.parse(on),
    )

    @Test
    fun `four transits at one airport count four landings`() {
        val contacts = (1..4).map { contact(role = AirportContactRole.TRANSIT_LANDING, on = "2026-03-0$it") }
        val unit = AirportContactRules.group(contacts, emptySet()).units.single()
        assertEquals(4, unit.transitLandings)
        assertEquals(0, unit.departures)
        assertEquals("2026-03-01", unit.earliestOn)
        assertEquals("2026-03-04", unit.latestOn)
        assertEquals(3, unit.links.size)
        assertEquals(doh, unit.airports.single().iata)
        assertEquals(4, unit.airports.single().transitLandings)
    }

    @Test
    fun `departure only adds a departure and no landing`() {
        val unit = AirportContactRules.group(listOf(contact(role = AirportContactRole.DEPARTURE)), emptySet()).units.single()
        assertEquals(1, unit.departures)
        assertEquals(0, unit.transitLandings)
    }

    @Test
    fun `a repeated segment and role is counted once`() {
        val segment = UUID.randomUUID()
        val duplicate = contact(segment = segment, role = AirportContactRole.TRANSIT_LANDING)
        val unit = AirportContactRules.group(listOf(duplicate, duplicate), emptySet()).units.single()
        assertEquals(1, unit.transitLandings)
    }

    @Test
    fun `a collected unit is removed from the read`() {
        val result = AirportContactRules.group(listOf(contact(role = AirportContactRole.TRANSIT_LANDING)), setOf(qat))
        assertTrue(result.units.isEmpty())
    }

    @Test
    fun `an airport without a unit goes to the unresolved group`() {
        val result = AirportContactRules.group(listOf(contact(unit = null, role = AirportContactRole.TRANSIT_LANDING)), emptySet())
        assertTrue(result.units.isEmpty())
        assertEquals(1, result.unresolved.contacts)
        assertEquals(1, result.unresolved.links.size)
    }

    @Test
    fun `a stay landing is kept as its own role`() {
        val unit = AirportContactRules.group(listOf(contact(role = AirportContactRole.STAY_LANDING)), emptySet()).units.single()
        assertEquals(1, unit.stayLandings)
        assertEquals(0, unit.transitLandings)
    }
}
