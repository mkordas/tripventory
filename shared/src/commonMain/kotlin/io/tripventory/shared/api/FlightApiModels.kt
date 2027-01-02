package io.tripventory.shared.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import io.tripventory.shared.domain.StatisticsCoverage

@Serializable
data class AirportDto(
    val geoEntityId: String,
    val iataCode: String?,
    val icaoCode: String?,
    val name: String,
    val cityName: String?,
    val countryName: String?,
    val lifecycleStatus: String
) {
    val displayName: String
        get() = listOfNotNull(name, cityName, countryName, iataCode).distinct().joinToString(" · ")
}

/** Offline copy of the IATA airport catalogue. [version] is the server's ETag value (without quotes). */
@Serializable
data class AirportSnapshotDto(
    val version: String,
    val airports: List<AirportSnapshotEntryDto>,
    /** True only when the server included its complete published-score projection. */
    val publishedScoresAvailable: Boolean = false
)

@Serializable
data class AirportSnapshotEntryDto(
    val geoEntityId: String,
    val iataCode: String,
    val icaoCode: String? = null,
    val name: String,
    val cityName: String? = null,
    val countryName: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val timeZoneId: String? = null,
    val lifecycleStatus: String,
    val annualPassengers: Long? = null,
    val passengersYear: Int? = null,
    /** AirportRarity v2 result (TVAP3): a `RarityTier` name, null when the airport has no rarity. Absent in older snapshots. */
    val rarityTier: String? = null,
    val isVaulted: Boolean = false,
    /** `AviationTrait` names. */
    val aviationTraits: List<String> = emptyList(),
    /** `AirportRarityExplanation` name. */
    val rarityExplanation: String? = null,
    /** Field elevation in metres above sea level (TVAP4); null when unknown (Tier E). */
    val elevationMeters: Int? = null,
    /** Published editorial airport score (TVAP5); null means not rated. */
    val score: PublishedSightScore? = null
)

/** Local airport time; [utcOffset] is only sent when the local time is ambiguous because of a clock change. */
@Serializable
data class ManualFlightMomentDto(val localDateTime: String, val utcOffset: String? = null)

/** A flight typed in by the user. [status] is PLANNED or COMPLETED, derived from the device clock when entered. */
@Serializable
data class ManualFlightDto(
    /** Optional (blank or null) for historical untimed flights (`DATE_ONLY`, `MONTH`, `YEAR`); never a placeholder such as `XX000`. */
    val flightNumber: String?,
    val originIata: String,
    val destinationIata: String,
    val departure: ManualFlightMomentDto? = null,
    val arrival: ManualFlightMomentDto? = null,
    val status: String,
    /** `EXACT_INSTANT` (default), `DATE_ONLY` (`localDateTime` is `YYYY-MM-DD`), `MONTH` or `YEAR` (closed span in [departureSpanStart]/[departureSpanEnd]). */
    val timePrecision: String = "EXACT_INSTANT",
    val carrierCode: String? = null,
    /** Closed inclusive span start (`YYYY-MM-01` for `MONTH`; `YYYY-01-01` for `YEAR`); null for exact-day/timed rows. */
    val departureSpanStart: String? = null,
    /** Closed inclusive span end (`YYYY-MM-last` for `MONTH`; `YYYY-12-31` for `YEAR`); null for exact-day/timed rows. */
    val departureSpanEnd: String? = null,
    val excludeFromRecurringSharing: Boolean = false,
)

@Serializable
data class ManualFlightRequestDto(val clientMutationId: String, val flight: ManualFlightDto)

/** Looks a flight up by its number on a local departure date (`YYYY-MM-DD`). */
@Serializable
data class FlightNumberSearchRequest(val flightNumber: String, val departureDate: String)

@Serializable
data class FlightSearchRequest(
    val originIata: String,
    val destinationIata: String,
    val departureDate: String
)

@Serializable
data class FlightTimeDto(
    val localDateTime: String,
    val timeZoneId: String,
    val utcOffset: String,
    val instantUtc: String
)

@Serializable
data class FlightCandidateDto(
    val providerCode: String,
    val candidateId: String,
    val flightNumber: String,
    val marketingCarrierCode: String?,
    val operatingCarrierCode: String?,
    val originIata: String,
    val destinationIata: String,
    val scheduledDeparture: FlightTimeDto,
    val scheduledArrival: FlightTimeDto,
    val aircraftTypeCode: String?,
    val dataQualityLabel: String
)

@Serializable
data class SelectFlightRequest(
    val providerCode: String,
    val candidateId: String
)

@Serializable
data class FlightActivityDto(
    val id: String,
    val status: String,
    val flight: FlightCandidateDto,
    val createdAt: String,
    val rowVersion: Long = 0,
    val actualDeparture: FlightTimeDto? = null,
    val actualArrival: FlightTimeDto? = null,
    val actualAircraftRegistration: String? = null,
    val actualDestinationIata: String? = null,
    val provenance: FlightFieldProvenanceDto = FlightFieldProvenanceDto(),
    val manualCorrectionAt: String? = null,
    /** `★`: countries this flight reached for the first time in the whole history (TV-215); empty when the server did not send them. */
    val firstTimeCountries: List<String> = emptyList(),
    /** `★`: the earliest flight to touch a RARE-or-rarer or VAULTED airport (TV-215). */
    val firstTimeAirport: Boolean = false
)

