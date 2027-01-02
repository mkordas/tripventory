package io.tripventory.compose

import io.tripventory.shared.countryprofile.TravellerSettingsDto
import io.tripventory.compose.motion.export.MotionExportFactsDto
import io.tripventory.shared.api.CreateMotionProjectRequestDto
import io.tripventory.shared.api.MotionProjectRevisionDto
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
import io.ktor.http.encodeURLPathPart
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import io.tripventory.shared.api.SharingCirclesResponseDto
import io.tripventory.shared.api.CircleConsentDto
import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.api.MarginaliaSummaryDto
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.api.AccountErasureResponseDto
import io.tripventory.shared.api.AirportContactPageDto
import io.tripventory.shared.api.AirportContactUnresolvedDto
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceCalendarEntryDto
import io.tripventory.shared.api.LastMemberDto
import io.tripventory.shared.api.MemoryHuntPageDto
import io.tripventory.shared.api.ProfileDto
import io.tripventory.shared.api.UpdateProfileRequestDto
import io.tripventory.shared.api.AchievementObservationDto
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.AchievementElevationExtremaDto
import io.tripventory.shared.api.AttractionAchievementDto
import io.tripventory.shared.api.ArchiveValidationResultDto
import io.tripventory.shared.api.CollectionDto
import io.tripventory.shared.api.CollectionReceiptPageDto
import io.tripventory.shared.api.ConnectOverviewDto
import io.tripventory.shared.api.CountryFlightReasonsDto
import io.tripventory.shared.api.MemberEvidenceBatchResponseDto
import io.tripventory.shared.api.MemberEvidenceRequestDto
import io.tripventory.shared.api.RevokeConnectionResponseDto
import io.tripventory.shared.api.CountryReasonsDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.api.RarestFindsDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import io.tripventory.shared.api.CollectionMemberDto
import io.tripventory.shared.api.CollectionMembersPageDto
import io.tripventory.shared.api.CreateCollectionRequestDto
import io.tripventory.shared.api.CityEquivalentDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvPreviewRequestDto
import io.tripventory.shared.api.CsvReviewRequestDto
import io.tripventory.shared.api.IcsCommitRequestDto
import io.tripventory.shared.api.IcsPassengerConfirmRequestDto
import io.tripventory.shared.api.IcsPreviewRequestDto
import io.tripventory.shared.api.ImportRevealDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.PlaceImpactDto
import io.tripventory.shared.api.PlaceImpactPlaceRequestDto
import io.tripventory.shared.api.PlaceImpactRequestDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.EditorialSightDto
import io.tripventory.shared.api.SetMemberPageDto
import io.tripventory.shared.api.RegionalCollectionDto
import io.tripventory.shared.api.SetProgressDto
import io.tripventory.shared.api.SetProgressRequestDto
import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.api.TrashedActivityDto
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.UpdateVisitRequestDto
import io.tripventory.shared.api.CreateRedactedSnapshotRequestDto
import io.tripventory.shared.api.CreatedRedactedSnapshotDto
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.api.UpdatePrivacyScopeRequestDto
import io.tripventory.shared.api.ExploreHistoryDto
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.ExploreStateFetch
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantMutationDto
import io.tripventory.shared.api.WantMutationResultDto
import io.tripventory.shared.api.ApproveEditorialMotionRevisionRequestDto
import io.tripventory.shared.api.CreateEditorialMotionProjectRequestDto
import io.tripventory.shared.api.MotionEditorialFactsRequestDto
import io.tripventory.shared.api.MotionEditorialFactsResponseDto
import io.tripventory.shared.api.MotionEditorialProjectRevisionDto
import io.tripventory.shared.api.MotionEditorialProjectsResponseDto
import io.tripventory.shared.api.MotionScriptValidationDto
import io.tripventory.shared.api.ReviseEditorialMotionProjectRequestDto
import io.tripventory.shared.api.ValidateEditorialMotionScriptRequestDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.places.PlaceSnapshotFetch
import io.ktor.client.plugins.RedirectResponseException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json

class KtorTravelDataApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en",
    private val sharingExpectedAccount: String? = null,
    private val boardingPassLogin: GoogleLoginGeneration? = null,
) : TravelDataApi {

    override fun forSharingAccount(accountNamespace: String): TravelDataApi =
        KtorTravelDataApi(http, baseUrl, accessTokens, languageTag, accountNamespace, boardingPassLogin)

    override fun forBoardingPassLogin(generation: GoogleLoginGeneration): TravelDataApi? {
        val provider = accessTokens as? GoogleAuthProvider ?: return null
        if (provider.loginGeneration?.value !== generation ||
            (boardingPassLogin != null && boardingPassLogin !== generation)) return null
        return KtorTravelDataApi(http, baseUrl, accessTokens, languageTag, sharingExpectedAccount, generation)
    }

    override suspend fun countriesProgress(): CountryProgressDto = call { token ->
        http.get("$baseUrl/api/v1/countries") { auth(token) }.body()
    }

    override suspend fun achievements(): AchievementsDto? = call { token ->
        http.get("$baseUrl/api/v1/achievements") { auth(token) }.body<AchievementsDto>()
    }

    override suspend fun marginalia(range: WrappedRange?): MarginaliaSummaryDto = sharingCall { token ->
        if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
        http.get("$baseUrl/api/v1/achievements/marginalia") {
            auth(token)
            if (range != null) {
                parameter("from", range.start.toString())
                parameter("to", range.end.toString())
            }
        }.body<MarginaliaSummaryDto>()
    }

    override suspend fun placeImpact(placeId: String, countryGeoEntityIds: Set<String>): PlaceImpactDto? = call { token ->
        http.post("$baseUrl/api/v1/achievements/place-impact") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(
                PlaceImpactRequestDto(
                    places = listOf(
                        PlaceImpactPlaceRequestDto(
                            placeId = placeId,
                            countryGeoEntityIds = countryGeoEntityIds.toList().ifEmpty { null },
                        )
                    )
                )
            )
        }.body()
    }

    override suspend fun countryReasons(): List<CountryReasonsDto> = call { token ->
        http.get("$baseUrl/api/v1/countries/reasons") { auth(token) }.body()
    }

    override suspend fun countryFlightReasons(): List<CountryFlightReasonsDto> = call { token ->
        http.get("$baseUrl/api/v1/countries/flight-reasons") { auth(token) }.body()
    }

    override suspend fun rarestFinds(): RarestFindsDto = call { token ->
        http.get("$baseUrl/api/v1/dashboard/rarest-finds") { auth(token) }.body()
    }

    override suspend fun overviewStats(year: Int?, timeZoneId: String?, through: Int?,
        from: String?, to: String?): OverviewStatsDto? = call { token ->
        http.get("$baseUrl/api/v1/dashboard/overview-stats") {
            auth(token)
            year?.let { parameter("year", it) }
            through?.let { parameter("through", it) }
            from?.let { parameter("from", it) }
            to?.let { parameter("to", it) }
            timeZoneId?.takeIf(String::isNotBlank)?.let { parameter("timeZone", it) }
        }.body<OverviewStatsDto>()
    }

    override suspend fun travelAnalytics(period: TravelAnalyticsPeriodRequest,
        compare: Boolean, timeZoneId: String?): io.tripventory.shared.api.TravelAnalyticsDto = call { token ->
        http.get("$baseUrl/api/v1/dashboard/analytics") {
            auth(token)
            analyticsParameters(period)
            parameter("compare", compare)
            timeZoneId?.let { parameter("timeZone", it) }
        }.body()
    }

    override suspend fun travelAnalyticsItems(period: TravelAnalyticsPeriodRequest,
        kind: String, status: String, cursor: String?, limit: Int): io.tripventory.shared.api.TravelAnalyticsItemsDto = call { token ->
        http.get("$baseUrl/api/v1/dashboard/analytics/items") {
            auth(token)
            analyticsParameters(period)
            parameter("kind", kind); parameter("status", status)
            cursor?.let { parameter("cursor", it) }; parameter("limit", limit)
        }.body()
    }

    override suspend fun updateCountryCategoryPreferences(request: UpdateCountryCategoryPreferencesDto): CountryProgressDto = call { token ->
        http.put("$baseUrl/api/v1/countries/preferences") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun searchPlaces(query: String, type: String?): List<PlaceDto> = call { token ->
        http.get("$baseUrl/api/v1/places") {
            auth(token); parameter("query", query); type?.let { parameter("type", it) }; parameter("limit", 20)
        }.body()
    }

    override suspend fun placeSnapshot(knownVersion: String?): PlaceSnapshotFetch = call { token ->
        requireOnlineAfterToken()
        try {
            val response = http.get("$baseUrl/api/v1/places/snapshot") {
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                knownVersion?.let { header(HttpHeaders.IfNoneMatch, "\"$it\"") }
            }
            if (response.status == HttpStatusCode.NotModified) PlaceSnapshotFetch.NotModified
            else PlaceSnapshotFetch.Updated(response.body<PlaceSnapshotDto>())
        } catch (error: RedirectResponseException) {
            if (error.response.status == HttpStatusCode.NotModified) PlaceSnapshotFetch.NotModified else throw error
        }
    }

    override suspend fun flightImportRows(
        source: io.tripventory.compose.imports.ImportSourceKind,
        batchId: String,
        state: String?,
        cursor: Int,
        limit: Int,
    ): io.tripventory.shared.api.CsvImportRowPageDto = call { token ->
        val kind = source.name.lowercase()
        http.get("$baseUrl/api/v1/imports/flights/$kind/$batchId/rows") {
            auth(token)
            state?.let { parameter("state", it) }
            parameter("cursor", cursor)
            parameter("limit", limit)
        }.body()
    }

    override suspend fun previewFlightCsv(csvText: String): CsvImportPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/imports/flights/csv/preview") {
            auth(token); contentType(ContentType.Application.Json); setBody(CsvPreviewRequestDto(csvText))
        }.body()
    }

    override suspend fun getFlightCsvPreview(batchId: String): CsvImportPreviewDto = call { token ->
        http.get("$baseUrl/api/v1/imports/flights/csv/$batchId") { auth(token) }.body()
    }

    override suspend fun reviewFlightCsv(batchId: String, request: CsvReviewRequestDto): CsvImportPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/imports/flights/csv/$batchId/review") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun resetFlightCsvReview(batchId: String): CsvImportPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/imports/flights/csv/$batchId/reset-review") { auth(token) }.body()
    }

    override suspend fun commitFlightCsv(batchId: String): CsvImportPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/imports/flights/csv/$batchId/commit") { auth(token) }.body()
    }

    override suspend fun previewFlightIcs(icsText: String): CsvImportPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/imports/flights/ics/preview") {
            auth(token); contentType(ContentType.Application.Json); setBody(IcsPreviewRequestDto(icsText))
        }.body()
    }

    override suspend fun getFlightIcsPreview(batchId: String): CsvImportPreviewDto = call { token ->
        http.get("$baseUrl/api/v1/imports/flights/ics/$batchId") { auth(token) }.body()
    }

    override suspend fun reviewFlightIcs(batchId: String, request: CsvReviewRequestDto): CsvImportPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/imports/flights/ics/$batchId/review") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun resetFlightIcsReview(batchId: String): CsvImportPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/imports/flights/ics/$batchId/reset-review") { auth(token) }.body()
    }

    override suspend fun confirmFlightIcsPassenger(batchId: String, request: IcsPassengerConfirmRequestDto): CsvImportPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/imports/flights/ics/$batchId/confirm-passenger") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun commitFlightIcs(batchId: String, request: IcsCommitRequestDto): CsvImportPreviewDto = call { token ->
        http.post("$baseUrl/api/v1/imports/flights/ics/$batchId/commit") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun importReveal(batchId: String): ImportRevealDto? = call { token ->
        http.get("$baseUrl/api/v1/imports/flights/$batchId/reveal") { auth(token) }.body<ImportRevealDto>()
    }

    override suspend fun topSightsProgress(): TopSightsProgressDto = call { token ->
        http.get("$baseUrl/api/v1/sights/top-1000/progress") { auth(token) }.body()
    }

    override suspend fun listUnescoSights(): List<SightCatalogItemDto> = call { token ->
        http.get("$baseUrl/api/v1/sights/unesco") { auth(token) }.body()
    }

    override suspend fun candidatePreview(knownRevision: String?): CandidatePreviewSnapshotDto? = call { token ->
        try {
            val response = http.get("$baseUrl/api/v1/explore/candidate-preview") {
                auth(token)
                knownRevision?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                    ?.let { header(HttpHeaders.IfNoneMatch, "\"$it\"") }
            }
            if (response.status == HttpStatusCode.NotModified) null
            else response.body<CandidatePreviewSnapshotDto>()
        } catch (error: RedirectResponseException) {
            if (error.response.status == HttpStatusCode.NotModified) null else throw error
        }
    }

    override suspend fun candidatePilotAccess(): Boolean = call { token ->
        http.get("$baseUrl/api/v1/explore/candidate-preview/pilot-access") { auth(token) }.body()
    }

    override suspend fun approvedCandidateScores(): Map<String, io.tripventory.shared.api.SightScore> = call { token ->
        http.get("$baseUrl/api/v1/explore/candidate-preview/approved-scores") { auth(token) }.body()
    }

    override suspend fun listTopSights(): List<SightCatalogItemDto> = call { token ->
        http.get("$baseUrl/api/v1/sights/top-1000") { auth(token) }.body()
    }

    override suspend fun regionalPresence(code: String): RegionalCollectionDto = call { token ->
        require(code.matches(Regex("[a-zA-Z0-9_-]{1,64}")))
        http.get("$baseUrl/api/v1/collections/regional/$code") { auth(token) }.body()
    }

    override suspend fun setProgress(collectionIds: List<String>): List<SetProgressDto> = call { token ->
        http.post("$baseUrl/api/v1/collections/progress") { auth(token); contentType(ContentType.Application.Json); setBody(SetProgressRequestDto(collectionIds)) }.body()
    }

    override suspend fun airportContacts(page: Int, size: Int): AirportContactPageDto = call { token ->
        http.get("$baseUrl/api/v1/countries/airport-contacts") {
            auth(token)
            parameter("page", page)
            parameter("size", size)
        }.body()
    }

    override suspend fun lastMembers(): List<LastMemberDto> = call { token ->
        http.get("$baseUrl/api/v1/collections/last-members") { auth(token) }.body()
    }

    override suspend fun setMembersPage(collectionId: String, filter: String, cursor: String?, limit: Int): SetMemberPageDto = call { token ->
        http.get("$baseUrl/api/v1/collections/$collectionId/members") {
            auth(token); parameter("filter", filter); parameter("limit", limit); cursor?.let { parameter("cursor", it) }
        }.body()
    }

    override suspend fun memberEvidence(
        geoEntityIds: List<String>,
        includeOtherSources: Boolean,
    ): MemberEvidenceBatchResponseDto {
        if (geoEntityIds.isEmpty()) return MemberEvidenceBatchResponseDto()
        return call { token ->
            http.post("$baseUrl/api/v1/collections/evidence") {
                auth(token)
                contentType(ContentType.Application.Json)
                setBody(MemberEvidenceRequestDto(geoEntityIds.distinct().take(50), includeOtherSources))
            }.body()
        }
    }

    override suspend fun collectionReceipt(
        collectionId: String,
        cursor: String?,
        limit: Int,
    ): CollectionReceiptPageDto? = call { token ->
        try {
            http.get("$baseUrl/api/v1/collections/$collectionId/receipt") {
                auth(token)
                parameter("limit", limit)
                cursor?.let { parameter("cursor", it) }
            }.body<CollectionReceiptPageDto>()
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.NotFound) null else throw error
        }
    }

    override suspend fun editorialSights(): List<EditorialSightDto> = call { token ->
        http.get("$baseUrl/api/v1/explore/editorial-sights") { auth(token) }.body()
    }

    override suspend fun lookupCityEquivalents(cityIds: List<String>): List<CityEquivalentDto> {
        if (cityIds.isEmpty()) return emptyList()
        return call { token ->
            requireOnlineAfterToken()
            http.get("$baseUrl/api/v1/places/city-equivalents") {
                auth(token); parameter("cityIds", cityIds.joinToString(","))
            }.body()
        }
    }

    override suspend fun entityDetail(entityId: String): EntityDetailDto? = call { token ->
        requireOnlineAfterToken()
        try {
            http.get("$baseUrl/api/v1/entities/$entityId") { auth(token) }.body<EntityDetailDto>()
        } catch (error: ClientRequestException) {
            if (error.response.status.value == 404) null else throw error
        }
    }

    override suspend fun airportKnowledge(iata: String, requestedLanguage: String?): AirportKnowledgeDto? =
        readAirportKnowledge(iata, requestedLanguage, includeDetails = false)

    override suspend fun airportBriefingKnowledge(iata: String, requestedLanguage: String?): AirportKnowledgeDto? =
        readAirportKnowledge(iata, requestedLanguage, includeDetails = true)

    private suspend fun readAirportKnowledge(iata: String, requestedLanguage: String?, includeDetails: Boolean): AirportKnowledgeDto? = call { token ->
        try {
            val response = http.get("$baseUrl/api/v1/airports/${iata.encodeURLPathPart()}/knowledge") {
                auth(token, requestedLanguage?.takeIf { it.isNotBlank() } ?: languageTag)
                if (includeDetails) parameter("includeDetails", true)
            }
            if (response.status == HttpStatusCode.NoContent) null else response.body<AirportKnowledgeDto>()
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.NotFound) null else throw error
        }
    }

    override suspend fun experienceCalendar(): List<ExperienceCalendarEntryDto> = call { token ->
        http.get("$baseUrl/api/v1/places/experience-calendar") { auth(token) }.body()
    }

    override suspend fun experienceGuide(entityId: String, languageTag: String?): ExperienceGuideDto? = call { token ->
        try {
            val response = http.get("$baseUrl/api/v1/places/$entityId/experience") {
                auth(token)
                languageTag?.takeIf { it.isNotBlank() }?.let { header(HttpHeaders.AcceptLanguage, it) }
            }
            if (response.status == HttpStatusCode.NoContent) null else response.body<ExperienceGuideDto>()
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.NotFound) null else throw error
        }
    }

    override suspend fun memoryHunt(entityId: String, cursor: String?, limit: Int): MemoryHuntPageDto = call { token ->
        http.get("$baseUrl/api/v1/entities/$entityId/memory-hunt") { auth(token); parameter("limit", limit); cursor?.let { parameter("cursor", it) } }.body()
    }

    override suspend fun attractionAchievements(attractionId: String): List<AttractionAchievementDto> = call { token ->
        http.get("$baseUrl/api/v1/sights/$attractionId/achievements") { auth(token) }.body()
    }

    override suspend fun attractionElevationExtrema(): AchievementElevationExtremaDto = call { token ->
        http.get("$baseUrl/api/v1/sights/achievement-elevations") { auth(token) }.body()
    }

    override suspend fun confirmAttractionAchievement(attractionId: String, slug: String, observation: AchievementObservationDto) = call { token ->
        http.put("$baseUrl/api/v1/sights/$attractionId/achievements/$slug/confirmation") {
            auth(token); contentType(ContentType.Application.Json); setBody(observation)
        }
        Unit
    }

    override suspend fun revokeAttractionAchievement(attractionId: String, slug: String) = call { token ->
        http.delete("$baseUrl/api/v1/sights/$attractionId/achievements/$slug/confirmation") { auth(token) }
        Unit
    }

    override suspend fun listVisits(): List<VisitEpisodeDto> = call { token -> http.get("$baseUrl/api/v1/visits") { auth(token) }.body() }

    override suspend fun listVisitTimeline(): List<VisitTimelineEntryDto> = call { token ->
        http.get("$baseUrl/api/v1/visits/timeline") { auth(token) }.body()
    }

    override suspend fun createVisit(request: CreateVisitRequestDto): VisitEpisodeDto = call { token ->
        http.post("$baseUrl/api/v1/visits") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun createVisitIdempotent(request: CreateVisitRequestDto, clientMutationId: String, expectedAccount: String?): VisitEpisodeDto = call { token ->
        currentCoroutineContext().ensureActive()
        val authProvider = accessTokens as? GoogleAuthProvider
        if (authProvider != null && (expectedAccount == null || authProvider.currentAccountOrNull()?.subject != expectedAccount)) {
            throw CancellationException("Manual visit account changed")
        }
        try {
            requireOnlineAfterToken()
            http.post("$baseUrl/api/v1/visits") {
                auth(token)
                parameter("clientMutationId", clientMutationId)
                contentType(ContentType.Application.Json)
                setBody(request)
            }.body<VisitEpisodeDto>()
        } finally {
            currentCoroutineContext().ensureActive()
            if (authProvider != null && (expectedAccount == null || authProvider.currentAccountOrNull()?.subject != expectedAccount)) {
                throw CancellationException("Manual visit account changed")
            }
        }
    }

    override suspend fun updateVisit(visitId: String, request: UpdateVisitRequestDto): VisitEpisodeDto = call { token ->
        http.patch("$baseUrl/api/v1/visits/$visitId") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun deleteVisit(visitId: String) = call { token ->
        http.delete("$baseUrl/api/v1/visits/$visitId") { auth(token) }
        Unit
    }

    override suspend fun restoreActivity(activityId: String) = call { token ->
        http.post("$baseUrl/api/v1/activities/$activityId/restore") { auth(token) }
        Unit
    }

    override suspend fun listTrash(): List<TrashedActivityDto> = call { token -> http.get("$baseUrl/api/v1/activities/trash") { auth(token) }.body() }

    override suspend fun listCollections(): List<CollectionDto> = call { token -> http.get("$baseUrl/api/v1/collections") { auth(token) }.body() }

    override suspend fun createCollection(request: CreateCollectionRequestDto): CollectionDto = call { token ->
        http.post("$baseUrl/api/v1/collections") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun collectionMembersPage(collectionId: String, cursor: String?, query: String, limit: Int): CollectionMembersPageDto = call { token ->
        http.get("$baseUrl/api/v1/collections/$collectionId/members") {
            auth(token); parameter("filter", "ALL"); parameter("limit", limit)
            cursor?.let { parameter("cursor", it) }
            if (query.isNotBlank()) parameter("q", query)
        }.body()
    }
    override suspend fun listCollectionMembers(collectionId: String): List<CollectionMemberDto> = call { token ->
        http.get("$baseUrl/api/v1/collections/$collectionId/members") { auth(token) }.body()
    }

    override suspend fun addCollectionMember(collectionId: String, geoEntityId: String) = call { token ->
        http.put("$baseUrl/api/v1/collections/$collectionId/members/$geoEntityId") { auth(token) }
        Unit
    }

    override suspend fun removeCollectionMember(collectionId: String, geoEntityId: String) = call { token ->
        http.delete("$baseUrl/api/v1/collections/$collectionId/members/$geoEntityId") { auth(token) }
        Unit
    }

    override suspend fun exportPersonalArchiveJson(): String = call { token ->
        http.get("$baseUrl/api/v1/account/export") {
            auth(token)
            parameter("format", "json")
        }.bodyAsText()
    }

    override suspend fun validatePersonalArchiveJson(rawJson: String): ArchiveValidationResultDto = call { token ->
        http.post("$baseUrl/api/v1/account/archive/validate") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(rawJson)
        }.body()
    }

    override suspend fun deleteAccount(): AccountErasureResponseDto = call { token ->
        http.delete("$baseUrl/api/v1/account") { auth(token) }.body()
    }

    override suspend fun getProfile(): ProfileDto = call { token ->
        http.get("$baseUrl/api/v1/account/profile") { auth(token) }.body()
    }

    override suspend fun updateProfile(request: UpdateProfileRequestDto): ProfileDto = call { token ->
        http.put("$baseUrl/api/v1/account/profile") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun getPrivacySettings(): PrivacySettingsResponseDto = call { token ->
        http.get("$baseUrl/api/v1/privacy") { auth(token) }.body()
    }

    override suspend fun updatePrivacyScope(
        scope: PrivacyScopeDto,
        request: UpdatePrivacyScopeRequestDto
    ): PrivacySettingsResponseDto = call { token ->
        http.put("$baseUrl/api/v1/privacy/scopes/${scope.name}") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun createRedactedSnapshot(
        request: CreateRedactedSnapshotRequestDto
    ): CreatedRedactedSnapshotDto = call { token ->
        http.post("$baseUrl/api/v1/privacy/snapshots") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun createWrappedStudioSnapshot(
        request: CreateRedactedSnapshotRequestDto
    ): CreatedRedactedSnapshotDto = call { token ->
        http.post("$baseUrl/api/v1/privacy/snapshots/wrapped-studio") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun revokeRedactedSnapshot(snapshotId: String) = call { token ->
        http.delete("$baseUrl/api/v1/privacy/snapshots/$snapshotId") { auth(token) }
        Unit
    }

    override suspend fun exploreState(knownRevision: String?): ExploreStateFetch = call { token ->
        try {
            val response = http.get("$baseUrl/api/v1/explore/state") {
                auth(token)
                knownRevision?.let { header(HttpHeaders.IfNoneMatch, "\"$it\"") }
            }
            if (response.status == HttpStatusCode.NotModified) ExploreStateFetch.NotModified
            else ExploreStateFetch.Updated(response.body<ExploreStateDto>())
        } catch (error: RedirectResponseException) {
            if (error.response.status == HttpStatusCode.NotModified) ExploreStateFetch.NotModified else throw error
        }
    }

    override suspend fun exploreHistory(revision: String, offset: Int, limit: Int): ExploreHistoryDto = call { token ->
        http.get("$baseUrl/api/v1/explore/state/history") {
            auth(token)
            parameter("revision", revision)
            parameter("offset", offset)
            parameter("limit", limit)
        }.body()
    }

    override suspend fun explorePlaceHistory(placeId: String, revision: String, offset: Int, limit: Int): ExploreHistoryDto = call { token ->
        http.get("$baseUrl/api/v1/explore/state/history") {
            auth(token)
            parameter("revision", revision)
            parameter("offset", offset)
            parameter("limit", limit)
            parameter("geoEntityId", placeId)
        }.body()
    }

    override suspend fun mutateWant(geoEntityId: String, command: WantMutationDto): WantMutationResultDto = call { token ->
        when (command.action) {
            WantAction.SET -> http.put("$baseUrl/api/v1/explore/want/$geoEntityId") {
                auth(token); contentType(ContentType.Application.Json); setBody(command)
            }.body()
            WantAction.CLEAR -> http.delete("$baseUrl/api/v1/explore/want/$geoEntityId") {
                auth(token); contentType(ContentType.Application.Json); setBody(command)
            }.body()
            WantAction.LINK, WantAction.UNLINK -> http.post("$baseUrl/api/v1/explore/want/$geoEntityId/fulfilment") {
                auth(token); contentType(ContentType.Application.Json); setBody(command)
            }.body()
            WantAction.UNDO -> http.post("$baseUrl/api/v1/explore/want/$geoEntityId/undo") {
                auth(token); contentType(ContentType.Application.Json); setBody(command)
            }.body()
            WantAction.DELETE_HISTORY -> http.delete("$baseUrl/api/v1/explore/want/$geoEntityId/history") {
                auth(token); contentType(ContentType.Application.Json); setBody(command)
            }.body()
        }
    }

    override suspend fun getConnectOverview(): ConnectOverviewDto = call { token ->
        http.get("$baseUrl/api/v1/connect/assistants") { auth(token) }.body()
    }

    override suspend fun revokeConnectConnection(connectionId: String): RevokeConnectionResponseDto = call { token ->
        http.delete("$baseUrl/api/v1/connect/assistants/$connectionId") { auth(token) }.body()
    }

    override suspend fun countryProfile(key: String): io.tripventory.shared.countryprofile.CountryProfileDto? = call { token ->
        try {
            http.get("$baseUrl/api/v1/countries/${key.encodeURLPathPart()}/profile") { auth(token) }.body()
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.NotFound) null else throw error
        }
    }

    override suspend fun fxRates(base: String, quotes: Set<String>): io.tripventory.shared.countryprofile.FxRatesResponseDto? = call { token ->
        http.get("$baseUrl/api/v1/countries/fx/rates") {
            auth(token)
            parameter("base", base)
            parameter("quotes", quotes.sorted().joinToString(","))
        }.body()
    }

    override suspend fun setCountryChecklistItem(countryKey: String, itemKey: String, completed: Boolean) {
        call { token ->
            http.put("$baseUrl/api/v1/countries/${countryKey.encodeURLPathPart()}/checklist/${itemKey.encodeURLPathPart()}") {
                auth(token)
                contentType(ContentType.Application.Json)
                setBody(mapOf("completed" to completed))
            }
        }
    }

    override suspend fun setCountrySaved(countryKey: String, saved: Boolean): Boolean = call { token ->
        val res: Map<String, Boolean> = http.put("$baseUrl/api/v1/countries/${countryKey.encodeURLPathPart()}/save") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(mapOf("saved" to saved))
        }.body()
        res["saved"] ?: saved
    }

    override suspend fun getTravellerSettings(): TravellerSettingsDto? = call { token ->
        http.get("$baseUrl/api/v1/settings/traveller") { auth(token) }.body()
    }

    override suspend fun updateTravellerSettings(
        settings: TravellerSettingsDto
    ): TravellerSettingsDto = call { token ->
        http.put("$baseUrl/api/v1/settings/traveller") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(settings)
        }.body()
    }

    override suspend fun editorialMotionAccess(): Boolean = call { token ->
        http.get("$baseUrl/api/v1/motion/editorial/projects/access") { auth(token) }.body()
    }

    override suspend fun listEditorialMotionProjects(): MotionEditorialProjectsResponseDto = call { token ->
        http.get("$baseUrl/api/v1/motion/editorial/projects") { auth(token) }.body()
    }

    override suspend fun previewEditorialMotionFacts(request: MotionEditorialFactsRequestDto): MotionEditorialFactsResponseDto = call { token ->
        http.post("$baseUrl/api/v1/motion/editorial/projects/facts") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun validateEditorialMotionScript(request: ValidateEditorialMotionScriptRequestDto): MotionScriptValidationDto = call { token ->
        http.post("$baseUrl/api/v1/motion/editorial/projects/validate") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun createEditorialMotionProject(request: CreateEditorialMotionProjectRequestDto): MotionEditorialProjectRevisionDto = call { token ->
        http.post("$baseUrl/api/v1/motion/editorial/projects") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun readEditorialMotionProject(projectId: String): MotionEditorialProjectRevisionDto = call { token ->
        http.get("$baseUrl/api/v1/motion/editorial/projects/${projectId.encodeURLPathPart()}") { auth(token) }.body()
    }

    override suspend fun readEditorialMotionRevision(projectId: String, revision: Int): MotionEditorialProjectRevisionDto = call { token ->
        http.get("$baseUrl/api/v1/motion/editorial/projects/${projectId.encodeURLPathPart()}/revisions/$revision") { auth(token) }.body()
    }

    override suspend fun reviseEditorialMotionProject(
        projectId: String,
        request: ReviseEditorialMotionProjectRequestDto,
    ): MotionEditorialProjectRevisionDto = call { token ->
        http.post("$baseUrl/api/v1/motion/editorial/projects/${projectId.encodeURLPathPart()}/revisions") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun approveEditorialMotionRevision(
        projectId: String,
        revision: Int,
        request: ApproveEditorialMotionRevisionRequestDto,
    ): MotionEditorialProjectRevisionDto = call { token ->
        http.post("$baseUrl/api/v1/motion/editorial/projects/${projectId.encodeURLPathPart()}/revisions/$revision/approve") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun deleteEditorialMotionProject(projectId: String) = call { token ->
        http.delete("$baseUrl/api/v1/motion/editorial/projects/${projectId.encodeURLPathPart()}") { auth(token) }
        Unit
    }

    override fun forLoungeAccount(accountNamespace: String, generation: GoogleLoginGeneration?): TravelDataApi? {
        val accountBound = forSharingAccount(accountNamespace)
        return if (accessTokens is GoogleAuthProvider) {
            if (generation == null || generation.subject != accountNamespace) null
            else accountBound.forBoardingPassLogin(generation)
        } else if (accessTokens == null && generation == null) accountBound else null
    }

    override suspend fun loungeAccess(includeArchived: Boolean): List<io.tripventory.shared.api.UserLoungeAccessDto> = loungeCall { token ->
        http.get("$baseUrl/api/v1/me/lounge-access") { auth(token); parameter("includeArchived", includeArchived) }.body()
    }

    override suspend fun createLoungeAccess(request: io.tripventory.shared.api.UserLoungeAccessDto): io.tripventory.shared.api.UserLoungeAccessDto = loungeCall { token ->
        requireNotNull(request.id)
        http.post("$baseUrl/api/v1/me/lounge-access") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun updateLoungeAccess(request: io.tripventory.shared.api.UserLoungeAccessDto): io.tripventory.shared.api.UserLoungeAccessDto = loungeCall { token ->
        val id = requireNotNull(request.id).encodeURLPathPart()
        requireNotNull(request.version)
        http.put("$baseUrl/api/v1/me/lounge-access/$id") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun archiveLoungeAccess(id: String) = loungeCall { token ->
        http.delete("$baseUrl/api/v1/me/lounge-access/${id.encodeURLPathPart()}") { auth(token) }
        Unit
    }

    override suspend fun loungeVisits(includeUndone: Boolean): List<io.tripventory.shared.api.UserLoungeVisitDto> = loungeCall { token ->
        http.get("$baseUrl/api/v1/me/lounge-visits") { auth(token); parameter("includeUndone", includeUndone) }.body()
    }

    override suspend fun recordLoungeVisit(request: io.tripventory.shared.api.UserLoungeVisitDto): io.tripventory.shared.api.UserLoungeVisitDto = loungeCall { token ->
        requireNotNull(request.id)
        http.post("$baseUrl/api/v1/me/lounge-visits") {
            auth(token); contentType(ContentType.Application.Json); setBody(request.copy(airportId = null, undone = false))
        }.body()
    }

    override suspend fun undoLoungeVisit(id: String) = loungeCall { token ->
        http.delete("$baseUrl/api/v1/me/lounge-visits/${id.encodeURLPathPart()}") { auth(token) }
        Unit
    }

    override suspend fun linkedBaggageReceipt(flightId: String): List<io.tripventory.shared.api.LinkedBaggageReceiptDto> = loungeCall { token ->
        http.get("$baseUrl/api/v1/community/baggage-checks/receipt/${flightId.encodeURLPathPart()}") { auth(token) }.body()
    }

    override suspend fun submitLinkedBaggage(request: io.tripventory.shared.api.BaggageCheckReportRequestDto): io.tripventory.shared.api.LinkedBaggageReceiptDto = loungeCall { token ->
        requireNotNull(request.expectedAirportId); requireNotNull(request.expectedFlightVersion); requireNotNull(request.clientMutationId)
        http.post("$baseUrl/api/v1/community/baggage-checks") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun retractLinkedBaggage(id: String) = loungeCall { token ->
        http.delete("$baseUrl/api/v1/community/baggage-checks/${id.encodeURLPathPart()}") { auth(token) }; Unit
    }

    override suspend fun briefingModerationQueue(airport: String?): List<io.tripventory.shared.api.BriefingModerationItemDto> = loungeCall { token ->
        http.get("$baseUrl/api/v1/admin/briefing-moderation") { auth(token); airport?.let { parameter("airport",it) } }.body()
    }

    override suspend fun moderateBriefingItem(kind: String,id: String,request: io.tripventory.shared.api.BriefingModerationActionDto): io.tripventory.shared.api.BriefingModerationItemDto = loungeCall { token ->
        require(kind in setOf("BAGGAGE_REPORT","WIFI_REPORT"))
        http.post("$baseUrl/api/v1/admin/briefing-moderation/${kind.encodeURLPathPart()}/${id.encodeURLPathPart()}") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun briefingFlags(): io.tripventory.shared.api.BriefingFeatureFlagsDto = loungeCall { token ->
        http.get("$baseUrl/api/v1/briefing/flags") { auth(token) }.body()
    }

    override suspend fun submitWifiReport(request: io.tripventory.shared.api.WifiSpeedReportRequestDto): io.tripventory.shared.api.WifiReportReceiptDto = loungeCall { token ->
        requireNotNull(request.clientMutationId)
        requireNotNull(request.measuredAt)
        requireNotNull(request.expectedAirportId)
        http.post("$baseUrl/api/v1/community/wifi-reports") {
            auth(token); contentType(ContentType.Application.Json); setBody(request)
        }.body()
    }

    override suspend fun wifiReportReceipts(airportId: String,networkId: String,beforeId: String?): List<io.tripventory.shared.api.WifiReportReceiptDto> = loungeCall { token ->
        http.get("$baseUrl/api/v1/community/wifi-reports/receipts") {
            auth(token); parameter("airportId",airportId); parameter("networkId",networkId); beforeId?.let { parameter("beforeId",it) }
        }.body()
    }

    override suspend fun retractWifiReport(id: String) = loungeCall { token ->
        http.delete("$baseUrl/api/v1/community/wifi-reports/${id.encodeURLPathPart()}") { auth(token) }
        Unit
    }

    private suspend fun <T> loungeCall(block: suspend (token: String?) -> T): T {
        requireNotNull(sharingExpectedAccount) { "Private lounge requests require an account binding" }
        return sharingCall { token ->
            if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
            val result = block(token)
            if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
            result
        }
    }

    override suspend fun sharingCircles(): SharingCirclesResponseDto = sharingCall { token ->
        http.get("$baseUrl/api/v1/sharing/circles") { auth(token) }.body()
    }

    override suspend fun createSharingCircle(name: String): io.tripventory.shared.api.SharingCircleDto = sharingCall { token ->
        http.post("$baseUrl/api/v1/sharing/circles") {
            auth(token); contentType(ContentType.Application.Json)
            setBody(io.tripventory.shared.api.CreateSharingCircleRequestDto(name))
        }.body()
    }

    override suspend fun deleteSharingCircle(circleId: String) = sharingCall { token ->
        http.delete("$baseUrl/api/v1/sharing/circles/${circleId.encodeURLPathPart()}") { auth(token) }
        Unit
    }

    override suspend fun grantCircleConsent(
        circleId: String,
        kind: LiveConsentKind,
        expiresAt: String?,
    ): CircleConsentDto = sharingCall { token ->
        http.put("$baseUrl/api/v1/sharing/circles/${circleId.encodeURLPathPart()}/consents/${kind.name}") {
            auth(token); contentType(ContentType.Application.Json)
            setBody(io.tripventory.shared.api.GrantCircleConsentRequestDto(expiresAt))
        }.body()
    }

    override suspend fun updateActiveCircleConsentExpiry(circleId: String, expiresAt: String,
        expectedActive: List<CircleConsentDto>) = sharingCall { token ->
        http.put("$baseUrl/api/v1/sharing/circles/${circleId.encodeURLPathPart()}/consent-expiry") {
            auth(token); contentType(ContentType.Application.Json)
            setBody(io.tripventory.shared.api.UpdateCircleConsentExpiryRequestDto(expiresAt, expectedActive))
        }
        Unit
    }

    override suspend fun revokeCircleConsent(
        circleId: String,
        kind: LiveConsentKind,
    ) = sharingCall { token ->
        http.delete("$baseUrl/api/v1/sharing/circles/${circleId.encodeURLPathPart()}/consents/${kind.name}") { auth(token) }
        Unit
    }

    override suspend fun revokeLiveLink(linkId: String) = sharingCall { token ->
        http.delete("$baseUrl/api/v1/sharing/links/${linkId.encodeURLPathPart()}") { auth(token) }
        Unit
    }

    override suspend fun revokeAllSharing() = sharingCall { token ->
        http.post("$baseUrl/api/v1/sharing/revoke-all") { auth(token) }
        Unit
    }

    override suspend fun recordHereNow(
        request: io.tripventory.shared.api.HereNowRequestDto,
    ): io.tripventory.shared.api.HereNowResponseDto = call { token ->
        http.post("$baseUrl/api/v1/live/here-now") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun undoLiveMoment(momentId: String) = call { token ->
        http.delete("$baseUrl/api/v1/live/moments/$momentId") { auth(token) }
        Unit
    }

    override suspend fun motionExportFacts(year: Int?, locale: String, context: String?, ref: String?): MotionExportFactsDto? = call { token ->
        http.get("$baseUrl/api/v1/motion/export-facts") {
            auth(token)
            year?.let { parameter("year", it) }
            parameter("locale", locale)
            context?.let { parameter("context", it) }
            ref?.let { parameter("ref", it) }
        }.body()
    }

    override suspend fun createMotionProject(
        request: CreateMotionProjectRequestDto,
    ): MotionProjectRevisionDto? = call { token ->
        http.post("$baseUrl/api/v1/motion/projects") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun readMotionProject(
        projectId: String,
        revision: Int?,
    ): MotionProjectRevisionDto? = call { token ->
        val encoded = projectId.encodeURLPathPart()
        val path = if (revision == null) "$baseUrl/api/v1/motion/projects/$encoded"
        else "$baseUrl/api/v1/motion/projects/$encoded/revisions/$revision"
        http.get(path) { auth(token) }.body()
    }

    private fun io.ktor.client.request.HttpRequestBuilder.auth(token: String?, preferredLanguage: String = languageTag) {
        token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        header(HttpHeaders.AcceptLanguage, preferredLanguage)
    }

    /** Pin sharing across token refresh. */
    private suspend fun <T> sharingCall(block: suspend (token: String?) -> T): T {
        val expected = sharingExpectedAccount ?: return call(block = block)
        suspend fun checkAccount() {
            currentCoroutineContext().ensureActive()
            val current = when (val provider = accessTokens) {
                is GoogleAuthProvider -> provider.currentAccountOrNull()?.subject
                null -> previewAccountNamespace(baseUrl) ?: "local"
                else -> null // Unbound provider cannot authorize sharing.
            }
            if (current != expected) throw CancellationException("Sharing account changed")
        }
        checkAccount()
        val scopedTokens = accessTokens?.let { provider ->
            object : AccessTokenProvider {
                override suspend fun accessTokenOrNull(): String? {
                    checkAccount()
                    val token = provider.accessTokenOrNull()
                    checkAccount()
                    return token ?: throw CancellationException("Sharing account unavailable")
                }
                override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
                    checkAccount()
                    val token = provider.refreshAccessTokenAfterUnauthorized(failedToken)
                    checkAccount()
                    return token
                }
            }
        }
        try {
            return call(tokens = scopedTokens) { token ->
                checkAccount()
                try {
                    block(token)
                } finally {
                    // Fence success and failure.
                    checkAccount()
                }
            }
        } finally {
            checkAccount()
        }
    }

    /** Pin the original login (not just subject) across token lookup, refresh and response. */
    private suspend fun <T> boardingPassCall(generation: GoogleLoginGeneration, block: suspend (String?) -> T): T {
        val provider = accessTokens as? GoogleAuthProvider ?: throw CancellationException("Import login unavailable")
        suspend fun checkLogin() = ensureBoardingPassLogin(generation)
        checkLogin()
        val scopedTokens = object : AccessTokenProvider {
            override suspend fun accessTokenOrNull(): String? {
                checkLogin()
                val token = provider.accessTokenOrNull()
                checkLogin()
                return token ?: throw CancellationException("Import login unavailable")
            }
            override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
                checkLogin()
                val token = provider.refreshAccessTokenAfterUnauthorized(failedToken)
                checkLogin()
                return token
            }
        }
        try {
            return withAccessTokenRetry(scopedTokens) { token ->
                checkLogin()
                try { block(token) } finally { checkLogin() }
            }
        } finally { checkLogin() }
    }

    private suspend fun ensureBoardingPassLogin(generation: GoogleLoginGeneration) {
        currentCoroutineContext().ensureActive()
        if ((accessTokens as? GoogleAuthProvider)?.loginGeneration?.value !== generation)
            throw CancellationException("Import login changed")
    }

    private suspend fun <T> call(tokens: AccessTokenProvider? = accessTokens, block: suspend (token: String?) -> T): T = try {
        val generation = boardingPassLogin
        if (generation == null) withAccessTokenRetry(tokens, block) else boardingPassCall(generation, block)
    } catch (error: ClientRequestException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } catch (error: ServerResponseException) {
        throw apiCallException(error.response.status.value, error.response.bodyAsText())
    } finally {
        boardingPassLogin?.let { ensureBoardingPassLogin(it) }
    }


    companion object {
        fun create(accessTokens: AccessTokenProvider? = null, languageTag: String = platformLanguageTag()): KtorTravelDataApi {
            val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
            val client = HttpClient {
                expectSuccess = true
                observeConnectivity()
                install(ContentNegotiation) { json(json) }
            }
            return KtorTravelDataApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}
