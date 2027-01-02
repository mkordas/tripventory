package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * Opt-in extended Airport Briefing DTOs (TV-1198).
 * Backward-compatible with v1 [AirportKnowledgeDto]: default `/knowledge` responses
 * omit these fields and keep `{"facts":[]}` when v1 facts are empty.
 */
@Serializable
data class AirportBriefingDto(
    val schemaVersion: String = "1",
    val airportId: String,
    val iata: String,
    val catalogueVersion: String? = null,
    val terminals: List<BriefingTerminalDto> = emptyList(),
    val places: List<BriefingPlaceDto> = emptyList(),
    val services: List<BriefingServiceDto> = emptyList(),
    val journeys: List<BriefingJourneyDto> = emptyList(),
    val offers: List<BriefingOfferDto> = emptyList(),
    val evidence: List<BriefingEvidenceDto> = emptyList(),
    val claims: List<BriefingClaimDto> = emptyList(),
    val copyEn: Map<String, String> = emptyMap(),
    val coverage: List<BriefingCoverageDto> = emptyList(),
    val securityRules: List<SecurityRuleDto> = emptyList(),
    val terminalTransfers: List<TerminalTransferDto> = emptyList(),
    val loungeProfiles: List<LoungeProfileDto> = emptyList(),
    val wifiNetworks: List<WifiNetworkDto> = emptyList(),
    val baggageForumSignals: List<BaggageForumSignalDto> = emptyList(),
)

@Serializable
data class BriefingTerminalDto(
    val id: String,
    val name: String,
    val active: Boolean = true,
)

@Serializable
data class BriefingPlaceDto(
    val id: String,
    val airportId: String? = null,
    val terminal: String = "unspecified",
    val concourse: String? = null,
    val level: String? = null,
    val gateOrLandmark: String? = null,
    val flow: String = "UNKNOWN",
    val securitySide: String = "UNKNOWN",
    val borderSide: String = "UNKNOWN",
    val officialMapUrl: String? = null,
    val localName: String? = null,
)

@Serializable
data class BriefingServiceDto(
    val id: String,
    val placeId: String? = null,
    val category: String,
    val operator: String? = null,
    val eligibility: String? = null,
    val hours: String? = null,
    val exceptions: String? = null,
    val booking: String? = null,
    val instructionKey: String? = null,
)

@Serializable
data class BriefingJourneyDto(
    val id: String,
    val origin: String,
    val destination: String,
    val modes: List<String> = emptyList(),
    val frequency: String? = null,
    val calendar: String? = null,
    val lastService: String? = null,
    val ticketRules: String? = null,
    val boardingPoint: String? = null,
    val instructionKey: String? = null,
)

@Serializable
data class BriefingOfferDto(
    val id: String,
    val serviceId: String? = null,
    val journeyId: String? = null,
    val priceType: String = "UNKNOWN",
    val amount: String? = null,
    val currency: String? = null,
    val unit: String = "UNKNOWN",
    val conditions: String? = null,
    val validFrom: String? = null,
    val validTo: String? = null,
)

@Serializable
data class BriefingEvidenceDto(
    val id: String,
    val url: String,
    val publisher: String,
    val locator: String,
    val sourceLanguage: String = "en",
    val verifiedOn: String,
    val validFrom: String? = null,
    val validTo: String? = null,
    val reviewDue: String? = null,
)

@Serializable
data class BriefingClaimDto(
    val subjectId: String,
    val fields: List<String> = emptyList(),
    val evidenceIds: List<String> = emptyList(),
    val validFrom: String? = null,
    val validTo: String? = null,
    val reviewDue: String? = null,
)

@Serializable
data class BriefingCoverageDto(
    val terminals: List<String> = emptyList(),
    val scenarios: List<String> = emptyList(),
    val topics: List<String> = emptyList(),
    val status: String,
    val notes: String? = null,
)

