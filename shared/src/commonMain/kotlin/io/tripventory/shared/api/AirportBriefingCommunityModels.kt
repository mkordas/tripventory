package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Public privacy-safe aggregate for hand-luggage checks (TV-1198 Section 3B). */
@Serializable
data class BaggageCheckAggregateDto(
    val airportIata: String,
    val operatingAirline: String,
    val windowDays: Int,
    /** Null when the privacy threshold is not met; zero is never a suppression sentinel. */
    val uniquePersons: Int? = null,
    val uniqueDepartures: Int? = null,
    val uniqueDays: Int? = null,
    /** When false (<5 unique persons), exact counts and percentages are suppressed. */
    val publishable: Boolean,
    val dimensionYes: Int? = null,
    val dimensionNo: Int? = null,
    val dimensionUnknown: Int? = null,
    val dimensionRate: Double? = null,
    val dimensionWilsonLow: Double? = null,
    val dimensionWilsonHigh: Double? = null,
    val dimensionLabel: String = "INSUFFICIENT_DATA", // FREQUENT | REPORTED | INSUFFICIENT_DATA | UNKNOWN
    val weightYes: Int? = null,
    val weightNo: Int? = null,
    val weightUnknown: Int? = null,
    val weightRate: Double? = null,
    val weightWilsonLow: Double? = null,
    val weightWilsonHigh: Double? = null,
    val weightLabel: String = "INSUFFICIENT_DATA",
    val matrixBoth: Int? = null,
    val matrixDimensionOnly: Int? = null,
    val matrixWeightOnly: Int? = null,
    val matrixNeither: Int? = null,
    val updatedAt: String? = null,
)

@Serializable
data class BaggageCheckReportRequestDto(
    val airportIata: String,
    val operatingAirline: String,
    val localDepartureDate: String,
    val flightSegmentKey: String,
    val terminal: String? = null,
    val stage: String? = null, // CHECK_IN | GATE | BOTH | UNKNOWN
    val bagType: String? = null, // PERSONAL_ITEM | CABIN_BAG | NO_HAND_LUGGAGE | DID_NOT_FLY
    val dimensionChecked: String = "UNKNOWN", // YES | NO | UNKNOWN
    val weightChecked: String = "UNKNOWN", // YES | NO | UNKNOWN
    val feeChargedAmount: String? = null,
    val feeChargedCurrency: String? = null,
    val gateCheckedFree: Boolean? = null,
    val clientMutationId: String? = null,
    val expectedAirportId: String? = null,
    val expectedFlightVersion: Long? = null,
)

/** Owned linked report only, never the public cohort's private identifiers. */
@Serializable
data class LinkedBaggageReceiptDto(
    val id: String, val flightId: String, val airportId: String, val operatingAirline: String,
    val localDepartureDate: String, val stage: String, val bagType: String,
    val dimensionChecked: String, val weightChecked: String, val retracted: Boolean,
    val airportIata: String? = null, val linkedFlightVersion: Long? = null,
    val withdrawnByUser: Boolean = false, val moderationStatus: String? = null,
)

/** Public privacy-safe Wi-Fi quality aggregate (TV-1198 Section 3C). */
@Serializable
data class WifiQualityAggregateDto(
    val airportIata: String,
    val networkId: String,
    val windowDays: Int,
    val reportCount: Int? = null,
    val uniquePersons: Int? = null,
    val publishable: Boolean,
    val medianDownloadMbps: Double? = null,
    val meanDownloadMbps: Double? = null,
    val medianUploadMbps: Double? = null,
    val meanUploadMbps: Double? = null,
    val medianPingIdleMs: Double? = null,
    val medianLatencyDownMs: Double? = null,
    val medianLatencyUpMs: Double? = null,
    val medianJitterMs: Double? = null,
    val medianPacketLossPct: Double? = null,
    val ownerPinnedReport: WifiOwnerPinnedDto? = null,
    val updatedAt: String? = null,
)

@Serializable
data class WifiOwnerPinnedDto(
    val verifiedOn: String,
    val measurementExpired: Boolean,
    val descriptionExpired: Boolean,
    val downloadMbps: Double? = null,
    val uploadMbps: Double? = null,
    val pingIdleMs: Double? = null,
    val latencyDownMs: Double? = null,
    val latencyUpMs: Double? = null,
    val jitterMs: Double? = null,
    val packetLossPct: Double? = null,
    /** Public enum only. Free-form login notes remain private; curated guide contains public login steps. */
    val adsType: String? = null,
)

