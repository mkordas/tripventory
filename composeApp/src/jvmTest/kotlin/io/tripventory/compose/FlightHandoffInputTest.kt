package io.tripventory.compose

import io.tripventory.compose.explore.handoffInput
import io.tripventory.compose.explore.handoffReadCurrent
import io.tripventory.compose.explore.loadHandoffProjection
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.flight.preview.HandoffRoute
import io.tripventory.shared.flight.preview.PlannedSight
import io.tripventory.shared.flight.preview.WindowAdviceSide
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull

class FlightHandoffInputTest {
    private val dep = "2032-06-18T10:00:00Z"
    private val arr = "2032-06-18T12:00:00Z"
    private fun time(raw: String) = FlightTimeDto(raw.removeSuffix("Z"), "UTC", "+00:00", raw)
    private val flight = FlightActivityDto("f1", "PLANNED", FlightCandidateDto(
        "MANUAL", "id", "LO3004", "LO", "LO", "AAA", "BBB", time(dep), time(arr), null, "MANUAL",
    ), dep, rowVersion = 2)
    private fun airport(code: String, point: GeoPoint) = FlightJourneyAirportDto(code, code, latitude = point.lat, longitude = point.lon)
    private val points = mapOf("AAA" to GeoPoint(0.0, 0.0), "BBB" to GeoPoint(0.0, 10.0), "CCC" to GeoPoint(5.0, 5.0))
    private val pack = FlightJourneyDto("f1", "LO3004", "PLANNED", "ESTIMATED", "SCHEDULED",
        origin = airport("AAA", points.getValue("AAA")), destination = airport("BBB", points.getValue("BBB")),
        scheduledDepartureUtc = dep, scheduledArrivalUtc = arr, revisedDepartureUtc = "2032-06-18T11:00:00Z",
        revisedArrivalUtc = "2032-06-18T13:00:00Z", progress = FlightJourneyProgressDto(distanceBasis = "SCHEDULE_ESTIMATE"),
        evaluatedAtUtc = dep)

    @Test fun currentPackMaySupplyRevisedBoundsButNotResurrectCancelledFlight() {
        assertEquals("2032-06-18T13:00:00Z", handoffInput(flight, pack) { points[it] }?.utcBounds?.arrivalUtc.toString())
        assertNull(handoffInput(flight.copy(status = "CANCELLED"), pack) { points[it] })
        assertNull(handoffInput(flight.copy(status = "COMPLETED"), pack) { points[it] })
        assertNull(handoffInput(flight.copy(actualArrival = time(arr)), pack) { points[it] })
    }

    @Test fun changedDestinationOrArrivalNeverBorrowOldPack() {
        val amended = flight.copy(flight = flight.flight.copy(destinationIata = "CCC", scheduledArrival = time("2032-06-18T14:00:00Z")))
        val input = assertNotNull(handoffInput(amended, pack) { points[it] })
        assertEquals("CCC", input.destination.iataCode)
        assertEquals("2032-06-18T14:00:00Z", input.utcBounds?.arrivalUtc.toString())
        assertNull(handoffInput(amended, pack) { if (it == "CCC") null else points[it] })
    }

    @Test fun changedActualDepartureDoesNotReuseStaleRevisedPack() {
        val changed = flight.copy(actualDeparture = time("2032-06-18T10:30:00Z"))
        assertEquals(arr, handoffInput(changed, pack) { points[it] }?.utcBounds?.arrivalUtc.toString())
        assertEquals(arr, handoffInput(flight, pack.copy(isSynthetic = true)) { points[it] }?.utcBounds?.arrivalUtc.toString())
    }

