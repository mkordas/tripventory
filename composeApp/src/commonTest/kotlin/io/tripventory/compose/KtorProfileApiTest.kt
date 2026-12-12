package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.UpdateProfileRequestDto
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class KtorProfileApiTest {
    @Test
    fun `profile reads and writes the own-profile endpoint`() = runTest {
        val seen = mutableListOf<String>()
        val engine = MockEngine { req ->
            seen += "${req.method.value} ${req.url.encodedPath}"
            respond(
                """{"firstName":"Zoë","firstNameSource":"USER"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        val api = KtorTravelDataApi(client, "https://api.example.test")
        assertEquals("Zoë", api.getProfile().firstName)
        assertEquals("USER", api.updateProfile(UpdateProfileRequestDto("Zoë")).firstNameSource)
        assertEquals(listOf("GET /api/v1/account/profile", "PUT /api/v1/account/profile"), seen)
    }
}
