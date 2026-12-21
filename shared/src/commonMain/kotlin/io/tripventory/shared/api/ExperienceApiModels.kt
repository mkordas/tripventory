package io.tripventory.shared.api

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

/** Typical on-site duration range in minutes (`1..1440`). */
@Serializable
data class DurationRangeDto(val minMinutes: Int, val maxMinutes: Int) {
    init {
        require(minMinutes in 1..1440 && maxMinutes in minMinutes..1440) {
            "Duration range must satisfy 1 <= min <= max <= 1440 (found $minMinutes..$maxMinutes)"
        }
    }
}

/** Explicit assertion about the named factor, independent of its subjective polarity. */
@Serializable
enum class FactorFactState { PRESENT, ABSENT, NOT_APPLICABLE }

/** Quantities use integers; currency uses minor units with an ISO 4217 alphabetic code. */
@Serializable
enum class ExperienceMeasureUnit { MINUTES, DAYS, METRES, PERCENT, CURRENCY_MINOR }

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
) {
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
            typicalDuration != null ||
            reliability != null ||
            detourWorthiness != null ||
            !signatureExperience.isNullOrBlank() ||
            !proTip.isNullOrBlank() ||
            !bestViewpoint.isNullOrBlank()
        )

    /** True when at least one non-stale profile field or factor exists for display. */
    val hasFreshContent: Boolean
        get() = hasFreshProfileFields() || freshFactors().isNotEmpty() || variants.isNotEmpty()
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
)

/** Exact canonical catalogue coverage, not an estimate of worldwide tourist sites. */
@Serializable
data class ExperienceCoverageDto(
    val activeAttractions: Long,
    val attractionsWithFreshGuide: Int,
    val attractionsWithKnownSeason: Int,
    val freshFactorCoverage: Map<String, Int>,
)
