package io.tripventory.geography

import io.tripventory.geography.domain.Airport
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AirportTest {
    @Test
    fun `historical airport may have no current IATA code`() {
        val airport = Airport(
            geoEntityId = UUID.randomUUID(),
            iataCode = null,
            icaoCode = null,
            name = "Historic Airfield",
            cityName = null,
            countryName = null,
            latitude = null,
            longitude = null,
            lifecycleStatus = "HISTORICAL"
        )

        assertEquals("HISTORICAL", airport.lifecycleStatus)
        assertEquals(null, airport.iataCode)
    }

    @Test
    fun `malformed current IATA codes are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            Airport(
                geoEntityId = UUID.randomUUID(),
                iataCode = "KR",
                icaoCode = null,
                name = "Invalid Airport",
                cityName = null,
                countryName = null,
                latitude = null,
                longitude = null,
                lifecycleStatus = "ACTIVE"
            )
        }
    }

    @Test
    fun `airport coordinates must remain within geographic bounds`() {
        assertFailsWith<IllegalArgumentException> {
            Airport(
                geoEntityId = UUID.randomUUID(),
                iataCode = "KRK",
                icaoCode = "EPKK",
                name = "Kraków Airport",
                cityName = "Kraków",
                countryName = "Poland",
                latitude = 91.0,
                longitude = 19.0,
                lifecycleStatus = "ACTIVE"
            )
        }
    }
}
