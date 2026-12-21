package io.tripventory.compose

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import io.tripventory.shared.api.RoadTripDto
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
class SavedTripListTest {
    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun remove(index: Int, count: Int) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
    }

    @Test
    fun unrelatedDraftInputReusesGroupedRowsButSortEditingAndChangesInvalidate() = runTest {
        val trips = List(2_000) { i ->
            RoadTripDto(
                id = "trip-$i", activityId = "activity-$i", title = "Trip $i",
                captureMode = "HISTORICAL", status = "COMPLETED", rowVersion = 1,
                createdAt = "2021-01-01T00:00:00Z",
                startsOn = if (i % 2 == 0) "2020-05-01" else "2021-05-01"
            )
        }
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(1)
                return onFrame(testScheduler.currentTime * 1_000_000L)
            }
        }
        val editing = mutableStateOf<String?>(null)
        val sort = mutableStateOf(TripSort.ADDED)
        val current = mutableStateOf(trips)
        val textLength = mutableStateOf(0)
        val observed = mutableListOf<Pair<Int, SavedTripList>>()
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
                val input = textLength.value
                observed += input to rememberSavedTripList(current.value, editing.value, sort.value)
            }
            runCurrent()
            val first = observed.single().second
            repeat(20) { index ->
                textLength.value = index + 1
                advanceComposition()
                assertSame(first, observed.last().second)
            }
            assertEquals((0..20).toList(), observed.map { it.first })

            sort.value = TripSort.TRIP_DATE
            advanceComposition()
            val byDate = observed.last().second
            assertNotSame(first, byDate)
            assertEquals(listOf("2021", "2020"), byDate.groups.map { it.year })

            editing.value = "trip-0"
            advanceComposition()
            val editingResult = observed.last().second
            assertEquals(1_999, editingResult.trips.size)
            assertEquals(groupTrips(trips.drop(1), TripSort.TRIP_DATE), editingResult.groups)

            // A date edit keeps the input length and ID but must invalidate the cached grouping.
            val redated = trips[1].copy(startsOn = "2024-06-01", rowVersion = 2)
            current.value = trips.map { if (it.id == redated.id) redated else it }
            advanceComposition()
            val afterSameSizeEdit = observed.last().second
            assertNotSame(editingResult, afterSameSizeEdit)
            assertEquals(1_999, afterSameSizeEdit.trips.size)
            assertEquals("2024", afterSameSizeEdit.groups.first().year)
            assertEquals(listOf(redated), afterSameSizeEdit.groups.first().trips)

            current.value = trips.take(1)
            advanceComposition()
            assertEquals(emptyList(), observed.last().second.trips)
            editing.value = null
            advanceComposition()
            assertEquals(listOf("trip-0"), observed.last().second.trips.map { it.id })
        } finally {
            composition.dispose()
            recomposer.cancel()
            runner.join()
        }
    }
}
