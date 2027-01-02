package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.AppendRoadTripPointsRequestDto
import io.tripventory.shared.api.GpxPreviewDto
import io.tripventory.shared.api.HistoricalRoadTripRequestDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.api.TripUniqueContributionDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.api.TrackAppendResultDto
import kotlinx.serialization.json.Json
import kotlinx.coroutines.ensureActive

interface RoadTripApi {
    suspend fun searchCities(query: String): List<PlaceDto>
    suspend fun createHistorical(request: HistoricalRoadTripRequestDto): RoadTripDto
    suspend fun updateHistorical(tripId: String, request: HistoricalRoadTripRequestDto): RoadTripDto
    suspend fun startRecording(request: StartRoadTripRecordingRequestDto): RoadTripDto
    suspend fun appendPoints(tripId: String, points: List<RoadTripTrackPointRequestDto>): TrackAppendResultDto
    suspend fun stopRecording(tripId: String): RoadTripDto
    suspend fun listForRecordLogin(generation: GoogleLoginGeneration): List<RoadTripDto>? = null
    suspend fun list(): List<RoadTripDto>
    /** One trip with its GPS track points (for the map). */
    suspend fun get(tripId: String): RoadTripDto
    /** Countries and cities whose only atlas credit is this completed trip. */
    suspend fun uniqueContribution(tripId: String): TripUniqueContributionDto
    suspend fun delete(tripId: String)
    /** The trip as GPX 1.1 text (recorded track, or the city stops of a typed-in trip). */
    suspend fun exportGpx(tripId: String): String
    /** Parses GPX text and proposes stops; stores nothing. */
    suspend fun previewGpx(gpx: String): GpxPreviewDto
}

class KtorRoadTripApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en"
) : RoadTripApi {

    override suspend fun searchCities(query: String): List<PlaceDto> = call { token ->
        http.get("$baseUrl/api/v1/places") {
            auth(token); parameter("query", query); parameter("type", "CITY"); parameter("limit", 12)
        }.body()
    }

    override suspend fun createHistorical(request: HistoricalRoadTripRequestDto): RoadTripDto = call { token ->
        http.post("$baseUrl/api/v1/road-trips/historical") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun updateHistorical(tripId: String, request: HistoricalRoadTripRequestDto): RoadTripDto = call { token ->
        http.put("$baseUrl/api/v1/road-trips/$tripId/historical") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun startRecording(request: StartRoadTripRecordingRequestDto): RoadTripDto = call { token ->
        http.post("$baseUrl/api/v1/road-trips/recordings") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun appendPoints(tripId: String, points: List<RoadTripTrackPointRequestDto>): TrackAppendResultDto = call { token ->
        http.post("$baseUrl/api/v1/road-trips/$tripId/points") {
            auth(token); contentType(ContentType.Application.Json); setBody(AppendRoadTripPointsRequestDto(points))
        }.body()
    }

    override suspend fun stopRecording(tripId: String): RoadTripDto = call { token ->
        http.post("$baseUrl/api/v1/road-trips/$tripId/stop") { auth(token) }.body()
    }

    override suspend fun listForRecordLogin(generation: GoogleLoginGeneration): List<RoadTripDto>? {
        val provider = accessTokens as? GoogleAuthProvider ?: return null
        suspend fun checkLogin() {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (provider.loginGeneration?.value !== generation) throw kotlinx.coroutines.CancellationException("Record login changed")
        }
        checkLogin()
        try {
            val scoped = object : AccessTokenProvider {
                override suspend fun accessTokenOrNull(): String? {
                    checkLogin()
                    return provider.accessTokenOrNull().also { checkLogin() }
                }
                override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
                    checkLogin()
                    return provider.refreshAccessTokenAfterUnauthorized(failedToken).also { checkLogin() }
                }
            }
            return KtorRoadTripApi(http, baseUrl, scoped, languageTag).call { token ->
                checkLogin()
                if (token == null) throw kotlinx.coroutines.CancellationException("Record login unavailable")
                http.get("$baseUrl/api/v1/road-trips") { auth(token) }.body<List<RoadTripDto>>()
            }
        } finally {
            checkLogin()
        }
    }

    override suspend fun list(): List<RoadTripDto> = call { token -> http.get("$baseUrl/api/v1/road-trips") { auth(token) }.body() }

    override suspend fun get(tripId: String): RoadTripDto = call { token ->
        http.get("$baseUrl/api/v1/road-trips/$tripId") { auth(token); parameter("includePoints", true) }.body()
    }

    override suspend fun uniqueContribution(tripId: String): TripUniqueContributionDto = call { token ->
        http.get("$baseUrl/api/v1/road-trips/$tripId/unique-contribution") { auth(token) }.body()
    }

    override suspend fun delete(tripId: String) = call { token ->
        http.delete("$baseUrl/api/v1/road-trips/$tripId") { auth(token) }
        Unit
    }

    override suspend fun exportGpx(tripId: String): String = call { token ->
        http.get("$baseUrl/api/v1/road-trips/$tripId/gpx") { auth(token) }.bodyAsText()
    }

    override suspend fun previewGpx(gpx: String): GpxPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/road-trips/gpx/preview") {
            auth(token); contentType(ContentType.parse("application/gpx+xml")); setBody(gpx)
        }.body()
    }

    private fun HttpRequestBuilder.auth(token: String?) {
        token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        header(HttpHeaders.AcceptLanguage, languageTag)
    }

    private suspend fun <T> call(block: suspend (token: String?) -> T): T = try {
        withAccessTokenRetry(accessTokens, block)
    } catch (error: ClientRequestException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } catch (error: ServerResponseException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    }


    companion object {
        fun create(accessTokens: AccessTokenProvider? = null, languageTag: String = platformLanguageTag()): KtorRoadTripApi {
            val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
            val client = HttpClient {
                expectSuccess = true
                install(ContentNegotiation) { json(json) }
            }
            return KtorRoadTripApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}
