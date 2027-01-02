package io.tripventory.compose

import io.tripventory.shared.domain.AddFlightEvent
import io.tripventory.shared.domain.AddFlightReducer
import io.tripventory.shared.domain.AddFlightState
import io.tripventory.shared.domain.AirportOption
import io.tripventory.shared.domain.FlightOption
import io.tripventory.shared.domain.FlightSearchPhase
import io.tripventory.shared.domain.SavedFlightOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddFlightReducerTest {
    @Test
    fun `search is unavailable until both airports are selected and date is present`() {
        val empty = AddFlightState()
        assertFalse(empty.canSearch)
        val withOrigin = AddFlightReducer.reduce(empty, AddFlightEvent.OriginSelected(airport("KRK")))
        assertFalse(withOrigin.canSearch)
        val withDestination = AddFlightReducer.reduce(withOrigin, AddFlightEvent.DestinationSelected(airport("FRA")))
        assertFalse(withDestination.canSearch)
        val ready = AddFlightReducer.reduce(withDestination, AddFlightEvent.DepartureDateChanged("2027-06-15"))
        assertTrue(ready.canSearch)
    }

    @Test
    fun `editing an airport invalidates the previously selected identity`() {
        val selected = AddFlightState(selectedOrigin = airport("KRK"), originInput = "KRK")
        val changed = AddFlightReducer.reduce(selected, AddFlightEvent.OriginInputChanged("FRA"))
        assertNull(changed.selectedOrigin)
        assertTrue(changed.originOptions.isEmpty())
        assertEquals(FlightSearchPhase.IDLE, changed.phase)
    }

    @Test
    fun `search result transitions to empty or results state`() {
        val started = AddFlightReducer.reduce(AddFlightState(), AddFlightEvent.SearchStarted)
        assertEquals(FlightSearchPhase.SEARCHING, started.phase)
        val empty = AddFlightReducer.reduce(started, AddFlightEvent.SearchCompleted(emptyList()))
        assertEquals(FlightSearchPhase.EMPTY, empty.phase)
        val results = AddFlightReducer.reduce(started, AddFlightEvent.SearchCompleted(listOf(option())))
        assertEquals(FlightSearchPhase.RESULTS, results.phase)
        assertEquals(1, results.candidates.size)
    }

    @Test
    fun `saved flight is prepended and duplicate response replaces same record`() {
        val first = SavedFlightOption("f1", "TV1001", "KRK → FRA", "PLANNED", departureZone = "Europe/Warsaw", arrivalZone = "Europe/Paris")
        val initial = AddFlightState(savedFlights = listOf(SavedFlightOption("f2", "LH1", "FRA → CDG", "PLANNED", departureZone = "Europe/Paris", arrivalZone = "Europe/Paris")))
        val savedOnce = AddFlightReducer.reduce(initial, AddFlightEvent.FlightSaved(first))
        val savedTwice = AddFlightReducer.reduce(savedOnce, AddFlightEvent.FlightSaved(first))
        assertEquals(FlightSearchPhase.SAVED, savedTwice.phase)
        assertTrue(savedTwice.candidates.isEmpty())
        assertEquals(listOf("f1", "f2"), savedTwice.savedFlights.map { it.id })
        assertEquals("Flight TV1001 added to your travel log", savedTwice.noticeMessage)
    }

    @Test
    fun `errors clear after new input and success`() {
        val failed = AddFlightReducer.reduce(AddFlightState(), AddFlightEvent.SearchFailed("No schedule"))
        assertEquals("No schedule", failed.errorMessage)
        val editing = AddFlightReducer.reduce(failed, AddFlightEvent.OriginInputChanged("KRK"))
        assertNull(editing.errorMessage)
        val saved = AddFlightReducer.reduce(editing, AddFlightEvent.FlightSaved(SavedFlightOption("id", "TV1", "KRK → FRA", "PLANNED", departureZone = "Europe/Warsaw", arrivalZone = "Europe/Paris")))
        assertNull(saved.errorMessage)
    }


    @Test
    fun `search and selection operations both lock the search action`() {
        val selected = AddFlightState(
            selectedOrigin = airport("KRK"),
            selectedDestination = airport("FRA"),
            departureDate = "2027-06-15"
        )
        val searching = AddFlightReducer.reduce(selected, AddFlightEvent.SearchStarted)
        val selecting = AddFlightReducer.reduce(selected, AddFlightEvent.SelectionStarted("candidate-1"))

        assertFalse(searching.canSearch)
        assertFalse(selecting.canSearch)
        assertTrue(selected.canSearch)
    }

    @Test
    fun `reversing the route swaps both airports and keeps the date`() {
        val outbound = AddFlightState(
            originInput = "KRK", destinationInput = "TIA",
            selectedOrigin = airport("KRK"), selectedDestination = airport("TIA"),
            departureDate = "2027-06-15", candidates = listOf(option()), phase = FlightSearchPhase.RESULTS
        )
        val back = AddFlightReducer.reduce(outbound, AddFlightEvent.RouteReversed)

        assertEquals("TIA", back.originInput)
        assertEquals("KRK", back.destinationInput)
        assertEquals(airport("TIA"), back.selectedOrigin)
        assertEquals(airport("KRK"), back.selectedDestination)
        assertEquals("2027-06-15", back.departureDate)
        assertTrue(back.candidates.isEmpty())
        assertTrue(back.canSearch)
    }

    private fun airport(code: String) = AirportOption(code, "$code Airport", code, "Testland")
    private fun option() = FlightOption("TEST", "test:1", "TST1", "06:30", "08:05", "FIXTURE", "KRK", "FRA")
}
