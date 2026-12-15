package io.tripventory.roadtrips.application

import io.tripventory.common.regionalFlagEmoji
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class RoadTripRulesTest {
    @Test
    fun `historical trip accepts ordered city IDs and date range`() {
        assertDoesNotThrow {
            RoadTripRules.validateHistorical(
                "Patagonia road trip", LocalDate.parse("2026-01-02"), LocalDate.parse("2026-01-10"),
                listOf(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()), null
            )
        }
    }

    @Test
    fun `a trip may know only its start date or only its end date`() {
        assertDoesNotThrow { RoadTripRules.validateHistorical(null, LocalDate.parse("2026-01-02"), null, listOf(UUID.randomUUID()), null) }
        assertDoesNotThrow { RoadTripRules.validateHistorical(null, null, LocalDate.parse("2026-01-02"), listOf(UUID.randomUUID()), null) }
    }

    @Test
    fun `historical trip requires at least one city and valid date order`() {
        assertThrows(IllegalArgumentException::class.java) {
            RoadTripRules.validateHistorical("Empty", LocalDate.parse("2026-01-10"), LocalDate.parse("2026-01-01"), listOf(UUID.randomUUID()), null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RoadTripRules.validateHistorical("Empty", LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-10"), emptyList(), null)
        }
    }

    @Test
    fun `historical city leg distance accepts optional actual km and rejects invalid values`() {
        assertDoesNotThrow { RoadTripRules.validateLegDistance(null) }
        assertDoesNotThrow { RoadTripRules.validateLegDistance(0.0) }
        assertDoesNotThrow { RoadTripRules.validateLegDistance(1234.5) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.validateLegDistance(-1.0) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.validateLegDistance(Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.validateLegDistance(Double.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.validateLegDistance(100000.01) }
    }

    @Test
    fun `GPS point batches require ordered unique samples and valid coordinates`() {
        val first = point(0, Instant.parse("2026-01-01T10:00:00Z"))
        val second = point(1, Instant.parse("2026-01-01T10:00:05Z"))
        assertDoesNotThrow { RoadTripRules.validateTrackBatch(listOf(first, second)) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.validateTrackBatch(listOf(second, first)) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.validateTrackBatch(listOf(first, first.copy(sequenceNo = 0))) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.validateTrackBatch(listOf(first.copy(latitude = 91.0))) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.validateTrackBatch(listOf(first.copy(accuracyMeters = Double.NaN))) }
    }

    @Test
    fun `GPS append must be monotonic but exact retries can be handled by the service`() {
        val previousAt = Instant.parse("2026-01-01T10:00:05Z")
        assertDoesNotThrow { RoadTripRules.requireMonotonicAppend(4, previousAt, point(5, previousAt.plusSeconds(5))) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.requireMonotonicAppend(4, previousAt, point(4, previousAt.plusSeconds(5))) }
        assertThrows(IllegalArgumentException::class.java) { RoadTripRules.requireMonotonicAppend(4, previousAt, point(5, previousAt.minusSeconds(1))) }
    }

    private fun point(sequence: Long, at: Instant) = TrackPointInput(
        UUID.nameUUIDFromBytes("sample-$sequence".toByteArray()), sequence, at,
        latitude = 49.0 + sequence / 1000.0, longitude = 19.0 + sequence / 1000.0,
        accuracyMeters = 8.0, speedMetersPerSecond = 12.0, headingDegrees = 180.0
    )

    @Test
    fun `country codes become flag emoji and anything else is ignored`() {
        assertEquals("\uD83C\uDDEB\uD83C\uDDF7", regionalFlagEmoji("fr"))
        assertEquals("\uD83C\uDDE9\uD83C\uDDEA", regionalFlagEmoji(" DE "))
        assertEquals(null, regionalFlagEmoji("FRA"))
        assertEquals(null, regionalFlagEmoji("1A"))
        assertEquals(null, regionalFlagEmoji(null))
    }

    @Test
    fun `a territory without an iso code gets an asset flag token`() {
        assertEquals("\uD83C\uDDEB\uD83C\uDDF7", flagToken("FR"))
        assertEquals("asset:TRANSNISTRIA", flagToken("TRANSNISTRIA"))
        assertEquals(null, flagToken(null))
        assertEquals(null, flagToken(" "))
    }
}
