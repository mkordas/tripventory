package io.tripventory.compose

import io.tripventory.shared.domain.SavedFlightOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class FlightListStatesTest {
    private val departure = Instant.parse("2026-12-20T06:00:00Z")
    private val arrival = Instant.parse("2026-12-20T12:00:00Z")

    private fun flight(status: String = "COMPLETED") = SavedFlightOption(
        id = "flight-1",
        flightNumber = "LO381",
        routeLabel = "WAW → LHR",
        status = status,
        departureZone = "Europe/Warsaw",
        arrivalZone = "Europe/London",
        scheduledDepartureInstant = departure.toString(),
        scheduledArrivalInstant = arrival.toString()
    )

    @Test
    fun `world sets only show loading while awaiting projection or refresh`() {
        assertEquals(UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY, overviewWorldSetsEmptyKey(false, false, false))
        assertEquals(UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY, overviewWorldSetsEmptyKey(true, true, false))
        assertEquals(UiTextAviation.MF_NO_CATALOGUE, overviewWorldSetsEmptyKey(true, false, false))
        assertEquals(UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED, overviewWorldSetsEmptyKey(true, false, true))
        assertEquals(UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED, overviewWorldSetsEmptyKey(true, true, true))
    }

    @Test
    fun `flight hero count carries localized plural nouns`() {
        listOf(
            "en" to "3 flights",
            "de" to "3 Flüge",
            "es" to "3 vuelos",
            "fr" to "3 vols",
            "it" to "3 voli",
            "pt" to "3 voos",
        ).forEach { (language, expected) ->
            assertEquals(expected, flightHistoryCountText(UiStrings(UiLanguages.fromTag(language)), 3))
        }
    }

    @Test
    fun `polish flight counts use one few and many forms`() {
        val strings = UiStrings(UiLanguages.fromTag("pl"))
        assertEquals("1 lot", flightHistoryCountText(strings, 1))
        assertEquals("2 loty", flightHistoryCountText(strings, 2))
        assertEquals("5 lotów", flightHistoryCountText(strings, 5))
        assertEquals("22 loty", flightHistoryCountText(strings, 22))
    }

    @Test
    fun `live status pill appears only inside the 48 hour window`() {
        assertTrue(shouldShowFlightStatusPill(flight(), arrival + 48.hours))
        val reversed = flight().copy(scheduledArrivalInstant = (departure - 1.minutes).toString())
        assertFalse(shouldShowFlightStatusPill(reversed, departure))
        assertFalse(shouldShowFlightStatusPill(flight(), arrival + 48.hours + 1.minutes))
        assertFalse(shouldShowFlightStatusPill(flight(), departure - 1.minutes))
        assertFalse(shouldShowFlightStatusPill(flight("DEPARTED"), arrival + 48.hours + 1.minutes))
    }
}
