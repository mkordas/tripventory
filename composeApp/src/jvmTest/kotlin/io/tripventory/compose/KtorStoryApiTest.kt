package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.story.KtorStoryApi
import io.tripventory.shared.api.StoryParseRequestDto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KtorStoryApiTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun parsesStoryAndHandlesNoContentActiveDraft() = runBlocking {
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/stories/parse" -> respond(
                    content = """{"journeys":[],"totalVisitOccurrences":0,"aiAvailable":true}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                "/api/v1/stories/drafts/active" -> respond(
                    content = "",
                    status = HttpStatusCode.NoContent
                )
                "/api/v1/places/city-equivalents" -> respond(
                    content = """[{"cityGeoEntityId":"c1","cityName":"Siena","attractionGeoEntityId":"a1","attractionName":"Historic Centre of Siena","unescoRef":"717"}]""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                else -> respond("Not found", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        val api = KtorStoryApi(client, "https://example.test", accessTokens = null, languageTag = "en")

        val parsed = api.parse(StoryParseRequestDto(text = "In 1994 I went to Siena."))
        assertTrue(parsed.aiAvailable)
        assertNull(api.getActiveDraft())
        val eqs = api.lookupCityEquivalents(listOf("c1"))
        assertEquals(1, eqs.size)
        assertEquals("717", eqs.single().unescoRef)
        api.close()
    }

    @Test
    fun rethrowsCancellationAndErrorInsteadOfWrapping() = runBlocking {
        val cancelEngine = MockEngine { _ -> throw kotlinx.coroutines.CancellationException("cancelled") }
        val cancelClient = HttpClient(cancelEngine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        val cancelApi = KtorStoryApi(cancelClient, "https://example.test")
        var sawCancel = false
        try {
            cancelApi.getActiveDraft()
        } catch (_: kotlinx.coroutines.CancellationException) {
            sawCancel = true
        }
        assertTrue(sawCancel)
        cancelApi.close()

        val errorEngine = MockEngine { _ -> throw AssertionError("boom") }
        val errorClient = HttpClient(errorEngine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        val errorApi = KtorStoryApi(errorClient, "https://example.test")
        var sawError = false
        try {
            errorApi.getActiveDraft()
        } catch (_: AssertionError) {
            sawError = true
        }
        assertTrue(sawError)
        errorApi.close()
    }
}
