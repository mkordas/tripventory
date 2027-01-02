package io.tripventory.shared.experience

import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.FactorPolarity
import io.tripventory.shared.api.FactorSeverity
import io.tripventory.shared.api.MonthRangeDto
import io.tripventory.shared.api.PersonalSightWeights
import io.tripventory.shared.api.SightScore

/** Timing suitability verdict when comparing planned travel months against verified seasonal windows. */
enum class SeasonTimingVerdict {
    PEAK_WINDOW,
    AVOID_WINDOW,
    MIXED_CAUTION,
    NEUTRAL,
    UNKNOWN,
}

/** Pure KMP month-range grammar and 12-bit seasonal bitmask helpers (bit 0 = January .. bit 11 = December). */
object MonthWindow {
    private val SINGLE_OR_RANGE = Regex("^(\\d{1,2})(?:-(\\d{1,2}))?$")

    /**
     * Parses comma-separated month ranges such as `"4-5,9-10"` or wrap-around `"11-2"`.
     * Rejects empty tokens, months outside `1..12`, and overlapping months.
     */
    fun parseRanges(spec: String): List<MonthRangeDto> {
        val trimmed = spec.trim()
        if (trimmed.isEmpty()) return emptyList()
        val ranges = mutableListOf<MonthRangeDto>()
        var seenMask = 0
        for (token in trimmed.split(',')) {
            val part = token.trim()
            val match = SINGLE_OR_RANGE.matchEntire(part)
                ?: throw IllegalArgumentException("Invalid month range token '$part'")
            val start = match.groupValues[1].toIntOrNull()
                ?: throw IllegalArgumentException("Invalid start month in '$part'")
            val end = if (match.groupValues[2].isEmpty()) start else {
                match.groupValues[2].toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid end month in '$part'")
            }
            val range = MonthRangeDto(start, end)
            val mask = toBitmask(listOf(range))
            require((seenMask and mask) == 0) { "Overlapping month range '$part' in '$spec'" }
            seenMask = seenMask or mask
            ranges += range
        }
        return ranges
    }

    /** Encodes month ranges into a 12-bit mask where bit `(month - 1)` is set for each covered month. */
    fun toBitmask(ranges: List<MonthRangeDto>): Int {
        var mask = 0
        for (range in ranges) {
            var month = range.startMonth
            while (true) {
                mask = mask or (1 shl (month - 1))
                if (month == range.endMonth) break
                month = if (month == 12) 1 else month + 1
            }
        }
        return mask
    }

    /** Returns true when [month] (`1..12`) is set in [mask]. */
    fun containsMonth(mask: Int, month: Int): Boolean {
        require(month in 1..12) { "Month must be 1..12 (found $month)" }
        return (mask and (1 shl (month - 1))) != 0
    }

    /** Compares [visitMonths] against verified [bestMask] and [avoidMask] without guessing when unknown. */
    fun assessVisitMonths(bestMask: Int, avoidMask: Int, visitMonths: Set<Int>): SeasonTimingVerdict {
        if (visitMonths.isEmpty() || (bestMask == 0 && avoidMask == 0)) return SeasonTimingVerdict.UNKNOWN
        require(visitMonths.all { it in 1..12 }) { "All visit months must be 1..12" }
        val hitsBest = visitMonths.any { containsMonth(bestMask, it) }
        val hitsAvoid = visitMonths.any { containsMonth(avoidMask, it) }
        return when {
            hitsBest && hitsAvoid -> SeasonTimingVerdict.MIXED_CAUTION
            hitsAvoid -> SeasonTimingVerdict.AVOID_WINDOW
            hitsBest -> SeasonTimingVerdict.PEAK_WINDOW
            else -> SeasonTimingVerdict.NEUTRAL
        }
    }
}

