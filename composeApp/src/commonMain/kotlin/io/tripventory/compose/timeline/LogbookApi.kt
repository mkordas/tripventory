package io.tripventory.compose.timeline

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.delete
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.tripventory.shared.api.PrivateMemoriesDto
import io.tripventory.shared.api.PrivateMemoryDto
import io.tripventory.shared.api.SavePrivateMemoryDto
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.apiCallException
import io.tripventory.compose.platformApiBaseUrl
import io.tripventory.compose.platformLanguageTag
import io.tripventory.compose.withAccessTokenRetry
import io.tripventory.shared.api.LogbookEraDto
import io.tripventory.shared.api.LogbookPageDto
import io.tripventory.shared.api.OnThisDayPageDto
import kotlinx.serialization.json.Json

interface LogbookApi {
    /** One newest-first page; [cursor] is the previous page's `nextCursor`, [year] narrows to one calendar year. */
    suspend fun page(cursor: String?, year: Int?, limit: Int = 30): LogbookPageDto

    /** The dated years of the user's history, oldest first (the Overview Era scrubber); the first page always carries them. */
    suspend fun eras(): List<LogbookEraDto> = page(cursor = null, year = null, limit = 1).eras

    /** Prior-year events on [date]'s month/day (the device's local ISO date); empty when nothing matches. */
    suspend fun onThisDay(date: String, cursor: String? = null, limit: Int = 30): OnThisDayPageDto = throw UnsupportedOperationException("On this day is not supported by this API")
}

class KtorLogbookApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en"
) : LogbookApi {
    private val memoriesUrl get() = "$baseUrl/api/v1/account/memories"

    internal suspend fun memories(): PrivateMemoriesDto = call { token ->
        http.get(memoriesUrl) {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }.body()
    }

    internal suspend fun saveMemory(id: String, request: SavePrivateMemoryDto): PrivateMemoryDto = call { token ->
        http.put("$memoriesUrl/$id") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    internal suspend fun deleteMemory(id: String, version: Long) {
        call { token ->
            http.delete("$memoriesUrl/$id") {
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                parameter("expectedVersion", version)
            }
        }
    }


    override suspend fun page(cursor: String?, year: Int?, limit: Int): LogbookPageDto = call { token ->
        http.get("$baseUrl/api/v1/logbook") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            parameter("limit", limit)
            cursor?.let { parameter("cursor", it) }
            year?.let { parameter("year", it) }
        }.body()
    }

    override suspend fun onThisDay(date: String, cursor: String?, limit: Int): OnThisDayPageDto = call { token ->
        http.get("$baseUrl/api/v1/logbook/on-this-day") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            parameter("date", date)
            parameter("limit", limit)
            cursor?.let { parameter("cursor", it) }
        }.body()
    }

    private suspend fun <T> call(block: suspend (token: String?) -> T): T = try {
        withAccessTokenRetry(accessTokens, block)
    } catch (error: ClientRequestException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } catch (error: ServerResponseException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    }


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
