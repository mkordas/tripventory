package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KtorTravelDataApiTest {
    @Test
    fun `topSightsProgress decodes compact visited IDs payload`() = runBlocking {
        var path = ""
        val engine = MockEngine { request ->
            path = request.url.encodedPath
            respond(
                content = """{"collectionCode":"TOP_1000_SIGHTS","totalCount":15,"visitedGeoEntityIds":["sight-1"]}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val progress = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl").topSightsProgress()
            assertEquals("/api/v1/sights/top-1000/progress", path)
            assertEquals("TOP_1000_SIGHTS", progress.collectionCode)
            assertEquals(15, progress.totalCount)
            assertEquals(listOf("sight-1"), progress.visitedGeoEntityIds)
        } finally {
            client.close()
        }
    }

    @Test
    fun `listTopSights propagates Accept-Language and maps errors to ApiCallException`() = runBlocking {
        var acceptLanguage: String? = null
        val engine = MockEngine { request ->
            acceptLanguage = request.headers[HttpHeaders.AcceptLanguage]
            respond(
                content = """
                    [
                      {
                        "catalogEntryId": "entry-5",
                        "geoEntityId": "geo-5",
                        "rank": 5,
                        "categoryCode": "CULTURAL",
                        "name": "Koloseum",
                        "countryName": "Włochy",
                        "visited": true
                      }
                    ]
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val items = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl-PL").listTopSights()
            assertEquals("pl-PL", acceptLanguage)
            assertEquals(1, items.size)
            assertEquals("Koloseum", items.single().name)
            assertEquals("Włochy", items.single().countryName)
            assertTrue(items.single().visited)
        } finally {
            client.close()
        }

        val errorEngine = MockEngine {
            respond(
                content = """{"code":"UNAUTHORIZED","message":"Sign in required"}""",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val errorClient = testClient(errorEngine)
        try {
            val ex = assertFailsWith<ApiCallException> {
                KtorTravelDataApi(errorClient, "https://api.tripventory.test").topSightsProgress()
            }
            assertEquals(401, ex.statusCode)
        } finally {
            errorClient.close()
        }
    }

    @Test
    fun `listVisitTimeline reads the dedicated timeline endpoint and preserves event provenance`() = runBlocking {
        var path = ""
        var acceptLanguage: String? = null
        val engine = MockEngine { request ->
            path = request.url.encodedPath
            acceptLanguage = request.headers[HttpHeaders.AcceptLanguage]
            respond(
                content = """[
                    {
                      "id":"stop:stop-1",
                      "eventType":"TRANSPORT_STOP",
                      "activityId":"activity-1",
                      "geoEntityId":"city-1",
                      "placeName":"Lisbon",
                      "startsOn":"2024-06-10",
                      "endsOn":"2024-06-11",
                      "precision":"DATE_RANGE",
                      "source":"HISTORICAL_TRANSPORT_STOP",
                      "confidence":"EXPLICIT_SAVED_STOP",
                      "relatedActivityTitle":"Portugal by train",
                      "travelMode":"TRAIN",
                      "stopOrdinal":0
                    }
                ]""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val entries = KtorTravelDataApi(client, "https://api.tripventory.test", languageTag = "pl-PL").listVisitTimeline()
            assertEquals("/api/v1/visits/timeline", path)
            assertEquals("pl-PL", acceptLanguage)
            assertEquals(1, entries.size)
            assertEquals("TRANSPORT_STOP", entries.single().eventType)
            assertEquals("EXPLICIT_SAVED_STOP", entries.single().confidence)
            assertEquals("TRAIN", entries.single().travelMode)
            assertEquals("2024-06-10", entries.single().startsOn)
        } finally {
            client.close()
        }
    }

    private fun testClient(engine: MockEngine) = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false })
        }
    }
}
