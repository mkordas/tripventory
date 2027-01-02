package io.tripventory.shared.api

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** Optimal time of day for experiencing an attraction at its best. */
@Serializable
enum class VisitTimeOfDay {
    DAWN, OPENING, MORNING, MIDDAY, AFTERNOON, GOLDEN_HOUR, NIGHT, ANY
}

/** How reliably an optimally timed visit delivers the attraction's signature experience. */
@Serializable
enum class ExperienceReliability {
    CONSISTENT, SEASONAL, WEATHER_DEPENDENT, RARE_CONDITIONS
}

/** Whether an attraction justifies travel time beyond a nearby itinerary. */
@Serializable
enum class DetourWorthiness {
    WORLD_JOURNEY, MAJOR_DETOUR, WORTH_A_STOP, IF_PASSING_BY, SKIP_OR_NICHE
}

/** Logical grouping of reusable Place Experience Intelligence factors. */
@Serializable
enum class ExperienceFactorCategory {
    BOOKING_AND_VALUE,
    FREEDOM_AND_RULES,
    CONDITIONS_AND_NATURE,
    ACCESS_AND_EFFORT,
    SETTING_AND_SAFETY,
}

/** Whether a verified factor improves, frames, or diminishes a realistic visit. */
@Serializable
enum class FactorPolarity {
    ENHANCES, CONDITION, DIMINISHES
}

/** Operational impact level of a verified experience factor. */
@Serializable
enum class FactorSeverity {
    LOW, MODERATE, HIGH, CRITICAL
}

/**
 * Reusable global taxonomy of factors that improve, condition, or diminish travel experiences.
 * [freshnessMonths] sets the read-time staleness threshold per fact stability class.
 */
