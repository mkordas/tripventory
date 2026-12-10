package io.tripventory.compose.timeline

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
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.platformApiBaseUrl
import io.tripventory.compose.platformLanguageTag
import io.tripventory.compose.withAccessTokenRetry
import io.tripventory.shared.api.ApiProblemDto
import io.tripventory.shared.api.LogbookEraDto
import io.tripventory.shared.api.LogbookPageDto
import kotlinx.serialization.json.Json

interface LogbookApi {
    /** One newest-first page; [cursor] is the previous page's `nextCursor`, [year] narrows to one calendar year. */
    suspend fun page(cursor: String?, year: Int?, limit: Int = 30): LogbookPageDto

    /** The dated years of the user's history, oldest first (the Overview Era scrubber); the first page always carries them. */
    suspend fun eras(): List<LogbookEraDto> = page(cursor = null, year = null, limit = 1).eras
}

class KtorLogbookApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en"
) : LogbookApi {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun page(cursor: String?, year: Int?, limit: Int): LogbookPageDto = call { token ->
        http.get("$baseUrl/api/v1/logbook") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            parameter("limit", limit)
            cursor?.let { parameter("cursor", it) }
            year?.let { parameter("year", it) }
        }.body()
    }

    private suspend fun <T> call(block: suspend (token: String?) -> T): T = try {
        withAccessTokenRetry(accessTokens, block)
    } catch (error: ClientRequestException) {
        throw ApiCallException(error.response.status.value, problem(error.response.bodyAsText(), error.message))
    } catch (error: ServerResponseException) {
        throw ApiCallException(error.response.status.value, problem(error.response.bodyAsText(), error.message))
    }

    private fun problem(body: String, fallback: String): String =
        runCatching { json.decodeFromString<ApiProblemDto>(body).detail?.takeIf(String::isNotBlank) }.getOrNull() ?: fallback

    companion object {
        fun create(accessTokens: AccessTokenProvider? = null, languageTag: String = platformLanguageTag()): KtorLogbookApi {
            val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
            val client = HttpClient {
                expectSuccess = true
                install(ContentNegotiation) { json(json) }
            }
            return KtorLogbookApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}
