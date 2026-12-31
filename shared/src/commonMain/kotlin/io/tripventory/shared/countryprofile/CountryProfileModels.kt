package io.tripventory.shared.countryprofile

import kotlinx.serialization.Serializable

/** Epistemic status of every factual field shown inside the Country Profile. */
@Serializable
enum class FactState {
    VERIFIED,
    ESTIMATED,
    MIXED,
    LOCATION_DEPENDENT,
    OUTDATED,
    UNKNOWN,
    UNSUPPORTED,
    NOT_APPLICABLE,
    DISPUTED,
    VERIFIED_ZERO,
}

/** Provenance metadata attached to factual country profile items. */
@Serializable
data class FactProvenance(
    val sourceName: String,
    val sourceUrl: String? = null,
    val publisher: String? = null,
    val observationPeriod: String? = null,
    val retrievedAt: String? = null,
    val reviewedAt: String? = null,
    val license: String? = null,
    val state: FactState = FactState.VERIFIED,
    val confidence: String? = null,
)

/** Top-level contextual mode chosen from real first-party trip evidence. */
@Serializable
enum class CountryProfileMode {
    EXPLORE,
    UPCOMING,
    TODAY,
    PAST,
    RETURNING_UPCOMING,
}

@Serializable
enum class TapWaterVerdict {
    SAFE_TO_DRINK,
    BOIL_FIRST,
    BOTTLED_ONLY,
    DEPENDS_ON_REGION,
    CHECK_LOCAL_NOTICE,
    DO_NOT_USE,
    UNKNOWN,
}

@Serializable
enum class CardCashBand {
    CARD_USUALLY_ENOUGH,
    CARD_PLUS_CASH_BACKUP,
    ALWAYS_CARRY_CASH,
    MEASURED,
    UNKNOWN,
}

@Serializable
enum class DrivingSide {
    LEFT,
    RIGHT,
    UNKNOWN,
}

@Serializable
enum class ScriptKind {
    LATIN,
    NON_LATIN,
    MIXED,
    UNKNOWN,
}

@Serializable
enum class UnitSystemKind {
    METRIC,
    IMPERIAL,
    MIXED,
    UNKNOWN,
}

@Serializable
enum class EntryOutcome {
    ID_ONLY_OR_PASSPORT,
    PASSPORT_VISA_FREE,
    PASSPORT_ETA,
    PASSPORT_E_VISA,
    VISA_ON_ARRIVAL,
    EMBASSY_VISA_REQUIRED,
    RESTRICTED_OR_SPECIAL_PERMIT,
    UNSUPPORTED_CITIZENSHIP,
    UNKNOWN,
}

@Serializable
data class CurrencyInfoDto(
    val code: String,
    val name: String,
    val symbol: String,
    val decimals: Int = 2,
    val official: Boolean = true,
    val commonlyAccepted: Boolean = true,
    val restrictedMarket: Boolean = false,
)

@Serializable
data class TapWaterInfoDto(
    val verdict: TapWaterVerdict = TapWaterVerdict.UNKNOWN,
    val scope: String? = null,
    val advisoryActive: Boolean = false,
    val advisorySummary: String? = null,
    val iceNote: String? = null,
    val brushingNote: String? = null,
    val validUntil: String? = null,
    val provenance: FactProvenance? = null,
)

@Serializable
data class PowerInfoDto(
    val socketTypes: List<String> = emptyList(),
    val voltageMin: Int? = null,
    val voltageMax: Int? = null,
    val frequencyHz: Int? = null,
    val mixedInstallations: Boolean = false,
    val groundingNote: String? = null,
    val provenance: FactProvenance? = null,
    val additionalFrequencyHz: Int? = null,
)

@Serializable
data class CardCashInfoDto(
    val band: CardCashBand = CardCashBand.UNKNOWN,
    val measuredCardPercent: Double? = null,
    val metricLabel: String? = null,
    val metricTerritory: String? = null,
    val metricYear: Int? = null,
    val metricDenominator: String? = null,
    val ruralNote: String? = null,
    val atmNote: String? = null,
    val tippingNote: String? = null,
    val taxNote: String? = null,
    val provenance: FactProvenance? = null,
)