/** A historical untimed flight (`DATE_ONLY`, `MONTH` or `YEAR`; TV-250/TV-277/TV-1141): no clock time, zone or instant, and the number/airline may be unknown. */
@Serializable
data class DateOnlyFlightDto(
    val id: String,
    val status: String = "COMPLETED",
    val timePrecision: String = "DATE_ONLY",
    val flightNumber: String? = null,
    val carrierCode: String? = null,
    val originIata: String,
    val destinationIata: String,
    /** Plain `YYYY-MM-DD` for `DATE_ONLY`; null for `MONTH`/`YEAR` so legacy wire fields never carry fabricated days. */
    val departureDate: String? = null,
    val arrivalDate: String? = null,
    val createdAt: String = "",
    /** Closed inclusive span (`YYYY-MM-01`..`YYYY-MM-last` for `MONTH`; `YYYY-01-01`..`YYYY-12-31` for `YEAR`). */
    val departureSpanStart: String? = null,
    val departureSpanEnd: String? = null,
    val actualDestinationIata: String? = null,
    val rowVersion: Long = 0,
    val firstTimeCountries: List<String> = emptyList(),
)

/** Source of each actual value: PROVIDER, CSV_IMPORT or MANUAL_USER; null when no actual value is recorded. */
@Serializable
data class FlightFieldProvenanceDto(
    val actualDeparture: String? = null,
    val actualArrival: String? = null,
    val aircraftRegistration: String? = null,
    val actualDestination: String? = null
)

@Serializable
data class FlightDistanceMethodologyDto(
    val methodCode: String,
    val earthRadiusKm: Double,
    val unit: String = "km",
    val actualFlownGpsDistance: Boolean = false,
    val coordinateSource: String,
    val yearAttributionPolicy: String,
    val divertedRoutePolicy: String
)

@Serializable
data class FlightPeriodStatisticsDto(
    val completedFlightCount: Int,
    val completedOnScheduledRouteCount: Int,
    val divertedFlightCount: Int,
    val plannedFlightCount: Int,
    val unconfirmedFlightCount: Int,
    val cancelledFlightCount: Int,
    val flownDistanceKm: Double,
    val plannedDistanceKm: Double,
    val unconfirmedDistanceKm: Double,
    val flownSegmentsWithDistance: Int,
    val flownSegmentsMissingCoordinates: Int,
    val plannedSegmentsWithDistance: Int,
    val plannedSegmentsMissingCoordinates: Int,
    val unconfirmedSegmentsWithDistance: Int,
    val unconfirmedSegmentsMissingCoordinates: Int,
    val partialFlownDistance: Boolean
)

@Serializable
data class MonthlyFlightActivityDto(
    val month: Int,
    val completedFlightCount: Int,
    val divertedFlightCount: Int = 0,
    val plannedFlightCount: Int = 0,
    val unconfirmedFlightCount: Int = 0,
    val cancelledFlightCount: Int = 0,
    val flownDistanceKm: Double,
    val flownSegmentsMissingCoordinates: Int = 0,
    val partialFlownDistance: Boolean = false
)

@Serializable
data class FlightStatisticsDto(
    val referenceYear: Int,
    val timeZoneId: String,
    val currentYear: FlightPeriodStatisticsDto,
    val allTime: FlightPeriodStatisticsDto,
    val methodology: FlightDistanceMethodologyDto,
    val monthlyActivity: List<MonthlyFlightActivityDto> = emptyList(),
    val availableYears: List<Int> = emptyList()
)


@Serializable
data class FlightMomentInputDto(
    val localDateTime: String,
    val timeZoneId: String,
    val utcOffset: String
)

@Serializable
data class FlightCorrectionHistoryEntryDto(
    val id: String,
    val source: String,
    val changedFields: List<String>,
    val previousValues: JsonObject,
    val newValues: JsonObject,
    val createdAt: String
)

@Serializable
data class FlightCorrectionRequestDto(
    val expectedVersion: Long,
    val status: String? = null,
    val actualDeparture: FlightMomentInputDto? = null,
    val actualArrival: FlightMomentInputDto? = null,
    val actualAircraftRegistration: String? = null,
    val actualDestinationIata: String? = null,
    /** Historical untimed flight corrections (`DATE_ONLY`, `MONTH`, `YEAR`; TV-1141). */
    val timePrecision: String? = null,
    val departureDate: String? = null,
    val arrivalDate: String? = null,
    val departureSpanStart: String? = null,
    val departureSpanEnd: String? = null,
    val flightNumber: String? = null,
    val carrierCode: String? = null,
)

@Serializable
data class ApiProblemDto(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
    val instance: String? = null,
    /** Stable error category (TV-281), e.g. `conflict`; `detail` is already localized for it. */
    val code: String? = null,
    /** Domain explanation from the server (English), e.g. which activity overlaps; absent for internal failures. */
    val reason: String? = null,
    /** Support code (TV-273): same value as the `X-Request-Id` response header. */
    val requestId: String? = null
)

@Serializable
data class PlaceDto(
    val geoEntityId: String,
    val entityType: String,
    val name: String,
    val lifecycleStatus: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val countryName: String? = null
)

@Serializable
data class CountryCategoryProgressDto(
    val code: String,
    val nameKey: String,
    val descriptionKey: String,
    val totalCount: Int,
    val visitedCount: Int,
    val included: Boolean
)