@Serializable
enum class ExperienceFactorCode(
    val category: ExperienceFactorCategory,
    val freshnessMonths: Int,
) {
    // Booking & value
    VALUE_FOR_MONEY(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    RESERVATION_DEMAND(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    AVAILABILITY_CAP(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),

    // Freedom & rules
    CROWD_PRESSURE(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    GUIDE_POLICY(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    TIME_LIMIT_INSIDE(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    PHOTO_DRONE_POLICY(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    INTERPRETATION_QUALITY(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),

    // Conditions & nature
    WEATHER_VISIBILITY(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    SEASONAL_VARIABILITY(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    LIGHT_TIMING_SENSITIVITY(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    WILDLIFE_PROBABILITY(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),

    // Access & effort
    PHYSICAL_DEMAND(ExperienceFactorCategory.ACCESS_AND_EFFORT, 36),
    WHEELCHAIR_MOBILITY(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    ALTITUDE_EXPOSURE(ExperienceFactorCategory.ACCESS_AND_EFFORT, 60),
    TRANSPORT_REACHABILITY(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),

    // Setting & safety
    COMMERCIALIZATION_TOUTS(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    CLEANLINESS_AND_NOISE(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    AUTHENTICITY_INTEGRITY(ExperienceFactorCategory.SETTING_AND_SAFETY, 36),
    RENOVATION_CLOSURE(ExperienceFactorCategory.SETTING_AND_SAFETY, 3),
    SAFETY_LOGISTICS(ExperienceFactorCategory.SETTING_AND_SAFETY, 6),
    SUITABILITY_PACE(ExperienceFactorCategory.SETTING_AND_SAFETY, 36),

    // Independent machine-readable facts; legacy combined codes remain readable.
    ADMISSION_PRICE(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    ADVANCE_BOOKING_REQUIRED(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    QUEUE_TIME(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    PHOTOGRAPHY_POLICY(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    FILMING_POLICY(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    DRONE_POLICY(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    TRIPOD_POLICY(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    STEP_FREE_ACCESS(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    ELEVATION_GAIN(ExperienceFactorCategory.ACCESS_AND_EFFORT, 36),
    CLEANLINESS(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    NOISE(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    SCAM_RISK(ExperienceFactorCategory.SETTING_AND_SAFETY, 6),
    DRESS_CODE(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    WEEKLY_CLOSURE(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    HEAT_EXPOSURE(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 24),
    WATER_FLOW(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 24),
    AIR_QUALITY(ExperienceFactorCategory.SETTING_AND_SAFETY, 6),
    PUBLIC_TRANSPORT(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    BAG_POLICY(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    PERMIT_REQUIRED(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    LANGUAGE_ACCESS(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    TOILET_ACCESS(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    PET_POLICY(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    CHILD_SUITABILITY(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),

    // Specific reusable facts: prefer these to broad legacy policy labels for new assignments.
    TIMED_ENTRY_REQUIRED(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    TICKETS_SELL_OUT(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    BOOKING_LEAD_TIME(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    TICKET_LOTTERY(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    FREE_ENTRY(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    GUIDE_COST(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    TRANSPORT_COST(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    PARKING_COST(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    PAID_EXTRAS(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    TOURIST_PRICING(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    DYNAMIC_PRICING(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    HIDDEN_FEES(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    POOR_VALUE(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    FRIDAY_CLOSURE(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    SHORT_OPENING_HOURS(ExperienceFactorCategory.BOOKING_AND_VALUE, 6),
    SEASONAL_CLOSURE(ExperienceFactorCategory.BOOKING_AND_VALUE, 12),
    UNPREDICTABLE_CLOSURE(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    PERSISTENT_CROWDS(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    MIDDAY_CROWDS(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    QUIET_ATMOSPHERE(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    PHOTO_QUEUE(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    VIEW_OBSTRUCTION(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    GUIDE_REQUIRED(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    GUIDE_OPTIONAL(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    GUIDE_EXCELLENT(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    AUDIOGUIDE_INCLUDED(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    RUSHED_GUIDE(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    GROUP_ONLY(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    FIXED_ROUTE(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    NO_FREE_ROAM(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    NO_PRIVACY(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    PARTIAL_ACCESS(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    EXTERIOR_ONLY(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    CORE_ACCESS_RESTRICTED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    ACCESS_ELIGIBILITY_RESTRICTED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    PHOTO_PROHIBITED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    PHOTO_RESTRICTED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    VIDEO_PROHIBITED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    DRONE_PROHIBITED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    TRIPOD_PROHIBITED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    FLASH_PROHIBITED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    PRO_EQUIPMENT_RESTRICTED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    GLASS_REFLECTIONS(ExperienceFactorCategory.FREEDOM_AND_RULES, 36),
    AGE_RESTRICTION(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    HEALTH_RESTRICTION(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    ID_REQUIRED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    CLOUD_RISK(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    FOG_RISK(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    RAIN_RISK(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    WIND_RISK(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    COLD_EXPOSURE(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 24),
    STORM_RISK(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    WEATHER_SENSITIVE(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    WATER_SPRAY(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    TIDE_DEPENDENT(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    WAVE_RISK(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    BLOOM_DEPENDENT(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    SNOW_DEPENDENT(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    FALL_COLOR_DEPENDENT(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    LONG_WALK(ExperienceFactorCategory.ACCESS_AND_EFFORT, 36),
    MANY_STAIRS(ExperienceFactorCategory.ACCESS_AND_EFFORT, 36),
    TECHNICAL_CLIMB(ExperienceFactorCategory.ACCESS_AND_EFFORT, 36),
    EXPOSED_PATH(ExperienceFactorCategory.ACCESS_AND_EFFORT, 36),
    REMOTE_LOCATION(ExperienceFactorCategory.ACCESS_AND_EFFORT, 36),
    ROUGH_ROAD(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    FOUR_WHEEL_DRIVE_REQUIRED(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    NO_PUBLIC_TRANSPORT(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    RAIL_ACCESS(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    FREE_SHUTTLE(ExperienceFactorCategory.ACCESS_AND_EFFORT, 6),
    CAR_FREE_ZONE(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    DIFFICULT_PARKING(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    LONG_TRANSFER(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    LITTER(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    BAD_ODOR(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    WATER_POLLUTION(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    TRAFFIC_NOISE(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    PICKPOCKET_RISK(ExperienceFactorCategory.SETTING_AND_SAFETY, 6),
    AGGRESSIVE_TOUTS(ExperienceFactorCategory.SETTING_AND_SAFETY, 6),
    NO_SHADE(ExperienceFactorCategory.SETTING_AND_SAFETY, 36),
    NO_DRINKING_WATER(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    INSECT_NUISANCE(ExperienceFactorCategory.SETTING_AND_SAFETY, 24),
    SLIPPERY_SURFACE(ExperienceFactorCategory.SETTING_AND_SAFETY, 24),
    LIMITED_RESCUE_ACCESS(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    SCAFFOLDING(ExperienceFactorCategory.SETTING_AND_SAFETY, 3),
    PARTIAL_RENOVATION(ExperienceFactorCategory.SETTING_AND_SAFETY, 3),
    DEGRADED_CONDITION(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    OVERCOMMERCIALIZED(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    REPLICA(ExperienceFactorCategory.SETTING_AND_SAFETY, 60),
    STAGED_SHOW(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    FORCED_SHOPPING(ExperienceFactorCategory.SETTING_AND_SAFETY, 6),
    POOR_LIGHTING(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    DISTANT_VIEW(ExperienceFactorCategory.SETTING_AND_SAFETY, 36),
    VISUAL_CLUTTER(ExperienceFactorCategory.SETTING_AND_SAFETY, 12),
    PHOTO_ALLOWED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    PHOTO_PROHIBITED_CORE(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    VIDEO_ALLOWED(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    FULL_ACCESS(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    FREE_ROAM(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
    PARTIAL_STEP_FREE_ACCESS(ExperienceFactorCategory.ACCESS_AND_EFFORT, 12),
    QUIET_HOUR_WINDOW(ExperienceFactorCategory.FREEDOM_AND_RULES, 6),
    ADMISSION_CHARGE_WINDOW(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    LIFT_BOOKING_OPENS_AHEAD(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    STAIRS_BOOKING_OPENS_AHEAD(ExperienceFactorCategory.BOOKING_AND_VALUE, 3),
    WEATHER_ACCESS_LIMITED(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 36),
    WATER_FLOW_VARIABILITY(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 24),
    SEASONAL_VIEW_RESTRICTION(ExperienceFactorCategory.CONDITIONS_AND_NATURE, 24),
    AUDIOGUIDE_LANGUAGES(ExperienceFactorCategory.FREEDOM_AND_RULES, 12),
}

/** Inclusive month range (`1..12`); wrap-around ranges such as `11..2` represent Nov–Feb. */
@Serializable
data class MonthRangeDto(val startMonth: Int, val endMonth: Int) {
    init {
        require(startMonth in 1..12 && endMonth in 1..12) {
            "Month range endpoints must be 1..12 (found $startMonth..$endMonth)"
        }
    }
}

/** Typical on-site duration range in minutes (`1..20160`, up to 14 days). */
@Serializable
data class DurationRangeDto(val minMinutes: Int, val maxMinutes: Int) {
    init {
        require(minMinutes in 1..MAX_MINUTES && maxMinutes in minMinutes..MAX_MINUTES) {
            "Duration range must satisfy 1 <= min <= max <= $MAX_MINUTES (found $minMinutes..$maxMinutes)"
        }
    }

    companion object {
        const val MAX_MINUTES = 14 * 24 * 60
        const val LEGACY_MAX_MINUTES = 24 * 60
    }
}

/** Explicit assertion about the named factor, independent of its subjective polarity. */
@Serializable
enum class FactorFactState { PRESENT, ABSENT, NOT_APPLICABLE }

/** Quantities use integers; currency uses minor units with an ISO 4217 alphabetic code. */
@Serializable
enum class ExperienceMeasureUnit { MINUTES, DAYS, METRES, PERCENT, CURRENCY_MINOR, LOCAL_MINUTE_OF_DAY, COUNT }

/** Explicit unit whitelist for quantitative factors. Unlisted semantic flags are qualitative only. */
fun ExperienceFactorCode.acceptsMeasurement(unit: ExperienceMeasureUnit): Boolean = when (unit) {
    ExperienceMeasureUnit.CURRENCY_MINOR -> this in setOf(
        ExperienceFactorCode.ADMISSION_PRICE,
        ExperienceFactorCode.GUIDE_COST,
        ExperienceFactorCode.TRANSPORT_COST,
        ExperienceFactorCode.PARKING_COST,
        ExperienceFactorCode.PAID_EXTRAS,
        ExperienceFactorCode.HIDDEN_FEES,
    )
    ExperienceMeasureUnit.MINUTES -> this in setOf(
        ExperienceFactorCode.TIME_LIMIT_INSIDE,
        ExperienceFactorCode.QUEUE_TIME,
        ExperienceFactorCode.LONG_TRANSFER,
        ExperienceFactorCode.LONG_WALK,
        ExperienceFactorCode.BOOKING_LEAD_TIME,
    )
    ExperienceMeasureUnit.DAYS -> this in setOf(
        ExperienceFactorCode.BOOKING_LEAD_TIME,
        ExperienceFactorCode.LIFT_BOOKING_OPENS_AHEAD,
        ExperienceFactorCode.STAIRS_BOOKING_OPENS_AHEAD,
    )
    ExperienceMeasureUnit.METRES -> this in setOf(
        ExperienceFactorCode.ELEVATION_GAIN,
        ExperienceFactorCode.ALTITUDE_EXPOSURE,
        ExperienceFactorCode.LONG_WALK,
    )
    ExperienceMeasureUnit.COUNT -> this in setOf(
        ExperienceFactorCode.MANY_STAIRS,
        ExperienceFactorCode.AUDIOGUIDE_LANGUAGES,
        ExperienceFactorCode.AVAILABILITY_CAP,
    )
    ExperienceMeasureUnit.LOCAL_MINUTE_OF_DAY -> this in setOf(
        ExperienceFactorCode.QUIET_HOUR_WINDOW,
        ExperienceFactorCode.ADMISSION_CHARGE_WINDOW,
    )
    ExperienceMeasureUnit.PERCENT -> this in setOf(
        ExperienceFactorCode.WILDLIFE_PROBABILITY,
    )
}

@Serializable
data class ExperienceMeasurementDto(
    val unit: ExperienceMeasureUnit,
    val minimum: Long,
    val maximum: Long,
    val currency: String? = null,
    val currencyScale: Int? = null,
) {
    init {
        require(minimum >= 0 && maximum >= minimum && maximum <= 1_000_000_000L)
        require(unit != ExperienceMeasureUnit.PERCENT || maximum <= 100)
        require(unit != ExperienceMeasureUnit.LOCAL_MINUTE_OF_DAY || maximum <= 1440)
        require(if (unit == ExperienceMeasureUnit.CURRENCY_MINOR) currency?.matches(Regex("[A-Z]{3}")) == true && currencyScale != null && currencyScale in 0..3 else currency == null && currencyScale == null)
    }
}

/** One verified, sourced experience factor attached to an attraction. */
@Serializable
data class ExperienceFactorDto(
    val code: ExperienceFactorCode,
    val polarity: FactorPolarity,
    val severity: FactorSeverity,
    val detail: String? = null,
    val sourceUrls: List<String> = emptyList(),
    val verifiedOn: String,
    val stale: Boolean = false,
    val factState: FactorFactState? = null,
    val measurement: ExperienceMeasurementDto? = null,
)

/** Multiple distinct ways to experience the same canonical attraction, never new visit identities. */
@Serializable
enum class ExperienceVariantKind { EXTERIOR_VIEW, STANDARD_ENTRY, SUMMIT_OR_CLIMB, SPECIAL_ACCESS, EXTENDED_ROUTE }

/** Reusable, translator-owned display terms, independent of variant identity and broad kind. */
@Serializable
enum class ExperienceVariantLabel { ARENA_ACCESS, AMPHITHEATRE_ENTRY, FOUNTAIN_BASIN_ENTRY, PUBLIC_SQUARE_VIEW, STAIRS_SECOND_FLOOR, SUMMIT_LIFT, STAIRS_THEN_LIFT, SECOND_FLOOR_LIFT }

/** Verified reason an attraction is offered as a smart alternative to another attraction. */
@Serializable
enum class AlternativeReason {
    LOWER_CROWDS,
    BETTER_VALUE,
    EASIER_BOOKING,
    OFF_SEASON_BACKUP,
    STEP_FREE_OPTION,
    BETTER_PHOTOGRAPHY,
    SIMILAR_EXPERIENCE,
    LESS_TOURISTIC,
    EASIER_ACCESS,
    WEATHER_BACKUP,
    SHORTER_VISIT,
}

@Serializable
data class ExperienceAlternativeDto(
    val targetAttractionId: String,
    val targetName: String? = null,
    val reason: AlternativeReason,
    val note: String? = null,
    val sourceUrls: List<String> = emptyList(),
    val verifiedOn: String,
    val stale: Boolean = false,
)

@Serializable
data class ExperienceVariantDto(
    val variantId: String,
    val kind: ExperienceVariantKind,
    val bestMonths: List<MonthRangeDto> = emptyList(),
    val avoidMonths: List<MonthRangeDto> = emptyList(),
    val bestTimeOfDay: VisitTimeOfDay? = null,
    val typicalDuration: DurationRangeDto? = null,
    val reliability: ExperienceReliability? = null,
    val signatureExperience: String? = null,
    val proTip: String? = null,
    val bestViewpoint: String? = null,
    val sourceUrls: List<String> = emptyList(),
    val verifiedOn: String,
    val factors: List<ExperienceFactorDto> = emptyList(),
    val label: ExperienceVariantLabel? = null,
    val multiDayDuration: DurationRangeDto? = null,
) {
    init { validateDurationWire(typicalDuration, multiDayDuration) }
    val effectiveDuration: DurationRangeDto? get() = multiDayDuration ?: typicalDuration
}

private fun validateDurationWire(legacy: DurationRangeDto?, multiDay: DurationRangeDto?) {
    require(legacy == null || legacy.maxMinutes <= DurationRangeDto.LEGACY_MAX_MINUTES) {
        "typicalDuration must remain compatible with installed one-day clients"
    }
    require(multiDay == null || legacy == null && multiDay.maxMinutes > DurationRangeDto.LEGACY_MAX_MINUTES) {
        "multiDayDuration must be a distinct additive range exceeding one day"
    }
}

/** Unverified editorial planning hints, deliberately separate from sourced facts and old clients. */
@Serializable
data class EstimatedExperienceProfileDto(
    val bestMonths: List<MonthRangeDto> = emptyList(),
    val avoidMonths: List<MonthRangeDto> = emptyList(),
    val bestTimeOfDay: VisitTimeOfDay? = null,
    val duration: DurationRangeDto? = null,
    val reliability: ExperienceReliability? = null,
    val detourWorthiness: DetourWorthiness? = null,
    val about: String? = null,
    val proTip: String? = null,
    val viewpoint: String? = null,
    /** Conditions nobody has checked against a source; they never count as facts. */
    val factors: List<ExperienceFactorDto> = emptyList(),
)

/** How far the UK government (FCDO) travel advice warns against being at a place; never a promise of safety. */
@Serializable
enum class TravelAdvisoryLevel { NO_WARNING, PARTS_OF_COUNTRY, ESSENTIAL_ONLY, DO_NOT_TRAVEL }

/** A dated snapshot of official advice. [stale] means it was not re-checked recently. */
@Serializable
data class TravelAdvisoryDto(
    val level: TravelAdvisoryLevel,
    val sourceUrl: String,
    val checkedOn: String,
    val stale: Boolean = false,
)

/**
 * `GET /api/v1/places/{id}/experience`: structured, sourced Experience Intelligence for one canonical attraction.
 * Unknown or stale fields remain null/empty (Tier E); nothing is fabricated or defaulted.
 */
@Serializable
data class ExperienceGuideDto(
    val attractionId: String,
    val bestMonths: List<MonthRangeDto> = emptyList(),
    val avoidMonths: List<MonthRangeDto> = emptyList(),
    val bestTimeOfDay: VisitTimeOfDay? = null,
    val typicalDuration: DurationRangeDto? = null,
    val reliability: ExperienceReliability? = null,
    val detourWorthiness: DetourWorthiness? = null,
    val signatureExperience: String? = null,
    val proTip: String? = null,
    val bestViewpoint: String? = null,
    val sourceUrls: List<String> = emptyList(),
    val verifiedOn: String? = null,
    val stale: Boolean = false,
    val factors: List<ExperienceFactorDto> = emptyList(),
    val variants: List<ExperienceVariantDto> = emptyList(),
    val alternatives: List<ExperienceAlternativeDto> = emptyList(),
    val advisory: TravelAdvisoryDto? = null,
    // Legacy clients cap typicalDuration at 24 hours. Longer ranges and estimates
    // belong only to additive fields, never to legacy verified fields.
    val multiDayDuration: DurationRangeDto? = null,
    val estimatedProfile: EstimatedExperienceProfileDto? = null,
) {
    init { validateDurationWire(typicalDuration, multiDayDuration) }
    val effectiveDuration: DurationRangeDto? get() = multiDayDuration ?: typicalDuration
    /** Fresh factors ordered highest impact first so critical warnings and standout strengths surface immediately. */
    fun freshFactors(): List<ExperienceFactorDto> = factors
        .filterNot { it.stale }
        .sortedWith(
            compareByDescending<ExperienceFactorDto> { it.severity.ordinal }
                .thenByDescending { factorPriority(it.polarity) }
                .thenBy { it.code.ordinal },
        )

    private fun hasFreshProfileFields(): Boolean = !stale && (
        bestMonths.isNotEmpty() ||
            avoidMonths.isNotEmpty() ||
            bestTimeOfDay != null ||
            effectiveDuration != null ||
            reliability != null ||
            detourWorthiness != null ||
            !signatureExperience.isNullOrBlank() ||
            !proTip.isNullOrBlank() ||
            !bestViewpoint.isNullOrBlank()
        )

    /** True when at least one non-stale profile field or factor exists for display. */
    val hasVerifiedContent: Boolean
        get() = hasFreshProfileFields() || freshFactors().isNotEmpty() || variants.isNotEmpty() ||
            alternatives.any { !it.stale }

    val hasFreshContent: Boolean get() = hasVerifiedContent || estimatedProfile != null || advisory != null
}

private fun factorPriority(polarity: FactorPolarity): Int = when (polarity) {
    FactorPolarity.DIMINISHES -> 2
    FactorPolarity.ENHANCES -> 1
    FactorPolarity.CONDITION -> 0
}

/** Compact zero-prose summary suitable for offline snapshots, map filters, and trip timing checks. */
@Serializable
data class ExperienceSummaryDto(
    val bestMonthsMask: Int = 0,
    val avoidMonthsMask: Int = 0,
    val reliability: ExperienceReliability? = null,
    val detourWorthiness: DetourWorthiness? = null,
    val highCrowdRisk: Boolean? = null,
    val advanceBookingRequired: Boolean? = null,
    val stepFreeAccessible: Boolean? = null,
)

/** Lightweight canonical entry for the seasonal discovery surface. */
@Serializable
data class ExperienceCalendarEntryDto(
    val attractionId: String,
    val summary: ExperienceSummaryDto,
    val variantSeasons: List<ExperienceVariantSeasonDto> = emptyList(),
)

@Serializable
data class ExperienceVariantSeasonDto(
    val variantId: String,
    val kind: ExperienceVariantKind,
    val bestMonthsMask: Int,
    val avoidMonthsMask: Int = 0,
    val label: ExperienceVariantLabel? = null,
)

/** Exact canonical catalogue coverage, not an estimate of worldwide tourist sites. */
@Serializable
data class ExperienceCoverageGroupDto(
    val activeAttractions: Int,
    val attractionsWithFreshGuide: Int,
    val attractionsWithKnownSeason: Int,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ExperienceCoverageDto(
    val activeAttractions: Long,
    val attractionsWithFreshGuide: Int,
    val attractionsWithKnownSeason: Int,
    val freshFactorCoverage: Map<String, Int>,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val byContinent: Map<String, ExperienceCoverageGroupDto> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val byCategory: Map<String, ExperienceCoverageGroupDto> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val top1000: ExperienceCoverageGroupDto = ExperienceCoverageGroupDto(0, 0, 0),
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val unmatchedBoundIds: List<String> = emptyList(),
)