@Serializable
data class WifiSpeedReportRequestDto(
    val airportIata: String,
    val networkId: String,
    val terminal: String? = null,
    val zone: String? = null,
    val downloadMbps: Double? = null,
    val uploadMbps: Double? = null,
    val pingIdleMs: Double? = null,
    val latencyDownMs: Double? = null,
    val latencyUpMs: Double? = null,
    val jitterMs: Double? = null,
    val packetLossPct: Double? = null,
    val isVpn: Boolean = false,
    val isCellularExcluded: Boolean = false,
    val externalProvider: String? = null,
    val externalPlatform: String? = null,
    /** Kept as String because real result IDs exceed 32-bit Int. */
    val externalResultId: String? = null,
    val manualOverride: Boolean = false,
    val measuredAt: String? = null,
    val adsType: String? = null,
    val loginNotes: String? = null,
    val clientMutationId: String? = null,
    /** Required on authenticated HTTP writes; prevents a reassigned IATA redirecting the report. */
    val expectedAirportId: String? = null,
)

/** Owned receipt only; no private notes or location history are returned. */
@Serializable
data class WifiReportReceiptDto(
    val id: String, val airportId: String, val networkId: String, val retracted: Boolean,
    val measuredAt: String? = null, val downloadMbps: Double? = null, val uploadMbps: Double? = null,
    val withdrawnByUser: Boolean = false, val moderationStatus: String? = null,
)

@Serializable
data class UserLoungeAccessDto(
    val id: String? = null,
    val program: String, // LOUNGE_KEY | PRIORITY_PASS | DRAGON_PASS | REVOLUT_ULTRA | AIRLINE_STATUS | CABIN_CLASS | CUSTOM
    val alias: String,
    val issuer: String? = null,
    val variant: String? = null,
    val country: String? = null,
    val validFrom: String? = null,
    val validTo: String? = null,
    /** null = unknown, 0 = none left, -1 = unlimited */
    val visitsLimit: Int? = null,
    val visitsUsed: Int = 0,
    val resetPolicy: String? = null,
    val guestFeeAmount: String? = null,
    val guestFeeCurrency: String? = null,
    val freeGuestsCount: Int? = null,
    val childrenPolicy: String? = null,
    val active: Boolean = true,
    /** Required on edits, absent on a new card. */
    val version: Int? = null,
    val archived: Boolean = false,
    /** Explicit new-card intent linked to a presently archived card, never applied on an edit. */
    val replacesArchivedId: String? = null,
    val replacesArchivedVersion: Int? = null,
    val replaced: Boolean = false, // server-only; an archived predecessor already has a successor
)

@Serializable
data class UserLoungeVisitDto(
    val id: String? = null,
    val accessId: String,
    val airportIata: String,
    val branchId: String,
    val flightSegmentKey: String? = null,
    val guestsCount: Int = 0,
    val visitedAt: String,
    val undone: Boolean = false,
    val airportId: String? = null, // server-resolved physical identity; never trusted on writes
)

@Serializable
data class FlightTerminalAlertPrefDto(
    val enabled: Boolean = true,
    val leadMinutesBeforeDeparture: Int = 240,
    val gateReminderBufferMinutes: Int = 10,
)

/** Moderation facts only; never raw reporter identity, login notes, or external result IDs. */
@Serializable
data class BriefingModerationEvidenceDto(
    val bagType: String? = null, val stage: String? = null,
    val dimensionChecked: String? = null, val weightChecked: String? = null,
    val downloadMbps: Double? = null, val uploadMbps: Double? = null, val pingIdleMs: Double? = null,
    val hasExternalResult: Boolean = false, val manualMeasurement: Boolean = false,
)

@Serializable
data class BriefingModerationItemDto(
    val id: String,
    val kind: String, // BAGGAGE_REPORT | WIFI_REPORT
    val airportIata: String,
    val subjectKey: String,
    val status: String, // PENDING | APPROVED | REJECTED | DUPLICATE | RETRACTED
    val version: Int,
    val summary: String,
    val createdAt: String,
    val moderatorNote: String? = null,
    /** A traveller withdrawal can never be undone by a moderator. */
    val withdrawnByUser: Boolean = false,
    val evidence: BriefingModerationEvidenceDto? = null,
)

@Serializable
data class BriefingModerationActionDto(
    val action: String, // APPROVE | REJECT | DUPLICATE | REASSIGN | RETRACT | RESTORE
    val expectedVersion: Int,
    val note: String? = null,
    val reassignTerminal: String? = null,
)

@Serializable
data class BriefingFeatureFlagsDto(
    val details: Boolean = true,
    val lounges: Boolean = true,
    val baggageStats: Boolean = true,
    val wifiReports: Boolean = true,
    /** Disabled by default until commercial Ookla/Speedtest permission is confirmed. */
    val speedtestExternalImport: Boolean = false,
    val terminalAlerts: Boolean = true,
    val ownerModeration: Boolean = false,
)
