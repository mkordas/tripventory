package io.tripventory.compose

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame

@OptIn(ExperimentalCoroutinesApi::class)
class FlightFilterOptionsTest {
    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }

    @Test
    fun repeatedFilterChangesReuseOptionsUntilFlightHistoryChanges() = runTest {
        val flights = List(5_000) { index ->
            SavedFlightOption(
                id = "flight-$index", flightNumber = "LO381", routeLabel = "WAW → LHR",
                status = "COMPLETED", departureZone = "Europe/Warsaw", arrivalZone = "Europe/London",
                originIata = "WAW", destinationIata = "LHR",
            )
        }
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(1)
                return onFrame(testScheduler.currentTime * 1_000_000L)
            }
        }
        val current = mutableStateOf(flights)
        val filterRevision = mutableStateOf(0)
        val airports = mutableStateOf(mapOf(
            "WAW" to AirportSnapshotEntryDto("airport-waw", "WAW", name = "Warsaw", countryName = "Poland", lifecycleStatus = "ACTIVE"),
            "LHR" to AirportSnapshotEntryDto("airport-lhr", "LHR", name = "Heathrow", countryName = "United Kingdom", lifecycleStatus = "ACTIVE"),
        ))
        val observed = mutableListOf<Triple<Int, FlightFilterOptions, List<String>>>()
        val recomposer = Recomposer(coroutineContext + clock)
        val runner = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(NoNodes(), recomposer)
        fun advanceComposition() {
            Snapshot.sendApplyNotifications()
            advanceTimeBy(16)
            runCurrent()
        }
        try {
            composition.setContent {
                val revision = filterRevision.value
                val options = rememberFlightFilterOptions(current.value)
                observed += Triple(revision, options, rememberFlightFilterCountries(options.airports, airports.value))
            }
            runCurrent()
            val first = observed.single().second
            assertEquals(listOf("LHR", "WAW"), first.airports)
            val firstCountries = observed.single().third
            assertEquals(listOf("Poland", "United Kingdom"), firstCountries)
            repeat(20) { index ->
                filterRevision.value = index + 1
                advanceComposition()
                assertSame(first, observed.last().second)
                assertSame(firstCountries, observed.last().third)
            }
            assertEquals((0..20).toList(), observed.map { it.first })

            // Same-size history edits, including diversions, must invalidate the available filter options.
            current.value = flights.toMutableList().apply {
                this[0] = this[0].copy(status = "DIVERTED", actualDestinationIata = "LGW", aircraftTypeCode = "A320")
            }
            advanceComposition()
            val changed = observed.last().second
            assertNotSame(first, changed)
            assertEquals(listOf("LGW", "LHR"), changed.destinations)
            assertEquals(listOf("LGW", "LHR", "WAW"), changed.airports)
            assertEquals(listOf("A320"), changed.aircraft)
            assertEquals(listOf("COMPLETED", "DIVERTED"), changed.statuses)
            assertEquals(listOf("Poland", "United Kingdom"), observed.last().third)

            // Relabel a country without changing the map size, airport IDs, or the flight list.
            airports.value = airports.value + ("WAW" to airports.value.getValue("WAW").copy(countryName = "Polska"))
            advanceComposition()
            assertSame(changed, observed.last().second)
            assertEquals(listOf("Polska", "United Kingdom"), observed.last().third)
        } finally {
            composition.dispose()
            recomposer.cancel()
            runner.join()
        }
    }
}