@Serializable
data class CountryItemDto(
    val geoEntityId: String,
    val name: String,
    val isoAlpha2: String? = null,
    val isoAlpha3: String? = null,
    val mapKey: String,
    val flagEmoji: String? = null,
    val flagAssetKey: String? = null,
    val mapLatitude: Double? = null,
    val mapLongitude: Double? = null,
    val categoryCodes: List<String> = emptyList(),
    val visited: Boolean = false,
    val lastVisitedOn: String? = null,
    /** Switching any of these categories on removes this entry from the list (England etc. replace the United Kingdom). */
    val replacedByCategories: List<String> = emptyList(),
    /** Estimated international tourist arrivals per year (catalogue estimate, rounded); null when unknown. Drives the rarity tier. */
    val annualVisitors: Long? = null,
    /** Estimated population, for the country card; null when the catalogue has no figure. */
    val population: Long? = null,
    /** Travel safety tier 1 (SAFE HAVEN) to 7 (NO-GO ZONE), see TravelSafety; null for an old cache. */
    val safetyLevel: Int? = null,
    /** ISO alpha-2 of the country a dependent territory belongs to; null for countries. */
    val dependentOfIso: String? = null
) {
    /** Whether this entry belongs to the list when [included] categories are on. */
    fun counts(included: Set<String>): Boolean = categoryCodes.any(included::contains) && replacedByCategories.none(included::contains)
}

@Serializable
data class CountryProgressDto(
    val visitedCount: Int,
    val categoryProgress: List<CountryCategoryProgressDto>,
    val countries: List<CountryItemDto>,
    val countWesternSaharaCityVisits: Boolean = true,
    val countIntegralOverseasInSovereign: Boolean = false,
    /** A stay after landing shorter than this is a connection (transit) and counts no country. */
    val transitThresholdMinutes: Int = 360,
    /** Off by default: countries are derived from flights and trips; true lets the user mark one on the map by hand. */
    val allowManualCountryMarking: Boolean = false
)

@Serializable
data class UpdateCountryCategoryPreferencesDto(
    /** Null leaves categories unchanged for a manual-marking-only update; an empty list explicitly clears them. */
    val includedCategoryCodes: List<String>? = null,
    val countWesternSaharaCityVisits: Boolean? = null,
    val countIntegralOverseasInSovereign: Boolean? = null,
    val transitThresholdMinutes: Int? = null,
    val allowManualCountryMarking: Boolean? = null
)

@Serializable
data class HistoricalCityStopRequestDto(
    val geoEntityId: String,
    val arrivalOn: String? = null,
    val departureOn: String? = null,
    val note: String? = null,
    /** Just passing through: the stop stays on the trip but its country is not counted. */
    val transit: Boolean = false,
    val stopId: String? = null,
    val visitTargetId: String? = null
)

@Serializable
data class HistoricalRoadTripRequestDto(
    val title: String? = null,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val cityStops: List<HistoricalCityStopRequestDto>,
    val notes: String? = null,
    val travelMode: String = "CAR",
    /** Optional local clock times (HH:mm) with an IANA zone; with them the trip occupies the timeline and may not overlap other activities. */
    val startTime: String? = null,
    val endTime: String? = null,
    val timeZoneId: String? = null,
    val expectedRowVersion: Long? = null,
    val creationId: String? = null
)

@Serializable
data class StartRoadTripRecordingRequestDto(
    /** Optional: an unnamed recording is shown as "<mode> · <date>". */
    val title: String? = null,
    val notes: String? = null,
    val travelMode: String = "CAR"
)

@Serializable
data class RoadTripTrackPointRequestDto(
    val clientSampleId: String,
    val sequenceNo: Long,
    val recordedAt: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val altitudeMeters: Double? = null,
    val speedMetersPerSecond: Double? = null,
    val headingDegrees: Double? = null
)

@Serializable
data class AppendRoadTripPointsRequestDto(val points: List<RoadTripTrackPointRequestDto>)

@Serializable
data class RoadTripCityStopDto(
    val id: String,
    val ordinal: Int,
    val geoEntityId: String,
    val cityName: String,
    val arrivalOn: String? = null,
    val departureOn: String? = null,
    val note: String? = null,
    val countryNames: List<String> = emptyList(),
    val transit: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val visitTargetId: String? = null,
    val entityType: String = "CITY"
)

@Serializable
data class RoadTripTrackPointDto(
    val id: String,
    val clientSampleId: String,
    val sequenceNo: Long,
    val recordedAt: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val altitudeMeters: Double? = null,
    val speedMetersPerSecond: Double? = null,
    val headingDegrees: Double? = null
)

/** Stable codes for how a road trip distance was derived. Servers send these; clients map them to localized text. */
object RoadTripDistanceMethodology {
    const val GPS_TRACK = "GPS_TRACK"
    const val HAVERSINE = "HAVERSINE_ESTIMATE"
    const val PARTIAL_HAVERSINE = "PARTIAL_HAVERSINE_ESTIMATE"
    const val MISSING_COORDINATES = "MISSING_COORDINATES"
    const val UNAVAILABLE = "UNAVAILABLE"
}