/** Projects a fresh [ExperienceGuideDto] down to the compact offline summary, or null when empty/all-stale. */
fun ExperienceGuideDto.toCompactSummary(): ExperienceSummaryDto? {
    if (!hasVerifiedContent) return null
    val fresh = freshFactors()
    val bestMask = if (stale) 0 else MonthWindow.toBitmask(bestMonths)
    val avoidMask = if (stale) 0 else MonthWindow.toBitmask(avoidMonths)
    val crowd = fresh.firstOrNull { it.code == ExperienceFactorCode.CROWD_PRESSURE || it.code == ExperienceFactorCode.PERSISTENT_CROWDS }
    val reservation = fresh.firstOrNull { it.code == ExperienceFactorCode.ADVANCE_BOOKING_REQUIRED }
    val mobility = fresh.firstOrNull { it.code == ExperienceFactorCode.STEP_FREE_ACCESS }
    fun explicit(factor: ExperienceFactorDto?): Boolean? = when (factor?.factState) {
        FactorFactState.PRESENT -> true
        FactorFactState.ABSENT -> false
        else -> null
    }
    return ExperienceSummaryDto(
        bestMonthsMask = bestMask,
        avoidMonthsMask = avoidMask,
        reliability = if (stale) null else reliability,
        detourWorthiness = if (stale) null else detourWorthiness,
        highCrowdRisk = when {
            crowd?.factState == FactorFactState.ABSENT -> false
            crowd?.factState == FactorFactState.NOT_APPLICABLE -> null
            crowd?.polarity == FactorPolarity.DIMINISHES &&
                crowd.severity in setOf(FactorSeverity.HIGH, FactorSeverity.CRITICAL) -> true
            else -> null
        },
        advanceBookingRequired = explicit(reservation),
        stepFreeAccessible = explicit(mobility),
    )
}

/**
 * Interest presets for Personal Experience Fit.
 * Re-weights the existing five dimensions without modifying the universal [SightScore] or rankings.
 */
