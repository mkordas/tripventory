package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RoadTripGpxImportTest {
    @Test
    fun `previewGpx decodes both city and landmark candidates`() = runBlocking {
        val http = client { request ->
            assertEquals("/api/v1/road-trips/gpx/preview", request.url.encodedPath)
            respond(
                """{
                  "pointCount": 42,
                  "startedAt": "2026-07-01T10:00:00Z",
                  "endedAt": "2026-07-01T12:00:00Z",
                  "suggestions": [{
                    "kind": "START",
                    "latitude": 48.8584,
                    "longitude": 2.2945,
                    "candidateCities": [{"geoEntityId": "city-paris", "name": "Paris", "distanceKm": 4.1, "latitude": 48.8566, "longitude": 2.3522}],
                    "candidateLandmarks": [{"geoEntityId": "sight-eiffel", "name": "Eiffel Tower", "distanceKm": 0.12, "latitude": 48.8584, "longitude": 2.2945}]
                  }],
                  "warnings": []
                }""".trimIndent(),
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val api = KtorRoadTripApi(http, "https://api.example.test")
        val preview = api.previewGpx("<gpx version=\"1.1\"/>")
        assertEquals(42, preview.pointCount)
        assertEquals(1, preview.suggestions.size)
        assertEquals("Paris", preview.suggestions.first().candidateCities.single().name)
        assertEquals("Eiffel Tower", preview.suggestions.first().candidateLandmarks.single().name)
        assertEquals(0.12, preview.suggestions.first().candidateLandmarks.single().distanceKm, 0.0001)
        http.close()
    }

    @Test
    fun `buildGpxImportSelection collapses consecutive duplicate cities and deduplicates landmarks`() {
        val empty = buildGpxImportSelection(listOf(null, null), emptyList())
        assertTrue(empty.isEmpty)

        val selection = buildGpxImportSelection(
            chosenCities = listOf("city-paris", "city-paris", null, "city-lyon", "city-paris"),
            chosenLandmarks = listOf("sight-eiffel", "sight-louvre", "sight-eiffel")
        )
        assertFalse(selection.isEmpty)
        assertEquals(listOf("city-paris", "city-lyon", "city-paris"), selection.cityStopIds)
        assertEquals(listOf("sight-eiffel", "sight-louvre"), selection.landmarkEntityIds)
    }

    @Test
    fun `mapped stop and explicit town are separate occurrences and landmark is credited once`() {
        val selection = buildGpxImportSelection(
            chosenCities = listOf("city-siena", "city-siena", null, "city-siena", "city-rome"),
            chosenLandmarks = listOf("sight-siena", "sight-other"),
            confirmedTargets = mapOf(0 to "sight-siena", 1 to "sight-siena", 3 to "city-siena", 4 to "city-rome"),
        )
        assertEquals(listOf("city-siena", "city-siena", "city-rome"), selection.cityStopIds)
        assertEquals(listOf("sight-siena", "city-siena", "city-rome"), selection.cityVisitTargets)
        assertEquals(listOf("sight-other"), selection.landmarkEntityIds)
    }

    @Test
    fun `saveGpxImportSelection creates road trip for cities and explicit attraction visits for landmarks`() = runBlocking {
        val requests = mutableListOf<Pair<String, String>>()
        val http = client { request ->
            val path = "${request.method.value} ${request.url.encodedPath}"
            val body = request.body.toByteArray().decodeToString()
            requests += path to body
            when (request.url.encodedPath) {
                "/api/v1/road-trips/historical" -> respond(
                    roadTripJson("trip-42"),
                    HttpStatusCode.Created,
                    headersOf(HttpHeaders.ContentType, "application/json")
                )
                "/api/v1/visits" -> respond(
                    visitJson("visit-1", "sight-eiffel"),
                    HttpStatusCode.Created,
                    headersOf(HttpHeaders.ContentType, "application/json")
                )
                else -> error("Unexpected path: $path")
            }
        }
        val roadTripApi = KtorRoadTripApi(http, "https://api.example.test")
        val travelDataApi = KtorTravelDataApi(http, "https://api.example.test")

        val result = saveGpxImportSelection(
            roadTripApi,
            travelDataApi,
            GpxImportSelection(cityStopIds = listOf("city-paris"), landmarkEntityIds = listOf("sight-eiffel", "sight-louvre"), cityVisitTargets = listOf("sight-paris-reviewed"))
        )

        assertTrue(requests.first().second.contains("\"visitTargetId\":\"sight-paris-reviewed\""))
        assertEquals("trip-42", result.createdTripId)
        assertEquals(2, result.savedLandmarkCount)
        assertEquals(3, requests.size)
        assertEquals("POST /api/v1/road-trips/historical", requests[0].first)
        assertTrue(requests[0].second.contains("city-paris"))
        assertEquals("POST /api/v1/visits", requests[1].first)
        assertTrue(requests[1].second.contains("sight-eiffel"))
        assertTrue(requests[1].second.contains("\"UNKNOWN\""))
        assertEquals("POST /api/v1/visits", requests[2].first)
        assertTrue(requests[2].second.contains("sight-louvre"))
        http.close()
    }

    @Test
    fun `saveGpxImportSelection saves landmarks without creating a trip when no city is chosen`() = runBlocking {
        val paths = mutableListOf<String>()
        val http = client { request ->
            paths += "${request.method.value} ${request.url.encodedPath}"
            respond(visitJson("visit-9", "sight-eiffel"), HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val result = saveGpxImportSelection(
            KtorRoadTripApi(http, "https://api.example.test"),
            KtorTravelDataApi(http, "https://api.example.test"),
            GpxImportSelection(cityStopIds = emptyList(), landmarkEntityIds = listOf("sight-eiffel"))
        )
        assertNull(result.createdTripId)
        assertEquals(1, result.savedLandmarkCount)
        assertEquals(listOf("POST /api/v1/visits"), paths)
        http.close()
    }

    @Test
    fun `formatLandmarkDistance shows meters under 1 km and kilometers at 1 km or above`() {
        val strings = UiStrings(UiLanguages.supported.first())
        assertEquals("180 m", formatLandmarkDistance(0.18, strings))
        assertEquals("0 m", formatLandmarkDistance(0.0, strings))
        assertEquals("1.0 km", formatLandmarkDistance(1.0, strings))
    }

    private fun roadTripJson(id: String) = """{
        "id":"$id","activityId":"act-1","title":"Paris","captureMode":"HISTORICAL_CITIES","status":"COMPLETED",
        "startsOn":null,"endsOn":null,"rowVersion":0,"createdAt":"2026-12-09T00:00:00Z",
        "cityStops":[],"trackPointCount":0,"lastSequenceNo":null,"trackPoints":[],
        "countriesVisited":["France"],"distanceKm":null,"distanceMethodology":"HAVERSINE_ESTIMATE"
    }""".trimIndent()

    private fun visitJson(id: String, geoEntityId: String) = """{
        "id":"$id","activityId":"act-v","geoEntityId":"$geoEntityId","placeName":"Eiffel Tower",
        "precision":"UNKNOWN","startsOn":null,"endsOn":null,"stayGroupId":null,
        "parentEpisodeId":null,"source":"MANUAL_USER","notes":null,"rowVersion":0
    }""".trimIndent()

    private fun client(
        handler: suspend MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData
    ) = HttpClient(MockEngine(handler)) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    }
}