@Serializable
data class RoadTripDto(
    val id: String,
    val activityId: String,
    val title: String,
    val captureMode: String,
    val status: String,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val startedAt: String? = null,
    val endedAt: String? = null,
    val notes: String? = null,
    val rowVersion: Long,
    val createdAt: String,
    val cityStops: List<RoadTripCityStopDto> = emptyList(),
    val trackPointCount: Long = 0,
    val lastSequenceNo: Long? = null,
    val trackPoints: List<RoadTripTrackPointDto> = emptyList(),
    val travelMode: String = "CAR",
    val countriesVisited: List<String> = emptyList(),
    val distanceKm: Double? = null,
    /** Typed code for how [distanceKm] was derived; clients localize it (see [RoadTripDistanceMethodology]). */
    val distanceMethodology: String = RoadTripDistanceMethodology.UNAVAILABLE,
    /** Legs measured and legs missing coordinates, only meaningful for [RoadTripDistanceMethodology.PARTIAL_HAVERSINE]. */
    val distanceMeasuredLegs: Int = 0,
    val distanceMissingLegs: Int = 0,
    val startTime: String? = null,
    val endTime: String? = null,
    val timeZoneId: String? = null,
    /** True only when the user typed the name; otherwise show a name calculated from the stops. */
    val customTitle: Boolean = false,
    /** Flag emoji of the countries on the trip. */
    val countryFlags: List<String> = emptyList(),
    /** Countries this trip reached for the first time in the whole history (visits, flights, other trips), decided by the server. */
    val firstTimeCountries: List<String> = emptyList()
)

@Serializable
data class TrackAppendResultDto(
    val accepted: Int,
    val alreadyStored: Int,
    val lastSequenceNo: Long? = null
)

@Serializable
data class VisitEpisodeDto(
    val id: String,
    val activityId: String,
    val geoEntityId: String,
    val placeName: String,
    val precision: String,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val stayGroupId: String? = null,
    val parentEpisodeId: String? = null,
    val source: String,
    val notes: String? = null,
    val rowVersion: Long,
    /** Explicit country sides of a transboundary sight; more than one is a multi-country visit. Empty when none was chosen. */
    val countrySideIds: List<String> = emptyList()
)

@Serializable
data class VisitTimelineEntryDto(
    val id: String,
    val eventType: String,
    val activityId: String,
    val geoEntityId: String,
    val placeName: String,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val precision: String,
    val source: String,
    val confidence: String,
    val notes: String? = null,
    val relatedActivityTitle: String? = null,
    val travelMode: String? = null,
    val stopOrdinal: Int? = null,
    /** GeoEntity type (e.g. `ATTRACTION`, `CITY`, `AIRPORT`, `TERRITORIAL_UNIT`); null in older caches. */
    val entityType: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevationMeters: Int? = null,
    /** `RarityTier` name for the visited place when known (Tier E: null when unknown). */
    val rarityTier: String? = null
)

@Serializable
data class CreateVisitRequestDto(
    val geoEntityId: String,
    val precision: String,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val stayGroupId: String? = null,
    val parentEpisodeId: String? = null,
    val notes: String? = null,
    val countryGeoEntityIds: List<String>? = null,
    val firstVisitOnly: Boolean = false
)

/** `PATCH /api/v1/visits/{id}`: `notes` null keeps, blank clears; `countryGeoEntityIds` null keeps the current country side. */
@Serializable
data class UpdateVisitRequestDto(
    val rowVersion: Long,
    val precision: String,
    val startsOn: String? = null,
    val endsOn: String? = null,
    val notes: String? = null,
    val countryGeoEntityIds: List<String>? = null
)

@Serializable
data class CollectionDto(
    val id: String,
    val name: String,
    val description: String? = null,
    val memberCount: Int,
    val visitedCount: Int,
    val createdAt: String,
    val kind: String? = null,
    val nameKey: String? = null,
    val systemCode: String? = null
) {
    /** Unknown ownership (including old cached responses) is read-only. */
    val editable: Boolean get() = kind == "USER_COLLECTION"
}

@Serializable
data class CreateCollectionRequestDto(val name: String, val description: String? = null)

@Serializable
data class CollectionMemberDto(
    val geoEntityId: String,
    val entityType: String,
    val name: String,
    val visited: Boolean,
    val addedAt: String,
    val categoryCode: String? = null,
    val artKey: String? = null,
    val unescoKind: String? = null,
    val countryName: String? = null,
    /** Presentation hint only; never used for classification, progress or rarity. */
    val thumbnailCategoryCode: String? = null,
    /** Geographic association only, not UNESCO membership or collected progress. */
    val relatedUnescoRefs: List<String> = emptyList(),
    val relatedUnescoKind: String? = null,
    /** Localized official property name and country, keyed by UNESCO reference. */
    val relatedUnescoLabels: Map<String, String> = emptyMap()
)

@Serializable
data class CollectionMembersPageDto(
    val items: List<CollectionMemberDto>,
    val nextCursor: String? = null,
    val editionToken: Long
)

@Serializable
data class CsvImportIssueDto(
    val code: String,
    val message: String,
    val sourceRowNumber: Int? = null,
    val relatedRowNumbers: List<Int> = emptyList(),
    val relatedActivityId: String? = null
)

@Serializable
data class CsvImportRowDto(
    val rowNumber: Int,
    val originalRow: String,
    val state: String,
    val issues: List<CsvImportIssueDto> = emptyList(),
    val flightNumber: String? = null,
    val reviewed: Boolean = false,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val departureLocal: String? = null,
    val arrivalLocal: String? = null,
    val removed: Boolean = false,
    /** `DATE_ONLY` rows carry plain dates in [departureLocal]/[arrivalLocal]; no clock time was recorded (`TV-252`). */
    val timePrecision: String = CsvImportTimePrecision.EXACT_INSTANT,
    val passengerHint: String? = null,
    /** Current status of a linked flight when resuming an import after correction. */
    val flightStatus: String? = null
)

/** Values of [CsvImportRowDto.timePrecision]. */
object CsvImportTimePrecision {
    const val EXACT_INSTANT = "EXACT_INSTANT"
    const val DATE_ONLY = "DATE_ONLY"
    const val MONTH = "MONTH"
    const val YEAR = "YEAR"
}

