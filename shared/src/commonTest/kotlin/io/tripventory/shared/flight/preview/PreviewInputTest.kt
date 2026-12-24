package io.tripventory.shared.flight.preview

import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.explore.GeoPoint
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class PreviewInputTest {
    private val krakow = GeoPoint(50.0777, 19.7848)
    private val frankfurt = GeoPoint(50.0379, 8.5622)

    @Test
    fun `online and offline builders give equal geometry for one flight`() {
        val online = readyInput(journey())
        val offline = readyInput(
            PreviewInput.from(
                activity(),
                origin = krakow,
                destination = frankfurt,
            ),
        )

        assertEquals(online.geometry, offline.geometry)
        assertEquals(PreviewPathKind.GREAT_CIRCLE, online.pathKind)
        assertEquals(PreviewPathKind.GREAT_CIRCLE, offline.pathKind)
    }

    @Test
    fun `online builder prefers revised times over scheduled times`() {
        val input = readyInput(
            journey(
                scheduledDepartureUtc = "2026-12-24T07:00:00Z",
                scheduledArrivalUtc = "2026-12-24T09:00:00Z",
                revisedDepartureUtc = "2026-12-24T08:30:00Z",
                revisedArrivalUtc = "2026-12-24T10:40:00Z",
            ),
        )

        assertEquals(
            PreviewUtcBounds(Instant.parse("2026-12-24T08:30:00Z"), Instant.parse("2026-12-24T10:40:00Z")),
            input.utcBounds,
        )
    }

    @Test
    fun `offline builder uses scheduled instants when a full clock is known`() {
        val input = readyInput(
            PreviewInput.from(activity(), origin = krakow, destination = frankfurt),
        )

        assertEquals(
            PreviewUtcBounds(Instant.parse("2026-12-24T07:00:00Z"), Instant.parse("2026-12-24T09:00:00Z")),
            input.utcBounds,
        )
    }

    @Test
    fun `date month and year flights stay ready without an invented clock`() {
        for (precision in listOf("DATE_ONLY", "MONTH", "YEAR")) {
            val input = readyInput(
                PreviewInput.from(
                    dateOnlyFlight(timePrecision = precision),
                    origin = krakow,
                    destination = frankfurt,
                ),
            )

            assertNull(input.utcBounds)
        }
    }

    @Test
    fun `reversed times remain ready without a clock`() {
        val online = readyInput(
            journey(
                scheduledDepartureUtc = "2026-12-24T09:00:00Z",
                scheduledArrivalUtc = "2026-12-24T07:00:00Z",
            ),
        )
        val offline = readyInput(
            PreviewInput.from(
                activity(
                    scheduledDeparture = time("2026-12-24T09:00:00Z"),
                    scheduledArrival = time("2026-12-24T07:00:00Z"),
                ),
                origin = krakow,
                destination = frankfurt,
            ),
        )

        assertNull(online.utcBounds)
        assertNull(offline.utcBounds)
    }

    @Test
    fun `malformed times remain ready without a clock`() {
        val online = readyInput(
            journey(
                scheduledDepartureUtc = "not-an-instant",
                scheduledArrivalUtc = "2026-12-24T09:00:00Z",
            ),
        )
        val offline = readyInput(
            PreviewInput.from(
                activity(scheduledDeparture = time("not-an-instant")),
                origin = krakow,
                destination = frankfurt,
            ),
        )

        assertNull(online.utcBounds)
        assertNull(offline.utcBounds)
    }

    @Test
    fun `bad revised times never fall back to scheduled times`() {
        val reversed = readyInput(
            journey(
                scheduledDepartureUtc = "2026-12-24T07:00:00Z",
                scheduledArrivalUtc = "2026-12-24T09:00:00Z",
                revisedDepartureUtc = "2026-12-24T10:00:00Z",
                revisedArrivalUtc = "2026-12-24T08:00:00Z",
            ),
        )
        val malformed = readyInput(
            journey(
                scheduledDepartureUtc = "2026-12-24T07:00:00Z",
                scheduledArrivalUtc = "2026-12-24T09:00:00Z",
                revisedDepartureUtc = "not-an-instant",
                revisedArrivalUtc = "2026-12-24T10:00:00Z",
            ),
        )

        assertNull(reversed.utcBounds)
        assertNull(malformed.utcBounds)
    }

    @Test
    fun `missing destination is reported without coordinates or geometry`() {
        assertEquals(
            PreviewInputResult.MissingEndpoint,
            PreviewInput.from(journey(destination = null)),
        )
        assertEquals(
            PreviewInputResult.MissingEndpoint,
            PreviewInput.from(activity(), origin = krakow, destination = null),
        )
    }

    @Test
    fun `same airport is rejected`() {
        assertEquals(
            PreviewInputResult.SameAirport,
            PreviewInput.from(
                journey(
                    origin = airport("KRK", krakow),
                    destination = airport("KRK", krakow),
                ),
            ),
        )
        assertEquals(
            PreviewInputResult.SameAirport,
            PreviewInput.from(activity(destinationIata = "KRK"), origin = krakow, destination = frankfurt),
        )
    }

    @Test
    fun `coincident geometry with different airport codes is invalid in all builders`() {
        assertEquals(PreviewInputResult.InvalidCoordinates,
            PreviewInput.from(journey(destination = airport("FRA", krakow))))
        assertEquals(PreviewInputResult.InvalidCoordinates,
            PreviewInput.from(activity(), origin = krakow, destination = krakow))
        assertEquals(PreviewInputResult.InvalidCoordinates,
            PreviewInput.from(dateOnlyFlight(), origin = krakow, destination = krakow))
        assertEquals(PreviewInputResult.SameAirport,
            PreviewInput.from(dateOnlyFlight(destinationIata = "KRK"), origin = krakow, destination = frankfurt))
        assertEquals(PreviewInputResult.InvalidCoordinates,
            PreviewInput.from(activity(), origin = GeoPoint(15.0, -180.0), destination = GeoPoint(15.0, 180.0)))
        assertEquals(PreviewInputResult.InvalidCoordinates,
            PreviewInput.from(activity(), origin = GeoPoint(90.0, 40.0), destination = GeoPoint(90.0, 120.0)))
    }

    @Test
    fun `cancelled flights are rejected`() {
        assertEquals(PreviewInputResult.Cancelled, PreviewInput.from(journey(status = "CANCELLED")))
        assertEquals(
            PreviewInputResult.Cancelled,
            PreviewInput.from(activity(status = "CANCELLED"), origin = krakow, destination = frankfurt),
        )
    }

    @Test
    fun `NaN coordinates are rejected`() {
        assertEquals(
            PreviewInputResult.InvalidCoordinates,
            PreviewInput.from(journey(destination = airport("FRA", GeoPoint(Double.NaN, 8.5622)))),
        )
        assertEquals(
            PreviewInputResult.InvalidCoordinates,
            PreviewInput.from(activity(), origin = krakow, destination = GeoPoint(50.0379, Double.NaN)),
        )
    }

    private fun readyInput(journey: FlightJourneyDto): PreviewInput = readyInput(PreviewInput.from(journey))

    private fun readyInput(result: PreviewInputResult): PreviewInput = assertIs<PreviewInputResult.Ready>(result).input

    private fun journey(
        status: String = "PLANNED",
        origin: FlightJourneyAirportDto? = airport("KRK", krakow),
        destination: FlightJourneyAirportDto? = airport("FRA", frankfurt),
        scheduledDepartureUtc: String? = "2026-12-24T07:00:00Z",
        scheduledArrivalUtc: String? = "2026-12-24T09:00:00Z",
        revisedDepartureUtc: String? = null,
        revisedArrivalUtc: String? = null,
    ): FlightJourneyDto = FlightJourneyDto(
        flightId = "flight-1",
        status = status,
        positionSource = "NONE",
        phase = "PLANNED",
        origin = origin,
        destination = destination,
        scheduledDepartureUtc = scheduledDepartureUtc,
        scheduledArrivalUtc = scheduledArrivalUtc,
        revisedDepartureUtc = revisedDepartureUtc,
        revisedArrivalUtc = revisedArrivalUtc,
        progress = FlightJourneyProgressDto(distanceBasis = "NONE"),
        evaluatedAtUtc = "2026-12-24T06:00:00Z",
    )

    private fun airport(iataCode: String, point: GeoPoint): FlightJourneyAirportDto =
        FlightJourneyAirportDto(
            iataCode = iataCode,
            name = "Airport $iataCode",
            latitude = point.lat,
            longitude = point.lon,
        )

    private fun activity(
        status: String = "PLANNED",
        destinationIata: String = "FRA",
        scheduledDeparture: FlightTimeDto = time("2026-12-24T07:00:00Z"),
        scheduledArrival: FlightTimeDto = time("2026-12-24T09:00:00Z"),
    ): FlightActivityDto {
        val flight = FlightCandidateDto(
            providerCode = "DEMO_FIXTURE",
            candidateId = "demo:TV1201:2026-12-24",
            flightNumber = "TV1201",
            marketingCarrierCode = "TV",
            operatingCarrierCode = "TV",
            originIata = "KRK",
            destinationIata = destinationIata,
            scheduledDeparture = scheduledDeparture,
            scheduledArrival = scheduledArrival,
            aircraftTypeCode = null,
            dataQualityLabel = "DEMO",
        )
        return FlightActivityDto(
            id = "flight-1",
            status = status,
            flight = flight,
            createdAt = "2026-12-01T00:00:00Z",
        )
    }

    private fun dateOnlyFlight(
        timePrecision: String = "DATE_ONLY",
        originIata: String = "KRK",
        destinationIata: String = "FRA",
    ): DateOnlyFlightDto = DateOnlyFlightDto(
        id = "flight-1",
        status = "COMPLETED",
        timePrecision = timePrecision,
        originIata = originIata,
        destinationIata = destinationIata,
        departureDate = if (timePrecision == "DATE_ONLY") "2026-12-24" else null,
    )

    private fun time(instantUtc: String): FlightTimeDto =
        FlightTimeDto(
            localDateTime = "2026-12-24T08:00:00",
            timeZoneId = "Europe/Warsaw",
            utcOffset = "+01:00",
            instantUtc = instantUtc,
        )
}
