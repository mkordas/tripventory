package io.tripventory.shared.api

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TravelAnalyticsDecodingTest {
    /** The server omits null properties, so a lifetime read carries no period days, records start or comparison. */
    @Test
    fun `a lifetime response without its null properties still decodes`() {
        val body = """{"period":{"kind":"LIFETIME"},"kinds":[],"continents":{"inPeriod":0,"new":0},
            "flights":{"count":1,"dateOnly":0,"monthOnly":0,"yearOnly":0,"possible":0,"distanceKm":0,
            "distanceCoverage":{"state":"COMPLETE","missingCount":0},"minutesInAir":0,
            "minutesCoverage":{"state":"COMPLETE","missingCount":0},"possibleDuplicates":0},"byYear":[]}"""

        val decoded = Json.decodeFromString<TravelAnalyticsDto>(body)

        assertEquals(1, decoded.flights.count)
        assertNull(decoded.period.from)
        assertNull(decoded.recordsStart)
        assertNull(decoded.comparison)
    }

    @Test
    fun `the last items page decodes without a cursor`() {
        assertNull(Json.decodeFromString<TravelAnalyticsItemsDto>("""{"items":[]}""").nextCursor)
    }
}