@Serializable
data class SecurityRuleDto(
    val id: String,
    val terminal: String = "all",
    val queue: String = "STANDARD",
    val direction: String = "ALL",
    val containerLimitMl: Int? = null,
    val totalLimitMl: Int? = null,
    val bagCapacityMl: Int? = null,
    val requiresTransparentBag: Boolean? = null,
    val removeLiquids: Boolean? = null,
    val removeElectronics: Boolean? = null,
    val notesEn: String? = null,
    val validFrom: String? = null,
    val validTo: String? = null,
    val evidenceIds: List<String> = emptyList(),
    // Separate allowance; never interpret it as the universal individual-container limit.
    val additionalContainerLimitMl: Int? = null,
    val additionalContainerCount: Int? = null,
)

@Serializable
data class TerminalTransferDto(
    val fromTerminal: String,
    val toTerminal: String,
    val scenario: String = "PRE_CHECKIN",
    val mode: String = "SHUTTLE_BUS",
    val boardingPoint: String? = null,
    val typicalMinutes: Int? = null,
    val minMinutes: Int? = null,
    val maxMinutes: Int? = null,
    val maxWaitMinutes: Int? = null,
    val frequencyDayMin: Int? = null,
    val frequencyNightMin: Int? = null,
    val nightWindowLocal: String? = null,
    val lastService: String? = null,
    val freeOfCharge: Boolean? = null,
    val requiresRecheckSecurity: Boolean? = null,
    val status: String = "UNKNOWN",
    val notesEn: String? = null,
    val evidenceIds: List<String> = emptyList(),
)

@Serializable
data class LoungeProgramRefDto(
    val program: String,
    val variant: String? = null,
    val linkOnly: Boolean = false,
    val sourceUrl: String,
    val evidenceId: String,
)

@Serializable
data class LoungeQualityRatingDto(
    val score: Double? = null,
    val version: String = "v1",
    val ratedOn: String? = null,
    val dimensions: Map<String, Double> = emptyMap(),
    val rationaleEn: String? = null,
)

@Serializable
data class LoungeProfileDto(
    val branchId: String,
    val airportId: String? = null,
    val placeId: String? = null,
    val terminal: String,
    val zone: String = "UNKNOWN",
    val borderZone: String = "UNKNOWN",
    val name: String,
    val operator: String? = null,
    val hoursLocal: String? = null,
    val stayLimitMinutes: Int? = null,
    val walkupPriceAmount: String? = null,
    val walkupPriceCurrency: String? = null,
    val childrenPolicy: String? = null,
    val seats: Int? = null,
    val areaSqm: Int? = null,
    val hasShower: Boolean? = null,
    val programs: List<LoungeProgramRefDto> = emptyList(),
    val qualityRating: LoungeQualityRatingDto? = null,
    val evidenceIds: List<String> = emptyList(),
)

@Serializable
data class WifiNetworkDto(
    val networkId: String,
    val terminal: String = "all",
    val zone: String = "MIXED",
    val loungeBranchId: String? = null,
    val networkLabel: String? = null,
    /** Exact broadcast SSID preserving leading/trailing spaces and casing. */
    val ssid: String? = null,
    val ssidNoteEn: String? = null,
    val operator: String? = null,
    val isFree: Boolean? = null,
    val passwordPolicy: String = "UNKNOWN",
    val publicPassword: String? = null,
    val loginStepsEn: String? = null,
    val timeLimitMinutes: Int? = null,
    val adsType: String = "UNKNOWN",
    val evidenceIds: List<String> = emptyList(),
)

@Serializable
data class BaggageForumSignalDto(
    val operatingAirline: String,
    val stage: String = "UNKNOWN",
    val bagType: String = "UNKNOWN",
    val dimensionReported: String = "UNKNOWN",
    val weightReported: String = "UNKNOWN",
    val period: String? = null,
    val summaryEn: String? = null,
    val sourceUrls: List<String> = emptyList(),
)

@Serializable
data class AirportKnowledgeBatchRequestDto(
    val iataCodes: List<String>,
    val includeDetails: Boolean = false,
)

@Serializable
data class AirportKnowledgeBatchItemDto(
    val iata: String,
    val status: String, // OK | NOT_FOUND | ERROR
    val knowledge: AirportKnowledgeDto? = null,
)

@Serializable
data class AirportKnowledgeBatchResponseDto(
    val catalogueVersion: String? = null,
    val items: List<AirportKnowledgeBatchItemDto> = emptyList(),
)