@Serializable
data class LanguageInfoDto(
    val officialLanguages: List<String> = emptyList(),
    val regionalLanguages: List<String> = emptyList(),
    val commonlySpoken: List<String> = emptyList(),
    val englishPracticalityBand: Int? = null,
    val englishConfidence: String? = null,
    val englishNote: String? = null,
    val scriptKind: ScriptKind = ScriptKind.UNKNOWN,
    val scriptSpecimen: String? = null,
    val isRtl: Boolean = false,
    val bilingualRoadSigns: Boolean? = null,
    val bilingualMenus: Boolean? = null,
    val provenance: FactProvenance? = null,
)

@Serializable
data class PhraseEntryDto(
    val key: String,
    val nativeText: String,
    val transliteration: String? = null,
    val pronunciationHint: String? = null,
    val isRtl: Boolean = false,
    val languageCode: String? = null,
)

@Serializable
data class MeasurementInfoDto(
    val overall: UnitSystemKind = UnitSystemKind.UNKNOWN,
    val distanceUnit: String = "km",
    val speedUnit: String = "km/h",
    val temperatureUnit: String = "°C",
    val lengthUnit: String = "cm",
    val weightUnit: String = "kg",
    val fuelUnit: String = "L",
    val provenance: FactProvenance? = null,
)

@Serializable
data class EntryRuleDto(
    val citizenshipIso2: String = "PL",
    val outcome: EntryOutcome = EntryOutcome.UNKNOWN,
    val nationalIdAccepted: Boolean? = null,
    val passportAccepted: Boolean? = null,
    val temporaryPassportAccepted: Boolean? = null,
    val minValidityMonths: Int? = null,
    val validityReferenceEvent: String? = null,
    val blankPagesRequired: Int? = null,
    val stayLimitDays: Int? = null,
    val rollingWindowDays: Int? = null,
    val onwardProofRequired: Boolean? = null,
    val officialPortalUrl: String? = null,
    val mfaUrl: String? = null,
    val summaryNote: String? = null,
    val conflictWarning: String? = null,
    val regionalCaveat: String? = null,
    val provenance: FactProvenance? = null,
    /** Calendar months are not fixed 30-day periods. */
    val stayLimitMonths: Int? = null,
    val nationalIdStayLimitDays: Int? = null,
    val caveatKey: String? = null,
    val reviewDue: String? = null,
)

@Serializable
data class EmergencyNumbersDto(
    val general: String? = null,
    val police: String? = null,
    val ambulance: String? = null,
    val fire: String? = null,
    val consularNote: String? = null,
    val consularUrl: String? = null,
    val healthNotes: String? = null,
    val altitudeHazard: String? = null,
    val provenance: FactProvenance? = null,
    val reviewDue: String? = null,
)

@Serializable
data class ConnectivityInfoDto(
    val callingPrefix: String? = null,
    val esimSupported: Boolean? = null,
    val simRegistrationRequired: Boolean? = null,
    val roamingNote: String? = null,
    val internetRestrictions: String? = null,
    val majorNetworks: List<String> = emptyList(),
    val provenance: FactProvenance? = null,
)

@Serializable
data class DrivingInfoDto(
    val side: DrivingSide = DrivingSide.UNKNOWN,
    val idpConvention: String? = null,
    val minRentalAge: Int? = null,
    val tollSystem: String? = null,
    val winterTyresNote: String? = null,
    val lowEmissionNote: String? = null,
    val borderCrossingNote: String? = null,
    val provenance: FactProvenance? = null,
)

@Serializable
data class PhotographyInfoDto(
    val droneStatus: String? = null,
    val droneAuthorityUrl: String? = null,
    val permitNote: String? = null,
    val tripodNote: String? = null,
    val localRestrictions: String? = null,
    val focalSuggestions: String? = null,
    val provenance: FactProvenance? = null,
)

@Serializable
data class DailyLifeInfoDto(
    val weekendDays: String? = null,
    val etiquetteNote: String? = null,
    val commonMistake: String? = null,
    val packingHint: String? = null,
    val holidayNote: String? = null,
    val provenance: FactProvenance? = null,
)

@Serializable
data class ArrivalTransferDto(
    val airportIata: String? = null,
    val options: List<String> = emptyList(),
    val durationMinutesMin: Int? = null,
    val durationMinutesMax: Int? = null,
    val fareLocalMin: Double? = null,
    val fareLocalMax: Double? = null,
    val currencyCode: String? = null,
    val lastDepartureLocal: String? = null,
    val paymentNote: String? = null,
    val lateArrivalFallback: String? = null,
    val provenance: FactProvenance? = null,
)