    @Test fun diversionUsesOnlyKnownActualEndpoint() {
        val diverted = flight.copy(status = "DIVERTED", actualDestinationIata = "CCC")
        assertEquals("CCC", handoffInput(diverted, pack) { points[it] }?.destination?.iataCode)
        assertNull(handoffInput(diverted.copy(actualDestinationIata = null), pack) { points[it] })
        assertNull(handoffInput(diverted.copy(actualDestinationIata = " "), pack) { points[it] })
        assertNull(handoffInput(diverted.copy(actualArrival = time(arr)), pack) { points[it] })
    }
    @Test fun heldRouteProjectionCannotUseCoalescedRegrantOrExpiredClickTime() = runTest {
        val cache = OfflineReadCache(MapSettings(), "traveller-held")
        val key = OfflineReadCache.KEY_FLIGHTS
        val input = assertNotNull(handoffInput(flight, null) { points[it] })
        val route = HandoffRoute(input, listOf(PlannedSight(
            "sight-id", "Sight", GeoPoint(0.3, 5.0), 500_000.0, null, WindowAdviceSide.LEFT,
        )))
        val now = Instant.parse("2032-06-18T11:00:00Z")
        val old = cache.privateReadRevocations.value
        val initial = assertNotNull(loadHandoffProjection(cache, old) { listOf(route) })
        assertEquals(listOf(route), initial.visible(cache, now))
        assertTrue(initial.canChoose(cache, route, now))
        assertTrue(initial.canOpen(cache, route, "sight-id", now))
        assertFalse(initial.canOpen(cache, route, "unrelated-id", now))

        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val held = async {
            loadHandoffProjection(cache, old) {
                started.complete(Unit)
                release.await()
                listOf(route)
            }
        }
        started.await()
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertTrue(cache.grantTimedFlightHistory(cache.beginPrivateRead(key), listOf(flight)))
        // Even when Compose observes only the fresh grant, the older list/actions remain unauthorized.
        assertFalse(cache.privateReadDenied(key))
        assertTrue(initial.visible(cache, now).isEmpty())
        assertFalse(initial.canChoose(cache, route, now))
        assertFalse(initial.canOpen(cache, route, "sight-id", now))
        release.complete(Unit)
        assertNull(held.await())
        var staleStarted = false
        assertNull(loadHandoffProjection(cache, old) { staleStarted = true; listOf(route) })
        assertFalse(staleStarted)

        val fresh = assertNotNull(loadHandoffProjection(cache, cache.privateReadRevocations.value) { listOf(route) })
        assertEquals(listOf(route), fresh.visible(cache, now))
        assertTrue(fresh.canOpen(cache, route, "sight-id", now))
        // An event can arrive before the display's expiry timer redraws: use the actual click clock.
        val expired = Instant.parse(arr)
        assertTrue(fresh.visible(cache, expired).isEmpty())
        assertFalse(fresh.canChoose(cache, route, expired))
        assertFalse(fresh.canOpen(cache, route, "sight-id", expired))
        assertTrue(fresh.visible(OfflineReadCache(MapSettings(), "other"), now).isEmpty())
    }

    @Test fun coalescedDenialAndRegrantRetiresOldHandoffAndPreview() = runTest {
        val cache = OfflineReadCache(MapSettings(), "traveller")
        val key = OfflineReadCache.KEY_FLIGHTS
        val old = cache.privateReadRevocations.value
        assertTrue(handoffReadCurrent(cache, old))
        val denied = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, denied, false, listOf(key)))
        assertFalse(handoffReadCurrent(cache, old))
        val fresh = cache.beginPrivateRead(key)
        assertTrue(cache.grantTimedFlightHistory(fresh, listOf(flight)))
        assertFalse(handoffReadCurrent(cache, old))
        assertTrue(handoffReadCurrent(cache, cache.privateReadRevocations.value))
        cache.clearAll()
        assertFalse(handoffReadCurrent(cache, old))
    }
    @Test fun perFlightJourneyRefusalRetiresOnlyItsOwnOldProjectionEvenAfterRegrant() = runTest {
        val cache = OfflineReadCache(MapSettings(), "traveller-per-flight")
        val input = assertNotNull(handoffInput(flight, null) { points[it] })
        val one = HandoffRoute(input, emptyList())
        val other = HandoffRoute(input.copy(flightId = "other-flight"), emptyList())
        val now = Instant.parse("2032-06-18T11:00:00Z")
        val initial = assertNotNull(loadHandoffProjection(cache, cache.privateReadRevocations.value) { listOf(one, other) })
        assertEquals(listOf(one, other), initial.visible(cache, now))
        val scope = OfflineReadCache.flightJourneyReadScope(input.flightId)
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        assertEquals(listOf(other), initial.visible(cache, now))
        assertFalse(initial.canChoose(cache, one, now))
        assertTrue(cache.grantFlightJourneyRead(scope, cache.beginPrivateRead(scope)) { true })
        assertEquals(listOf(other), initial.visible(cache, now))
        val fresh = assertNotNull(loadHandoffProjection(cache, cache.privateReadRevocations.value) { listOf(one, other) })
        assertEquals(listOf(one, other), fresh.visible(cache, now))
        cache.remove(OfflineReadCache.KEY_FLIGHT_PACKS)
        assertTrue(fresh.visible(cache, now).isEmpty(), "Retirement must invalidate a projection that could contain a prepared route")
    }

}
