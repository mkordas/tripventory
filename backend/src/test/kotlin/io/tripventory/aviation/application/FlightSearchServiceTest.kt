package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.NotFoundException
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.domain.Airport
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FlightSearchServiceTest {
    private val airportCatalog = AirportCatalogService(object : AirportCatalog {
        private val airports = listOf(airport("KRK"), airport("FRA"), airport("CDG")).associateBy { it.iataCode }
        override fun findByIataCode(iataCode: String): Airport? = airports[iataCode]
        override fun search(query: String, limit: Int, languageTag: String): List<Airport> = airports.values.take(limit)
    })

    @Test
    fun `search filters wrong route and date then sorts valid results by departure instant`() {
        val late = candidate("late", "TV2", "KRK", "FRA", "2027-06-15T10:00:00", "2027-06-15T11:35:00")
        val early = candidate("early", "TV1", "KRK", "FRA", "2027-06-15T06:30:00", "2027-06-15T08:05:00")
        val wrongRoute = candidate("other-route", "TV3", "FRA", "CDG", "2027-06-15T07:00:00", "2027-06-15T08:00:00")
        val wrongDate = candidate("other-date", "TV4", "KRK", "FRA", "2027-06-16T07:00:00", "2027-06-16T08:35:00")
        val service = FlightSearchService(airportCatalog, listOf(FakeProvider("TEST", listOf(late, wrongRoute, wrongDate, early))))

        val result = service.search(FlightSearchCriteria("KRK", "FRA", LocalDate.parse("2027-06-15")))

        assertEquals(listOf("early", "late"), result.map { it.candidateId })
    }

    @Test
    fun `duplicate provider candidate identity is returned once`() {
        val candidate = candidate("same", "TV1", "KRK", "FRA", "2027-06-15T06:30:00", "2027-06-15T08:05:00")
        val service = FlightSearchService(
            airportCatalog,
            listOf(FakeProvider("TEST", listOf(candidate)), FakeProvider("TEST", listOf(candidate)))
        )

        val result = service.search(FlightSearchCriteria("KRK", "FRA", LocalDate.parse("2027-06-15")))

        assertEquals(1, result.size)
    }

    @Test
    fun `unsupported historical date range is rejected by the shared contract`() {
        assertFailsWith<IllegalArgumentException> {
            FlightSearchCriteria("KRK", "FRA", LocalDate.parse("1800-01-01"))
        }
        assertFailsWith<IllegalArgumentException> {
            FlightSearchCriteria("KRK", "FRA", LocalDate.parse("2201-01-01"))
        }
    }

    @Test
    fun `search fails closed when no flight provider is configured`() {
        val service = FlightSearchService(airportCatalog, emptyList())

        assertFailsWith<ServiceUnavailableException> {
            service.search(FlightSearchCriteria("KRK", "FRA", LocalDate.parse("2027-06-15")))
        }
    }

    @Test
    fun `unknown airport is rejected before consulting providers`() {
        val provider = RecordingProvider()
        val service = FlightSearchService(airportCatalog, listOf(provider))

        assertFailsWith<NotFoundException> {
            service.search(FlightSearchCriteria("ZZZ", "FRA", LocalDate.parse("2027-06-15")))
        }
        assertTrue(!provider.searched)
    }

    @Test
    fun `flight number search normalises the number, keeps only the requested local date and fails closed without a provider`() {
        val onDate = candidate("a", "TV1001", "KRK", "FRA", "2027-06-15T06:30:00", "2027-06-15T08:05:00")
        val otherDay = candidate("b", "TV1001", "KRK", "FRA", "2027-06-16T06:30:00", "2027-06-16T08:05:00")
        val seen = mutableListOf<String>()
        val provider = object : FlightSearchProvider {
            override val providerCode = "TEST"
            override fun search(criteria: FlightSearchCriteria) = emptyList<FlightCandidate>()
            override fun resolve(candidateId: String): FlightCandidate? = null
            override fun searchByNumber(flightNumber: String, date: LocalDate): List<FlightCandidate> {
                seen += flightNumber
                return listOf(otherDay, onDate)
            }
        }
        val result = FlightSearchService(airportCatalog, listOf(provider)).searchByNumber(" tv 1001 ", LocalDate.parse("2027-06-15"))

        assertEquals(listOf("TV1001"), seen)
        assertEquals(listOf("a"), result.map { it.candidateId })
        assertFailsWith<IllegalArgumentException> { FlightSearchService(airportCatalog, listOf(provider)).searchByNumber("KRK", LocalDate.parse("2027-06-15")) }
        assertFailsWith<ServiceUnavailableException> { FlightSearchService(airportCatalog, emptyList()).searchByNumber("TV1001", LocalDate.parse("2027-06-15")) }
    }

    private fun airport(code: String) = Airport(
        geoEntityId = UUID.nameUUIDFromBytes(code.encodeToByteArray()),
        iataCode = code,
        icaoCode = null,
        name = "$code Airport",
        cityName = null,
        countryName = null,
        latitude = null,
        longitude = null,
        lifecycleStatus = "ACTIVE"
    )

    private fun candidate(
        id: String,
        number: String,
        origin: String,
        destination: String,
        departure: String,
        arrival: String
    ) = FlightCandidate(
        providerCode = "TEST",
        candidateId = id,
        flightNumber = number,
        marketingCarrierCode = "TT",
        operatingCarrierCode = "TT",
        originIata = origin,
        destinationIata = destination,
        scheduledDeparture = FlightTime.resolve(LocalDateTime.parse(departure), ZoneId.of("Europe/Warsaw")),
        scheduledArrival = FlightTime.resolve(LocalDateTime.parse(arrival), ZoneId.of("Europe/Berlin")),
        aircraftTypeCode = null,
        dataQualityLabel = "TEST_FIXTURE"
    )

    private class FakeProvider(
        override val providerCode: String,
        private val values: List<FlightCandidate>
    ) : FlightSearchProvider {
        override fun search(criteria: FlightSearchCriteria): List<FlightCandidate> = values
        override fun resolve(candidateId: String): FlightCandidate? = values.firstOrNull { it.candidateId == candidateId }
    }

    private class RecordingProvider : FlightSearchProvider {
        override val providerCode = "NEVER_CALLED"
        var searched = false
        override fun search(criteria: FlightSearchCriteria): List<FlightCandidate> {
            searched = true
            return emptyList()
        }
        override fun resolve(candidateId: String): FlightCandidate? = null
    }
}
