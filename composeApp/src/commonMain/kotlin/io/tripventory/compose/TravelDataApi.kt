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
import io.ktor.http.encodeURLPathPart
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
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
import kotlinx.serialization.json.Json

interface TravelDataApi {
    suspend fun countriesProgress(): CountryProgressDto
    /** Explorer `TP`, Achievement families and their tier evidence (TV-241); null when the API is not configured. */
    suspend fun achievements(): AchievementsDto? = null
    /** Private only. Null means this client has no projection reader. */
    suspend fun marginalia(range: WrappedRange? = null): MarginaliaSummaryDto? = null
    /** Read-only what this selected place would unlock; null when the API is not configured. */
    suspend fun placeImpact(placeId: String, countryGeoEntityIds: Set<String> = emptySet()): PlaceImpactDto? = null
    /** Why each visited country counts (the landings behind it); empty when unavailable. */
    suspend fun countryFlightReasons(): List<CountryFlightReasonsDto> = emptyList()
    /** Why each visited country counts across flights, road trips and visits; empty when unavailable. */
    suspend fun countryReasons(): List<CountryReasonsDto> = emptyList()
    suspend fun updateCountryCategoryPreferences(request: UpdateCountryCategoryPreferencesDto): CountryProgressDto
    /** Fetches the full Country Profile for a UUID, curated mapKey, ISO-3 or ISO-2 key; null when unavailable. */
    suspend fun countryProfile(key: String): io.tripventory.shared.countryprofile.CountryProfileDto? = null
    /** Fetches bounded public reference FX rates (base -> quotes) from the shared cache / Frankfurter v2. */
    suspend fun fxRates(base: String, quotes: Set<String>): io.tripventory.shared.countryprofile.FxRatesResponseDto? = null
    suspend fun setCountryChecklistItem(countryKey: String, itemKey: String, completed: Boolean) {}
    suspend fun setCountrySaved(countryKey: String, saved: Boolean): Boolean = saved
    suspend fun getTravellerSettings(): io.tripventory.shared.countryprofile.TravellerSettingsDto? = null
    suspend fun updateTravellerSettings(
        settings: io.tripventory.shared.countryprofile.TravellerSettingsDto
    ): io.tripventory.shared.countryprofile.TravellerSettingsDto = settings
    /** Overview strip figures for all time (`year` null), one calendar year, or cumulative up to [through] (Era scrubber). */
    suspend fun overviewStats(year: Int?, timeZoneId: String?, through: Int? = null): OverviewStatsDto? = null
    suspend fun travelAnalytics(period: io.tripventory.shared.api.TravelAnalyticsPeriodRequest, compare: Boolean = false,
        timeZoneId: String? = null): io.tripventory.shared.api.TravelAnalyticsDto? = null
    suspend fun travelAnalyticsItems(period: io.tripventory.shared.api.TravelAnalyticsPeriodRequest,
        kind: String, status: String = "ALL", cursor: String? = null, limit: Int = 30): io.tripventory.shared.api.TravelAnalyticsItemsDto? = null
    /** Confirmed lifetime highlights; null means unsupported by this API implementation, not an empty collection. */
    suspend fun rarestFinds(): RarestFindsDto? = null
    suspend fun searchPlaces(query: String, type: String? = null): List<PlaceDto>
    /** ETag-versioned offline snapshot of World Sets, Capitals, and core cities (`GET /api/v1/places/snapshot`, TV-261). */
    suspend fun placeSnapshot(knownVersion: String? = null): PlaceSnapshotFetch = PlaceSnapshotFetch.NotModified
    suspend fun flightImportRows(
        source: io.tripventory.compose.imports.ImportSourceKind,
        batchId: String,
        state: String?,
        cursor: Int,
        limit: Int,
    ): io.tripventory.shared.api.CsvImportRowPageDto = throw UnsupportedOperationException("Import paging unavailable")

