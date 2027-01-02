package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.AircraftTypeDto
import kotlinx.serialization.json.Json

/** Reads the static aircraft catalogue (TV-225); the fleet shelf degrades to plain type codes when it cannot be reached. */
interface AircraftTypeApi {
    suspend fun types(): List<AircraftTypeDto>
}

class KtorAircraftTypeApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null
) : AircraftTypeApi {
    override suspend fun types(): List<AircraftTypeDto> = withAccessTokenRetry(accessTokens) { token ->
        http.get("$baseUrl/api/v1/aircraft-types") { token?.let { header(HttpHeaders.Authorization, "Bearer $it") } }.body()
    }

    companion object {
        fun create(accessTokens: AccessTokenProvider? = null): KtorAircraftTypeApi {
            val client = HttpClient {
                expectSuccess = true
                observeConnectivity()
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
            }
            return KtorAircraftTypeApi(client, platformApiBaseUrl(), accessTokens)
        }
    }
}