enum class TravelerInterestPreset(
    val rawImportance: List<Int>,
    val relevantFactors: Set<ExperienceFactorCode>,
) {
    SPECTACLE_FIRST(
        rawImportance = listOf(50, 20, 10, 12, 8),
        relevantFactors = setOf(
            ExperienceFactorCode.PHOTO_ALLOWED,
            ExperienceFactorCode.PHOTO_PROHIBITED_CORE,
            ExperienceFactorCode.VIDEO_ALLOWED,
            ExperienceFactorCode.PHOTO_PROHIBITED,
            ExperienceFactorCode.PHOTO_RESTRICTED,
            ExperienceFactorCode.VIDEO_PROHIBITED,
            ExperienceFactorCode.DRONE_PROHIBITED,
            ExperienceFactorCode.TRIPOD_PROHIBITED,
            ExperienceFactorCode.FLASH_PROHIBITED,
            ExperienceFactorCode.PRO_EQUIPMENT_RESTRICTED,
            ExperienceFactorCode.GLASS_REFLECTIONS,
            ExperienceFactorCode.VIEW_OBSTRUCTION,
            ExperienceFactorCode.CLOUD_RISK,
            ExperienceFactorCode.FOG_RISK,
            ExperienceFactorCode.RAIN_RISK,
            ExperienceFactorCode.WIND_RISK,
            ExperienceFactorCode.WEATHER_SENSITIVE,
            ExperienceFactorCode.WATER_SPRAY,
            ExperienceFactorCode.POOR_LIGHTING,
            ExperienceFactorCode.DISTANT_VIEW,
            ExperienceFactorCode.VISUAL_CLUTTER,
            ExperienceFactorCode.LIGHT_TIMING_SENSITIVITY,
            ExperienceFactorCode.WEATHER_VISIBILITY,
            ExperienceFactorCode.PHOTO_DRONE_POLICY,
            ExperienceFactorCode.PHOTOGRAPHY_POLICY,
            ExperienceFactorCode.FILMING_POLICY,
            ExperienceFactorCode.DRONE_POLICY,
            ExperienceFactorCode.TRIPOD_POLICY,
        ),
    ),
    RARE_AND_UNIQUE(
        rawImportance = listOf(20, 50, 15, 10, 5),
        relevantFactors = setOf(
            ExperienceFactorCode.BLOOM_DEPENDENT,
            ExperienceFactorCode.SNOW_DEPENDENT,
            ExperienceFactorCode.FALL_COLOR_DEPENDENT,
            ExperienceFactorCode.TIDE_DEPENDENT,
            ExperienceFactorCode.REPLICA,
            ExperienceFactorCode.STAGED_SHOW,
            ExperienceFactorCode.PARTIAL_RENOVATION,
            ExperienceFactorCode.AUTHENTICITY_INTEGRITY,
            ExperienceFactorCode.WILDLIFE_PROBABILITY,
            ExperienceFactorCode.SEASONAL_VARIABILITY,
        ),
    ),
    DEEP_STORY(
        rawImportance = listOf(12, 18, 50, 10, 10),
        relevantFactors = setOf(
            ExperienceFactorCode.GUIDE_REQUIRED,
            ExperienceFactorCode.GUIDE_OPTIONAL,
            ExperienceFactorCode.GUIDE_EXCELLENT,
            ExperienceFactorCode.AUDIOGUIDE_INCLUDED,
            ExperienceFactorCode.RUSHED_GUIDE,
            ExperienceFactorCode.FIXED_ROUTE,
            ExperienceFactorCode.NO_FREE_ROAM,
            ExperienceFactorCode.CORE_ACCESS_RESTRICTED,
            ExperienceFactorCode.INTERPRETATION_QUALITY,
            ExperienceFactorCode.GUIDE_POLICY,
            ExperienceFactorCode.AUTHENTICITY_INTEGRITY,
        ),
    ),
    CALM_ATMOSPHERE(
        rawImportance = listOf(15, 15, 10, 45, 15),
        relevantFactors = setOf(
            ExperienceFactorCode.PERSISTENT_CROWDS,
            ExperienceFactorCode.MIDDAY_CROWDS,
            ExperienceFactorCode.QUIET_HOUR_WINDOW,
            ExperienceFactorCode.QUIET_ATMOSPHERE,
            ExperienceFactorCode.PHOTO_QUEUE,
            ExperienceFactorCode.NO_PRIVACY,
            ExperienceFactorCode.LITTER,
            ExperienceFactorCode.BAD_ODOR,
            ExperienceFactorCode.TRAFFIC_NOISE,
            ExperienceFactorCode.AGGRESSIVE_TOUTS,
            ExperienceFactorCode.OVERCOMMERCIALIZED,
            ExperienceFactorCode.CROWD_PRESSURE,
            ExperienceFactorCode.COMMERCIALIZATION_TOUTS,
            ExperienceFactorCode.CLEANLINESS_AND_NOISE,
            ExperienceFactorCode.CLEANLINESS,
            ExperienceFactorCode.NOISE,
        ),
    ),
    SMOOTH_LOGISTICS(
        rawImportance = listOf(15, 10, 10, 20, 45),
        relevantFactors = setOf(
            ExperienceFactorCode.TIMED_ENTRY_REQUIRED,
            ExperienceFactorCode.TICKETS_SELL_OUT,
            ExperienceFactorCode.LIFT_BOOKING_OPENS_AHEAD,
            ExperienceFactorCode.STAIRS_BOOKING_OPENS_AHEAD,
            ExperienceFactorCode.BOOKING_LEAD_TIME,
            ExperienceFactorCode.TICKET_LOTTERY,
            ExperienceFactorCode.FREE_ENTRY,
            ExperienceFactorCode.GUIDE_COST,
            ExperienceFactorCode.TRANSPORT_COST,
            ExperienceFactorCode.PARKING_COST,
            ExperienceFactorCode.PAID_EXTRAS,
            ExperienceFactorCode.TOURIST_PRICING,
            ExperienceFactorCode.DYNAMIC_PRICING,
            ExperienceFactorCode.HIDDEN_FEES,
            ExperienceFactorCode.POOR_VALUE,
            ExperienceFactorCode.FRIDAY_CLOSURE,
            ExperienceFactorCode.SHORT_OPENING_HOURS,
            ExperienceFactorCode.SEASONAL_CLOSURE,
            ExperienceFactorCode.UNPREDICTABLE_CLOSURE,
            ExperienceFactorCode.ID_REQUIRED,
            ExperienceFactorCode.REMOTE_LOCATION,
            ExperienceFactorCode.ROUGH_ROAD,
            ExperienceFactorCode.NO_PUBLIC_TRANSPORT,
            ExperienceFactorCode.RAIL_ACCESS,
            ExperienceFactorCode.FREE_SHUTTLE,
            ExperienceFactorCode.CAR_FREE_ZONE,
            ExperienceFactorCode.DIFFICULT_PARKING,
            ExperienceFactorCode.LONG_TRANSFER,
            ExperienceFactorCode.RESERVATION_DEMAND,
            ExperienceFactorCode.ADVANCE_BOOKING_REQUIRED,
            ExperienceFactorCode.QUEUE_TIME,
            ExperienceFactorCode.ADMISSION_PRICE,
            ExperienceFactorCode.VALUE_FOR_MONEY,
            ExperienceFactorCode.TIME_LIMIT_INSIDE,
            ExperienceFactorCode.TRANSPORT_REACHABILITY,
        ),
    ),
    EASY_ACCESS(
        rawImportance = listOf(20, 10, 10, 15, 45),
        relevantFactors = setOf(
            ExperienceFactorCode.PARTIAL_STEP_FREE_ACCESS,
            ExperienceFactorCode.PARTIAL_ACCESS,
            ExperienceFactorCode.EXTERIOR_ONLY,
            ExperienceFactorCode.CORE_ACCESS_RESTRICTED,
            ExperienceFactorCode.ACCESS_ELIGIBILITY_RESTRICTED,
            ExperienceFactorCode.AGE_RESTRICTION,
            ExperienceFactorCode.HEALTH_RESTRICTION,
            ExperienceFactorCode.LONG_WALK,
            ExperienceFactorCode.MANY_STAIRS,
            ExperienceFactorCode.TECHNICAL_CLIMB,
            ExperienceFactorCode.EXPOSED_PATH,
            ExperienceFactorCode.FOUR_WHEEL_DRIVE_REQUIRED,
            ExperienceFactorCode.NO_SHADE,
            ExperienceFactorCode.NO_DRINKING_WATER,
            ExperienceFactorCode.SLIPPERY_SURFACE,
            ExperienceFactorCode.LIMITED_RESCUE_ACCESS,
            ExperienceFactorCode.WHEELCHAIR_MOBILITY,
            ExperienceFactorCode.STEP_FREE_ACCESS,
            ExperienceFactorCode.ELEVATION_GAIN,
            ExperienceFactorCode.PHYSICAL_DEMAND,
            ExperienceFactorCode.ALTITUDE_EXPOSURE,
            ExperienceFactorCode.SUITABILITY_PACE,
        ),
    ),
}

