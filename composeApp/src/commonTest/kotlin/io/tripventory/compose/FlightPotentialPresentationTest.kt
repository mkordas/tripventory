package io.tripventory.compose

import io.tripventory.shared.api.FlightPotentialAirportDto
import io.tripventory.shared.api.FlightPotentialCountryDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.api.FlightPotentialSetProgressDto
import io.tripventory.shared.api.FlightPotentialVariantDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightPotentialPresentationTest {
    @Test
    fun `rows keep the pinned country airport and set order`() {
        val variant = FlightPotentialVariantDto(
            assumption = "CALCULATED",
            countries = listOf(
                FlightPotentialCountryDto("country", beforeCounted = false, afterCounted = true),
                FlightPotentialCountryDto("old-country", beforeCounted = true, afterCounted = false),
            ),
            airports = listOf(
                FlightPotentialAirportDto(
                    airportId = "airport",
                    beforeStates = listOf("GROUND_VISITED"),
                    afterStates = listOf("GROUND_VISITED", "FLOWN_GATEWAY"),
                )
            ),
            setProgress = listOf(
                FlightPotentialSetProgressDto(
                    collectionId = "set",
                    systemCode = "TEST_SET",
                    editionToken = 1,
                    beforeCollected = 0,
                    afterCollected = 1,
                    total = 2,
                    state = "AVAILABLE",
                )
            ),
        )

        val rows = flightPotentialRows(variant)

        assertEquals(
            listOf(FlightPotentialRowKind.COUNTRY, FlightPotentialRowKind.AIRPORT, FlightPotentialRowKind.SET_PROGRESS),
            rows.map { it.kind }
        )
        assertEquals(1, rows[0].gainedCountries)
        assertEquals(1, rows[0].lostCountries)
        val airport = rows[1].airports.single()
        assertEquals(listOf("GROUND_VISITED"), airport.beforeStates)
        assertEquals(listOf("GROUND_VISITED", "FLOWN_GATEWAY"), airport.afterStates)
        assertEquals(0, rows[2].setProgress.single().beforeCollected)
        assertEquals(1, rows[2].setProgress.single().afterCollected)
    }

    @Test
    fun `unchanged countries earn no row and equal count set outlines remain visible`() {
        val variant = FlightPotentialVariantDto(
            assumption = "TRANSIT_ASSUMED",
            countries = listOf(FlightPotentialCountryDto("country", beforeCounted = false, afterCounted = false)),
            setProgress = listOf(
                FlightPotentialSetProgressDto(
                    collectionId = "set",
                    systemCode = "TEST_SET",
                    editionToken = 1,
                    beforeCollected = 2,
                    afterCollected = 2,
                    total = 4,
                    state = "AVAILABLE",
                )
            ),
        )

        val rows = flightPotentialRows(variant)

        assertEquals(listOf(FlightPotentialRowKind.SET_PROGRESS), rows.map { it.kind })
        assertEquals(2, rows.single().setProgress.single().beforeCollected)
        assertEquals(2, rows.single().setProgress.single().afterCollected)
    }

    @Test
    fun `potential requests wait for authoritative planned history`() {
        for (availability in FlightHistoryAvailability.entries) {
            assertEquals(availability == FlightHistoryAvailability.READY, shouldLoadFlightPotential("PLANNED", availability))
            for (status in listOf("COMPLETED", "DIVERTED", "CANCELLED")) {
                assertFalse(shouldLoadFlightPotential(status, availability))
            }
        }
    }

    @Test
    fun `stale flight or row version replies are discarded`() {
        val response = FlightPotentialDto(flightId = "flight", version = 2, variants = emptyList())

        assertTrue(isCurrentFlightPotential(response, "flight", 2))
        assertFalse(isCurrentFlightPotential(response, "other-flight", 2))
        assertFalse(isCurrentFlightPotential(response, "flight", 3))
    }

    @Test
    fun `potential copy exists in all seven locales`() {
        val keys = listOf(
            UiTextAviation.FLIGHTD_POTENTIAL_TITLE,
            UiTextAviation.FLIGHTD_POTENTIAL_NOTE,
            UiTextAviation.FLIGHTD_POTENTIAL_UNAVAILABLE,
            UiTextAviation.FLIGHTD_POTENTIAL_STALE,
            UiTextAviation.FLIGHTD_POTENTIAL_NONE,
            UiTextAviation.FLIGHTD_POTENTIAL_TRUNCATED,
            UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_CALCULATED,
            UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_TRANSIT,
            UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_STAY,
            UiTextAviation.FLIGHTD_POTENTIAL_ASSUMPTION_OVERRIDE,
            UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_TITLE,
            UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_NEW,
            UiTextAviation.FLIGHTD_POTENTIAL_COUNTRY_LOSE,
            UiTextAviation.FLIGHTD_POTENTIAL_AIRPORT_TITLE,
            UiTextAviation.FLIGHTD_POTENTIAL_AIRPORT_LINE,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_TITLE,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_UNNAMED,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_LINE,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_LINE_UNKNOWN_TOTAL,
            UiTextAviation.FLIGHTD_POTENTIAL_SET_UNAVAILABLE,
            UiTextAviation.FLIGHTD_POTENTIAL_STATE_FLOWN_GATEWAY,
            UiTextAviation.FLIGHTD_POTENTIAL_STATE_FLOWN_TRANSIT,
            UiTextAviation.FLIGHTD_POTENTIAL_STATE_GROUND_VISITED,
        )

        for (language in UiLanguages.supported) {
            val strings = UiStrings(language)
            for (key in keys) {
                val value = strings.text(key, "1", "2", "3", "4")
                assertTrue(value.isNotBlank() && value != key, "Missing $key for ${language.code}")
            }
        }
    }
}
