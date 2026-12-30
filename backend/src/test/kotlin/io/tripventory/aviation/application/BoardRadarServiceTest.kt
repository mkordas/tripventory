package io.tripventory.aviation.application

import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.api.BoardRadarDto
import org.springframework.beans.factory.support.StaticListableBeanFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BoardRadarServiceTest {
    private val catalog = AirportCatalogService(object : AirportCatalog {
        override fun findByIataCode(iataCode: String) = Airport(
            UUID.randomUUID(), iataCode, null, iataCode, null, null, 50.0, 20.0, if (iataCode == "OLD") "CLOSED" else "ACTIVE",
            if (iataCode == "NRT") "Asia/Tokyo" else "Europe/Warsaw"
        )
        override fun search(query: String, limit: Int, languageTag: String) = emptyList<Airport>()
    })

    @Test
    fun `arrival lookup uses local date at origin and resolves the diverted destination`() {
        val departure = Instant.now().atZone(ZoneOffset.UTC).minusDays(1).withHour(22).toInstant()
        val beans = StaticListableBeanFactory()
        var calls = 0
        beans.addBean("radar", BoardRadarProvider { key, date ->
            calls++
            assertEquals(departure.atZone(ZoneId.of("Asia/Tokyo")).toLocalDate(), date)
            assertEquals(departure.atZone(ZoneOffset.UTC).toLocalDate(), key.departureDateUtc)
            assertEquals("NRT", key.originIata)
            assertEquals("WAW", key.destinationIata)
            BoardRadarDto(diversion = "KRK", status = "DIVERTED", automaticRefresh = true, sourceCode = "Sample provider")
        })
        val service = BoardRadarService(catalog, beans.getBeanProvider(BoardRadarProvider::class.java))
        val response = service.lookup("NRT", "WAW", "LO9002", departure.toString())
        assertEquals("KRK", response.actualDestination?.iataCode)
        assertEquals("WAW", response.destination?.iataCode)
        assertEquals(true, response.automaticRefresh)
        assertEquals("Sample provider", response.sourceCode)
        for (invalid in listOf(null, "not-a-date", "2000-01-01T22:00Z", "2100-01-01T22:00Z")) {
            val fallback = service.lookup("NRT", "WAW", "LO9002", invalid)
            assertEquals("NRT", fallback.origin?.iataCode)
            assertNull(fallback.refreshedAt)
            assertNull(fallback.sourceCode)
        }
        // A stale client requesting automatic refresh cannot bypass the server provider setting.
        assertNull(service.lookup("NRT", "WAW", "LO9002", departure.toString(), automatic = true).refreshedAt)
        assertNull(service.lookup("OLD", "WAW", "LO9002", departure.toString()).refreshedAt)
        val demo = service.lookup("NRT", "WAW", "LO9002", departure.toString(), includeLiveData = false)
        assertEquals("NRT", demo.origin?.iataCode)
        assertEquals("WAW", demo.destination?.iataCode)
        assertNull(demo.sourceCode)
        assertNull(demo.actualDestination)
        assertEquals(1, calls)
    }

    @Test
    fun `explicit diversion with no canonical actual airport never invents destination`() {
        val beans = StaticListableBeanFactory()
        beans.addBean("radar", BoardRadarProvider { _, _ -> BoardRadarDto(status = "DIVERTED", diversion = "???") })
        val service = BoardRadarService(catalog, beans.getBeanProvider(BoardRadarProvider::class.java))
        val result = service.lookup("NRT", "WAW", "LO9002", Instant.now().toString())
        assertEquals("DIVERTED", result.status)
        assertNull(result.diversion)
        assertNull(result.actualDestination)
    }
}
