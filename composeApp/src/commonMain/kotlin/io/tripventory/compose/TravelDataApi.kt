package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.ApiProblemDto
import io.tripventory.shared.api.CollectionDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import io.tripventory.shared.api.CollectionMemberDto
import io.tripventory.shared.api.CreateCollectionRequestDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvPreviewRequestDto
import io.tripventory.shared.api.CsvReviewRequestDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.VisitEpisodeDto
import kotlinx.serialization.json.Json

interface TravelDataApi {
    suspend fun countriesProgress(): CountryProgressDto
    suspend fun updateCountryCategoryPreferences(request: UpdateCountryCategoryPreferencesDto): CountryProgressDto
    suspend fun searchPlaces(query: String, type: String? = null): List<PlaceDto>
    suspend fun previewFlightCsv(csvText: String): CsvImportPreviewDto
    suspend fun reviewFlightCsv(batchId: String, request: CsvReviewRequestDto): CsvImportPreviewDto
    suspend fun commitFlightCsv(batchId: String): CsvImportPreviewDto
    suspend fun listVisits(): List<VisitEpisodeDto>
    suspend fun createVisit(request: CreateVisitRequestDto): VisitEpisodeDto
    suspend fun listCollections(): List<CollectionDto>
    suspend fun createCollection(request: CreateCollectionRequestDto): CollectionDto
    suspend fun listCollectionMembers(collectionId: String): List<CollectionMemberDto>
    suspend fun addCollectionMember(collectionId: String, geoEntityId: String)
    suspend fun removeCollectionMember(collectionId: String, geoEntityId: String)
}

class KtorTravelDataApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en"
) : TravelDataApi {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun countriesProgress(): CountryProgressDto = call {
        http.get("$baseUrl/api/v1/countries") { auth() }.body()
    }

    override suspend fun updateCountryCategoryPreferences(request: UpdateCountryCategoryPreferencesDto): CountryProgressDto = call {
        http.put("$baseUrl/api/v1/countries/preferences") {
            auth(); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun searchPlaces(query: String, type: String?): List<PlaceDto> = call {
        http.get("$baseUrl/api/v1/places") {
            auth(); parameter("query", query); type?.let { parameter("type", it) }; parameter("limit", 20)
        }.body()
    }

    override suspend fun previewFlightCsv(csvText: String): CsvImportPreviewDto = call {
        http.post("$baseUrl/api/v1/imports/flights/csv/preview") {
            auth(); contentType(ContentType.Application.Json); setBody(CsvPreviewRequestDto(csvText))
        }.body()
    }

    override suspend fun reviewFlightCsv(batchId: String, request: CsvReviewRequestDto): CsvImportPreviewDto = call {
        http.post("$baseUrl/api/v1/imports/flights/csv/$batchId/review") {
            auth(); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun commitFlightCsv(batchId: String): CsvImportPreviewDto = call {
        http.post("$baseUrl/api/v1/imports/flights/csv/$batchId/commit") { auth() }.body()
    }

    override suspend fun listVisits(): List<VisitEpisodeDto> = call { http.get("$baseUrl/api/v1/visits") { auth() }.body() }

    override suspend fun createVisit(request: CreateVisitRequestDto): VisitEpisodeDto = call {
        http.post("$baseUrl/api/v1/visits") { auth(); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun listCollections(): List<CollectionDto> = call { http.get("$baseUrl/api/v1/collections") { auth() }.body() }

    override suspend fun createCollection(request: CreateCollectionRequestDto): CollectionDto = call {
        http.post("$baseUrl/api/v1/collections") { auth(); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun listCollectionMembers(collectionId: String): List<CollectionMemberDto> = call {
        http.get("$baseUrl/api/v1/collections/$collectionId/members") { auth() }.body()
    }

    override suspend fun addCollectionMember(collectionId: String, geoEntityId: String) = call {
        http.put("$baseUrl/api/v1/collections/$collectionId/members/$geoEntityId") { auth() }
        Unit
    }

    override suspend fun removeCollectionMember(collectionId: String, geoEntityId: String) = call {
        http.delete("$baseUrl/api/v1/collections/$collectionId/members/$geoEntityId") { auth() }
        Unit
    }

    private suspend fun io.ktor.client.request.HttpRequestBuilder.auth() {
        accessTokens?.accessTokenOrNull()?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        header(HttpHeaders.AcceptLanguage, languageTag)
    }

    private suspend fun <T> call(block: suspend () -> T): T = try {
        block()
    } catch (error: ClientRequestException) {
        throw ApiCallException(error.response.status.value, parseProblem(error.response.bodyAsText(), error.message))
    } catch (error: ServerResponseException) {
        throw ApiCallException(error.response.status.value, parseProblem(error.response.bodyAsText(), error.message))
    }

    private fun parseProblem(body: String, fallback: String): String = runCatching {
        json.decodeFromString<ApiProblemDto>(body).detail?.takeIf(String::isNotBlank)
    }.getOrNull() ?: fallback

    companion object {
        fun create(accessTokens: AccessTokenProvider? = null, languageTag: String = platformLanguageTag()): KtorTravelDataApi {
            val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
            val client = HttpClient {
                expectSuccess = true
                install(ContentNegotiation) { json(json) }
            }
            return KtorTravelDataApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}
