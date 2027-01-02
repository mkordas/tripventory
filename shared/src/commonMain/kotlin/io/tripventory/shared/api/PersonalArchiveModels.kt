package io.tripventory.shared.api

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * Versioned personal data archive (TV-272).
 *
 * Captures all user-owned travel records, overrides, and provenance in a portable format
 * without exposing authentication secrets or server-internal tokens.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PersonalArchiveDto(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAt: String,
    val account: ArchiveAccountSummaryDto,
    val flights: List<ArchiveFlightDto> = emptyList(),
    val trips: List<ArchiveRoadTripDto> = emptyList(),
    val visits: List<ArchiveVisitDto> = emptyList(),
    val collections: List<ArchiveCollectionDto> = emptyList(),
    val overrides: ArchiveOverridesDto = ArchiveOverridesDto(),
    val provenance: ArchiveProvenanceDto = ArchiveProvenanceDto(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val attractionAchievements: List<ArchiveAttractionAchievementDto> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val wantEpisodes: List<WantEpisodeDto> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val journeys: List<SavedJourneyDto> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val travelContext: PersonalArchiveTravelContextDto? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val motionProjects: List<ArchiveMotionProjectDto> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val privateMemories: List<PrivateMemoryDto> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val airportBriefing: ArchiveAirportBriefingDto? = null
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

@Serializable
data class PersonalArchiveTravelContextDto(
    val birthYear: Int? = null,
    val birthDate: String? = null,
    val bases: List<TravelBaseDto> = emptyList(),
    val rejectedInferences: List<ArchiveRejectedBaseInferenceDto> = emptyList()
)

@Serializable
data class ArchiveRejectedBaseInferenceDto(
    val geoEntityId: String,
    val periodStartYear: Int? = null,
    val periodEndYear: Int? = null,
    val tripCountAtRejection: Int = 0,
    val dismissedAt: String? = null
)

@Serializable
data class ArchiveAccountSummaryDto(
    val userId: String,
    val createdAt: String? = null,
    val counts: ArchiveCountsDto = ArchiveCountsDto()
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ArchiveCountsDto(
    val flights: Int = 0,
    val trips: Int = 0,
    val trackPoints: Int = 0,
    val visits: Int = 0,
    val collections: Int = 0,
    val flightStayOverrides: Int = 0,
    val countryCategoryPreferences: Int = 0,
    val flightAuditEntries: Int = 0,
    val activityRelations: Int = 0,
    val importBatches: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val attractionAchievements: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val wantEpisodes: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val motionProjects: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val privateMemories: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val loungeAccess: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val loungeVisits: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val baggageReports: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val wifiReports: Int = 0
)

/** Account-only export; internal operation fingerprints and moderation notes about other users are not exported. */
@Serializable
data class ArchiveAirportBriefingDto(
    val loungeAccess: List<ArchiveLoungeAccessDto> = emptyList(),
    val loungeVisits: List<ArchiveLoungeVisitDto> = emptyList(),
    val alertPreferences: ArchiveFlightAlertPreferencesDto? = null,
    val baggageReports: List<ArchiveBaggageReportDto> = emptyList(),
    val wifiReports: List<ArchiveWifiReportDto> = emptyList()
)

@Serializable
data class ArchiveLoungeAccessDto(
    val access: UserLoungeAccessDto,
    val createdAt: String,
    val updatedAt: String,
    val archivedAt: String? = null,
    val replacesArchivedId: String? = null,
    val replacesArchivedVersion: Int? = null
)

@Serializable
data class ArchiveLoungeVisitDto(
    val visit: UserLoungeVisitDto,
    val createdAt: String,
    val undoneAt: String? = null
)

@Serializable
data class ArchiveFlightAlertPreferencesDto(val preferences: FlightTerminalAlertPrefDto, val updatedAt: String)

@Serializable
data class ArchiveBaggageReportDto(
    val id: String,
    val airportId: String,
    val report: BaggageCheckReportRequestDto,
    val moderationStatus: String,
    val version: Int,
    val retracted: Boolean,
    val createdAt: String,
    val updatedAt: String,
    val linkedFlightId: String? = null,
    val linkedFlightVersion: Long? = null,
    val withdrawnByUser: Boolean = false,
)

@Serializable
data class ArchiveWifiReportDto(
    val id: String,
    val airportId: String,
    val report: WifiSpeedReportRequestDto,
    val ownerVerified: Boolean,
    val moderationStatus: String,
    val version: Int,
    val retracted: Boolean,
    val createdAt: String,
    val updatedAt: String,
    val withdrawnByUser: Boolean = false,
)

/** A saved Motion project with every revision (TV-513). Scripts and facts are redacted JSON text; no video is archived. */
@Serializable
data class ArchiveMotionProjectDto(
    val projectId: String,
    val createdAt: String,
    val updatedAt: String,
    val revisions: List<ArchiveMotionRevisionDto>
)

@Serializable
data class ArchiveMotionRevisionDto(
    val revision: Int,
    val createdAt: String,
    val script: String,
    val scriptHash: String,
    val facts: String,
    val factsHash: String,
    val approvedFactsHash: String,
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String
)

@Serializable
data class ArchiveAttractionAchievementDto(
    val confirmationId: String,
    val parentGeoEntityId: String,
    val slug: String,
    val confirmedAt: String,
    val revokedAt: String? = null,
    val observedOn: String? = null,
    val observedTerritoryId: String? = null,
    val observedElevationMeters: Int? = null,
)

@Serializable
data class ArchiveFlightDto(
    val activityId: String,
    val activityStatus: String,
    val flightStatus: String,
    val timePrecision: String = "EXACT_INSTANT",
    val deletedAt: String? = null,
    val providerCode: String,
    val providerCandidateId: String,
    val flightNumber: String? = null,
    val marketingCarrierCode: String? = null,
    val operatingCarrierCode: String? = null,
    val originAirportId: String,
    val originAirportIata: String? = null,
    val destinationAirportId: String,
    val destinationAirportIata: String? = null,
    val actualDestinationAirportId: String? = null,
    val actualDestinationAirportIata: String? = null,
    val scheduledDepartureDate: String? = null,
    val scheduledArrivalDate: String? = null,
    val departureSpanStart: String? = null,
    val departureSpanEnd: String? = null,
    val scheduledDepartureLocal: String? = null,
    val scheduledDepartureZone: String? = null,
    val scheduledDepartureOffset: String? = null,
    val scheduledDepartureAt: String? = null,
    val scheduledArrivalLocal: String? = null,
    val scheduledArrivalZone: String? = null,
    val scheduledArrivalOffset: String? = null,
    val scheduledArrivalAt: String? = null,
    val actualDepartureLocal: String? = null,
    val actualDepartureZone: String? = null,
    val actualDepartureOffset: String? = null,
    val actualDepartureAt: String? = null,
    val actualArrivalLocal: String? = null,
    val actualArrivalZone: String? = null,
    val actualArrivalOffset: String? = null,
    val actualArrivalAt: String? = null,
    val aircraftTypeCode: String? = null,
    val actualAircraftRegistration: String? = null,
    val bookingCode: String? = null,
    val actualDepartureSource: String? = null,
    val actualArrivalSource: String? = null,
    val aircraftSource: String? = null,
    val actualDestinationSource: String? = null,
    val manualCorrectionAt: String? = null,
    val createdAt: String
)

@Serializable
data class ArchiveRoadTripDto(
    val tripId: String,
    val activityId: String,
    val activityStatus: String,
    val tripStatus: String,
    val deletedAt: String? = null,
    val title: String,
    val customTitle: Boolean = false,
    val captureMode: String,
    val travelMode: String,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val timeZoneId: String? = null,
    val startedAt: String? = null,
    val endedAt: String? = null,
    val notes: String? = null,
    val createdAt: String,
    val stops: List<ArchiveRoadTripStopDto> = emptyList(),
    val trackPoints: List<ArchiveTrackPointDto> = emptyList()
)

@Serializable
data class ArchiveRoadTripStopDto(
    val stopId: String,
    val ordinal: Int,
    val cityGeoEntityId: String,
    val cityName: String? = null,
    val arrivalOn: String? = null,
    val departureOn: String? = null,
    val distanceFromPreviousKm: Double? = null,
    val isTransit: Boolean = false,
    val note: String? = null,
    val visitTargetId: String? = null
)

@Serializable
data class ArchiveTrackPointDto(
    val sequenceNo: Long,
    val recordedAt: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val altitudeMeters: Double? = null,
    val speedMps: Double? = null,
    val headingDegrees: Double? = null
)

@Serializable
data class ArchiveVisitDto(
    val visitId: String,
    val activityId: String,
    val activityStatus: String,
    val deletedAt: String? = null,
    val geoEntityId: String,
    val entityName: String? = null,
    val entityType: String? = null,
    val datePrecision: String,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val stayGroupId: String? = null,
    val parentEpisodeId: String? = null,
    val source: String,
    val notes: String? = null,
    val countryScopeIds: List<String> = emptyList(),
    val createdAt: String,
    val dateSemantics: String? = null,
    val journeyId: String? = null
)

@Serializable
data class ArchiveCollectionDto(
    val collectionId: String,
    val name: String,
    val description: String? = null,
    val createdAt: String,
    val members: List<ArchiveCollectionMemberDto> = emptyList()
)

@Serializable
data class ArchiveCollectionMemberDto(
    val geoEntityId: String,
    val entityName: String? = null,
    val entityType: String? = null,
    val addedAt: String,
    val removedAt: String? = null
)

@Serializable
data class ArchiveOverridesDto(
    val flightStayOverrides: List<ArchiveFlightStayOverrideDto> = emptyList(),
    val countryCategoryPreferences: List<ArchiveCountryCategoryPrefDto> = emptyList(),
    val countryCountingOptions: ArchiveCountryCountingOptionsDto? = null
)

@Serializable
data class ArchiveFlightStayOverrideDto(
    val activityId: String,
    val mode: String,
    val updatedAt: String
)

@Serializable
data class ArchiveCountryCategoryPrefDto(
    val categoryCode: String,
    val included: Boolean,
    val updatedAt: String
)

@Serializable
data class ArchiveCountryCountingOptionsDto(
    val countWesternSaharaCityVisits: Boolean = true,
    val transitThresholdMinutes: Int = 360,
    val allowManualCountryMarking: Boolean = false,
    val updatedAt: String? = null
)

@Serializable
data class ArchiveProvenanceDto(
    val flightAuditEntries: List<ArchiveFlightAuditDto> = emptyList(),
    val activityRelations: List<ArchiveActivityRelationDto> = emptyList(),
    val importBatches: List<ArchiveImportBatchDto> = emptyList()
)

@Serializable
data class ArchiveFlightAuditDto(
    val auditId: String,
    val activityId: String,
    val changeSource: String,
    val changedFieldsJson: String,
    val previousValuesJson: String,
    val newValuesJson: String,
    val createdAt: String
)

@Serializable
data class ArchiveActivityRelationDto(
    val relationId: String,
    val activityId: String,
    val relatedActivityId: String,
    val relationType: String,
    val createdAt: String
)

@Serializable
data class ArchiveImportBatchDto(
    val batchId: String,
    val sourceSchema: String,
    val status: String,
    val contentSha256: String,
    val rowCount: Int,
    val requiresPassengerConfirmation: Boolean = false,
    val passengerConfirmed: Boolean = false,
    val passengerConfirmedName: String? = null,
    val createdAt: String,
    val committedAt: String? = null
)

@Serializable
data class ArchiveValidationResultDto(
    val valid: Boolean,
    val schemaVersion: Int? = null,
    val summary: ArchiveCountsDto? = null,
    val errors: List<ArchiveValidationIssueDto> = emptyList(),
    val warnings: List<ArchiveValidationIssueDto> = emptyList()
)

@Serializable
data class ArchiveValidationIssueDto(
    val code: String,
    val path: String,
    val message: String
)

@Serializable
data class AccountErasureResponseDto(
    val erasedAt: String,
    val erasedUserId: String,
    val deletedCounts: Map<String, Int> = emptyMap()
)
