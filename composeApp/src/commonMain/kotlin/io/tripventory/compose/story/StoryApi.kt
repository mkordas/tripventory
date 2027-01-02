package io.tripventory.compose.story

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
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.apiCallException
import io.tripventory.compose.platformApiBaseUrl
import io.tripventory.compose.platformLanguageTag
import io.tripventory.compose.withAccessTokenRetry
import io.tripventory.shared.api.CityEquivalentDto
import io.tripventory.shared.api.CreateStoryDraftRequestDto
import io.tripventory.shared.api.DismissInferredBaseRequestDto
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryCommitResponseDto
import io.tripventory.shared.api.TimelineImportReceiptDto
import io.tripventory.shared.api.TimelineUndoResultDto
import io.tripventory.shared.api.StoryDraftDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.StoryRecomputeRequestDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.TravelBaseDto
import io.tripventory.shared.api.TravelContextDto
import io.tripventory.shared.api.ExchangeFile
import io.tripventory.shared.api.ExchangePreview
import io.tripventory.shared.api.TravelParserStatusDto
import io.tripventory.shared.api.UpdateJourneyRequestDto
import io.tripventory.shared.api.UpdateStoryDraftRequestDto
import io.tripventory.shared.api.UpdateTravelContextRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkResponseDto
import kotlinx.serialization.json.Json

/** Client interface covering Travel Story, drafts, journeys, Travel Context, and OD-64 city equivalents. */
interface StoryApi {
    suspend fun previewExchange(file: ExchangeFile): ExchangePreview = error("Exchange unavailable")
    suspend fun exportExchange(format: String): ExchangeFile = error("Exchange unavailable")
    suspend fun status(): TravelParserStatusDto
    suspend fun parse(request: StoryParseRequestDto): StoryReconstructionDto
    suspend fun recompute(request: StoryRecomputeRequestDto): StoryReconstructionDto
    suspend fun commit(request: StoryCommitRequestDto): StoryCommitResponseDto
    suspend fun commitTimeline(request: StoryCommitRequestDto): StoryCommitResponseDto = error("Timeline import unavailable")
    suspend fun timelineReceipts(): List<TimelineImportReceiptDto> = error("Timeline receipts unavailable")
    suspend fun undoTimeline(operationId: String): TimelineUndoResultDto = error("Timeline undo unavailable")

    suspend fun createDraft(request: CreateStoryDraftRequestDto): StoryDraftDto
    suspend fun getActiveDraft(): StoryDraftDto?
    suspend fun getDraft(draftId: String): StoryDraftDto
    suspend fun updateDraft(draftId: String, request: UpdateStoryDraftRequestDto): StoryDraftDto
    suspend fun uploadChunk(draftId: String, request: UploadStoryAudioChunkRequestDto): UploadStoryAudioChunkResponseDto
    suspend fun retryChunk(draftId: String, chunkIndex: Int): UploadStoryAudioChunkResponseDto
    suspend fun finalizeDraft(draftId: String, allowPartial: Boolean = false): StoryDraftDto
    suspend fun parseDraft(draftId: String, hemisphereHint: String? = null, allowPartial: Boolean = false): StoryReconstructionDto
    suspend fun deleteDraft(draftId: String)

    suspend fun listJourneys(): List<SavedJourneyDto>
    suspend fun getJourney(journeyId: String): SavedJourneyDto
    suspend fun updateJourney(journeyId: String, request: UpdateJourneyRequestDto): SavedJourneyDto
    suspend fun deleteJourney(journeyId: String, deleteCreatedActivities: Boolean)
    suspend fun restoreJourney(journeyId: String, restoreCreatedActivities: Boolean = true): SavedJourneyDto

    suspend fun getTravelContext(): TravelContextDto
    suspend fun updateBirth(request: UpdateTravelContextRequestDto): TravelContextDto
    suspend fun saveBase(request: TravelBaseDto): TravelContextDto
    suspend fun deleteBase(baseId: String): TravelContextDto
    suspend fun dismissSuggestedBase(request: DismissInferredBaseRequestDto): TravelContextDto

    suspend fun lookupCityEquivalents(cityIds: List<String>): List<CityEquivalentDto>

    fun close() {}
}

