package io.tripventory.compose

import io.tripventory.shared.countryprofile.TravellerSettingsDto
import io.tripventory.compose.motion.export.MotionExportFactsDto
import io.tripventory.shared.api.CreateMotionProjectRequestDto
import io.tripventory.shared.api.MotionProjectRevisionDto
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
import io.tripventory.shared.api.CsvReviewRequestDto
import io.tripventory.shared.api.IcsCommitRequestDto
import io.tripventory.shared.api.IcsPassengerConfirmRequestDto
import io.tripventory.shared.api.ImportRevealDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.PlaceImpactDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.EditorialSightDto
import io.tripventory.shared.api.SetMemberPageDto
import io.tripventory.shared.api.RegionalCollectionDto
import io.tripventory.shared.api.SetProgressDto
import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.api.TrashedActivityDto
import io.tripventory.shared.api.UpdateVisitRequestDto
import io.tripventory.shared.api.CreateRedactedSnapshotRequestDto
import io.tripventory.shared.api.CreatedRedactedSnapshotDto
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.api.UpdatePrivacyScopeRequestDto
import io.tripventory.shared.api.ExploreHistoryDto
import io.tripventory.shared.api.ExploreStateFetch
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
    suspend fun getTravellerSettings(): TravellerSettingsDto? = null
    suspend fun updateTravellerSettings(
        settings: TravellerSettingsDto
    ): TravellerSettingsDto = settings
    /** Overview figures: all time, one [year], up to [through], or [from]..[to]. */
    suspend fun overviewStats(year: Int?, timeZoneId: String?, through: Int? = null,
        from: String? = null, to: String? = null): OverviewStatsDto? = null
    suspend fun travelAnalytics(period: TravelAnalyticsPeriodRequest, compare: Boolean = false,
        timeZoneId: String? = null): io.tripventory.shared.api.TravelAnalyticsDto? = null
    suspend fun travelAnalyticsItems(period: TravelAnalyticsPeriodRequest,
        kind: String, status: String = "ALL", cursor: String? = null, limit: Int = 30): io.tripventory.shared.api.TravelAnalyticsItemsDto? = null
    /** Confirmed lifetime highlights; null means unsupported by this API implementation, not an empty collection. */
    suspend fun rarestFinds(): RarestFindsDto? = null
    suspend fun searchPlaces(query: String, type: String? = null): List<PlaceDto>
    /** Offline World Sets, capitals and core cities with ETag (TV-261). */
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
    /** Opt in only on the detailed airport guide; legacy callers and test fakes keep their contract. */
    suspend fun airportBriefingKnowledge(iata: String, requestedLanguage: String? = null): AirportKnowledgeDto? =
        airportKnowledge(iata, requestedLanguage)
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
    suspend fun sharingCircles(): SharingCirclesResponseDto =
        SharingCirclesResponseDto()
    fun forLoungeAccount(accountNamespace: String, generation: GoogleLoginGeneration?): TravelDataApi? =
        forSharingAccount(accountNamespace)
    /** Private account-bound lounge records; never synthesize an empty successful list when unavailable. */
    suspend fun loungeAccess(includeArchived: Boolean = false): List<io.tripventory.shared.api.UserLoungeAccessDto> =
        throw UnsupportedOperationException("Lounge access not configured")
    suspend fun createLoungeAccess(request: io.tripventory.shared.api.UserLoungeAccessDto): io.tripventory.shared.api.UserLoungeAccessDto =
        throw UnsupportedOperationException("Lounge access not configured")
    suspend fun updateLoungeAccess(request: io.tripventory.shared.api.UserLoungeAccessDto): io.tripventory.shared.api.UserLoungeAccessDto =
        throw UnsupportedOperationException("Lounge access not configured")
    suspend fun archiveLoungeAccess(id: String): Unit = throw UnsupportedOperationException("Lounge access not configured")
    suspend fun loungeVisits(includeUndone: Boolean = false): List<io.tripventory.shared.api.UserLoungeVisitDto> =
        throw UnsupportedOperationException("Lounge visits not configured")
    suspend fun recordLoungeVisit(request: io.tripventory.shared.api.UserLoungeVisitDto): io.tripventory.shared.api.UserLoungeVisitDto =
        throw UnsupportedOperationException("Lounge visits not configured")
    suspend fun undoLoungeVisit(id: String): Unit = throw UnsupportedOperationException("Lounge visits not configured")

    /** Authenticated community reports reuse the exact account/login generation boundary. */
    suspend fun linkedBaggageReceipt(flightId: String): List<io.tripventory.shared.api.LinkedBaggageReceiptDto> =
        throw UnsupportedOperationException("Baggage reporting not configured")
    suspend fun submitLinkedBaggage(request: io.tripventory.shared.api.BaggageCheckReportRequestDto): io.tripventory.shared.api.LinkedBaggageReceiptDto =
        throw UnsupportedOperationException("Baggage reporting not configured")
    suspend fun retractLinkedBaggage(id: String): Unit = throw UnsupportedOperationException("Baggage reporting not configured")
    suspend fun briefingModerationQueue(airport: String? = null): List<io.tripventory.shared.api.BriefingModerationItemDto> =
        throw UnsupportedOperationException("Community moderation not configured")
    suspend fun moderateBriefingItem(kind: String,id: String,request: io.tripventory.shared.api.BriefingModerationActionDto): io.tripventory.shared.api.BriefingModerationItemDto =
        throw UnsupportedOperationException("Community moderation not configured")
    suspend fun briefingFlags(): io.tripventory.shared.api.BriefingFeatureFlagsDto =
        throw UnsupportedOperationException("Community reports not configured")
    suspend fun submitWifiReport(request: io.tripventory.shared.api.WifiSpeedReportRequestDto): io.tripventory.shared.api.WifiReportReceiptDto =
        throw UnsupportedOperationException("Wi-Fi reporting not configured")
    suspend fun wifiReportReceipts(airportId: String,networkId: String,beforeId: String? = null): List<io.tripventory.shared.api.WifiReportReceiptDto> =
        throw UnsupportedOperationException("Wi-Fi reporting not configured")
    suspend fun retractWifiReport(id: String): Unit = throw UnsupportedOperationException("Wi-Fi reporting not configured")

    /** Bind only the owner Settings sharing calls to their immutable account, not other API consumers. */
    fun forSharingAccount(accountNamespace: String): TravelDataApi = this
    /** Circle and live-link management for Settings (sharing endpoints under `/api/v1/sharing`, TV-1051/TV-1052/TV-1054). */
    suspend fun createSharingCircle(name: String): io.tripventory.shared.api.SharingCircleDto =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun deleteSharingCircle(circleId: String): Unit =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun grantCircleConsent(
        circleId: String,
        kind: LiveConsentKind,
        expiresAt: String?,
    ): CircleConsentDto =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun updateActiveCircleConsentExpiry(circleId: String, expiresAt: String,
        expectedActive: List<CircleConsentDto>): Unit =
        throw UnsupportedOperationException("Live sharing management not configured")
    suspend fun revokeCircleConsent(circleId: String, kind: LiveConsentKind): Unit =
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
    suspend fun motionExportFacts(year: Int?, locale: String, context: String? = null, ref: String? = null): MotionExportFactsDto? = null
    /** Creates or replays an immutable personal Motion project revision (`POST /api/v1/motion/projects`, TV-513). */
    suspend fun createMotionProject(request: CreateMotionProjectRequestDto): MotionProjectRevisionDto? = null
    /** Reads an immutable personal Motion project revision (`GET /api/v1/motion/projects/{id}`, TV-513). */
    suspend fun readMotionProject(projectId: String, revision: Int? = null): MotionProjectRevisionDto? = null
}
