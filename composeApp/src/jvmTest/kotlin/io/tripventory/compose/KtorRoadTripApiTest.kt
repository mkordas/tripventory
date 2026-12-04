package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.HistoricalCityStopRequestDto
import io.tripventory.shared.api.HistoricalRoadTripRequestDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class KtorRoadTripApiTest {
    @Test
    fun `historical trip request preserves ordered city IDs and dates`() = runBlocking {
        var body = ""
        var requestedLanguage: String? = null
        val http = client { request ->
            body = request.body.toByteArray().decodeToString()
            requestedLanguage = request.headers[HttpHeaders.AcceptLanguage]
            respond(roadTripResponse(), HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val api = KtorRoadTripApi(http, "https://api.example.test", languageTag = "pl-PL")
        val created = api.createHistorical(HistoricalRoadTripRequestDto(
            "Alps", "2026-07-01", "2026-07-04", listOf(
                HistoricalCityStopRequestDto("city-a"), HistoricalCityStopRequestDto("city-b")
            )
        ))
        assertEquals(listOf("France", "Germany"), created.countriesVisited)
        assertEquals(285.5, created.distanceKm ?: -1.0, 0.0001)
        assertEquals("Haversine straight-line estimate between GeoNames place points", created.distanceDescription)
        assertEquals("pl-PL", requestedLanguage)
        assertTrue(body.indexOf("city-a") < body.indexOf("city-b"))
        assertTrue(body.contains("2026-07-01"))
        assertTrue(!body.contains("distanceFromPreviousKm"))
        http.close()
    }

    @Test
    fun `GPS point request sends stable id sequence coordinates and timestamp`() = runBlocking {
        var body = ""
        val http = client { request ->
            body = request.body.toByteArray().decodeToString()
            respond("""{"accepted":1,"alreadyStored":0,"lastSequenceNo":7}""", HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val api = KtorRoadTripApi(http, "https://api.example.test")
        val result = api.appendPoints("trip-1", listOf(RoadTripTrackPointRequestDto(
            "sample-uuid", 7, "2026-07-01T10:00:00Z", 50.0, 19.0, 5.0
        )))
        assertEquals(1, result.accepted)
        assertEquals(7, result.lastSequenceNo)
        assertTrue(body.contains("sample-uuid"))
        assertTrue(body.contains("2026-07-01T10:00:00Z"))
        http.close()
    }

    @Test
    fun `recording creation and stop map to correct API endpoints`() = runBlocking {
        val paths = mutableListOf<String>()
        val http = client { request ->
            paths += "${request.method.value} ${request.url.encodedPath}"
            respond(roadTripResponse().replace("\"status\":\"COMPLETED\"", "\"status\":\"RECORDING\"")
                .replace("\"captureMode\":\"HISTORICAL_CITIES\"", "\"captureMode\":\"GPS_RECORDING\""),
                HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val api = KtorRoadTripApi(http, "https://api.example.test")
        api.startRecording(StartRoadTripRecordingRequestDto("Road trip"))
        api.stopRecording("trip-1")
        assertEquals(listOf("POST /api/v1/road-trips/recordings", "POST /api/v1/road-trips/trip-1/stop"), paths)
        http.close()
    }

    private fun roadTripResponse() = """{
        "id":"trip-1","activityId":"activity-1","title":"Alps","captureMode":"HISTORICAL_CITIES","status":"COMPLETED",
        "startsOn":"2026-07-01","endsOn":"2026-07-04","rowVersion":0,
        "createdAt":"${Instant.parse("2026-12-03T00:00:00Z")}","cityStops":[],"trackPointCount":0,"lastSequenceNo":null,"trackPoints":[],
        "countriesVisited":["France","Germany"],"distanceKm":285.5,"distanceDescription":"Haversine straight-line estimate between GeoNames place points"
    }""".trimIndent()

    private fun client(handler: suspend MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData) = HttpClient(MockEngine(handler)) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    }
}
