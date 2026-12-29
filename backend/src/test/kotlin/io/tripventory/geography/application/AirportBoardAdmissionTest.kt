package io.tripventory.geography.application

import io.tripventory.geography.api.AirportFlightBoardResponse
import io.tripventory.geography.api.AirportRunwayResponse
import io.tripventory.geography.domain.Airport
import org.mockito.Mockito.mock
import org.springframework.beans.factory.support.StaticListableBeanFactory
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirportBoardAdmissionTest {
    @Test
    fun `profile and unrelated airport identity never invoke paid provider before explicit board`() {
        val krk = Airport(UUID.randomUUID(), "KRK", "EPKK", "Krakow", null, null, 50.0, 20.0, "ACTIVE", "Europe/Warsaw")
        val closed = Airport(UUID.randomUUID(), "OLD", "EOLD", "Closed", null, null, 50.0, 20.0, "CLOSED", "Europe/Warsaw")
        val catalog = AirportCatalogService(object : AirportCatalog {
            override fun findByIataCode(iataCode: String) = listOf(krk, closed).singleOrNull { it.iataCode == iataCode }
            override fun search(query: String, limit: Int, languageTag: String) = emptyList<Airport>()
            override fun findByIdentifier(identifier: String, languageTag: String) = findByIataCode(identifier)
        })
        var calls = 0
        val beans = StaticListableBeanFactory()
        beans.addBean("board", object : AirportFlightBoardProvider {
            override fun load(airport: Airport): AirportFlightBoardResponse {
                calls++
                assertEquals(krk.geoEntityId, airport.geoEntityId)
                return AirportFlightBoardResponse("Fixture", Instant.EPOCH, emptyList(), emptyList(), null)
            }
        })
        val service = AirportIntelligenceService(catalog, object : AirportRunwayReader {
            override fun forAirport(airportId: UUID) = emptyList<AirportRunwayResponse>()
        }, mock(AirportWeatherService::class.java), beans.getBeanProvider(AirportFlightBoardProvider::class.java))
        repeat(3) {
            val profile = service.profile("KRK", "en")
            assertTrue(profile.flightBoardAvailable)
            assertNull(profile.flightBoard)
        }
        val demoProfile = service.profile("KRK", "en", includeLiveData = false)
        assertNull(demoProfile.weather)
        assertNull(demoProfile.flightBoard)
        assertEquals(false, demoProfile.flightBoardAvailable)
        assertNull(service.board("KRK", krk.geoEntityId, "en", includeLiveData = false))
        assertNull(service.board("KRK", UUID.randomUUID(), "en"))
        assertNull(service.board("OLD", closed.geoEntityId, "en"))
        assertEquals(0, calls)
        assertNotNull(service.board("KRK", krk.geoEntityId, "en"))
        assertEquals(1, calls)
    }
}