/** Values of [CsvImportPreviewDto.sourceSchema]: the export layout recognised from the CSV header row (`TV-252`). */
object CsvSourceSchema {
    const val NATIVE = "NATIVE"
    const val MYFLIGHTRADAR24 = "MYFLIGHTRADAR24"
    const val OPENFLIGHTS = "OPENFLIGHTS"
}

@Serializable
data class CsvImportPreviewDto(
    val batchId: String,
    val status: String,
    val rows: List<CsvImportRowDto>,
    /** True when the identical file was already previewed and that unfinished batch is being continued. */
    val reused: Boolean = false,
    /** Recognised export layout, see [CsvSourceSchema]. */
    val sourceSchema: String = CsvSourceSchema.NATIVE,
    val requiresPassengerConfirmation: Boolean = false,
    val passengerConfirmed: Boolean = false,
    val passengerConfirmedName: String? = null,
    /** Present only for the actual commit response; null on older servers or restored previews. */
    val newlyCommittedCount: Int? = null,
    val newlyConfirmedActualCount: Int? = null,
)

/**
 * `?view=compact` response of CSV/ICS preview, review, reset-review and commit (`TV-326`).
 * Carries batch status, schema, the passenger gate and counts by row state; never rows or original text.
 */
@Serializable
data class CsvImportCompactViewDto(
    val batchId: String,
    val status: String,
    val sourceSchema: String = CsvSourceSchema.NATIVE,
    val requiresPassengerConfirmation: Boolean = false,
    val passengerConfirmed: Boolean = false,
    val passengerConfirmedName: String? = null,
    val reused: Boolean = false,
    val totalRows: Int = 0,
    val countsByState: Map<String, Int> = emptyMap()
)

/** One row of `GET .../{batchId}/rows`: no original line. [activityId] and [flightStatus] are set once committed. */
@Serializable
data class CsvImportRowSummaryDto(
    val rowNumber: Int,
    val state: String,
    val reviewed: Boolean = false,
    val removed: Boolean = false,
    val flightNumber: String? = null,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val departureLocal: String? = null,
    val arrivalLocal: String? = null,
    val timePrecision: String = CsvImportTimePrecision.EXACT_INSTANT,
    val passengerHint: String? = null,
    val issues: List<CsvImportIssueDto> = emptyList(),
    val activityId: String? = null,
    val flightStatus: String? = null,
    val rowVersion: Long = 0
)

/** A page of rows ordered by row number; pass [nextCursor] back as `cursor` for the next page, null means last. */
@Serializable
data class CsvImportRowPageDto(
    val batchId: String,
    val rows: List<CsvImportRowSummaryDto>,
    val nextCursor: Int? = null
)

@Serializable
data class CsvPreviewRequestDto(val csvText: String)

@Serializable
data class CsvRowDecisionDto(val rowNumber: Int, val keep: Boolean)

@Serializable
data class CsvReviewRequestDto(val decisions: List<CsvRowDecisionDto>)

@Serializable
data class IcsPreviewRequestDto(val icsText: String)

@Serializable
data class IcsPassengerConfirmRequestDto(val confirmed: Boolean, val passengerName: String? = null)

/** If asserted, passenger identity must match the saved confirmation; commit never grants consent. */
@Serializable
data class IcsCommitRequestDto(val passengerConfirmed: Boolean = false, val passengerName: String? = null)

@Serializable
data class FlightTimelineProvenanceDto(
    val scheduleSource: String,
    val dataQualityLabel: String,
    val actualDepartureSource: String? = null,
    val actualArrivalSource: String? = null,
    val aircraftSource: String? = null,
    val actualDestinationSource: String? = null,
    val manualCorrectionAt: String? = null
)

@Serializable
data class FlightTimelineEntryDto(
    val id: String,
    val status: String,
    val flightNumber: String,
    val marketingCarrierCode: String? = null,
    val operatingCarrierCode: String? = null,
    val originIata: String,
    val destinationIata: String,
    val actualDestinationIata: String? = null,
    val scheduledDeparture: FlightTimeDto,
    val scheduledArrival: FlightTimeDto,
    val actualDeparture: FlightTimeDto? = null,
    val actualArrival: FlightTimeDto? = null,
    val aircraftTypeCode: String? = null,
    val actualAircraftRegistration: String? = null,
    val effectiveDepartureDateLocal: String,
    val provenance: FlightTimelineProvenanceDto,
    val createdAt: String,
    val rowVersion: Long = 0
)

@Serializable
data class FlightTimelinePageDto(
    val items: List<FlightTimelineEntryDto>,
    val page: Int,
    val pageSize: Int,
    val totalCount: Long,
    val hasNext: Boolean,
    val timeZoneId: String,
    val availableYears: List<Int> = emptyList(),
    val availableAirlines: List<String> = emptyList(),
    val availableAirports: List<String> = emptyList()
)

