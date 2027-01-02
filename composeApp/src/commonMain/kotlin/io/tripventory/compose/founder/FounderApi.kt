package io.tripventory.compose.founder

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.apiCallException
import io.tripventory.compose.observeConnectivity
import io.tripventory.compose.platformApiBaseUrl
import io.tripventory.compose.withAccessTokenRetry
import io.tripventory.shared.api.AcceptFounderPackTextRequestDto
import io.tripventory.shared.api.CheckFounderFactRequestDto
import io.tripventory.shared.api.CopyFounderJourneyRequestDto
import io.tripventory.shared.api.CreateFounderSubjectRequestDto
import io.tripventory.shared.api.FounderCompareDto
import io.tripventory.shared.api.FounderGuideDto
import io.tripventory.shared.api.FounderMarkedPlacesDto
import io.tripventory.shared.api.FounderPackDto
import io.tripventory.shared.api.FounderPlaceDto
import io.tripventory.shared.api.FounderProfileDto
import io.tripventory.shared.api.FounderProgressDto
import io.tripventory.shared.api.FounderSaveAllResultDto
import io.tripventory.shared.api.FounderStudioDto
import io.tripventory.shared.api.FounderStudioPlaceDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderTransitionRequestDto
import io.tripventory.shared.api.FounderViewerPreferenceDto
import io.tripventory.shared.api.RevokeFounderFactRequestDto
import io.tripventory.shared.api.SaveFounderCollectionRequestDto
import io.tripventory.shared.api.SaveFounderDraftRequestDto
import io.tripventory.shared.api.SaveFounderStopsRequestDto
import io.tripventory.shared.api.SetFounderMarkRequestDto
import io.tripventory.shared.api.SetFounderMetricRequestDto
import io.tripventory.shared.api.TravelPlanDto
import kotlinx.serialization.json.Json

/** Published founder content, sent without the traveller's token. */
internal interface FounderPublicApi {
    suspend fun profile(): FounderProfileDto
    suspend fun place(id: String): FounderPlaceDto
    suspend fun guide(section: FounderSection, slug: String): FounderGuideDto
    suspend fun markedPlaces(): FounderMarkedPlacesDto
}

/** The signed-in traveller's own actions. */
internal interface FounderTravellerApi {
    suspend fun compare(): FounderCompareDto
    suspend fun progress(slug: String): FounderProgressDto
    suspend fun saveAll(slug: String, request: SaveFounderCollectionRequestDto): FounderSaveAllResultDto
    suspend fun preference(): FounderViewerPreferenceDto
    suspend fun savePreference(value: FounderViewerPreferenceDto): FounderViewerPreferenceDto
    suspend fun copyJourney(slug: String, request: CopyFounderJourneyRequestDto): TravelPlanDto
    suspend fun plans(): List<TravelPlanDto>
    suspend fun deletePlan(id: String)
}

/** Founder only; the server checks the account on every call. */
internal interface FounderStudioApi {
    suspend fun access(): Boolean
    suspend fun overview(): FounderStudioDto
    suspend fun importStarter(): FounderSubjectDto
    suspend fun pack(): FounderPackDto
    suspend fun acceptPack(item: String, locale: String, request: AcceptFounderPackTextRequestDto): FounderSubjectDto
    suspend fun feature(subjectId: String, featured: Boolean): FounderStudioDto
    suspend fun setMetric(request: SetFounderMetricRequestDto): FounderStudioDto
    suspend fun studioPlace(id: String): FounderStudioPlaceDto
    suspend fun setMark(placeId: String, request: SetFounderMarkRequestDto): FounderStudioPlaceDto
    suspend fun checkFact(placeId: String, request: CheckFounderFactRequestDto): FounderStudioPlaceDto
    suspend fun revokeFact(id: String, request: RevokeFounderFactRequestDto)
    suspend fun create(request: CreateFounderSubjectRequestDto): FounderSubjectDto
    suspend fun saveDraft(subjectId: String, request: SaveFounderDraftRequestDto): FounderSubjectDto
    suspend fun saveStops(subjectId: String, request: SaveFounderStopsRequestDto): FounderSubjectDto
    suspend fun withdraw(subjectId: String): FounderSubjectDto
    suspend fun approve(revisionId: String, request: FounderTransitionRequestDto): FounderSubjectDto
    suspend fun publish(revisionId: String, request: FounderTransitionRequestDto): FounderSubjectDto
    suspend fun discard(revisionId: String, expectedRowVersion: Long): FounderSubjectDto
}

internal interface FounderApi : FounderPublicApi, FounderTravellerApi, FounderStudioApi