class KtorStoryApi private constructor(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider?,
    private val languageTag: String,
    private val storyScope: StoryScope?,
    private val ownsHttp: Boolean,
) : StoryApi {
    constructor(http: HttpClient, baseUrl: String, accessTokens: AccessTokenProvider? = null, languageTag: String = "en") :
        this(http, baseUrl, accessTokens, languageTag, null, true)

    /** The root client owns the shared transport; a route-bound clone never closes it. */
    internal fun forStoryScope(scope: StoryScope): KtorStoryApi {
        check(storyScope == null) { "A scoped story client cannot be rebound" }
        check(scope.owns(accessTokens)) { "Story scope must use the root login provider" }
        return KtorStoryApi(http, baseUrl, accessTokens, languageTag, scope, false)
    }

    override fun close() {
        if (ownsHttp) http.close()
    }

    override suspend fun previewExchange(file: ExchangeFile): ExchangePreview = call { token ->
        http.post("$baseUrl/api/v1/stories/exchange/preview") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(file)
        }.body()
    }

    override suspend fun exportExchange(format: String): ExchangeFile = call { token ->
        http.get("$baseUrl/api/v1/stories/exchange/$format") { auth(token) }.body()
    }

    override suspend fun status(): TravelParserStatusDto = call { token ->
        http.get("$baseUrl/api/v1/stories/status") { auth(token) }.body()
    }

    override suspend fun parse(request: StoryParseRequestDto): StoryReconstructionDto = call { token ->
        http.post("$baseUrl/api/v1/stories/parse") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun recompute(request: StoryRecomputeRequestDto): StoryReconstructionDto = call { token ->
        http.post("$baseUrl/api/v1/stories/recompute") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun commit(request: StoryCommitRequestDto): StoryCommitResponseDto = call { token ->
        http.post("$baseUrl/api/v1/stories/commit") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun commitTimeline(request: StoryCommitRequestDto): StoryCommitResponseDto = call { token ->
        http.post("$baseUrl/api/v1/stories/timeline/commit") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun timelineReceipts(): List<TimelineImportReceiptDto> = call { token ->
        http.get("$baseUrl/api/v1/stories/timeline/receipts") { auth(token) }.body()
    }

    override suspend fun undoTimeline(operationId: String): TimelineUndoResultDto = call { token ->
        http.post("$baseUrl/api/v1/stories/timeline/receipts/$operationId/undo") { auth(token) }.body()
    }

    override suspend fun createDraft(request: CreateStoryDraftRequestDto): StoryDraftDto = call { token ->
        http.post("$baseUrl/api/v1/stories/drafts") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun getActiveDraft(): StoryDraftDto? = call { token ->
        val response = http.get("$baseUrl/api/v1/stories/drafts/active") { auth(token) }
        if (response.status == HttpStatusCode.NoContent) null else response.body()
    }

    override suspend fun getDraft(draftId: String): StoryDraftDto = call { token ->
        http.get("$baseUrl/api/v1/stories/drafts/$draftId") { auth(token) }.body()
    }

    override suspend fun updateDraft(draftId: String, request: UpdateStoryDraftRequestDto): StoryDraftDto = call { token ->
        http.put("$baseUrl/api/v1/stories/drafts/$draftId") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun uploadChunk(draftId: String, request: UploadStoryAudioChunkRequestDto): UploadStoryAudioChunkResponseDto = call { token ->
        http.post("$baseUrl/api/v1/stories/drafts/$draftId/chunks") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun retryChunk(draftId: String, chunkIndex: Int): UploadStoryAudioChunkResponseDto = call { token ->
        http.post("$baseUrl/api/v1/stories/drafts/$draftId/chunks/$chunkIndex/retry") {
            auth(token)
        }.body()
    }

    override suspend fun finalizeDraft(draftId: String, allowPartial: Boolean): StoryDraftDto = call { token ->
        http.post("$baseUrl/api/v1/stories/drafts/$draftId/finalize") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(io.tripventory.shared.api.FinalizeStoryDraftRequestDto(allowPartial = allowPartial))
        }.body()
    }

    override suspend fun parseDraft(draftId: String, hemisphereHint: String?, allowPartial: Boolean): StoryReconstructionDto = call { token ->
        http.post("$baseUrl/api/v1/stories/drafts/$draftId/parse") {
            auth(token)
            if (hemisphereHint != null) parameter("hemisphereHint", hemisphereHint)
            if (allowPartial) parameter("allowPartial", true)
        }.body()
    }

    override suspend fun deleteDraft(draftId: String) {
        call { token ->
            http.delete("$baseUrl/api/v1/stories/drafts/$draftId") { auth(token) }
        }
    }

    override suspend fun listJourneys(): List<SavedJourneyDto> = call { token ->
        http.get("$baseUrl/api/v1/journeys") { auth(token) }.body()
    }

    override suspend fun getJourney(journeyId: String): SavedJourneyDto = call { token ->
        http.get("$baseUrl/api/v1/journeys/$journeyId") { auth(token) }.body()
    }

    override suspend fun updateJourney(journeyId: String, request: UpdateJourneyRequestDto): SavedJourneyDto = call { token ->
        http.put("$baseUrl/api/v1/journeys/$journeyId") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun deleteJourney(journeyId: String, deleteCreatedActivities: Boolean) {
        call { token ->
            http.delete("$baseUrl/api/v1/journeys/$journeyId") {
                auth(token); parameter("deleteCreatedActivities", deleteCreatedActivities)
            }
        }
    }

    override suspend fun restoreJourney(journeyId: String, restoreCreatedActivities: Boolean): SavedJourneyDto = call { token ->
        http.post("$baseUrl/api/v1/journeys/$journeyId/restore") {
            auth(token); parameter("restoreCreatedActivities", restoreCreatedActivities)
        }.body()
    }

    override suspend fun getTravelContext(): TravelContextDto = call { token ->
        http.get("$baseUrl/api/v1/account/travel-context") { auth(token) }.body()
    }

    override suspend fun updateBirth(request: UpdateTravelContextRequestDto): TravelContextDto = call { token ->
        http.put("$baseUrl/api/v1/account/travel-context/birth") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun saveBase(request: TravelBaseDto): TravelContextDto = call { token ->
        http.post("$baseUrl/api/v1/account/travel-context/bases") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun deleteBase(baseId: String): TravelContextDto = call { token ->
        http.delete("$baseUrl/api/v1/account/travel-context/bases/$baseId") { auth(token) }.body()
    }

    override suspend fun dismissSuggestedBase(request: DismissInferredBaseRequestDto): TravelContextDto = call { token ->
        http.post("$baseUrl/api/v1/account/travel-context/suggested-bases/dismiss") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun lookupCityEquivalents(cityIds: List<String>): List<CityEquivalentDto> {
        if (cityIds.isEmpty()) return emptyList()
        return call { token ->
            http.get("$baseUrl/api/v1/places/city-equivalents") {
                auth(token); parameter("cityIds", cityIds.joinToString(","))
            }.body()
        }
    }

    private fun HttpRequestBuilder.auth(token: String?) {
        token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        header(HttpHeaders.AcceptLanguage, languageTag)
    }

    private suspend fun <T> call(block: suspend (token: String?) -> T): T = try {
        val scope = storyScope
        if (scope == null) withAccessTokenRetry(accessTokens, block) else {
            scope.ensureCurrent()
            withAccessTokenRetry(scope.tokens) { token ->
                scope.ensureCurrent()
                try { block(token) } finally { scope.ensureCurrent() }
            }
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: io.tripventory.compose.ApiCallException) {
        throw error
    } catch (error: ClientRequestException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } catch (error: ServerResponseException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } catch (error: Error) {
        throw error
    } catch (error: Throwable) {
        // Wrap platform transport errors (e.g., WasmJS JsException on CORS/network failures)
        // so callers' Exception catches release loading state instead of crashing the scope.
        throw io.tripventory.compose.ApiCallException(0, error.message ?: "")
    } finally {
        storyScope?.ensureCurrent()
    }

    companion object {
        fun create(accessTokens: AccessTokenProvider? = null, languageTag: String = platformLanguageTag()): KtorStoryApi {
            val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
            val client = HttpClient {
                expectSuccess = true
                install(ContentNegotiation) { json(json) }
            }
            return KtorStoryApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}
