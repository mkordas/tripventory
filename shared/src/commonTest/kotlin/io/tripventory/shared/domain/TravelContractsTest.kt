package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class TravelContractsTest {
    @Test
    fun `half-open adjacent activities do not overlap`() {
        assertFalse(TemporalRange(0, 100).overlaps(TemporalRange(100, 200)))
    }

    @Test
    fun `unexplained overlap is reported`() {
        val car = interval("car", ActivityKind.CAR_TRIP, 0, 500)
        val train = interval("train", ActivityKind.TRAIN_RIDE, 200, 700)
        assertEquals(1, TimelineValidator.findUnexplainedOverlaps(car, listOf(train), emptyList()).size)
    }

    @Test
    fun `typed visit during car stop relation allows overlap`() {
        val car = interval("car", ActivityKind.CAR_TRIP, 0, 500)
        val visit = interval("visit", ActivityKind.VISIT, 200, 300)
        val relation = ActivityRelation(car.id, visit.id, ActivityRelationKind.VISIT_DURING_TRANSPORT_STOP)
        assertTrue(TimelineValidator.findUnexplainedOverlaps(car, listOf(visit), listOf(relation)).isEmpty())
    }

    @Test
    fun `a visit may be related to a walking or cycling trip stop`() {
        listOf(ActivityKind.WALKING, ActivityKind.CYCLING, ActivityKind.FERRY_RIDE).forEach { kind ->
            val trip = interval("trip-$kind", kind, 0, 500)
            val visit = interval("visit-$kind", ActivityKind.VISIT, 200, 300)
            val relation = ActivityRelation(trip.id, visit.id, ActivityRelationKind.VISIT_DURING_TRANSPORT_STOP)
            assertTrue(TimelineValidator.findUnexplainedOverlaps(trip, listOf(visit), listOf(relation)).isEmpty())
        }
    }

    @Test
    fun `a trekking episode can be explicitly nested in walking cycling or ferry trip`() {
        listOf(ActivityKind.WALKING, ActivityKind.CYCLING, ActivityKind.FERRY_RIDE).forEach { kind ->
            val trip = interval("journey-$kind", kind, 0, 500)
            val trek = interval("trek-$kind", ActivityKind.TREKKING, 100, 400)
            val relation = ActivityRelation(trip.id, trek.id, ActivityRelationKind.TREKKING_DURING_TRIP)
            assertTrue(TimelineValidator.findUnexplainedOverlaps(trip, listOf(trek), listOf(relation)).isEmpty())
        }
    }

    @Test
    fun `wrong relation type does not hide overlap`() {
        val car = interval("car", ActivityKind.CAR_TRIP, 0, 500)
        val visit = interval("visit", ActivityKind.VISIT, 200, 300)
        val relation = ActivityRelation(car.id, visit.id, ActivityRelationKind.STOP_DURING_TRANSPORT)
        assertEquals(1, TimelineValidator.findUnexplainedOverlaps(car, listOf(visit), listOf(relation)).size)
    }

    @Test
    fun `generic relationship never waives a timeline conflict`() {
        val car = interval("car", ActivityKind.CAR_TRIP, 0, 500)
        val visit = interval("visit", ActivityKind.VISIT, 200, 300)
        val relation = ActivityRelation(car.id, visit.id, ActivityRelationKind.EXPLICITLY_RELATED)
        assertEquals(1, TimelineValidator.findUnexplainedOverlaps(car, listOf(visit), listOf(relation)).size)
    }

    @Test
    fun `activities owned by different users do not conflict`() {
        val candidate = interval("flight", ActivityKind.FLIGHT, 0, 500)
        val otherUser = ActivityInterval(
            ActivityId("other"), UserId("other-user"), ActivityKind.CAR_TRIP,
            ActivityStatus.COMPLETED, TemporalRange(100, 400)
        )
        assertTrue(TimelineValidator.findUnexplainedOverlaps(candidate, listOf(otherUser), emptyList()).isEmpty())
    }

    @Test
    fun `cancelled activities do not block a new activity`() {
        val candidate = interval("new", ActivityKind.FLIGHT, 0, 500)
        val cancelled = interval("cancelled", ActivityKind.FLIGHT, 100, 400).copy(status = ActivityStatus.CANCELLED)
        assertTrue(TimelineValidator.findUnexplainedOverlaps(candidate, listOf(cancelled), emptyList()).isEmpty())
    }

    @Test
    fun `every travel mode maps to its own timeline activity kind`() {
        assertEquals(ActivityKind.CAR_TRIP, TravelMode.CAR.activityKind)
        assertEquals(ActivityKind.MOTORCYCLE, TravelMode.MOTORCYCLE.activityKind)
        assertEquals(ActivityKind.CAMPER, TravelMode.CAMPER.activityKind)
        assertEquals(ActivityKind.TRAIN_RIDE, TravelMode.TRAIN.activityKind)
        assertEquals(ActivityKind.BUS_RIDE, TravelMode.BUS.activityKind)
        assertEquals(ActivityKind.HELICOPTER_RIDE, TravelMode.HELICOPTER.activityKind)
        assertEquals(TravelMode.HELICOPTER, TravelMode.fromApi("helicopter"))
        assertEquals(TravelMode.HELICOPTER, TravelMode.fromStoryApi("HELICOPTER"))
        assertEquals(ActivityKind.FERRY_RIDE, TravelMode.FERRY.activityKind)
        assertEquals(ActivityKind.CYCLING, TravelMode.BICYCLE.activityKind)
        assertEquals(ActivityKind.WALKING, TravelMode.WALKING.activityKind)
        assertEquals(ActivityKind.TREKKING, TravelMode.HIKING.activityKind)
        assertEquals(ActivityKind.OTHER_TRANSPORT, TravelMode.OTHER.activityKind)
        assertEquals(ActivityKind.UNKNOWN_TRANSPORT, TravelMode.UNKNOWN.activityKind)
    }

    @Test
    fun `unknown persisted transport mode is surfaced as other not car`() {
        assertEquals(TravelMode.OTHER, TravelMode.fromApi("HOVERCRAFT"))
        assertEquals(TravelMode.OTHER, TravelMode.fromApi(null))
        assertEquals(TravelMode.BUS, TravelMode.fromApi("COACH"))
        assertEquals(TravelMode.UNKNOWN, TravelMode.fromApi("UNKNOWN"))
        assertEquals(TravelMode.UNKNOWN, TravelMode.fromStoryApi(null))
        assertEquals(TravelMode.BUS, TravelMode.fromStoryApi("coach"))
    }

    @Test
    fun `self relation is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            ActivityRelation(ActivityId("same"), ActivityId("same"), ActivityRelationKind.EXPLICITLY_RELATED)
        }
    }

    private fun interval(id: String, kind: ActivityKind, start: Long, end: Long) = ActivityInterval(
        ActivityId(id), UserId("user-1"), kind, ActivityStatus.PLANNED, TemporalRange(start, end)
    )
}