    /** Private import surface bound to the exact login that owned a boarding pass; unsupported adapters fail closed. */
    fun forBoardingPassLogin(generation: GoogleLoginGeneration): TravelDataApi? = null
    suspend fun previewFlightCsv(csvText: String): CsvImportPreviewDto
    suspend fun getFlightCsvPreview(batchId: String): CsvImportPreviewDto
    suspend fun reviewFlightCsv(batchId: String, request: CsvReviewRequestDto): CsvImportPreviewDto
    suspend fun resetFlightCsvReview(batchId: String): CsvImportPreviewDto
    suspend fun commitFlightCsv(batchId: String): CsvImportPreviewDto
    suspend fun previewFlightIcs(icsText: String): CsvImportPreviewDto = throw UnsupportedOperationException("ICS import not configured")
    suspend fun getFlightIcsPreview(batchId: String): CsvImportPreviewDto = throw UnsupportedOperationException("ICS import not configured")
    suspend fun reviewFlightIcs(batchId: String, request: CsvReviewRequestDto): CsvImportPreviewDto = throw UnsupportedOperationException("ICS import not configured")
    suspend fun resetFlightIcsReview(batchId: String): CsvImportPreviewDto = throw UnsupportedOperationException("ICS import not configured")
    suspend fun confirmFlightIcsPassenger(batchId: String, request: IcsPassengerConfirmRequestDto): CsvImportPreviewDto = throw UnsupportedOperationException("ICS import not configured")
    suspend fun commitFlightIcs(batchId: String, request: IcsCommitRequestDto = IcsCommitRequestDto()): CsvImportPreviewDto = throw UnsupportedOperationException("ICS import not configured")
    /** Post-import World Reveal summary for a committed CSV or `.ics` batch (`TV-255`); null when unavailable. */
    suspend fun importReveal(batchId: String): ImportRevealDto? = null
    suspend fun topSightsProgress(): TopSightsProgressDto
    suspend fun listTopSights(): List<SightCatalogItemDto>
    suspend fun candidatePreview(knownRevision: String? = null): CandidatePreviewSnapshotDto? =
        throw UnsupportedOperationException("Candidate preview not configured")
    suspend fun candidatePilotAccess(): Boolean = false
    suspend fun approvedCandidateScores(): Map<String, io.tripventory.shared.api.SightScore> = emptyMap()
    /** The UNESCO World Heritage set with the caller's collected state (TV-294). */
    suspend fun listUnescoSights(): List<SightCatalogItemDto>
    /** Collectible Entity Card read model; null when the place does not exist. */
    suspend fun editorialSights(): List<EditorialSightDto> = emptyList()
    suspend fun entityDetail(entityId: String): EntityDetailDto? = null
    suspend fun lookupCityEquivalents(cityIds: List<String>): List<CityEquivalentDto> =
        throw UnsupportedOperationException("City equivalent lookup not configured")
    /** Structured Airport Knowledge Engine facts for one IATA code (TV-1049); null on 204/404 or when unconfigured. */
    suspend fun airportKnowledge(iata: String, requestedLanguage: String? = null): AirportKnowledgeDto? = null
    /** Sourced Place Experience Intelligence guide for one canonical attraction; null on 204/404. */
    suspend fun experienceGuide(entityId: String, languageTag: String? = null): ExperienceGuideDto? = null
    suspend fun experienceCalendar(): List<ExperienceCalendarEntryDto> = emptyList()
    /** Editions remain unavailable until reviewed publication. */
    suspend fun regionalPresence(code: String): RegionalCollectionDto = RegionalCollectionDto(code)
    /** Progress of the given system sets in one call (TV-327). */
    suspend fun setProgress(collectionIds: List<String>): List<SetProgressDto> = emptyList()
    /** Entities that would finish started, almost-complete sets (TV-335). */
    suspend fun lastMembers(): List<LastMemberDto> = emptyList()
    /** One page of countries touched only through airports and not collected (TV-340). */
    suspend fun airportContacts(page: Int = 0, size: Int = 50): AirportContactPageDto =
        AirportContactPageDto(emptyList(), page, size, 0, AirportContactUnresolvedDto(0, emptyList()))
    /** One page of a set's members; [filter] is `ALL`, `COLLECTED` or `MISSING` (TV-327). */
    suspend fun setMembersPage(collectionId: String, filter: String, cursor: String? = null, limit: Int = 24): SetMemberPageDto = SetMemberPageDto()
    /** Owner-scoped batch evidence explaining visible collected members (TV-334). */
    suspend fun memberEvidence(
        geoEntityIds: List<String>,
        includeOtherSources: Boolean = false,
    ): MemberEvidenceBatchResponseDto = MemberEvidenceBatchResponseDto()
    /** Paged owner-scoped receipt grouped by shared source for a completed set (TV-334). */
    suspend fun collectionReceipt(
        collectionId: String,
        cursor: String? = null,
        limit: Int = 20,
    ): CollectionReceiptPageDto? = null
    /** One page of unmarked places inside a collected country or OD-11 city; read-only (TV-353). */
    suspend fun memoryHunt(entityId: String, cursor: String? = null, limit: Int = 30): MemoryHuntPageDto = MemoryHuntPageDto()
    suspend fun attractionAchievements(attractionId: String): List<AttractionAchievementDto> = emptyList()
    /** The caller's observed-elevation extremes for the Record Book (TV-346); one bounded read, owner-only. */
    suspend fun attractionElevationExtrema(): AchievementElevationExtremaDto? = null
    suspend fun confirmAttractionAchievement(attractionId: String, slug: String, observation: AchievementObservationDto): Unit =
        throw UnsupportedOperationException("Attraction achievements not configured")
    suspend fun revokeAttractionAchievement(attractionId: String, slug: String): Unit =
        throw UnsupportedOperationException("Attraction achievements not configured")
    suspend fun listVisits(): List<VisitEpisodeDto>
    suspend fun listVisitTimeline(): List<VisitTimelineEntryDto>
    suspend fun createVisit(request: CreateVisitRequestDto): VisitEpisodeDto
    suspend fun createVisitIdempotent(request: CreateVisitRequestDto, clientMutationId: String, expectedAccount: String? = null): VisitEpisodeDto =
        throw UnsupportedOperationException("Idempotent visit capture not configured")
    suspend fun updateVisit(visitId: String, request: UpdateVisitRequestDto): VisitEpisodeDto
    suspend fun deleteVisit(visitId: String)
    suspend fun restoreActivity(activityId: String)
    /** Deleted activities of the last 30 days, newest first. */
    suspend fun listTrash(): List<TrashedActivityDto>
    suspend fun listCollections(): List<CollectionDto>
    suspend fun createCollection(request: CreateCollectionRequestDto): CollectionDto
    suspend fun listCollectionMembers(collectionId: String): List<CollectionMemberDto>
    suspend fun collectionMembersPage(collectionId: String, cursor: String?, query: String, limit: Int): CollectionMembersPageDto =
        throw UnsupportedOperationException("Collection paging unavailable")
    suspend fun addCollectionMember(collectionId: String, geoEntityId: String)
    suspend fun removeCollectionMember(collectionId: String, geoEntityId: String)
    suspend fun exportPersonalArchiveJson(): String = throw UnsupportedOperationException("Archive export not configured")
    suspend fun validatePersonalArchiveJson(rawJson: String): ArchiveValidationResultDto = throw UnsupportedOperationException("Archive validation not configured")
    suspend fun deleteAccount(): AccountErasureResponseDto = throw UnsupportedOperationException("Account erasure not configured")
    suspend fun getProfile(): ProfileDto = throw UnsupportedOperationException("Profile not configured")
    suspend fun updateProfile(request: UpdateProfileRequestDto): ProfileDto = throw UnsupportedOperationException("Profile not configured")
    suspend fun getPrivacySettings(): PrivacySettingsResponseDto = throw UnsupportedOperationException("Privacy settings not configured")
    suspend fun updatePrivacyScope(scope: PrivacyScopeDto, request: UpdatePrivacyScopeRequestDto): PrivacySettingsResponseDto =
        throw UnsupportedOperationException("Privacy settings not configured")
    suspend fun createRedactedSnapshot(request: CreateRedactedSnapshotRequestDto): CreatedRedactedSnapshotDto =
        throw UnsupportedOperationException("Redacted snapshots not configured")
    suspend fun createWrappedStudioSnapshot(request: CreateRedactedSnapshotRequestDto): CreatedRedactedSnapshotDto =
        throw UnsupportedOperationException("Wrapped Studio snapshots not configured")
    suspend fun revokeRedactedSnapshot(snapshotId: String): Unit =
        throw UnsupportedOperationException("Redacted snapshots not configured")
    /** Owner-only private Explore state with strong ETag revalidation (`GET /api/v1/explore/state`). */
    suspend fun exploreState(knownRevision: String? = null): ExploreStateFetch = ExploreStateFetch.NotModified
    /** Revision-bound paged Explore evidence and Want history (`GET /api/v1/explore/state/history`). */
    suspend fun exploreHistory(revision: String, offset: Int = 0, limit: Int = 50): ExploreHistoryDto =
        throw UnsupportedOperationException("Explore history not configured")
    suspend fun explorePlaceHistory(placeId: String, revision: String, offset: Int = 0, limit: Int = 50): ExploreHistoryDto =
        throw UnsupportedOperationException("Explore place history not configured")
    /** Revisioned private Want mutation (`PUT`/`DELETE`/`POST /api/v1/explore/want/{geoEntityId}`). */
    suspend fun mutateWant(geoEntityId: String, command: WantMutationDto): WantMutationResultDto =
        throw UnsupportedOperationException("Explore Want not configured")
    /** Overview of connected external AI assistants (`GET /api/v1/connect/assistants`). */
    suspend fun getConnectOverview(): ConnectOverviewDto =
        throw UnsupportedOperationException("Connected AI assistants not configured")
    /** Revokes an active external AI assistant connection (`DELETE /api/v1/connect/assistants/{id}`). */
    suspend fun revokeConnectConnection(connectionId: String): RevokeConnectionResponseDto =
        throw UnsupportedOperationException("Connected AI assistants not configured")
    /** Server-verified UI visibility hint for owner-only editorial Studio (`GET /api/v1/motion/editorial/projects/access`); never grants access on its own. */
    suspend fun editorialMotionAccess(): Boolean = false
    suspend fun listEditorialMotionProjects(): MotionEditorialProjectsResponseDto =
        throw ApiCallException(403, "Editorial Motion projects unavailable")
    suspend fun previewEditorialMotionFacts(request: MotionEditorialFactsRequestDto): MotionEditorialFactsResponseDto =
        throw ApiCallException(403, "Editorial Motion projects unavailable")
    suspend fun validateEditorialMotionScript(request: ValidateEditorialMotionScriptRequestDto): MotionScriptValidationDto =
        throw ApiCallException(403, "Editorial Motion projects unavailable")
    suspend fun createEditorialMotionProject(request: CreateEditorialMotionProjectRequestDto): MotionEditorialProjectRevisionDto =
        throw ApiCallException(403, "Editorial Motion projects unavailable")
    suspend fun readEditorialMotionProject(projectId: String): MotionEditorialProjectRevisionDto =
        throw ApiCallException(403, "Editorial Motion projects unavailable")
    suspend fun readEditorialMotionRevision(projectId: String, revision: Int): MotionEditorialProjectRevisionDto =
        throw ApiCallException(403, "Editorial Motion projects unavailable")
    suspend fun reviseEditorialMotionProject(projectId: String, request: ReviseEditorialMotionProjectRequestDto): MotionEditorialProjectRevisionDto =
        throw ApiCallException(403, "Editorial Motion projects unavailable")
    suspend fun approveEditorialMotionRevision(
        projectId: String,
        revision: Int,
        request: ApproveEditorialMotionRevisionRequestDto,
    ): MotionEditorialProjectRevisionDto =
        throw ApiCallException(403, "Editorial Motion projects unavailable")
    suspend fun deleteEditorialMotionProject(projectId: String): Unit =
        throw ApiCallException(403, "Editorial Motion projects unavailable")
    /** Owner's live sharing circles and active consents (`GET /api/v1/sharing/circles`, TV-1051/TV-1060). */
    suspend fun sharingCircles(): io.tripventory.shared.api.SharingCirclesResponseDto =
        io.tripventory.shared.api.SharingCirclesResponseDto()
    /** Bind only the owner Settings sharing calls to their immutable account, not other API consumers. */
    fun forSharingAccount(accountNamespace: String): TravelDataApi = this
    /** One explicit first-visit action: bind original login and private read generation. */
    fun forExploreQuickVisit(accountNamespace: String, allowed: () -> Boolean): TravelDataApi? = null
    fun isExploreQuickVisitCurrent(): Boolean = false
    /** Bind owner-only Explore reads, including reauthorization of a denied cached state. */
    fun forExploreStateRead(accountNamespace: String, allowed: () -> Boolean): TravelDataApi? = null
    fun isExploreStateReadCurrent(): Boolean = false
    /** Circle and live-link management for Settings (sharing endpoints under `/api/v1/sharing`, TV-1051/TV-1052/TV-1054). */
    suspend fun createSharingCircle(name: String): io.tripventory.shared.api.SharingCircleDto =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun deleteSharingCircle(circleId: String): Unit =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun grantCircleConsent(
        circleId: String,
        kind: io.tripventory.shared.livemoments.LiveConsentKind,
        expiresAt: String?,
    ): io.tripventory.shared.api.CircleConsentDto =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun updateActiveCircleConsentExpiry(circleId: String, expiresAt: String,
        expectedActive: List<io.tripventory.shared.api.CircleConsentDto>): Unit =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun revokeCircleConsent(circleId: String, kind: io.tripventory.shared.livemoments.LiveConsentKind): Unit =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun revokeLiveLink(linkId: String): Unit =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun revokeAllSharing(): Unit =
        throw UnsupportedOperationException("Live sharing management not configured")
    /** Live "I'm here now" capture (`POST /api/v1/live/here-now`, TV-1060). */
    suspend fun recordHereNow(request: io.tripventory.shared.api.HereNowRequestDto): io.tripventory.shared.api.HereNowResponseDto =
        throw UnsupportedOperationException("Live check-in not configured")
    /** Owner-only Undo for a live moment inside its 30s window (`DELETE /api/v1/live/moments/{id}`, TV-1061/TV-1060). */
    suspend fun undoLiveMoment(momentId: String): Unit =
        throw UnsupportedOperationException("Live moment undo not configured")
    /** Server-verified product-owner desktop export access (TV-515); defaults to false (fail-closed). */
    suspend fun motionExportOwnerAccess(): Boolean = false
    /** Server-resolved authorized aggregate facts for local Motion export (`GET /api/v1/motion/export-facts`, TV-512). */
    suspend fun motionExportFacts(year: Int?, locale: String): io.tripventory.compose.motion.export.MotionExportFactsDto? = null
    /** Creates or replays an immutable personal Motion project revision (`POST /api/v1/motion/projects`, TV-513). */
    suspend fun createMotionProject(request: io.tripventory.shared.api.CreateMotionProjectRequestDto): io.tripventory.shared.api.MotionProjectRevisionDto? = null
    /** Reads an immutable personal Motion project revision (`GET /api/v1/motion/projects/{id}`, TV-513). */
    suspend fun readMotionProject(projectId: String, revision: Int? = null): io.tripventory.shared.api.MotionProjectRevisionDto? = null
}

class KtorTravelDataApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en",
    private val sharingExpectedAccount: String? = null,
    private val quickVisitNamespace: String? = null,
    private val quickVisitLogin: GoogleLoginGeneration? = null,
    private val quickVisitAllowed: (() -> Boolean)? = null,
    private val quickVisitWriteAllowed: Boolean = false,
    private val exploreConnectionEpoch: Long? = null,
    private val boardingPassLogin: GoogleLoginGeneration? = null,
) : TravelDataApi {

    override fun forSharingAccount(accountNamespace: String): TravelDataApi =
        KtorTravelDataApi(http, baseUrl, accessTokens, languageTag, accountNamespace, boardingPassLogin = boardingPassLogin)

    override fun forBoardingPassLogin(generation: GoogleLoginGeneration): TravelDataApi? {
        val provider = accessTokens as? GoogleAuthProvider ?: return null
        if (provider.loginGeneration?.value !== generation ||
            (boardingPassLogin != null && boardingPassLogin !== generation)) return null
        return KtorTravelDataApi(http, baseUrl, accessTokens, languageTag, sharingExpectedAccount, boardingPassLogin = generation)
    }

    override fun forExploreQuickVisit(accountNamespace: String, allowed: () -> Boolean): TravelDataApi? =
        bindExploreScope(accountNamespace, allowed, write = true)

    override fun forExploreStateRead(accountNamespace: String, allowed: () -> Boolean): TravelDataApi? =
        bindExploreScope(accountNamespace, allowed, write = false)

    private fun bindExploreScope(accountNamespace: String, allowed: () -> Boolean, write: Boolean): TravelDataApi? {
        if (quickVisitNamespace != null || boardingPassLogin != null) return null
        val binding = captureExploreRequestBinding(accessTokens, baseUrl, accountNamespace, allowed) ?: return null
        return KtorTravelDataApi(http, baseUrl, accessTokens, languageTag, sharingExpectedAccount,
            accountNamespace, binding.login, allowed, write, binding.connectionEpoch).takeIf { it.isExploreStateReadCurrent() }
    }

    override fun isExploreQuickVisitCurrent(): Boolean = quickVisitWriteAllowed && isExploreStateReadCurrent()

    override fun isExploreStateReadCurrent(): Boolean = exploreRequestBindingCurrent(accessTokens, baseUrl,
        quickVisitNamespace, quickVisitLogin, quickVisitAllowed, exploreConnectionEpoch)

    override suspend fun countriesProgress(): CountryProgressDto = call { token ->
        http.get("$baseUrl/api/v1/countries") { auth(token) }.body()
    }

    override suspend fun achievements(): AchievementsDto? = call { token ->
        http.get("$baseUrl/api/v1/achievements") { auth(token) }.body<AchievementsDto>()
    }

    override suspend fun marginalia(range: WrappedRange?): MarginaliaSummaryDto = call { token ->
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

    override suspend fun overviewStats(year: Int?, timeZoneId: String?, through: Int?): OverviewStatsDto? = call { token ->
        http.get("$baseUrl/api/v1/dashboard/overview-stats") {
            auth(token)
            year?.let { parameter("year", it) }
            through?.let { parameter("through", it) }
            timeZoneId?.takeIf(String::isNotBlank)?.let { parameter("timeZone", it) }
        }.body<OverviewStatsDto>()
    }

    override suspend fun travelAnalytics(period: io.tripventory.shared.api.TravelAnalyticsPeriodRequest,
        compare: Boolean, timeZoneId: String?): io.tripventory.shared.api.TravelAnalyticsDto = call { token ->
        http.get("$baseUrl/api/v1/dashboard/analytics") {
            auth(token)
            analyticsParameters(period)
            parameter("compare", compare)
            timeZoneId?.let { parameter("timeZone", it) }
        }.body()
    }

    override suspend fun travelAnalyticsItems(period: io.tripventory.shared.api.TravelAnalyticsPeriodRequest,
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
            // The token provider can suspend after the caller last checked connectivity.
            if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
            http.get("$baseUrl/api/v1/places/city-equivalents") {
                auth(token); parameter("cityIds", cityIds.joinToString(","))
            }.body()
        }
    }

    override suspend fun entityDetail(entityId: String): EntityDetailDto? = quickVisitCall { token ->
        require(quickVisitNamespace == null || quickVisitWriteAllowed)
        // Do not turn a known disconnect after token acquisition into a remote read.
        if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
        try {
            http.get("$baseUrl/api/v1/entities/$entityId") { auth(token) }.body<EntityDetailDto>()
        } catch (error: ClientRequestException) {
            if (error.response.status.value == 404) null else throw error
        }
    }

    override suspend fun airportKnowledge(iata: String, requestedLanguage: String?): AirportKnowledgeDto? = call { token ->
        try {
            val response = http.get("$baseUrl/api/v1/airports/${iata.encodeURLPathPart()}/knowledge") {
                auth(token, requestedLanguage?.takeIf { it.isNotBlank() } ?: languageTag)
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

    override suspend fun createVisit(request: CreateVisitRequestDto): VisitEpisodeDto = quickVisitCall { token ->
        require(quickVisitNamespace == null || (quickVisitWriteAllowed && request.firstVisitOnly)) { "Explore quick visit must remain first-visit-only" }
        http.post("$baseUrl/api/v1/visits") { auth(token); contentType(ContentType.Application.Json); setBody(request) }.body()
    }

    override suspend fun createVisitIdempotent(request: CreateVisitRequestDto, clientMutationId: String, expectedAccount: String?): VisitEpisodeDto = call { token ->
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val authProvider = accessTokens as? GoogleAuthProvider
        if (authProvider != null && (expectedAccount == null || authProvider.currentAccountOrNull()?.subject != expectedAccount)) {
            throw kotlinx.coroutines.CancellationException("Manual visit account changed")
        }
        try {
            // Access-token acquisition can suspend after the durable sender checked connectivity.
            if (OfflineMode.disconnected.value) throw kotlinx.io.IOException("Browser offline")
            http.post("$baseUrl/api/v1/visits") {
                auth(token)
                parameter("clientMutationId", clientMutationId)
                contentType(ContentType.Application.Json)
                setBody(request)
            }.body<VisitEpisodeDto>()
        } finally {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (authProvider != null && (expectedAccount == null || authProvider.currentAccountOrNull()?.subject != expectedAccount)) {
                throw kotlinx.coroutines.CancellationException("Manual visit account changed")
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

    override suspend fun exploreState(knownRevision: String?): ExploreStateFetch = quickVisitCall { token ->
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

    override suspend fun exploreHistory(revision: String, offset: Int, limit: Int): ExploreHistoryDto = quickVisitCall { token ->
        http.get("$baseUrl/api/v1/explore/state/history") {
            auth(token)
            parameter("revision", revision)
            parameter("offset", offset)
            parameter("limit", limit)
        }.body()
    }

    override suspend fun explorePlaceHistory(placeId: String, revision: String, offset: Int, limit: Int): ExploreHistoryDto = quickVisitCall { token ->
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

    override suspend fun getTravellerSettings(): io.tripventory.shared.countryprofile.TravellerSettingsDto? = call { token ->
        http.get("$baseUrl/api/v1/settings/traveller") { auth(token) }.body()
    }

    override suspend fun updateTravellerSettings(
        settings: io.tripventory.shared.countryprofile.TravellerSettingsDto
    ): io.tripventory.shared.countryprofile.TravellerSettingsDto = call { token ->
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

    override suspend fun sharingCircles(): io.tripventory.shared.api.SharingCirclesResponseDto = sharingCall { token ->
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
        kind: io.tripventory.shared.livemoments.LiveConsentKind,
        expiresAt: String?,
    ): io.tripventory.shared.api.CircleConsentDto = sharingCall { token ->
        http.put("$baseUrl/api/v1/sharing/circles/${circleId.encodeURLPathPart()}/consents/${kind.name}") {
            auth(token); contentType(ContentType.Application.Json)
            setBody(io.tripventory.shared.api.GrantCircleConsentRequestDto(expiresAt))
        }.body()
    }

    override suspend fun updateActiveCircleConsentExpiry(circleId: String, expiresAt: String,
        expectedActive: List<io.tripventory.shared.api.CircleConsentDto>) = sharingCall { token ->
        http.put("$baseUrl/api/v1/sharing/circles/${circleId.encodeURLPathPart()}/consent-expiry") {
            auth(token); contentType(ContentType.Application.Json)
            setBody(io.tripventory.shared.api.UpdateCircleConsentExpiryRequestDto(expiresAt, expectedActive))
        }
        Unit
    }

    override suspend fun revokeCircleConsent(
        circleId: String,
        kind: io.tripventory.shared.livemoments.LiveConsentKind,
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

    override suspend fun motionExportFacts(year: Int?, locale: String): io.tripventory.compose.motion.export.MotionExportFactsDto? = call { token ->
        http.get("$baseUrl/api/v1/motion/export-facts") {
            auth(token)
            year?.let { parameter("year", it) }
            parameter("locale", locale)
        }.body()
    }

    override suspend fun createMotionProject(
        request: io.tripventory.shared.api.CreateMotionProjectRequestDto,
    ): io.tripventory.shared.api.MotionProjectRevisionDto? = call { token ->
        http.post("$baseUrl/api/v1/motion/projects") {
            auth(token)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun readMotionProject(
        projectId: String,
        revision: Int?,
    ): io.tripventory.shared.api.MotionProjectRevisionDto? = call { token ->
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
        return scopedTravelRequest(accessTokens, { checkSharingAccount(accessTokens, baseUrl, expected) }, "Sharing account unavailable",
            { tokens, request -> call(tokens, request) }, block)
    }

    // Only the detail, first-visit POST and resulting same-owner Explore refresh use this scope.
    private suspend fun <T> quickVisitCall(block: suspend (token: String?) -> T): T {
        if (quickVisitNamespace == null) return call(block = block)
        return scopedTravelRequest(accessTokens, { checkExploreAccount(::isExploreStateReadCurrent) }, "Explore visit login unavailable",
            { tokens, request -> call(tokens, request) }, block)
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
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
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
