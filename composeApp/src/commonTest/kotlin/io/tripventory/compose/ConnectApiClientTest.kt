package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.ConnectProviderAvailabilityDto
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConnectApiClientTest {

    @Test
    fun `getConnectOverview and revokeConnectConnection call expected endpoints`() = runTest {
        val seen = mutableListOf<Pair<HttpMethod, String>>()
        val engine = MockEngine { request ->
            seen += request.method to request.url.encodedPath
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/api/v1/connect/assistants" -> respond(
                    content = """
                        {
                          "enabled": true,
                          "mcpServerUrl": "https://api.tripventory.app/mcp",
                          "protocolVersion": "2025-11-25",
                          "providers": [
                            {
                              "id": "chatgpt",
                              "displayName": "ChatGPT",
                              "availability": "AVAILABLE",
                              "supportsInteractiveUi": true,
                              "supportsOAuthDcr": true,
                              "supportsOAuthCimd": true,
                              "setupSteps": ["Open settings"],
                              "examplePrompts": ["Which countries have I not visited yet?"]
                            },
                            {
                              "id": "gemini",
                              "displayName": "Google Gemini",
                              "availability": "REGIONAL_LIMITED"
                            }
                          ],
                          "connections": [
                            {
                              "id": "conn-123",
                              "providerId": "chatgpt",
                              "displayName": "ChatGPT",
                              "grantedScopes": ["profile:read", "travel:read"],
                              "status": "ACTIVE",
                              "createdAt": "2026-12-22T10:00:00Z"
                            }
                          ]
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
                request.method == HttpMethod.Delete && request.url.encodedPath == "/api/v1/connect/assistants/conn-123" -> respond(
                    content = """{"connectionId":"conn-123","status":"REVOKED","revokedTokens":2}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
                else -> respond("not found", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        val api = KtorTravelDataApi(client, "https://api.tripventory.app")

        val overview = api.getConnectOverview()
        assertTrue(overview.enabled)
        assertEquals("https://api.tripventory.app/mcp", overview.mcpServerUrl)
        assertEquals(2, overview.providers.size)
        assertEquals(ConnectProviderAvailabilityDto.REGIONAL_LIMITED, overview.providers[1].availability)
        assertEquals(1, overview.connections.size)

        val revoked = api.revokeConnectConnection("conn-123")
        assertEquals("REVOKED", revoked.status)
        assertEquals(2, revoked.revokedTokens)
        assertEquals(
            listOf(
                HttpMethod.Get to "/api/v1/connect/assistants",
                HttpMethod.Delete to "/api/v1/connect/assistants/conn-123"
            ),
            seen
        )
    }
}
