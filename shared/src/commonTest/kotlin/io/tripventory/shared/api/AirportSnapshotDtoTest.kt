package io.tripventory.shared.api

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AirportSnapshotDtoTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun `snapshot decodes optional fields as null and ignores unknown keys`() {
        val dto = json.decodeFromString<AirportSnapshotDto>(
            """{"version":"0123456789abcdef","futureField":1,"airports":[
               {"geoEntityId":"30000000-0000-4000-8000-000000000001","iataCode":"KRK","name":"Kraków John Paul II International Airport",
                "lifecycleStatus":"ACTIVE"},
               {"geoEntityId":"30000000-0000-4000-8000-000000000002","iataCode":"FRA","icaoCode":"EDDF","name":"Frankfurt Airport",
                "cityName":"Frankfurt","countryName":"Germany","latitude":50.0379,"longitude":8.5622,"timeZoneId":"Europe/Berlin",
                "lifecycleStatus":"ACTIVE"}]}"""
        )

        assertEquals("0123456789abcdef", dto.version)
        assertEquals(listOf("KRK", "FRA"), dto.airports.map { it.iataCode })
        assertNull(dto.airports[0].timeZoneId)
        assertNull(dto.airports[0].latitude)
        assertEquals("Europe/Berlin", dto.airports[1].timeZoneId)
        assertEquals(8.5622, dto.airports[1].longitude)
    }
}
