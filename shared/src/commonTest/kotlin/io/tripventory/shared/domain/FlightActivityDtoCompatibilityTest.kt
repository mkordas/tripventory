package io.tripventory.shared.domain

import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightFieldProvenanceDto
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FlightActivityDtoCompatibilityTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private val flight = """
        "flight":{"providerCode":"DEMO_FIXTURE","candidateId":"demo:TV1001:2027-06-15","flightNumber":"TV1001",
        "marketingCarrierCode":"TV","operatingCarrierCode":"TV","originIata":"WAW","destinationIata":"FRA",
        "scheduledDeparture":{"localDateTime":"2027-06-15T06:30:00","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00","instantUtc":"2027-06-15T04:30:00Z"},
        "scheduledArrival":{"localDateTime":"2027-06-15T08:05:00","timeZoneId":"Europe/Berlin","utcOffset":"+02:00","instantUtc":"2027-06-15T06:05:00Z"},
        "aircraftTypeCode":null,"dataQualityLabel":"DEMO"}
    """.trimIndent()

    @Test
    fun `payload without provenance fields still decodes with empty provenance`() {
        val dto = json.decodeFromString<FlightActivityDto>(
            """{"id":"f1","status":"PLANNED",$flight,"createdAt":"2027-01-01T00:00:00Z","rowVersion":3}"""
        )

        assertEquals(FlightFieldProvenanceDto(), dto.provenance)
        assertNull(dto.manualCorrectionAt)
        assertEquals(3, dto.rowVersion)
    }

    @Test
    fun `provenance and manual correction timestamp round trip`() {
        val dto = json.decodeFromString<FlightActivityDto>(
            """{"id":"f1","status":"COMPLETED",$flight,"createdAt":"2027-01-01T00:00:00Z","rowVersion":1,
               "provenance":{"actualDeparture":"MANUAL_USER","aircraftRegistration":"PROVIDER"},
               "manualCorrectionAt":"2027-06-16T10:00:00Z"}"""
        )

        assertEquals("MANUAL_USER", dto.provenance.actualDeparture)
        assertEquals("PROVIDER", dto.provenance.aircraftRegistration)
        assertNull(dto.provenance.actualArrival)
        assertEquals("2027-06-16T10:00:00Z", dto.manualCorrectionAt)
    }
}