@Serializable
data class DashboardSummaryDto(
    val referenceYear: Int,
    val timeZoneId: String,
    val totalFlights: Int,
    val completedFlights: Int,
    val plannedFlights: Int,
    val unconfirmedFlights: Int,
    val cancelledFlights: Int,
    val airDistanceThisYearKm: Double,
    val airDistanceAllTimeKm: Double,
    val flightsMissingDistanceThisYear: Int,
    val flightsMissingDistance: Int,
    val partialAirDistance: Boolean,
    val visitedPlaces: Int,
    val visitedCountries: Int,
    val totalRoadTrips: Int,
    val completedRoadTrips: Int,
    val activeRecordings: Int,
    val gpsRecordedRoadDistanceKm: Double
) {
    val isGenuinelyEmpty: Boolean
        get() = totalFlights == 0 &&
            visitedPlaces == 0 &&
            visitedCountries == 0 &&
            totalRoadTrips == 0 &&
            activeRecordings == 0

    val hasTransportActivities: Boolean
        get() = totalRoadTrips > 0 || activeRecordings > 0
}

@Serializable
data class SightCatalogItemDto(
    val catalogEntryId: String,
    val geoEntityId: String,
    val rank: Int,
    val categoryCode: String,
    val name: String,
    val countryName: String? = null,
    val illustrationAssetKey: String? = null,
    val shortDescription: String? = null,
    val visited: Boolean,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevationMeters: Int? = null,
    /** `RarityTier` name from PlaceRarity when known (Tier E: null when no visitor/accessibility data). */
    val rarityTier: String? = null,
    /** Number of countries a property spans (transboundary when above 1); 0 when no country link is known. */
    val countryCount: Int = 0,
    /** Number of `COMPONENT_POINT` places of a serial property; 0 or 1 for a single-site entity. */
    val componentCount: Int = 0,
    val unescoKind: String? = null,
    val worldSetCodes: List<String> = emptyList(),
    val unescoRef: String? = null,
    /** Optional presentation hint from the canonical name. */
    val thumbnailCategoryCode: String? = null,
    /** Geographic association only, not UNESCO membership or collected progress. */
    val relatedUnescoRefs: List<String> = emptyList(),
    val relatedUnescoKind: String? = null,
    /** Localized official property name and country, keyed by UNESCO reference. */
    val relatedUnescoLabels: Map<String, String> = emptyMap()
)

@Serializable
data class TopSightsProgressDto(
    val collectionCode: String,
    val totalCount: Int,
    val visitedGeoEntityIds: List<String>
)

/** One completed landing and whether its country counts (stay reaches the transit limit, or the user overrode it). */
@Serializable
data class FlightLandingDto(
    val flightId: String,
    val flightNumber: String,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val countryId: String,
    val countryName: String,
    val countryIsoAlpha2: String? = null,
    val arrivedOn: String,
    val stayMinutes: Long? = null,
    val counted: Boolean,
    /** COUNT or TRANSIT when the user overrode the rule for this landing. */
    val overrideMode: String? = null,
    /** The user's transit limit that applied to this decision, in minutes. */
    val transitThresholdMinutes: Int = 360,
    /** Key of the country in the localized territory names; `null` when unknown. */
    val countryMapKey: String? = null
)

/** Why a country counts. No flights means trips or a manual mark count it. */
@Serializable
data class CountryFlightReasonsDto(
    val countryId: String,
    val flights: List<FlightLandingDto> = emptyList(),
    val otherSources: Boolean = false
)

/** A road trip behind a counted country; [occurredOn] is the earliest dated stop there, null when undated. */
@Serializable
data class CountryTripReasonDto(val tripId: String, val title: String, val occurredOn: String? = null)

/** A direct visit (city or sight) behind a counted country. */
@Serializable
data class CountryVisitReasonDto(val visitId: String, val placeName: String, val occurredOn: String? = null)

/** Why a country counts across every source (`GET /api/v1/countries/reasons`). [otherSources] means a by-hand mark with no flight, trip or visit. */
@Serializable
data class CountryReasonsDto(
    val countryId: String,
    val flights: List<FlightLandingDto> = emptyList(),
    val trips: List<CountryTripReasonDto> = emptyList(),
    val visits: List<CountryVisitReasonDto> = emptyList(),
    val otherSources: Boolean = false
)

@Serializable
data class ImpactCountryDto(
    val countryId: String,
    val name: String,
    val isoAlpha2: String? = null,
    val causes: List<FlightLandingDto> = emptyList()
)

/** Dry-run result of adding a flight: countries it would add and countries it would stop counting. Nothing is saved. */
@Serializable
data class FlightCountryImpactDto(
    val transitThresholdMinutes: Int,
    val gained: List<ImpactCountryDto> = emptyList(),
    val lost: List<ImpactCountryDto> = emptyList(),
    val newFlightStayMinutes: Long? = null,
    val newFlightCounted: Boolean? = null,
    val newFlightCountryName: String? = null,
    /** Why the flight could not be added (overlap, bad times); the lists are then empty. */
    val problem: String? = null
)

@Serializable
data class FlightBookingDto(val bookingCode: String? = null)

@Serializable
data class FlightStayOverrideRequestDto(val mode: String)

/**
 * Private read-only progress changes for one plan or a selection (TV-337/369).
 * POST /api/v1/flights/potential takes 1–8 flightIds and optionally expectedVersions keyed by every
 * distinct ID. The first requested flight anchors flightId/version. Variants cover the full selection,
 * using canonical GeoEntity IDs. Only a single distinct flight includes a route briefing.
 */
@Serializable
data class FlightPotentialDto(
    val flightId: String,
    val version: Long,
    val variants: List<FlightPotentialVariantDto>,
    val briefing: FlightPotentialBriefingDto? = null
)

