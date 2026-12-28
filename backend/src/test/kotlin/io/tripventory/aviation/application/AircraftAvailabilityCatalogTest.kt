package io.tripventory.aviation.application

import io.tripventory.achievements.application.AircraftSeatMembership
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AircraftAvailabilityCatalogTest {
    private val service = AircraftTypeService()

    @Test
    fun availabilityCatalogueCoversEveryAircraftTypeAndAlignsNonPassenger() {
        val entries = service.catalogueEntries()
        val availability = service.availabilityEntries()
        val typesByIcao = service.all().associateBy { it.icao }

        assertEquals(entries.map { it.icao }.toSet(), availability.keys)
        assertTrue(entries.size >= 170)

        val seatText = javaClass.classLoader!!.getResourceAsStream("catalogue/aircraft-seat-bounds.tsv")!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val seats = AircraftSeatMembership.parseCatalogue(seatText, entries.mapTo(linkedSetOf()) { it.icao })

        for (entry in entries) {
            val dto = requireNotNull(typesByIcao[entry.icao])
            val seat = requireNotNull(seats[entry.icao])
            val avail = requireNotNull(availability[entry.icao])
            assertEquals(entry.manufacturer, dto.manufacturer)
            assertEquals(entry.family, dto.family)
            assertEquals(entry.model, dto.model)
            assertEquals(avail.availability, dto.availability)
            assertEquals(avail.collectionScope, dto.collectionScope)
            if (seat.basis == AircraftSeatMembership.Companion.Basis.NON_PASSENGER) {
                assertEquals("NON_PASSENGER", dto.availability, "${entry.icao} must be NON_PASSENGER")
                assertEquals("NON_PASSENGER", dto.collectionScope, "${entry.icao} must have NON_PASSENGER scope")
            }
        }
    }

    @Test
    fun outOfProductionTypesRemainScheduledPassengerWhenStillActive() {
        val byIcao = service.all().associateBy { it.icao }
        for (code in listOf("A320", "B738", "B77W", "A388")) {
            val dto = requireNotNull(byIcao[code])
            assertEquals("OUT_OF_PRODUCTION", dto.productionStatus)
            assertEquals("SCHEDULED_PASSENGER", dto.availability)
        }
        val concorde = requireNotNull(byIcao["CONC"])
        assertEquals("HISTORICAL", concorde.availability)
        assertEquals("LEGACY", concorde.collectionScope)
    }

    @Test
    fun parserRejectsMissingDuplicateOrInvalidRows() {
        val valid = "icao\tavailability\tcollection_scope\tsource\teffective_date\nB789\tSCHEDULED_PASSENGER\tESSENTIALS\thttps://example.org\t2026-12-28\n"
        assertEquals(1, AircraftAvailabilityCatalog.parse(valid, setOf("B789")).size)
        assertFailsWith<IllegalArgumentException> {
            AircraftAvailabilityCatalog.parse(valid, setOf("B789", "B788"))
        }
        assertFailsWith<IllegalArgumentException> {
            AircraftAvailabilityCatalog.parse(valid + "B789\tHISTORICAL\tLEGACY\thttps://example.org\t2026-12-28\n", setOf("B789"))
        }
        assertFailsWith<IllegalArgumentException> {
            AircraftAvailabilityCatalog.parse("icao\tavailability\tcollection_scope\tsource\teffective_date\nB789\tBOGUS\tESSENTIALS\thttps://example.org\t2026-12-28\n", setOf("B789"))
        }
    }
}
