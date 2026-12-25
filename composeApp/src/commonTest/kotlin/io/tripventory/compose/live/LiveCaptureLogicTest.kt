package io.tripventory.compose.live

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.KtorFlightApi
import io.tripventory.compose.KtorTravelDataApi
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAviation
import io.tripventory.shared.api.CircleConsentDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.FlightLiveStateRequestDto
import io.tripventory.shared.api.FlightLiveStateResponseDto
import io.tripventory.shared.api.LiveMomentOutcomeDto
import io.tripventory.shared.api.HereNowRequestDto
import io.tripventory.shared.api.SharingCircleDto
import io.tripventory.shared.api.SharingCirclesResponseDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.livemoments.LiveFlightState
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class LiveCaptureLogicTest {
    @Test
    fun `all seven locales translate the three live actions and undo copy`() {
        val required = listOf(
            UiTextLiveCapture.HERE_NOW,
            UiTextLiveCapture.SETUP_SHARING,
            UiTextLiveCapture.FLIGHT_DEPARTED,
            UiTextLiveCapture.FLIGHT_LANDED,
            UiTextLiveCapture.FLIGHT_SECTION_TITLE,
            UiTextLiveCapture.UNDO,
            UiTextLiveCapture.UNDONE_PLACE,
            UiTextLiveCapture.UNDONE_FLIGHT,
            UiTextLiveCapture.FLIGHT_CIRCLES,
            UiTextLiveCapture.NO_ACTIVE_RECIPIENTS,
            UiTextLiveCapture.CLOCK_SKEW,
            UiTextLiveCapture.FLIGHT_LANDING_NOT_RECORDED,
            UiTextLiveCapture.MOMENT_SAVED,
            UiTextAviation.FLIGHT_SOURCE_USER_LIVE_LANDED,
        )
        assertEquals(7, UiLanguages.supported.size)
        UiLanguages.supported.forEach { locale ->
            val strings = UiStrings(locale)
            required.forEach { key ->
                val text = strings.text(key)
                assertTrue(text.isNotBlank() && text != key, "Missing ${locale.code} copy for $key")
            }
            val shared = strings.text(UiTextLiveCapture.SHARED_WITH, "Family")
            assertTrue(shared.contains("Family"), "Expected circle name in ${locale.code}: $shared")
        }
        val en = UiStrings(UiLanguages.fromTag("en"))
        assertEquals("I'm here now", en.text(UiTextLiveCapture.HERE_NOW))
        assertEquals("Set up live sharing", en.text(UiTextLiveCapture.SETUP_SHARING))
        assertEquals("Departed", en.text(UiTextLiveCapture.FLIGHT_DEPARTED))
        assertEquals("I've landed", en.text(UiTextLiveCapture.FLIGHT_LANDED))
    }

    @Test
    fun `here-now eligibility matches active attractions and visible cities only`() {
        fun entity(type: String, lifecycle: String = "ACTIVE", visibleCity: Boolean = false) = EntityDetailDto(
            id = "e1",
            entityType = type,
            name = "Sample",
            lifecycleStatus = lifecycle,
            visibleCity = visibleCity,
        )
        assertTrue(isHereNowEligiblePlace(entity("ATTRACTION")))
        assertFalse(isHereNowEligiblePlace(entity("ATTRACTION", lifecycle = "CLOSED")))
        assertTrue(isHereNowEligiblePlace(entity("CITY", visibleCity = true)))
        assertFalse(isHereNowEligiblePlace(entity("CITY", visibleCity = false)))
        assertFalse(isHereNowEligiblePlace(entity("TERRITORIAL_UNIT")))
        assertFalse(isHereNowEligiblePlace(entity("AIRPORT")))
        assertFalse(isHereNowEligiblePlace(entity("TRANSPORT_HUB")))
    }

    @Test
    fun `activePlacesCircles returns only circles with unexpired PLACES consent`() {
        val now = Instant.parse("2026-12-24T12:00:00Z")
        val response = SharingCirclesResponseDto(
            circles = listOf(
                SharingCircleDto(
                    id = "c1",
                    name = "Family",
                    createdAt = "2026-12-01T10:00:00Z",
                    consents = listOf(
                        CircleConsentDto(LiveConsentKind.PLACES, "2026-12-20T10:00:00Z", "2027-01-03T10:00:00Z"),
                    ),
                ),
                SharingCircleDto(
                    id = "c2",
                    name = "Expired",
                    createdAt = "2026-12-01T10:00:00Z",
                    consents = listOf(
                        CircleConsentDto(LiveConsentKind.PLACES, "2026-12-01T10:00:00Z", "2026-12-24T11:59:59Z"),
                    ),
                ),
                SharingCircleDto(
                    id = "c3",
                    name = "Flights Only",
                    createdAt = "2026-12-01T10:00:00Z",
                    consents = listOf(
                        CircleConsentDto(LiveConsentKind.FLIGHTS, "2026-12-20T10:00:00Z", "2027-01-03T10:00:00Z"),
                    ),
                ),
            ),
        )
        assertEquals(listOf("Family"), activePlacesCircles(response, now))
        assertEquals(emptyList(), activePlacesCircles(response, Instant.parse("2027-01-03T10:00:00Z")))
        val futureGrant = response.copy(circles = listOf(response.circles.first().copy(consents = listOf(
            CircleConsentDto(LiveConsentKind.PLACES, "2026-12-24T12:00:01Z", "2027-01-03T10:00:00Z"),
        ))))
        assertEquals(emptyList(), activePlacesCircles(futureGrant, now))
        assertEquals(listOf("Family"), activePlacesCircles(futureGrant, now + 1.seconds))
    }

    @Test
    fun `activeFlightCircles matches FLIGHTS for landed UPCOMING for departed and ignores expired or PLACES`() {
        val now = Instant.parse("2026-12-24T12:00:00Z")
        val response = SharingCirclesResponseDto(
            circles = listOf(
                SharingCircleDto(
                    id = "c1",
                    name = "Family",
                    createdAt = "2026-12-01T10:00:00Z",
                    consents = listOf(
                        CircleConsentDto(LiveConsentKind.FLIGHTS, "2026-12-20T10:00:00Z", "2027-01-03T10:00:00Z"),
                        CircleConsentDto(LiveConsentKind.UPCOMING, "2026-12-20T10:00:00Z", "2027-01-03T10:00:00Z"),
                    ),
                ),
                SharingCircleDto(
                    id = "c2",
                    name = "Upcoming Friends",
                    createdAt = "2026-12-01T10:00:00Z",
                    consents = listOf(
                        CircleConsentDto(LiveConsentKind.UPCOMING, "2026-12-20T10:00:00Z", "2027-01-03T10:00:00Z"),
                    ),
                ),
                SharingCircleDto(
                    id = "c3",
                    name = "Places Only",
                    createdAt = "2026-12-01T10:00:00Z",
                    consents = listOf(
                        CircleConsentDto(LiveConsentKind.PLACES, "2026-12-20T10:00:00Z", "2027-01-03T10:00:00Z"),
                    ),
                ),
                SharingCircleDto(
                    id = "c4",
                    name = "Expired Flights",
                    createdAt = "2026-12-01T10:00:00Z",
                    consents = listOf(
                        CircleConsentDto(LiveConsentKind.FLIGHTS, "2026-12-01T10:00:00Z", "2026-12-24T11:59:59Z"),
                    ),
                ),
            ),
        )
        assertEquals(
            listOf("Family"),
            activeFlightCircles(response, LiveFlightState.LANDED, now),
        )
        assertEquals(
            listOf("Family", "Upcoming Friends"),
            activeFlightCircles(response, LiveFlightState.DEPARTED, now),
        )
        assertEquals(emptyList(), activeFlightCircles(response, LiveFlightState.LANDED,
            Instant.parse("2027-01-03T10:00:00Z")))
    }

    @Test
    fun `uncompleted landing and skew never produce success feedback and empty recipients do not imply sharing`() {
        fun response(status: String, reason: String?) = FlightLiveStateResponseDto(
            flightId = "f1", state = "LANDED", flightStatus = status, rowVersion = 0,
            completedFlight = false, moment = LiveMomentOutcomeDto(kind = "LANDED", status = "SUPPRESSED", suppressionReason = reason),
        )
        assertEquals(UiTextLiveCapture.CLOCK_SKEW, flightLiveFailureKey(LiveFlightState.LANDED, response("PLANNED", "CLOCK_SKEW")))
        assertEquals(UiTextLiveCapture.CLOCK_SKEW, flightLiveFailureKey(LiveFlightState.DEPARTED, response("PLANNED", "CLOCK_SKEW")))
        assertEquals(UiTextLiveCapture.FLIGHT_LANDING_NOT_RECORDED, flightLiveFailureKey(LiveFlightState.LANDED, response("PLANNED", "NO_CONSENT")))
        assertNull(flightLiveFailureKey(LiveFlightState.LANDED, response("COMPLETED", "NO_CONSENT")))
        val strings = UiStrings(UiLanguages.fromTag("en"))
        assertEquals("Moment saved", liveMomentSharedMessage(emptyList(), strings))
        assertEquals("Shared with Family", liveMomentSharedMessage(listOf("Family"), strings))
    }

    @Test
    fun `live device zone retains a real zone and falls back only for invalid input`() {
        val now = Instant.parse("2026-12-24T12:00:00Z")
        assertEquals("Europe/Rome", liveCaptureDeviceZone("Europe/Rome", now))
        for (invalid in listOf(null, "", "  ", "Not/AZone", "Z", "+00:00")) {
            assertEquals("UTC", liveCaptureDeviceZone(invalid, now))
        }
    }

    @Test
    fun `flightLiveWindowActions reflects contract windows including 14-hour long-haul flights`() {
        val dep = Instant.parse("2026-12-24T06:00:00Z")
        val arr = dep + 14.hours
        fun flight(status: String) = SavedFlightOption(
            id = "f1",
            flightNumber = "LO999",
            routeLabel = "WAW -> NRT",
            status = status,
            departureZone = "Europe/Warsaw",
            arrivalZone = "Asia/Tokyo",
            scheduledDepartureInstant = dep.toString(),
            scheduledArrivalInstant = arr.toString(),
        )

        val atDeparture = flightLiveWindowActions(flight("PLANNED"), dep)
        assertTrue(atDeparture.showDeparted)
        assertFalse(atDeparture.showLanded)

        val atArrivalPlus2h = flightLiveWindowActions(flight("PLANNED"), arr + 2.hours)
        assertFalse(atArrivalPlus2h.showDeparted)
        assertTrue(atArrivalPlus2h.showLanded)

        assertFalse(flightLiveWindowActions(flight("CANCELLED"), arr).visible)
        assertFalse(flightLiveWindowActions(flight("DIVERTED"), arr).visible)
        assertFalse(flightLiveWindowActions(flight("UNCONFIRMED"), arr).visible)
        assertFalse(flightLiveWindowActions(flight("PLANNED"), arr + 7.hours).visible)
        assertFalse(flightLiveWindowActions(flight("PLANNED"), dep - 1.hours - 1.seconds).showDeparted)
        assertTrue(flightLiveWindowActions(flight("PLANNED"), dep - 1.hours).showDeparted)
        assertTrue(flightLiveWindowActions(flight("PLANNED"), arr + 6.hours).showLanded)
        assertFalse(flightLiveWindowActions(flight("PLANNED"), arr + 6.hours + 1.seconds).showLanded)
    }

    @Test
    fun `date only live window uses valid origin airport zone before UTC`() {
        val flight = SavedFlightOption(
            id = "f1", flightNumber = "LO999", routeLabel = "WAW → NRT", status = "COMPLETED",
            departureZone = "", arrivalZone = "", scheduledDepartureLocal = "2026-12-24",
            dateOnly = true,
        )
        val start = Instant.parse("2026-12-23T23:30:00Z") // 24 Dec in Warsaw, 23 Dec UTC
        val end = Instant.parse("2026-12-25T23:30:00Z") // 26 Dec in Warsaw, 25 Dec UTC
        assertTrue(flightLiveWindowActions(flight, start, "Europe/Warsaw").showDeparted)
        assertTrue(flightLiveWindowActions(flight, start, "Europe/Warsaw").showLanded)
        assertFalse(flightLiveWindowActions(flight, end, "Europe/Warsaw").visible)
        assertFalse(flightLiveWindowActions(flight, start).visible)
        assertTrue(flightLiveWindowActions(flight, end).visible)
        assertTrue(flightLiveWindowActions(flight.copy(departureZone = "Not/AZone"), start, "Europe/Warsaw").visible)
        assertFalse(flightLiveWindowActions(flight.copy(departureZone = "UTC"), start, "Europe/Warsaw").visible)
        val summer = Instant.parse("2026-07-23T22:30:00Z")
        val browserCalls = mutableListOf<String?>()
        // Force the browser/offset route without a named-zone DB. UTC or standard winter
        // offset would falsely hide the controls on this summer local-day boundary.
        val browserClock: (Instant, String?) -> io.tripventory.compose.AirportLocalTimeReading? = { instant, zone ->
            assertEquals(summer, instant)
            browserCalls += zone
            if (zone == "Europe/Warsaw") io.tripventory.compose.AirportLocalTimeReading("00:30", "UTC+02:00") else null
        }
        assertTrue(flightLiveWindowActions(flight.copy(departureZone = "Not/AZone", scheduledDepartureLocal = "2026-07-24"),
            summer, "Europe/Warsaw", browserClock).visible)
        assertEquals(listOf<String?>("Not/AZone", "Europe/Warsaw"), browserCalls)
    }

    @Test
    fun `live capture Ktor requests carry no coordinates and no client origin`() = runTest {
        val capturedBodies = mutableListOf<Pair<String, String>>()
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
        val engine = MockEngine { req ->
            val rawBody = (req.body as? TextContent)?.text.orEmpty()
            capturedBodies += "${req.method.value} ${req.url.encodedPath}" to rawBody
            when {
                req.url.encodedPath == "/api/v1/live/here-now" -> respond(
                    """{"visit":{"id":"v1","activityId":"a1","geoEntityId":"p1","placeName":"Colosseum","precision":"EXACT_DAY","startsOn":"2026-12-24","endsOn":"2026-12-24","source":"MANUAL_USER","rowVersion":0},"visitReused":false,"moment":{"momentId":"m1","kind":"AT_ATTRACTION","status":"RECORDED","visibleAt":"2026-12-24T12:00:45Z","sharedWithCircles":["Family"]}}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                req.url.encodedPath == "/api/v1/live/moments/m1" -> respond(
                    "",
                    status = HttpStatusCode.NoContent,
                )
                req.url.encodedPath == "/api/v1/flights/f1/live-state" -> respond(
                    """{"flightId":"f1","state":"LANDED","flightStatus":"COMPLETED","rowVersion":1,"completedFlight":true,"actualArrivalUtc":"2026-12-24T12:00:00Z","actualArrivalSource":"USER_LIVE_LANDED","moment":{"momentId":"m2","kind":"LANDED","status":"RECORDED","visibleAt":"2026-12-24T12:00:45Z","sharedWithCircles":["Family"]}}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> error("Unexpected path: ${req.url.encodedPath}")
            }
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        val travelApi = KtorTravelDataApi(client, "https://api.example.test")
        val flightApi = KtorFlightApi(client, "https://api.example.test")

        val hereNowRes = travelApi.recordHereNow(
            HereNowRequestDto(
                placeId = "p1",
                observedAt = "2026-12-24T12:00:00Z",
                deviceZone = "Europe/Rome",
                clientMutationId = "mut-1",
            ),
        )
        assertEquals("m1", hereNowRes.moment.momentId)
        travelApi.undoLiveMoment("m1")

        val flightRes = flightApi.recordFlightLiveState(
            "f1",
            FlightLiveStateRequestDto(
                state = "LANDED",
                observedAt = "2026-12-24T12:00:00Z",
                clientMutationId = "mut-2",
            ),
        )
        assertTrue(flightRes.completedFlight)

        val hereNowKeys = json.parseToJsonElement(capturedBodies[0].second).jsonObject.keys
        assertEquals(setOf("placeId", "observedAt", "deviceZone", "clientMutationId"), hereNowKeys)
        assertEquals("DELETE /api/v1/live/moments/m1", capturedBodies[1].first)
        val flightKeys = json.parseToJsonElement(capturedBodies[2].second).jsonObject.keys
        assertEquals(setOf("state", "observedAt", "clientMutationId"), flightKeys)
    }
}