/** Result of evaluating an attraction for a [TravelerInterestPreset]. */
data class PersonalExperienceFit(
    val preset: TravelerInterestPreset,
    val personalScoreTenths: Int?,
    val advisories: List<ExperienceFactorDto>,
)

/** An explicitly absent or inapplicable fact cannot be presented as an actual visit advisory. */
private fun ExperienceFactorDto.isApplicableAdvisory(): Boolean =
    factState != FactorFactState.ABSENT && factState != FactorFactState.NOT_APPLICABLE

/** Deterministic evaluator for Personal Experience Fit over canonical scores and fresh factors. */
object ExperienceFitEvaluator {
    fun evaluate(
        preset: TravelerInterestPreset,
        score: SightScore?,
        guide: ExperienceGuideDto?,
    ): PersonalExperienceFit {
        val weights = PersonalSightWeights.normalize(preset.rawImportance)
        val personalTenths = score?.let {
            val total = it.personalTotalTenThousandths(weights)
            (total + 500) / 1000
        }
        val advisories = guide?.freshFactors()
            ?.filter { it.isApplicableAdvisory() && it.code in preset.relevantFactors }
            .orEmpty()
        return PersonalExperienceFit(
            preset = preset,
            personalScoreTenths = personalTenths,
            advisories = advisories,
        )
    }
}

