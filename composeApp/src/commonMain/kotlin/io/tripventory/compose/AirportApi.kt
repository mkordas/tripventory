package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.AirportProfileDto
import io.tripventory.shared.api.ApiProblemDto
import kotlinx.serialization.json.Json

interface AirportDirectoryApi {
    suspend fun searchDirectory(query: String, limit: Int = 15): List<AirportDirectoryItemDto>
    suspend fun airportProfile(identifier: String): AirportProfileDto
}

class KtorAirportDirectoryApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en"
) : AirportDirectoryApi {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun searchDirectory(query: String, limit: Int): List<AirportDirectoryItemDto> = call { token ->
        http.get("$baseUrl/api/v1/airports/directory") {
            auth(token)
            parameter("query", query)
            parameter("limit", limit)
        }.body()
    }

    override suspend fun airportProfile(identifier: String): AirportProfileDto = call { token ->
        http.get("$baseUrl/api/v1/airports/$identifier") { auth(token) }.body()
    }

    private fun io.ktor.client.request.HttpRequestBuilder.auth(token: String?) {
        token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        header(HttpHeaders.AcceptLanguage, languageTag)
    }

    private suspend fun <T> call(block: suspend (token: String?) -> T): T = try {
        withAccessTokenRetry(accessTokens, block)
    } catch (error: ClientRequestException) {
        throw ApiCallException(error.response.status.value, parseProblem(error.response.bodyAsText(), error.message))
    } catch (error: ServerResponseException) {
        throw ApiCallException(error.response.status.value, parseProblem(error.response.bodyAsText(), error.message))
    }

    private fun parseProblem(body: String, fallback: String): String = runCatching {
        json.decodeFromString<ApiProblemDto>(body).detail?.takeIf(String::isNotBlank)
    }.getOrNull() ?: fallback

    companion object {
        fun create(accessTokens: AccessTokenProvider? = null, languageTag: String = platformLanguageTag()): KtorAirportDirectoryApi {
            val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
            val client = HttpClient {
                expectSuccess = true
                install(ContentNegotiation) { json(json) }
            }
            return KtorAirportDirectoryApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}
