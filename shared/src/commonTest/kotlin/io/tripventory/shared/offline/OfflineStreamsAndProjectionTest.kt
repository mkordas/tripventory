package io.tripventory.shared.offline

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineStreamsAndProjectionTest {
    private var seq = 0
    private fun m(type: String, payload: String, state: MutationState = MutationState.PENDING) = PendingMutation(
        "123e4567-e89b-42d3-a456-4266141740%02d".format(seq++), type, payload, null, seq.toLong(), state
    )

    @Test
    fun `mutations are partitioned into causal streams`() {
        assertEquals(MutationStream.TIMELINE, streamOf(m("VISIT_CREATE", "{}")))
        assertEquals(MutationStream.TIMELINE, streamOf(m("ACTIVITY_SOFT_DELETE", """{"activitySoftDelete":{"activityId":"a"}}""")))
        assertEquals(MutationStream.TIMELINE, streamOf(m("TRIP_HISTORICAL_UPSERT", """{"tripHistoricalUpsert":{}}""")))
        assertEquals(MutationStream.PREFS, streamOf(m("COUNTRY_PREFERENCES_UPDATE", "{}")))
        assertEquals(MutationStream.tripTrack("t1"), streamOf(m("ROAD_TRIP_TRACK_APPEND", """{"roadTripTrackAppend":{"tripId":"t1","points":[]}}""")))
        assertEquals(MutationStream.entity("e1"), streamOf(m("VISIT_UPDATE", """{"visitUpdate":{"visitId":"v","geoEntityId":"e1","rowVersion":1,"precision":"EXACT_DAY"}}""")))
        assertEquals(MutationStream.entity("e1"), streamOf(m("COLLECTION_MEMBER_TOGGLE", """{"collectionMember":{"collectionId":"c","geoEntityId":"e1","member":true}}""")))
        // Unreadable payload falls back to the strictest stream.
        assertEquals(MutationStream.TIMELINE, streamOf(m("VISIT_UPDATE", "not json")))
    }

    @Test
    fun `a conflict blocks only its own stream`() = runTest {
        val a1 = m("ROAD_TRIP_TRACK_APPEND", """{"roadTripTrackAppend":{"tripId":"a","points":[]}}""")
        val a2 = m("ROAD_TRIP_TRACK_APPEND", """{"roadTripTrackAppend":{"tripId":"a","points":[]}}""")
        val b1 = m("ROAD_TRIP_TRACK_APPEND", """{"roadTripTrackAppend":{"tripId":"b","points":[]}}""")
        val items = mutableListOf(a1, a2, b1)
        val store = object : PendingMutationStore {
            override suspend fun pending() = items.toList()
            override suspend fun remove(clientMutationId: String) { items.removeAll { it.clientMutationId == clientMutationId } }
            override suspend fun markConflict(clientMutationId: String, message: String) {
                val i = items.indexOfFirst { it.clientMutationId == clientMutationId }
                items[i] = items[i].copy(state = MutationState.CONFLICT, conflictMessage = message)
            }
        }
        val sent = mutableListOf<String>()
        val summary = OfflineSyncEngine(store, MutationTransport { x ->
            sent += x.clientMutationId
            if (x == a1) MutationSendResult.Conflict("bad") else MutationSendResult.Applied
        }).syncOnce()
        assertEquals(listOf(a1.clientMutationId, b1.clientMutationId), sent)
        assertEquals(1, summary.applied)
        assertEquals(1, summary.conflicts)
        assertEquals(2, summary.remaining)
    }

    private val nodes = mapOf(
        "fr" to GeoNode("fr", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        "paris" to GeoNode("paris", GeoType.CITY, territorialUnitIds = listOf("fr")),
        "louvre" to GeoNode("louvre", GeoType.ATTRACTION, withinCityId = "paris", territorialUnitIds = listOf("fr")),
    )
    private val base = LocalFootprintBase(nodes = nodes, tiers = mapOf("fr" to RarityTier.COMMON, "louvre" to RarityTier.RARE))

    @Test
    fun `optimistic projection counts pending visit and TP then drops it on soft delete`() {
        val create = m("VISIT_CREATE", """{"visit":{"geoEntityId":"louvre","precision":"EXACT_DAY","startsOn":"2026-05-01"}}""")
        val after = LocalFootprintProjection.project(base, listOf(create))
        assertEquals(setOf("fr"), after.footprint.countedCountries)
        assertTrue("louvre" in after.footprint.places)
        assertEquals(RarityTier.COMMON.entityTp + RarityTier.RARE.entityTp, after.tp.total)
        assertEquals(1, after.appliedPending)

        val delete = m("ACTIVITY_SOFT_DELETE", """{"activitySoftDelete":{"activityId":"${create.clientMutationId}"}}""")
        val gone = LocalFootprintProjection.project(base, listOf(create, delete))
        assertTrue(gone.footprint.countedCountries.isEmpty())
        assertEquals(0, gone.tp.total)
    }

    @Test
    fun `conflicted stream is held back and never projected`() {
        val conflicted = m("VISIT_CREATE", """{"visit":{"geoEntityId":"louvre","precision":"EXACT_DAY"}}""", MutationState.CONFLICT)
        val result = LocalFootprintProjection.project(base, listOf(conflicted))
        assertTrue(result.footprint.countedCountries.isEmpty())
        assertEquals(1, result.heldBack)
    }

    @Test
    fun `transit trip stops are not counted and stop dates are kept`() {
        val trip = m("TRIP_HISTORICAL_UPSERT", """{"tripHistoricalUpsert":{"startsOn":"2026-05-01","cityStops":[{"geoEntityId":"paris","transit":true}]}}""")
        assertTrue(LocalFootprintProjection.project(base, listOf(trip)).footprint.countedCountries.isEmpty())
        val counted = m("TRIP_HISTORICAL_UPSERT", """{"tripHistoricalUpsert":{"startsOn":"2026-05-01","cityStops":[{"geoEntityId":"paris"}]}}""")
        val r = LocalFootprintProjection.project(base, listOf(counted))
        assertEquals(LocalDate.parse("2026-05-01"), r.footprint.cities.getValue("paris").first().occurredOn)
    }

    @Test
    fun `date-only resolution drops times but keeps dates and never invents noon`() {
        val trip = m(
            "TRIP_HISTORICAL_UPSERT",
            """{"tripHistoricalUpsert":{"startsOn":"2026-05-01","endsOn":"2026-05-02","startTime":"09:00","endTime":"18:00","timeZoneId":"Europe/Paris"}}""",
            MutationState.CONFLICT
        )
        assertEquals(listOf(ConflictChoice.EDIT_TIMES, ConflictChoice.SAVE_DATE_ONLY, ConflictChoice.DISCARD), ConflictResolution.choices(trip))
        val dateOnly = assertNotNull(ConflictResolution.dateOnlyPayload(trip))
        assertTrue("2026-05-01" in dateOnly && "09:00" !in dateOnly && "Europe/Paris" !in dateOnly && "12:00" !in dateOnly)

        val flight = m(
            "FLIGHT_MANUAL_CREATE",
            """{"manualFlight":{"flightNumber":"","originIata":"WAW","destinationIata":"CDG","departure":{"localDateTime":"2026-05-01T09:00"},"arrival":{"localDateTime":"2026-05-01T11:10"},"status":"COMPLETED"}}""",
            MutationState.CONFLICT
        )
        val flightDateOnly = assertNotNull(ConflictResolution.dateOnlyPayload(flight))
        assertTrue("DATE_ONLY" in flightDateOnly && "T09:00" !in flightDateOnly && "\"flightNumber\"" !in flightDateOnly.replace("\"flightNumber\":null", ""))
        val planned = flight.copy(payloadJson = flight.payloadJson.replace("COMPLETED", "PLANNED"))
        assertNull(ConflictResolution.dateOnlyPayload(planned), "a planned flight cannot be date-only")
        assertEquals(emptyList(), ConflictResolution.choices(trip.copy(state = MutationState.PENDING)))
        assertEquals(listOf(ConflictChoice.DISCARD), ConflictResolution.choices(m("COLLECTION_MEMBER_TOGGLE", "{}", MutationState.CONFLICT)))
    }

    @Test
    fun `deleting a trip activity drops its stops and coarse visit dates are not invented`() {
        val tripBase = base.copy(trips = listOf(LocalTrip("trip", "act", listOf(io.tripventory.shared.domain.footprint.TripStopFact("s", "paris")))))
        assertEquals(setOf("fr"), LocalFootprintProjection.project(tripBase, emptyList()).footprint.countedCountries)
        val delete = m("ACTIVITY_SOFT_DELETE", """{"activitySoftDelete":{"activityId":"act"}}""")
        assertTrue(LocalFootprintProjection.project(tripBase, listOf(delete)).footprint.countedCountries.isEmpty())

        val year = m("VISIT_CREATE", """{"visit":{"geoEntityId":"louvre","precision":"YEAR","startsOn":"2025-01-01"}}""")
        assertNull(LocalFootprintProjection.project(base, listOf(year)).footprint.places.getValue("louvre").first().occurredOn)
    }
}