@Serializable
data class FlightPotentialBriefingDto(
    val loadedAt: String,
    val distanceKilometers: FlightPotentialBriefingValueDto<Double>,
    val distanceEarthSharePercent: FlightPotentialBriefingValueDto<Double>,
    val scheduledDurationMinutes: FlightPotentialBriefingValueDto<Long>,
    val clockChangeMinutes: FlightPotentialBriefingValueDto<Long>,
    val crossesEquator: FlightPotentialBriefingValueDto<Boolean>,
    val crossesDateLine: FlightPotentialBriefingValueDto<Boolean>,
    val destinationRarityTier: FlightPotentialBriefingValueDto<String>,
    val destinationAnnualPassengers: FlightPotentialBriefingValueDto<Long>,
    val destinationSpecialApproach: FlightPotentialBriefingValueDto<String>,
    val firstAircraftType: FlightPotentialBriefingValueDto<Boolean>,
    val firstCountry: FlightPotentialBriefingValueDto<Boolean>,
    val firstAirport: FlightPotentialBriefingValueDto<Boolean>
)

@Serializable
data class FlightPotentialBriefingValueDto<T>(
    /** KNOWN, UNKNOWN, NOT_APPLICABLE or CONDITIONAL. */
    val state: String,
    val value: T? = null
)

@Serializable
data class FlightPotentialVariantDto(
    /** CALCULATED, TRANSIT_ASSUMED, STAY_ASSUMED or RECORDED_OVERRIDE. */
    val assumption: String,
    val countries: List<FlightPotentialCountryDto> = emptyList(),
    val airports: List<FlightPotentialAirportDto> = emptyList(),
    val setProgress: List<FlightPotentialSetProgressDto> = emptyList(),
    val trophyTiers: List<FlightPotentialTrophyTierDto> = emptyList(),
    val truncated: Boolean = false
)

@Serializable
data class FlightPotentialCountryDto(
    val countryId: String,
    val beforeCounted: Boolean,
    val afterCounted: Boolean
)

@Serializable
data class FlightPotentialAirportDto(
    val airportId: String,
    val beforeStates: List<String> = emptyList(),
    val afterStates: List<String> = emptyList(),
    val iataCode: String? = null,
    val name: String? = null
)

@Serializable
data class FlightPotentialSetProgressDto(
    val collectionId: String,
    val systemCode: String? = null,
    val editionToken: Long,
    val beforeCollected: Int,
    val afterCollected: Int,
    val total: Int? = null,
    /** AVAILABLE, EMPTY or UNAVAILABLE. */
    val state: String
)

@Serializable
data class FlightPotentialTrophyTierDto(
    val familyId: String,
    val tier: String,
    val beforeUnlocked: Boolean,
    val afterUnlocked: Boolean
)

@Serializable
data class OverviewStatsCountryDto(
    val isoAlpha2: String? = null,
    val name: String,
    val flagEmoji: String? = null,
    val geoEntityId: String? = null,
    val mapKey: String? = null,
    val flagAssetKey: String? = null,
    /** Estimated international tourist arrivals per year; null when the catalogue has no estimate. */
    val annualVisitors: Long? = null,
    val lastVisitedOn: String? = null,
    val isoAlpha3: String? = null,
    /** Category codes of the country (UN member, de facto, dependent...), for the status labels on its popup. */
    val categoryCodes: List<String> = emptyList(),
    /** IATA codes of the airports the user landed at in this country; the map uses them to keep only flights that involve it. */
    val airportIatas: List<String> = emptyList(),
    val population: Long? = null,
    val safetyLevel: Int? = null,
    /** How many times the country was visited in the period (counted landings); at least 1. */
    val visits: Int = 1,
    val visitsAtLeast: Boolean = false,
    /** Absent on period reads and older cached responses. */
    val mappa: io.tripventory.shared.mappamundi.MappaMundiTotals? = null,
)

/** One calendar month of the Overview chart; month is 1..12. All time sums the same month of every year. */
@Serializable
data class OverviewMonthDto(val month: Int, val flights: Int = 0, val distanceKm: Double = 0.0)

/** A single flight picked out for the highlights (longest, shortest). */
@Serializable
data class OverviewFlightHighlightDto(val originIata: String, val destinationIata: String, val distanceKm: Double, val date: String? = null)

/** A most-used item (airport, route or airline) with how often it occurs. */
@Serializable
data class OverviewTopDto(val label: String, val count: Int)

/** Figures under the Overview map; [year] null means all time, [through] set means cumulative up to that year (Era scrubber). */
@Serializable
data class OverviewStatsDto(
    val year: Int? = null,
    val through: Int? = null,
    val availableYears: List<Int> = emptyList(),
    val visitedCountries: Int = 0,
    val totalCountries: Int = 0,
    val worldPercent: Double = 0.0,
    val worldPercentCoverage: StatisticsCoverage = StatisticsCoverage.COMPLETE,
    val countries: List<OverviewStatsCountryDto> = emptyList(),
    val flights: Int = 0,
    val distanceKm: Double = 0.0,
    val distanceCoverage: StatisticsCoverage = StatisticsCoverage.COMPLETE,
    val airports: Int = 0,
    val minutesInAir: Long = 0,
    val timeInAirCoverage: StatisticsCoverage = StatisticsCoverage.COMPLETE,
    val airlines: Int = 0,
    /** Always 12 entries when present: the year's months, or every year's same month for all time. */
    val monthly: List<OverviewMonthDto> = emptyList(),
    val longestFlight: OverviewFlightHighlightDto? = null,
    val shortestFlight: OverviewFlightHighlightDto? = null,
    val topAirport: OverviewTopDto? = null,
    val topRoute: OverviewTopDto? = null,
    val topAirline: OverviewTopDto? = null,
    val dateOnlyFlights: Int = 0,
    val monthOnlyFlights: Int = 0,
    val yearOnlyFlights: Int = 0,
    val possibleFlights: Int = 0,
    val minutesCoverage: StatisticsCoverage = timeInAirCoverage,
    /** Month or custom range echo, so a client never shows another period's figures. */
    val from: String? = null,
    val to: String? = null,
)

