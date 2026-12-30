package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.client.engine.mock.toByteArray
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.AirportDto
import io.tripventory.shared.offline.airports.AirportSnapshotFetch
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.api.FlightSearchRequest
import io.tripventory.shared.api.SelectFlightRequest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KtorFlightApiTest {
    private fun journeyCache(): OfflineReadCache {
        val values = mutableMapOf<String, String>()
        return OfflineReadCache(object : OfflineCacheStorage {
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
        }, "account-a")
    }

    @Test
    fun `pinned journey never sends after account switch during token acquisition and never replays unauthorized archive`() = runBlocking {
        val previousOffline = OfflineMode.disconnected.value
        OfflineMode.disconnected.value = false
        val tokenStarted = CompletableDeferred<Unit>()
        val releaseToken = CompletableDeferred<Unit>()
        var owner = "account-a"
        var refreshes = 0
        var hold = true
        val provider = object : GoogleAuthProvider {
            override fun currentAccountOrNull() = GoogleAccount(owner, null, null)
            override suspend fun restoreSession() = currentAccountOrNull()
            override suspend fun signIn(languageTag: String) = currentAccountOrNull()
            override suspend fun signOut() = Unit
            override suspend fun accessTokenOrNull(): String {
                if (hold) { tokenStarted.complete(Unit); releaseToken.await() }
                return "token-$owner"
            }
            override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
                refreshes++
                return "new-token"
            }
        }
        val requests = mutableListOf<String?>()
        val client = testClient(MockEngine { request ->
            requests += request.headers[HttpHeaders.Authorization]
            respond("{}", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            // App uses the regional invalidation decorator, not a direct KtorFlightApi.
            val api = KtorFlightApi(client, "https://api.tripventory.test", provider)
                .invalidateRegionalAfterWrites(journeyCache()).forJourneyAccount("account-a")
            val held = async { runCatching { api.downloadFlightTrack("first") } }
            tokenStarted.await()
            owner = "account-b"
            releaseToken.complete(Unit)
            val error = held.await().exceptionOrNull() as ApiCallException
            assertEquals(403, error.statusCode)
            assertTrue(requests.isEmpty())
            hold = false
            owner = "account-a"
            assertEquals(401, assertFailsWith<ApiCallException> { api.downloadFlightTrack("first") }.statusCode)
            assertEquals(listOf<String?>("Bearer token-account-a"), requests)
            assertEquals(0, refreshes)
        } finally {
            OfflineMode.disconnected.value = previousOffline
            client.close()
        }
    }

    @Test
    fun `pending correction while journey token is suspended prevents transport`() = runBlocking {
        val previousOffline = OfflineMode.disconnected.value
        OfflineMode.disconnected.value = false
        var current = true
        val tokenStarted = CompletableDeferred<Unit>()
        val releaseToken = CompletableDeferred<Unit>()
        val provider = object : GoogleAuthProvider {
            override fun currentAccountOrNull() = GoogleAccount("account-a", null, null)
            override suspend fun restoreSession() = currentAccountOrNull()
            override suspend fun signIn(languageTag: String) = currentAccountOrNull()
            override suspend fun signOut() = Unit
            override suspend fun accessTokenOrNull(): String {
                tokenStarted.complete(Unit); releaseToken.await()
                return "token"
            }
        }
        var requests = 0
        val client = testClient(MockEngine { requests++; respond("{}", HttpStatusCode.OK) })
        try {
            // App uses the regional invalidation decorator, not a direct KtorFlightApi.
            val api = KtorFlightApi(client, "https://api.tripventory.test", provider)
                .invalidateRegionalAfterWrites(journeyCache()).forJourneyAccount("account-a") { current }
            val held = async { runCatching { api.identifyFlightAircraft("first") } }
            tokenStarted.await()
            current = false
            releaseToken.complete(Unit)
            assertTrue(held.await().exceptionOrNull() is CancellationException)
            assertEquals(0, requests)
        } finally {
            OfflineMode.disconnected.value = previousOffline
            client.close()
        }
    }

    @Test
    fun `airport search sends bounded query and decodes canonical airport DTO`() = runBlocking {
        var requestedPath = ""
        var requestedQuery: String? = null
        var requestedLimit: String? = null
        val engine = MockEngine { request ->
            requestedPath = request.url.encodedPath
            requestedQuery = request.url.parameters["query"]
            requestedLimit = request.url.parameters["limit"]
            respond(
                content = """[{"geoEntityId":"airport-1","iataCode":"KRK","icaoCode":"EPKK","name":"Kraków John Paul II International Airport","cityName":"Kraków","countryName":"Poland","lifecycleStatus":"ACTIVE"}]""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val airports = KtorFlightApi(client, "https://api.tripventory.test").searchAirports("KRK")

            assertEquals("/api/v1/airports", requestedPath)
            assertEquals("KRK", requestedQuery)
            assertEquals("8", requestedLimit)
            assertEquals(AirportDto("airport-1", "KRK", "EPKK", "Kraków John Paul II International Airport", "Kraków", "Poland", "ACTIVE"), airports.single())
        } finally {
            client.close()
        }
    }

    private val snapshotJson = """{"version":"abc123","airports":[{"geoEntityId":"a-1","iataCode":"KRK","name":"Kraków John Paul II","cityName":"Kraków","lifecycleStatus":"ACTIVE"}]}"""

    @Test
    fun `airport snapshot downloads without If-None-Match the first time and decodes the body`() = runBlocking {
        var ifNoneMatch: String? = "unset"
        var path = ""
        val client = testClient(MockEngine { request ->
            path = request.url.encodedPath
            ifNoneMatch = request.headers[HttpHeaders.IfNoneMatch]
            respond(snapshotJson, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val result = KtorFlightApi(client, "https://api.tripventory.test").airportSnapshot(null)

            assertEquals("/api/v1/airports/snapshot", path)
            assertEquals(null, ifNoneMatch)
            val snapshot = (result as AirportSnapshotFetch.Updated).snapshot
            assertEquals("abc123", snapshot.version)
            assertEquals("KRK", snapshot.airports.single().iataCode)
        } finally {
            client.close()
        }
    }

    @Test
    fun `airport snapshot sends the known version quoted and maps 304 to NotModified`() = runBlocking {
        var ifNoneMatch: String? = null
        val client = testClient(MockEngine { request ->
            ifNoneMatch = request.headers[HttpHeaders.IfNoneMatch]
            respond("", HttpStatusCode.NotModified)
        })
        try {
            val result = KtorFlightApi(client, "https://api.tripventory.test").airportSnapshot("abc123")

            assertEquals("\"abc123\"", ifNoneMatch)
            assertEquals(AirportSnapshotFetch.NotModified, result)
        } finally {
            client.close()
        }
    }

    @Test
    fun `airport snapshot server error becomes ApiCallException`() = runBlocking {
        val client = testClient(MockEngine { respond("{}", HttpStatusCode.InternalServerError, headersOf(HttpHeaders.ContentType, "application/json")) })
        try {
            val error = assertFailsWith<ApiCallException> { KtorFlightApi(client, "https://api.tripventory.test").airportSnapshot("x") }
            assertEquals(500, error.statusCode)
        } finally {
            client.close()
        }
    }

    @Test
    fun `search sends the agreed route and date contract`() = runBlocking {
        var requestedPath = ""
        var requestedMethod: HttpMethod? = null
        val engine = MockEngine { request ->
            requestedPath = request.url.encodedPath
            requestedMethod = request.method
            respond(
                content = "[]",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val result = KtorFlightApi(client, "https://api.tripventory.test")
                .searchFlights(FlightSearchRequest("KRK", "FRA", "2027-06-15"))

            assertTrue(result.isEmpty())
            assertEquals("/api/v1/flights/search", requestedPath)
            assertEquals(HttpMethod.Post, requestedMethod)
        } finally {
            client.close()
        }
    }

    @Test
    fun `flight number search posts the number and local departure date`() = runBlocking {
        var requestedPath = ""
        var requestBody = ""
        val engine = MockEngine { request ->
            requestedPath = request.url.encodedPath
            requestBody = request.body.toByteArray().decodeToString()
            respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = testClient(engine)
        try {
            val result = KtorFlightApi(client, "https://api.tripventory.test")
                .searchFlightsByNumber(io.tripventory.shared.api.FlightNumberSearchRequest("LH1363", "2027-06-15"))
            assertTrue(result.isEmpty())
            assertEquals("/api/v1/flights/search-by-number", requestedPath)
            assertTrue(requestBody.contains("\"flightNumber\":\"LH1363\"") && requestBody.contains("\"departureDate\":\"2027-06-15\""), requestBody)
        } finally {
            client.close()
        }
    }

    @Test
    fun `flight selection posts one authenticated versioned request`() = runBlocking {
        var requests = 0
        val client = testClient(MockEngine { request ->
            requests++
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/v1/flights/potential", request.url.encodedPath)
            assertEquals("Bearer test-token", request.headers[HttpHeaders.Authorization])
            val body = request.body.toByteArray().decodeToString()
            assertEquals("""{"flightIds":["a","b"],"expectedVersions":{"a":1,"b":2}}""", body)
            respond("""{"flightId":"a","version":1,"variants":[]}""", HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val api = KtorFlightApi(client, "https://api.tripventory.test", accessTokens = AccessTokenProvider { "test-token" })
            assertEquals("a", api.flightPlanPotential(linkedMapOf("a" to 1L, "b" to 2L)).flightId)
            assertEquals(1, requests)
        } finally {
            client.close()
        }
    }

    @Test
    fun `saved flight potential reads the private planned-flight endpoint`() = runBlocking {
        var requestedPath = ""
        var requestedMethod: HttpMethod? = null
        var requestedAuthorization: String? = null
        val engine = MockEngine { request ->
            requestedPath = request.url.encodedPath
            requestedMethod = request.method
            requestedAuthorization = request.headers[HttpHeaders.Authorization]
            respond(
                content = """{"flightId":"flight-1","version":7,"variants":[{"assumption":"TRANSIT_ASSUMED"}]}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val result = KtorFlightApi(
                client,
                "https://api.tripventory.test",
                accessTokens = AccessTokenProvider { "test-token" }
            ).flightPotential("flight-1")

            assertEquals("/api/v1/flights/flight-1/potential", requestedPath)
            assertEquals(HttpMethod.Get, requestedMethod)
            assertEquals("Bearer test-token", requestedAuthorization)
            assertEquals("flight-1", result.flightId)
            assertEquals("TRANSIT_ASSUMED", result.variants.single().assumption)
        } finally {
            client.close()
        }
    }

    @Test
    fun `selection serializes provider candidate and parses planned activity`() = runBlocking {
        var requestedPath = ""
        var requestBody = ""
        val engine = MockEngine { request ->
            requestedPath = request.url.encodedPath
            requestBody = request.body.toByteArray().decodeToString()
            respond(
                content = """
                    {
                      "id":"f-1",
                      "status":"PLANNED",
                      "createdAt":"2026-12-03T19:00:00Z",
                      "flight":{
                        "providerCode":"DEMO_FIXTURE",
                        "candidateId":"demo:TV1001:2027-06-15",
                        "flightNumber":"TV1001",
                        "marketingCarrierCode":"TV",
                        "operatingCarrierCode":"TV",
                        "originIata":"KRK",
                        "destinationIata":"FRA",
                        "scheduledDeparture":{"localDateTime":"2027-06-15T06:30","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00","instantUtc":"2027-06-15T04:30:00Z"},
                        "scheduledArrival":{"localDateTime":"2027-06-15T08:05","timeZoneId":"Europe/Berlin","utcOffset":"+02:00","instantUtc":"2027-06-15T06:05:00Z"},
                        "aircraftTypeCode":"DEMO-AIRCRAFT",
                        "dataQualityLabel":"SYNTHETIC_DEMO_FIXTURE_NOT_REAL_SCHEDULE_DATA"
                      }
                    }
                """.trimIndent(),
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val saved = KtorFlightApi(client, "https://api.tripventory.test")
                .selectFlight(SelectFlightRequest("DEMO_FIXTURE", "demo:TV1001:2027-06-15"))

            assertEquals("/api/v1/flights", requestedPath)
            assertTrue(requestBody.contains("DEMO_FIXTURE"))
            assertTrue(requestBody.contains("demo:TV1001:2027-06-15"))
            assertEquals("PLANNED", saved.status)
            assertEquals("TV1001", saved.flight.flightNumber)
            assertEquals("KRK", saved.flight.originIata)
        } finally {
            client.close()
        }
    }

    @Test
    fun `my flights reads the current user's flight activity collection`() = runBlocking {
        var requestedPath = ""
        var requestedMethod: HttpMethod? = null
        val engine = MockEngine { request ->
            requestedPath = request.url.encodedPath
            requestedMethod = request.method
            respond(
                content = "[]",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val flights = KtorFlightApi(client, "https://api.tripventory.test").myFlights()
            assertTrue(flights.isEmpty())
            assertEquals("/api/v1/flights", requestedPath)
            assertEquals(HttpMethod.Get, requestedMethod)
        } finally {
            client.close()
        }
    }

    @Test
    fun `country history staging sends the exact proposal contract`() = runBlocking {
        var requestedPath = ""
        var requestedMethod: HttpMethod? = null
        var requestBody = ""
        val engine = MockEngine { request ->
            requestedPath = request.url.encodedPath
            requestedMethod = request.method
            requestBody = request.body.toByteArray().decodeToString()
            respond(
                content = """{"results":[{"index":0,"status":"STAGED","proposalId":"p1","country":{"id":"c1","name":"Poland","isoAlpha2":"PL"}}]}""",
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val response = KtorFlightApi(client, "https://api.tripventory.test")
                .stageCountryHistory(
                    io.tripventory.shared.api.StageCountryHistoryRequestDto(
                        listOf(
                            io.tripventory.shared.api.CountryHistoryEntryDto(
                                "Poland", precision = "YEAR", startsOn = "2019-01-01", endsOn = "2019-12-31"
                            )
                        )
                    )
                )

            assertEquals("/api/v1/proposals/country-history", requestedPath)
            assertEquals(HttpMethod.Post, requestedMethod)
            assertTrue(requestBody.contains(""""precision":"YEAR""""))
            assertTrue(requestBody.contains(""""startsOn":"2019-01-01""""))
            assertEquals("p1", response.results.single().proposalId)
        } finally {
            client.close()
        }
    }

    @Test
    fun `problem detail is mapped to a user-facing typed API exception`() = runBlocking {
        val engine = MockEngine {
            respond(
                content = """{"type":"about:blank","title":"Data conflict","status":409,"detail":"This flight overlaps another activity."}""",
                status = HttpStatusCode.Conflict,
                headers = headersOf(HttpHeaders.ContentType, "application/problem+json")
            )
        }
        val client = testClient(engine)
        try {
            val error = assertFailsWith<ApiCallException> {
                KtorFlightApi(client, "https://api.tripventory.test")
                    .selectFlight(SelectFlightRequest("DEMO_FIXTURE", "demo:candidate"))
            }
            assertEquals(409, error.statusCode)
            assertEquals("This flight overlaps another activity.", error.message)
        } finally {
            client.close()
        }
    }

    @Test
    fun `flight statistics sends timezone and year parameters and decodes methodology and period totals`() = runBlocking {
        var requestedPath = ""
        var requestedZone: String? = null
        var requestedYear: String? = null
        val engine = MockEngine { request ->
            requestedPath = request.url.encodedPath
            requestedZone = request.url.parameters["timeZone"]
            requestedYear = request.url.parameters["year"]
            respond(
                content = """
                    {
                      "referenceYear": 2026,
                      "timeZoneId": "Europe/Warsaw",
                      "currentYear": {
                        "completedFlightCount": 2,
                        "completedOnScheduledRouteCount": 1,
                        "divertedFlightCount": 1,
                        "plannedFlightCount": 1,
                        "unconfirmedFlightCount": 0,
                        "cancelledFlightCount": 1,
                        "flownDistanceKm": 2049.5,
                        "plannedDistanceKm": 799.2,
                        "unconfirmedDistanceKm": 0.0,
                        "flownSegmentsWithDistance": 2,
                        "flownSegmentsMissingCoordinates": 0,
                        "plannedSegmentsWithDistance": 1,
                        "plannedSegmentsMissingCoordinates": 0,
                        "unconfirmedSegmentsWithDistance": 0,
                        "unconfirmedSegmentsMissingCoordinates": 0,
                        "partialFlownDistance": false
                      },
                      "allTime": {
                        "completedFlightCount": 5,
                        "completedOnScheduledRouteCount": 4,
                        "divertedFlightCount": 1,
                        "plannedFlightCount": 1,
                        "unconfirmedFlightCount": 2,
                        "cancelledFlightCount": 1,
                        "flownDistanceKm": 6420.1,
                        "plannedDistanceKm": 799.2,
                        "unconfirmedDistanceKm": 1100.0,
                        "flownSegmentsWithDistance": 4,
                        "flownSegmentsMissingCoordinates": 1,
                        "plannedSegmentsWithDistance": 1,
                        "plannedSegmentsMissingCoordinates": 0,
                        "unconfirmedSegmentsWithDistance": 2,
                        "unconfirmedSegmentsMissingCoordinates": 0,
                        "partialFlownDistance": true
                      },
                      "methodology": {
                        "methodCode": "AIRPORT_GREAT_CIRCLE_HAVERSINE_ESTIMATE",
                        "earthRadiusKm": 6371.0088,
                        "unit": "km",
                        "actualFlownGpsDistance": false,
                        "coordinateSource": "CANONICAL_AIRPORT_CATALOGUE",
                        "yearAttributionPolicy": "EFFECTIVE_DEPARTURE_IN_ACCOUNT_TIMEZONE",
                        "divertedRoutePolicy": "ORIGIN_TO_ACTUAL_DESTINATION_WHEN_KNOWN"
                      },
                      "monthlyActivity": [
                        { "month": 1, "completedFlightCount": 0, "flownDistanceKm": 0.0 },
                        { "month": 6, "completedFlightCount": 2, "divertedFlightCount": 1, "flownDistanceKm": 2049.5 }
                      ],
                      "availableYears": [2026, 2025]
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val stats = KtorFlightApi(client, "https://api.tripventory.test")
                .flightStatistics(timeZoneId = "Europe/Warsaw", year = 2026)

            assertEquals("/api/v1/flights/statistics", requestedPath)
            assertEquals("Europe/Warsaw", requestedZone)
            assertEquals("2026", requestedYear)
            assertEquals(2026, stats.referenceYear)
            assertEquals("Europe/Warsaw", stats.timeZoneId)
            assertEquals(2, stats.currentYear.completedFlightCount)
            assertEquals(1, stats.currentYear.divertedFlightCount)
            assertEquals(2049.5, stats.currentYear.flownDistanceKm, 1e-6)
            assertEquals(6420.1, stats.allTime.flownDistanceKm, 1e-6)
            assertTrue(stats.allTime.partialFlownDistance)
            assertEquals(false, stats.methodology.actualFlownGpsDistance)
            assertEquals("AIRPORT_GREAT_CIRCLE_HAVERSINE_ESTIMATE", stats.methodology.methodCode)
            assertEquals(2, stats.monthlyActivity.size)
            assertEquals(6, stats.monthlyActivity[1].month)
            assertEquals(2, stats.monthlyActivity[1].completedFlightCount)
            assertEquals(listOf(2026, 2025), stats.availableYears)
        } finally {
            client.close()
        }
    }

    @Test
    fun `dashboardSummary sends timeZone and year parameters and deserializes travel-first summary`() = runBlocking {
        var requestedPath: String? = null
        var requestedZone: String? = null
        var requestedYear: String? = null
        val engine = MockEngine { request ->
            requestedPath = request.url.encodedPath
            requestedZone = request.url.parameters["timeZone"]
            requestedYear = request.url.parameters["year"]
            respond(
                content = """
                    {
                      "referenceYear": 2026,
                      "timeZoneId": "Europe/Warsaw",
                      "totalFlights": 6,
                      "completedFlights": 4,
                      "plannedFlights": 1,
                      "unconfirmedFlights": 1,
                      "cancelledFlights": 0,
                      "airDistanceThisYearKm": 2049.5,
                      "airDistanceAllTimeKm": 9120.4,
                      "flightsMissingDistanceThisYear": 0,
                      "flightsMissingDistance": 1,
                      "partialAirDistance": true,
                      "visitedPlaces": 12,
                      "visitedCountries": 5,
                      "totalRoadTrips": 2,
                      "completedRoadTrips": 2,
                      "activeRecordings": 0,
                      "gpsRecordedRoadDistanceKm": 145.3
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val summary = KtorFlightApi(client, "https://api.tripventory.test")
                .dashboardSummary(timeZoneId = "Europe/Warsaw", year = 2026)

            assertEquals("/api/v1/dashboard/summary", requestedPath)
            assertEquals("Europe/Warsaw", requestedZone)
            assertEquals("2026", requestedYear)
            assertEquals(5, summary.visitedCountries)
            assertEquals(12, summary.visitedPlaces)
            assertEquals(6, summary.totalFlights)
            assertEquals(2049.5, summary.airDistanceThisYearKm, 1e-6)
            assertEquals(9120.4, summary.airDistanceAllTimeKm, 1e-6)
            assertTrue(summary.partialAirDistance)
            assertEquals(2, summary.totalRoadTrips)
            assertEquals(145.3, summary.gpsRecordedRoadDistanceKm, 1e-6)
        } finally {
            client.close()
        }
    }

    @Test
    fun `flightJourney decodes 200 payload and maps 404 to null`() = runBlocking {
        var path = ""
        val okClient = testClient(MockEngine { request ->
            path = request.url.encodedPath
            respond(
                content = """{"flightId":"f-1","status":"PLANNED","positionSource":"ESTIMATED","phase":"CRUISING","evaluatedAtUtc":"2026-12-22T12:00:00Z","progress":{"distanceBasis":"SCHEDULE_ESTIMATE"}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        })
        val missingClient = testClient(MockEngine { respond("", HttpStatusCode.NotFound) })
        try {
            val dto = KtorFlightApi(okClient, "https://api.tripventory.test").flightJourney("f-1")
            assertEquals("/api/v1/flights/f-1/journey", path)
            assertEquals("f-1", dto?.flightId)
            assertEquals("ESTIMATED", dto?.positionSource)
            assertEquals(null, KtorFlightApi(missingClient, "https://api.tripventory.test").flightJourney("f-missing"))
        } finally {
            okClient.close()
            missingClient.close()
        }
    }

    @Test
    fun `downloadFlightTrack and identifyFlightAircraft POST to exact paths and throw ApiCallException on 404`() = runBlocking {
        val methods = mutableListOf<Pair<HttpMethod, String>>()
        val okClient = testClient(MockEngine { request ->
            methods += request.method to request.url.encodedPath
            respond(
                content = """{"flightId":"f-2","status":"COMPLETED","positionSource":"UNAVAILABLE","phase":"LANDED","archiveState":"RESTRICTED","evaluatedAtUtc":"2026-12-22T12:00:00Z","progress":{"distanceBasis":"UNAVAILABLE"}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        })
        val notFoundClient = testClient(MockEngine { respond("{}", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "application/json")) })
        try {
            val api = KtorFlightApi(okClient, "https://api.tripventory.test")
            assertEquals("RESTRICTED", api.downloadFlightTrack("f-2").archiveState)
            assertEquals("RESTRICTED", api.identifyFlightAircraft("f-2").archiveState)
            assertEquals(
                listOf(HttpMethod.Post to "/api/v1/flights/f-2/journey/archive", HttpMethod.Post to "/api/v1/flights/f-2/journey/identify"),
                methods
            )
            val errApi = KtorFlightApi(notFoundClient, "https://api.tripventory.test")
            assertEquals(404, assertFailsWith<ApiCallException> { errApi.downloadFlightTrack("f-2") }.statusCode)
            assertEquals(404, assertFailsWith<ApiCallException> { errApi.identifyFlightAircraft("f-2") }.statusCode)
        } finally {
            okClient.close()
            notFoundClient.close()
        }
    }

    private fun testClient(engine: MockEngine) = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            })
        }
    }
}
