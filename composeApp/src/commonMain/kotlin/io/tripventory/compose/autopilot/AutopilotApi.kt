package io.tripventory.compose.autopilot

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.platformApiBaseUrl
import io.tripventory.shared.api.AutoVisitStatusDto
import io.tripventory.shared.api.AutoVisitSuppressionDto
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.api.AutopilotQualityCounterRequestDto
import io.tripventory.shared.api.CreateTravelTogetherInviteRequestDto
import io.tripventory.shared.api.CreateTravelTogetherShareRequestDto
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.api.FlightSplitResponseDto
import io.tripventory.shared.api.MergeRoadTripsRequestDto
import io.tripventory.shared.api.PublicTravelTogetherViewDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.shared.api.TravelTogetherInviteResponseDto
import io.tripventory.shared.api.TravelTogetherShareDto
import io.tripventory.shared.api.UpdateRoadTripMetadataRequestDto
import io.tripventory.shared.api.UpsertRoadTripSegmentsRequestDto
import kotlinx.serialization.json.Json

interface AutopilotApi {
    suspend fun getPreferences(): AutopilotPreferencesDto
    suspend fun updatePreferences(prefs: AutopilotPreferencesDto): AutopilotPreferencesDto
    suspend fun recordQualityCounter(req: AutopilotQualityCounterRequestDto)
    suspend fun getAutoVisitStatus(): AutoVisitStatusDto
    suspend fun listSuppressions(): List<AutoVisitSuppressionDto>
    suspend fun clearSuppression(geoEntityId: String)
    suspend fun resetSuppressions()
    suspend fun revokeAllAutoVisits()
    suspend fun listSegments(tripId: String): List<RoadTripSegmentDto>
    suspend fun upsertSegments(tripId: String, segments: List<RoadTripSegmentDto>): List<RoadTripSegmentDto>
    suspend fun updateTripMetadata(tripId: String, req: UpdateRoadTripMetadataRequestDto)
    suspend fun splitTrip(tripId: String, req: SplitRoadTripRequestDto): Map<String, String>
    suspend fun mergeTrips(req: MergeRoadTripsRequestDto): Map<String, String>
    suspend fun flightSplit(tripId: String, req: FlightSplitRequestDto): FlightSplitResponseDto
    suspend fun undoLastOp(tripId: String)
    suspend fun listShares(): List<TravelTogetherShareDto>
    suspend fun createShare(req: CreateTravelTogetherShareRequestDto): TravelTogetherShareDto
    suspend fun createInvite(shareId: String, req: CreateTravelTogetherInviteRequestDto): TravelTogetherInviteResponseDto
    suspend fun revokeShare(shareId: String)
    suspend fun readPublicShare(token: String): PublicTravelTogetherViewDto
}

class KtorAutopilotApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en"
) : AutopilotApi {
    override suspend fun getPreferences(): AutopilotPreferencesDto = call { t ->
        http.get("$baseUrl/api/v1/autopilot/preferences") { auth(t) }.body()
    }

    override suspend fun updatePreferences(prefs: AutopilotPreferencesDto): AutopilotPreferencesDto = call { t ->
        http.put("$baseUrl/api/v1/autopilot/preferences") {
            auth(t); contentType(ContentType.Application.Json); setBody(prefs)
        }.body()
    }

    override suspend fun recordQualityCounter(req: AutopilotQualityCounterRequestDto) {
        call { t ->
            http.post("$baseUrl/api/v1/autopilot/quality-counters") {
                auth(t); contentType(ContentType.Application.Json); setBody(req)
            }
        }
    }

    override suspend fun getAutoVisitStatus(): AutoVisitStatusDto = call { t ->
        http.get("$baseUrl/api/v1/visits/auto/status") { auth(t) }.body()
    }

    override suspend fun listSuppressions(): List<AutoVisitSuppressionDto> = call { t ->
        http.get("$baseUrl/api/v1/visits/auto/suppressions") { auth(t) }.body()
    }

    override suspend fun clearSuppression(geoEntityId: String) {
        call { t -> http.delete("$baseUrl/api/v1/visits/auto/suppressions/$geoEntityId") { auth(t) } }
    }

    override suspend fun resetSuppressions() {
        call { t -> http.post("$baseUrl/api/v1/visits/auto/suppressions/reset") { auth(t) } }
    }

    override suspend fun revokeAllAutoVisits() {
        call { t -> http.post("$baseUrl/api/v1/visits/auto/revoke-all") { auth(t) } }
    }

    override suspend fun listSegments(tripId: String): List<RoadTripSegmentDto> = call { t ->
        http.get("$baseUrl/api/v1/road-trips/$tripId/segments") { auth(t) }.body()
    }

    override suspend fun upsertSegments(tripId: String, segments: List<RoadTripSegmentDto>): List<RoadTripSegmentDto> = call { t ->
        http.put("$baseUrl/api/v1/road-trips/$tripId/segments") {
            auth(t); contentType(ContentType.Application.Json); setBody(UpsertRoadTripSegmentsRequestDto(segments))
        }.body()
    }

    override suspend fun updateTripMetadata(tripId: String, req: UpdateRoadTripMetadataRequestDto) {
        call { t ->
            http.patch("$baseUrl/api/v1/road-trips/$tripId/metadata") {
                auth(t); contentType(ContentType.Application.Json); setBody(req)
            }
        }
    }

    override suspend fun splitTrip(tripId: String, req: SplitRoadTripRequestDto): Map<String, String> = call { t ->
        http.post("$baseUrl/api/v1/road-trips/$tripId/split") {
            auth(t); contentType(ContentType.Application.Json); setBody(req)
        }.body()
    }

    override suspend fun mergeTrips(req: MergeRoadTripsRequestDto): Map<String, String> = call { t ->
        http.post("$baseUrl/api/v1/road-trips/merge") {
            auth(t); contentType(ContentType.Application.Json); setBody(req)
        }.body()
    }

    override suspend fun flightSplit(tripId: String, req: FlightSplitRequestDto): FlightSplitResponseDto = call { t ->
        http.post("$baseUrl/api/v1/road-trips/$tripId/flight-split") {
            auth(t); contentType(ContentType.Application.Json); setBody(req)
        }.body()
    }

    override suspend fun undoLastOp(tripId: String) {
        call { t -> http.post("$baseUrl/api/v1/road-trips/$tripId/undo") { auth(t) } }
    }

    override suspend fun listShares(): List<TravelTogetherShareDto> = call { t ->
        http.get("$baseUrl/api/v1/travel-together/shares") { auth(t) }.body()
    }

    override suspend fun createShare(req: CreateTravelTogetherShareRequestDto): TravelTogetherShareDto = call { t ->
        http.post("$baseUrl/api/v1/travel-together/shares") {
            auth(t); contentType(ContentType.Application.Json); setBody(req)
        }.body()
    }

    override suspend fun createInvite(shareId: String, req: CreateTravelTogetherInviteRequestDto): TravelTogetherInviteResponseDto = call { t ->
        http.post("$baseUrl/api/v1/travel-together/shares/$shareId/invites") {
            auth(t); contentType(ContentType.Application.Json); setBody(req)
        }.body()
    }

    override suspend fun revokeShare(shareId: String) {
        call { t -> http.delete("$baseUrl/api/v1/travel-together/shares/$shareId") { auth(t) } }
    }

    override suspend fun readPublicShare(token: String): PublicTravelTogetherViewDto {
        io.tripventory.compose.requireOnlineAfterToken()
        return http.get("$baseUrl/api/v1/public/travel-together") {
            header("Tripventory-Together-Token", token)
            header(HttpHeaders.AcceptLanguage, languageTag)
        }.body()
    }

    private suspend fun <T> call(block: suspend (String?) -> T): T =
        io.tripventory.compose.withAccessTokenRetry(accessTokens) { token ->
            io.tripventory.compose.requireOnlineAfterToken()
            block(token)
        }

    private fun HttpRequestBuilder.auth(token: String?) {
        header(HttpHeaders.AcceptLanguage, languageTag)
        if (!token.isNullOrBlank()) header(HttpHeaders.Authorization, "Bearer $token")
    }

    companion object {
        fun create(accessTokens: AccessTokenProvider?, languageTag: String = "en"): KtorAutopilotApi {
            val client = HttpClient {
                expectSuccess = true
                install(ContentNegotiation) {
                    json(Json { ignoreUnknownKeys = true; explicitNulls = false })
                }
            }
            return KtorAutopilotApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}