/** Proposed correction held separately from the flight record until confirmed by the user (TV-040). */
@Serializable
data class FlightQualityProposedCorrectionDto(
    val summaryCode: String,
    val targetStatus: String? = null,
    val actualDeparture: FlightMomentInputDto? = null,
    val actualArrival: FlightMomentInputDto? = null,
    val scheduledDeparture: FlightMomentInputDto? = null,
    val scheduledArrival: FlightMomentInputDto? = null
)

@Serializable
data class FlightQualityIssueDto(
    val id: String,
    val ruleId: String,
    val severity: String,
    val status: String,
    val targetKind: String,
    val flightId: String? = null,
    val csvBatchId: String? = null,
    val csvRowNumber: Int? = null,
    val flightNumber: String? = null,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val departureLocal: String? = null,
    val detailCode: String,
    val detailArgs: List<String> = emptyList(),
    val proposedCorrection: FlightQualityProposedCorrectionDto? = null,
    val resolutionAction: String? = null,
    val dismissReason: String? = null,
    val createdAt: String,
    val updatedAt: String,
    val resolvedAt: String? = null,
    val dismissedAt: String? = null
)

@Serializable
data class FlightQualityInboxResponseDto(
    val openCount: Int = 0,
    val resolvedCount: Int = 0,
    val dismissedCount: Int = 0,
    val countsByRule: Map<String, Int> = emptyMap(),
    val issues: List<FlightQualityIssueDto> = emptyList()
)

@Serializable
data class ResolveFlightQualityIssueRequestDto(val applyProposedCorrection: Boolean = true)

@Serializable
data class DismissFlightQualityIssueRequestDto(val reason: String? = null)


/** One aircraft type of the catalogue (TV-225+): [label] is "Manufacturer model"; the rarity tier is derived on the device from [produced] and [classic]. */
@Serializable
data class AircraftTypeDto(
    val icao: String,
    val label: String,
    val produced: Int,
    val classic: Boolean = false,
    val manufacturer: String = "",
    val family: String = "",
    val model: String = "",
    val propulsion: String = "",
    val productionStatus: String = "",
    val availability: String = "UNKNOWN",
    val collectionScope: String = "EXTENDED",
    val seatCapacity: Int? = null,
    val seatBasis: String? = null,
)

/** One deleted activity still inside its 30-day Trash window (TV-217); both instants are ISO-8601 UTC. */
@Serializable
data class TrashedActivityDto(
    val activityId: String,
    val activityType: String,
    val deletedAt: String,
    val purgeAfter: String,
    val flightSummary: TrashedFlightSummaryDto? = null,
)

@Serializable
data class TrashedFlightSummaryDto(
    val originCode: String? = null,
    val destinationCode: String? = null,
    val departureDay: String? = null,
    val flightNumber: String? = null,
)

/** One Discovery Inbox prompt (TV-256, Tier C): a dismissible question the app never answers on its own. */
@Serializable
data class DiscoveryPromptDto(
    val key: String,
    val kind: String,
    val flightId: String,
    val nextFlightId: String? = null,
    val sightId: String? = null,
    /** Sight prompts: the sight's category (`LANDMARK`, `PARK`, `VOLCANO`, ...), used to pick its pin. */
    val sightCategory: String? = null,
    /** Sight prompts: the sight is a UNESCO World Heritage Site. */
    val unesco: Boolean = false,
    val args: List<String> = emptyList(),
    /** Sight prompts: the earliest realistic local date (`yyyy-MM-dd`) and time (`HH:mm`, absent without a landing clock time) of reaching it. */
    val suggestedDate: String? = null,
    val suggestedTime: String? = null,
    /** Sight prompts: the local date and time (`HH:mm`, absent without a landing clock time) the flight landed. */
    val arrivalDate: String? = null,
    val arrivalTime: String? = null,
    /** Sight prompts: one-way car minutes from the airport. */
    val driveMinutes: Int? = null,
    /** Open-jaw prompts: the arrival and departure airports' geo entity ids, for the airport-trip stop (TV-289). */
    val airportIds: List<String> = emptyList(),
    /** Exact road-trip source supplied by the producer, never inferred from stops (TV-359). */
    val roadTripId: String? = null,
    /** Exact GPX candidate source supplied by the producer, not a landmark ID (TV-359). */
    val gpxCandidateId: String? = null,
    /** Connection prompts: the stay already counts without an answer (the canonical decision for this gap and the user's transit limit); `null` for other kinds. */
    val countedByDefault: Boolean? = null,
    /** Sight prompts: canonical GeoEntity artwork identifier, when reviewed original art is available. */
    val artKey: String? = null
)

@Serializable
data class DiscoveryPromptsResponseDto(
    val prompts: List<DiscoveryPromptDto> = emptyList(),
    val dismissedCount: Int = 0,
    /** How far (km) the sight search reached for this answer. */
    val radiusKm: Int = 100,
    /** The next wider search the user may ask for; `null` at the maximum. */
    val nextRadiusKm: Int? = null
)

@Serializable
data class DismissDiscoveryPromptRequestDto(val key: String)