@Serializable
data class CountryEssentialsDto(
    val primaryTimeZoneId: String? = null,
    val timeZoneIds: List<String> = emptyList(),
    val currencies: List<CurrencyInfoDto> = emptyList(),
    val tapWater: TapWaterInfoDto = TapWaterInfoDto(),
    val power: PowerInfoDto = PowerInfoDto(),
    val cardCash: CardCashInfoDto = CardCashInfoDto(),
    val languages: LanguageInfoDto = LanguageInfoDto(),
    val phrases: List<PhraseEntryDto> = emptyList(),
    val measurements: MeasurementInfoDto = MeasurementInfoDto(),
    val entryRules: List<EntryRuleDto> = emptyList(),
    val emergency: EmergencyNumbersDto = EmergencyNumbersDto(),
    val connectivity: ConnectivityInfoDto = ConnectivityInfoDto(),
    val driving: DrivingInfoDto = DrivingInfoDto(),
    val photography: PhotographyInfoDto = PhotographyInfoDto(),
    val dailyLife: DailyLifeInfoDto = DailyLifeInfoDto(),
    val arrival: ArrivalTransferDto = ArrivalTransferDto(),
    val packVersion: String = "v1",
    val lastVerifiedAt: String? = null,
)

@Serializable
data class AtlasIndicatorRowDto(
    val metricKey: String,
    val value: Double? = null,
    val displayValue: String? = null,
    val unit: String = "",
    val worldRank: Int? = null,
    val worldReverseRank: Int? = null,
    val worldTotalWithData: Int? = null,
    val regionRank: Int? = null,
    val regionTotalWithData: Int? = null,
    val percentile: Double? = null,
    val year: Int? = null,
    val state: FactState = FactState.UNKNOWN,
    val sourceName: String? = null,
    val definitionNote: String? = null,
)

@Serializable
data class CountryAtlasDto(
    val capital: String? = null,
    val endonym: String? = null,
    val continentCode: String? = null,
    val regionName: String? = null,
    val internetDomain: String? = null,
    val areaTotalKm2: Double? = null,
    val areaLandKm2: Double? = null,
    val areaWaterKm2: Double? = null,
    val population: Long? = null,
    val populationYear: Int? = null,
    val densityPerKm2: Double? = null,
    val urbanizationPct: Double? = null,
    val highestPointName: String? = null,
    val highestPointMeters: Int? = null,
    val lowestPointName: String? = null,
    val lowestPointMeters: Int? = null,
    val meanAltitudeMeters: Int? = null,
    val coastlineKm: Double? = null,
    val landlocked: Boolean = false,
    val islandNation: Boolean = false,
    val neighbourKeys: List<String> = emptyList(),
    val memorableFact: String? = null,
    val memorableFactSource: String? = null,
    val superlatives: List<AtlasIndicatorRowDto> = emptyList(),
    val indicators: List<AtlasIndicatorRowDto> = emptyList(),
    val transectionPoints: List<ElevationSampleDto> = emptyList(),
)

@Serializable
data class ElevationSampleDto(
    val label: String,
    val distanceKm: Double,
    val elevationMeters: Int,
)

@Serializable
data class CountrySeasonMonthDto(
    val month: Int,
    val tempMinC: Double? = null,
    val tempMaxC: Double? = null,
    val precipitationMm: Double? = null,
    val daylightHours: Double? = null,
    val crowdLevel: Int? = null,
    val priceLevel: Int? = null,
    val recommended: Boolean = false,
    val caution: Boolean = false,
    val highlightTag: String? = null,
)

@Serializable
data class DestinationScoreDto(
    val version: String = "v1.0",
    val total: Double? = null,
    val rawTotal: Double? = null,
    val signatureScore: Double? = null,
    val bestDayScore: Double? = null,
    val depthScore: Double? = null,
    val diversityScore: Double? = null,
    val singleIconFloorApplied: Boolean = false,
    val state: FactState = FactState.UNKNOWN,
    val reasons: List<String> = emptyList(),
    val mainLimitation: String? = null,
    val signatureHighlightTitle: String? = null,
    val calibrationAnchorNote: String? = null,
    val recommendedDaysMin: Int? = null,
    val recommendedDaysMax: Int? = null,
    val count95Plus: Int = 0,
    val count90Plus: Int = 0,
    val count85Plus: Int = 0,
    val unreviewedCount: Int = 0,
    val isLowerBound: Boolean = false,
)