internal class KtorFounderApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider?,
    private val language: String,
) : FounderApi {
    private val public = "$baseUrl/api/v1/public/web/founder"
    private val traveller = "$baseUrl/api/v1/founder"
    private val studio = "$traveller/studio"

    fun close() = http.close()

    override suspend fun profile(): FounderProfileDto = open { http.get(public) { lang() }.body() }
    override suspend fun place(id: String): FounderPlaceDto = open { http.get("$public/places/${id.encodeURLPathPart()}") { lang() }.body() }
    override suspend fun guide(section: FounderSection, slug: String): FounderGuideDto =
        open { http.get("$public/${section.apiPath}/${slug.encodeURLPathPart()}") { lang() }.body() }
    override suspend fun markedPlaces(): FounderMarkedPlacesDto = open { http.get("$public/marks").body() }

    override suspend fun compare(): FounderCompareDto = signed { http.get("$traveller/compare") { auth(it) }.body() }
    override suspend fun progress(slug: String): FounderProgressDto =
        signed { http.get("$traveller/collections/${slug.encodeURLPathPart()}/progress") { auth(it) }.body() }
    override suspend fun saveAll(slug: String, request: SaveFounderCollectionRequestDto): FounderSaveAllResultDto =
        signed { http.post("$traveller/collections/${slug.encodeURLPathPart()}/save-all") { auth(it); json(request) }.body() }
    override suspend fun preference(): FounderViewerPreferenceDto = signed { http.get("$traveller/preference") { auth(it) }.body() }
    override suspend fun savePreference(value: FounderViewerPreferenceDto): FounderViewerPreferenceDto =
        signed { http.put("$traveller/preference") { auth(it); json(value) }.body() }
    override suspend fun copyJourney(slug: String, request: CopyFounderJourneyRequestDto): TravelPlanDto =
        signed { http.post("$traveller/journeys/${slug.encodeURLPathPart()}/copy") { auth(it); json(request) }.body() }
    override suspend fun plans(): List<TravelPlanDto> = signed { http.get("$baseUrl/api/v1/travel-plans") { auth(it) }.body() }
    override suspend fun deletePlan(id: String) { signed { http.delete("$baseUrl/api/v1/travel-plans/${id.encodeURLPathPart()}") { auth(it) } } }

    override suspend fun access(): Boolean = signed { http.get("$studio/access") { auth(it) }.body() }
    override suspend fun overview(): FounderStudioDto = signed { http.get(studio) { auth(it) }.body() }
    override suspend fun importStarter(): FounderSubjectDto = signed { http.post("$studio/starter") { auth(it) }.body() }
    override suspend fun pack(): FounderPackDto = signed { http.get("$studio/pack") { auth(it) }.body() }
    override suspend fun acceptPack(item: String, locale: String, request: AcceptFounderPackTextRequestDto): FounderSubjectDto =
        signed { http.post("$studio/pack/${item.encodeURLPathPart()}/$locale") { auth(it); json(request) }.body() }
    override suspend fun feature(subjectId: String, featured: Boolean): FounderStudioDto =
        signed { http.put(subject(subjectId, "featured")) { auth(it); parameter("featured", featured) }.body() }
    override suspend fun setMetric(request: SetFounderMetricRequestDto): FounderStudioDto =
        signed { http.put("$studio/metrics") { auth(it); json(request) }.body() }
    override suspend fun studioPlace(id: String): FounderStudioPlaceDto = signed { http.get(place(id, "")) { auth(it) }.body() }
    override suspend fun setMark(placeId: String, request: SetFounderMarkRequestDto): FounderStudioPlaceDto =
        signed { http.put(place(placeId, "/marks")) { auth(it); json(request) }.body() }
    override suspend fun checkFact(placeId: String, request: CheckFounderFactRequestDto): FounderStudioPlaceDto =
        signed { http.post(place(placeId, "/facts")) { auth(it); json(request) }.body() }
    override suspend fun revokeFact(id: String, request: RevokeFounderFactRequestDto) {
        signed { http.post("$studio/facts/${id.encodeURLPathPart()}/revoke") { auth(it); json(request) } }
    }
    override suspend fun create(request: CreateFounderSubjectRequestDto): FounderSubjectDto =
        signed { http.post("$studio/subjects") { auth(it); json(request) }.body() }
    override suspend fun saveDraft(subjectId: String, request: SaveFounderDraftRequestDto): FounderSubjectDto =
        signed { http.put(subject(subjectId, "draft")) { auth(it); json(request) }.body() }
    override suspend fun saveStops(subjectId: String, request: SaveFounderStopsRequestDto): FounderSubjectDto =
        signed { http.put(subject(subjectId, "stops")) { auth(it); json(request) }.body() }
    override suspend fun withdraw(subjectId: String): FounderSubjectDto = signed { http.post(subject(subjectId, "withdraw")) { auth(it) }.body() }
    override suspend fun approve(revisionId: String, request: FounderTransitionRequestDto): FounderSubjectDto =
        signed { http.post(revision(revisionId) + "/approve") { auth(it); json(request) }.body() }
    override suspend fun publish(revisionId: String, request: FounderTransitionRequestDto): FounderSubjectDto =
        signed { http.post(revision(revisionId) + "/publish") { auth(it); json(request) }.body() }
    override suspend fun discard(revisionId: String, expectedRowVersion: Long): FounderSubjectDto =
        signed { http.delete(revision(revisionId)) { auth(it); parameter("expectedRowVersion", expectedRowVersion) }.body() }

    private fun place(id: String, tail: String) = "$studio/places/${id.encodeURLPathPart()}$tail"
    private fun subject(id: String, tail: String) = "$studio/subjects/${id.encodeURLPathPart()}/$tail"
    private fun revision(id: String) = "$studio/revisions/${id.encodeURLPathPart()}"

    private fun HttpRequestBuilder.lang() {
        parameter("lang", language)
        header(HttpHeaders.AcceptLanguage, language)
    }

    private fun HttpRequestBuilder.auth(token: String?) {
        token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        lang()
    }

    private inline fun <reified T : Any> HttpRequestBuilder.json(body: T) {
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun <T> signed(block: suspend (String?) -> T): T = open { withAccessTokenRetry(accessTokens, block) }

    private suspend fun <T> open(block: suspend () -> T): T = try {
        block()
    } catch (error: ClientRequestException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } catch (error: ServerResponseException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    }

    companion object {
        fun create(accessTokens: AccessTokenProvider?, language: String): KtorFounderApi = KtorFounderApi(
            HttpClient {
                expectSuccess = true
                observeConnectivity()
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
            },
            platformApiBaseUrl(), accessTokens, language,
        )
    }
}
