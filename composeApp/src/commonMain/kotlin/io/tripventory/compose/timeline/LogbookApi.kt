package io.tripventory.compose.timeline

import io.tripventory.compose.observeConnectivity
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
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.compose.OfflineMode
import kotlinx.io.IOException
import io.tripventory.compose.previewAccountNamespace
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    private val languageTag: String = "en",
    private val memoryExpectedAccount: String? = null,
    private val memoryExpectedLogin: GoogleLoginGeneration? = null
) : LogbookApi {
    private val memoriesUrl get() = "$baseUrl/api/v1/account/memories"

    internal val memoryLoginGenerations get() = (accessTokens as? GoogleAuthProvider)?.loginGeneration

    internal fun forMemoryAccount(
        accountNamespace: String,
        generation: GoogleLoginGeneration? = memoryLoginGenerations?.value,
    ): KtorLogbookApi {
        // A scoped instance must not be rebound by a stale consumer.
        if (memoryExpectedAccount != null) return this
        return KtorLogbookApi(http, baseUrl, accessTokens, languageTag, accountNamespace,
            generation?.takeIf { it.subject == accountNamespace && memoryLoginGenerations?.value === it })
    }

    internal suspend fun memories(): PrivateMemoriesDto = memoryCall { token ->
        http.get(memoriesUrl) {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }.body()
    }

    internal suspend fun saveMemory(id: String, request: SavePrivateMemoryDto): PrivateMemoryDto = memoryCall { token ->
        http.put("$memoriesUrl/$id") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    internal suspend fun deleteMemory(id: String, version: Long) {
        memoryCall { token ->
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

    // Never replay a private write after an unauthorized response. Pin the owner
    // around token acquisition and response publication, as for Settings sharing.
    private suspend fun checkMemoryAccount() {
        currentCoroutineContext().ensureActive()
        val current = when (val provider = accessTokens) {
            is GoogleAuthProvider -> memoryExpectedLogin?.takeIf {
                provider.loginGeneration?.value === it && provider.currentAccountOrNull()?.subject == it.subject
            }?.subject
            null -> previewAccountNamespace(baseUrl) ?: "local"
            else -> null
        }
        if (memoryExpectedAccount == null || current != memoryExpectedAccount) {
            throw ApiCallException(403, "Private memory account unavailable")
        }
    }

    private fun requireMemoryOnline() {
        if (OfflineMode.disconnected.value) throw IOException("Private memory is offline")
    }

    private suspend fun <T> memoryCall(block: suspend (token: String?) -> T): T {
        checkMemoryAccount()
        return try {
            requireMemoryOnline()
            val token = accessTokens?.accessTokenOrNull()
            checkMemoryAccount()
            if (accessTokens != null && token == null) throw ApiCallException(401, "Private memory account unavailable")
            requireMemoryOnline()
            block(token)
        } catch (error: ClientRequestException) {
            throw apiCallException(error.response.status.value, error.response.bodyAsText())
        } catch (error: ServerResponseException) {
            throw apiCallException(error.response.status.value, error.response.bodyAsText())
        } catch (error: Error) {
            normalizeMemoryFetchFailure(error)
        } finally {
            // Errors are also account-scoped: never retain an old draft on a
            // transport failure observed after a different owner arrived.
            checkMemoryAccount()
        }
    }

    private suspend fun <T> call(block: suspend (token: String?) -> T): T = try {
        if (memoryExpectedAccount != null) checkMemoryAccount()
        withAccessTokenRetry(accessTokens) { token ->
            if (memoryExpectedAccount != null) {
                checkMemoryAccount()
                if (accessTokens != null && token == null) throw ApiCallException(401, "Logbook account unavailable")
            }
            block(token).also { if (memoryExpectedAccount != null) checkMemoryAccount() }
        }
    } catch (error: ClientRequestException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } catch (error: ServerResponseException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } finally {
        if (memoryExpectedAccount != null) checkMemoryAccount()
    }


    companion object {
        fun create(accessTokens: AccessTokenProvider? = null, languageTag: String = platformLanguageTag()): KtorLogbookApi {
            val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
            val client = HttpClient {
                expectSuccess = true
                observeConnectivity()
                install(ContentNegotiation) { json(json) }
            }
            return KtorLogbookApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}

// Ktor Wasm commonFetch can reject with a plain Kotlin Error, not Exception.
// Treat only that transport signature as uncertain and require a fresh read.
internal fun normalizeMemoryFetchFailure(error: Error): Nothing {
    if (error::class != Error::class || error.message != "Fail to fetch") throw error
    throw IllegalStateException(error.message, error)
}