/** Combines selected interests with equal weight; a missing score remains unknown. */
fun ExperienceFitEvaluator.evaluateCombined(
    presets: Set<TravelerInterestPreset>,
    score: SightScore?,
    guide: ExperienceGuideDto?,
): PersonalExperienceFitCombined {
    if (presets.isEmpty()) return PersonalExperienceFitCombined(null, emptyList())
    val raw = (0..4).map { index -> (presets.sumOf { it.rawImportance[index] } * 2 + presets.size) / (2 * presets.size) }
    val weights = PersonalSightWeights.normalize(raw)
    val factors = presets.flatMap { it.relevantFactors }.toSet()
    return PersonalExperienceFitCombined(
        score?.let { (it.personalTotalTenThousandths(weights) + 500) / 1000 },
        guide?.freshFactors()?.filter { it.isApplicableAdvisory() && it.code in factors }.orEmpty(),
    )
}

data class PersonalExperienceFitCombined(val personalScoreTenths: Int?, val advisories: List<ExperienceFactorDto>)

/** A planning assessment never upgrades an unknown date or promises weather/availability. */
data class ExperienceVisitPlan(
    val timing: SeasonTimingVerdict,
    val keyConditions: List<ExperienceFactorDto>,
)

fun ExperienceGuideDto.optimizeVisit(month: Int): ExperienceVisitPlan {
    require(month in 1..12)
    val summary = toCompactSummary()
    return ExperienceVisitPlan(
        MonthWindow.assessVisitMonths(summary?.bestMonthsMask ?: 0, summary?.avoidMonthsMask ?: 0, setOf(month)),
        freshFactors().filter { it.isApplicableAdvisory() && it.polarity != FactorPolarity.ENHANCES && it.severity >= FactorSeverity.HIGH },
    )
}

fun ExperienceSummaryDto.isPeakIn(month: Int): Boolean =
    MonthWindow.assessVisitMonths(bestMonthsMask, avoidMonthsMask, setOf(month)) == SeasonTimingVerdict.PEAK_WINDOW

/** Independent factual constraints do not change weighted personal or universal scores. */
enum class ConstraintFit { WITHIN, MAY_EXCEED, EXCEEDS, UNKNOWN }

private fun compareLimit(minimum: Long, maximum: Long, available: Long): ConstraintFit = when {
    minimum > available -> ConstraintFit.EXCEEDS
    maximum > available -> ConstraintFit.MAY_EXCEED
    else -> ConstraintFit.WITHIN
}

fun ExperienceGuideDto.durationFit(maxMinutes: Int): ConstraintFit {
    require(maxMinutes > 0)
    val duration = effectiveDuration?.takeUnless { stale } ?: return ConstraintFit.UNKNOWN
    return compareLimit(duration.minMinutes.toLong(), duration.maxMinutes.toLong(), maxMinutes.toLong())
}

/** Comparisons only use matching currencies and explicit, fresh scoped admission prices. */
fun ExperienceGuideDto.admissionFit(budgetMajor: Long, currency: String): ConstraintFit {
    require(budgetMajor in 0..1_000_000_000)
    if (stale) return ConstraintFit.UNKNOWN
    val fresh = freshFactors()
    val admission = fresh.firstOrNull { it.code == ExperienceFactorCode.ADMISSION_PRICE }
    if (admission == null && fresh.any { it.code == ExperienceFactorCode.FREE_ENTRY && it.factState == FactorFactState.PRESENT }) return ConstraintFit.WITHIN
    val measure = admission?.measurement?.takeIf { it.currency == currency } ?: return ConstraintFit.UNKNOWN
    val scale = measure.currencyScale ?: return ConstraintFit.UNKNOWN
    val minorBudget = (1..scale).fold(budgetMajor) { value, _ -> value * 10 }
    return compareLimit(measure.minimum, measure.maximum, minorBudget)
}