@Serializable
data class CountryHighlightDto(
    val id: String,
    val title: String,
    val category: String,
    val rating: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val durationMinutes: Int? = null,
    val bestMoment: String? = null,
    val reason: String? = null,
    val admissionText: String? = null,
    val difficulty: String? = null,
    val isWorldIcon: Boolean = false,
    val isUnesco: Boolean = false,
    val isNatural: Boolean = false,
    val isHiddenGem: Boolean = false,
    val visited: Boolean = false,
    val regionName: String? = null,
)

@Serializable
data class CountryGatewayAirportDto(
    val iata: String,
    val name: String,
    val city: String? = null,
    val annualPassengers: Long? = null,
    val passengerYear: Int? = null,
    val international: Boolean = true,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val visited: Boolean = false,
    val timeZoneId: String? = null,
)

@Serializable
data class ChecklistItemDto(
    val key: String,
    val title: String,
    val whyItMatters: String,
    val actionHint: String,
    val dueDaysBefore: Int? = null,
    val critical: Boolean = false,
    val sourceName: String? = null,
    val lastVerifiedAt: String? = null,
    val completed: Boolean = false,
    val reopenedReason: String? = null,
    val ruleVersion: String = "v1",
)

@Serializable
data class CountryStoryDto(
    val visited: Boolean = false,
    val firstVisitedOn: String? = null,
    val lastVisitedOn: String? = null,
    val countryOrdinal: Int? = null,
    val independentVisitsCount: Int = 0,
    val knownDaysOnGround: Int? = null,
    val flightCount: Int = 0,
    val recordedDistanceKm: Long? = null,
    val visitedAirports: List<String> = emptyList(),
    val missedHighlightCount: Int = 0,
    val personalRating: Int? = null,
    val masteryEarned: Int = 0,
    val masteryTotal: Int = 5,
    val evidenceItems: List<String> = emptyList(),
)

@Serializable
data class CountryTripContextDto(
    val mode: CountryProfileMode = CountryProfileMode.EXPLORE,
    val because: String? = null,
    val tripId: String? = null,
    val tripTitle: String? = null,
    val arrivalDate: String? = null,
    val departureDate: String? = null,
    val arrivalAirportIata: String? = null,
    val departureAirportIata: String? = null,
    val usableDays: Int? = null,
)

@Serializable
data class CountryProfileDto(
    val geoEntityId: String,
    val mapKey: String,
    val isoAlpha2: String? = null,
    val isoAlpha3: String? = null,
    val name: String,
    val flagEmoji: String? = null,
    val flagAssetKey: String? = null,
    val centerLatitude: Double? = null,
    val centerLongitude: Double? = null,
    val annualVisitors: Long? = null,
    val population: Long? = null,
    val safetyLevel: Int? = null,
    val safetyAdvisoryNote: String? = null,
    val safetySourceUrl: String? = null,
    val safetyReviewedAt: String? = null,
    val dependentOfIso: String? = null,
    val categoryCodes: List<String> = emptyList(),
    val visited: Boolean = false,
    val saved: Boolean = false,
    val headline: String? = null,
    val editorialReason: String? = null,
    val score: DestinationScoreDto = DestinationScoreDto(),
    val essentials: CountryEssentialsDto = CountryEssentialsDto(),
    val atlas: CountryAtlasDto = CountryAtlasDto(),
    val seasonality: List<CountrySeasonMonthDto> = emptyList(),
    val highlights: List<CountryHighlightDto> = emptyList(),
    val gateways: List<CountryGatewayAirportDto> = emptyList(),
    val checklist: List<ChecklistItemDto> = emptyList(),
    val story: CountryStoryDto = CountryStoryDto(),
    val tripContext: CountryTripContextDto = CountryTripContextDto(),
    val similarCountryKeys: List<String> = emptyList(),
    val dataVersion: String = "v1",
    val allowManualCountryMarking: Boolean = false,
    /** True when any shown public copy came from Google Translate and needs its badge. */
    val machineTranslated: Boolean = false,
)

@Serializable
data class FxRateRowDto(
    val base: String,
    val quote: String,
    val date: String,
    val rate: Double,
    val provider: String = "frankfurter-v2",
    val retrievedAt: String? = null,
)

@Serializable
data class FxRatesResponseDto(
    val base: String,
    val rows: List<FxRateRowDto> = emptyList(),
    val unavailableQuotes: List<String> = emptyList(),
    val retrievedAt: String? = null,
    val stale: Boolean = false,
    val offlineFallback: Boolean = false,
)

@Serializable
data class SavedCountryItineraryDto(
    val id: String,
    val countryKey: String,
    val title: String,
    val days: Int,
    val style: String,
    val createdAt: String,
)
