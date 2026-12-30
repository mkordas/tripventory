package io.tripventory.shared.domain.motion

import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.marginalia.MarginaliaFormatter
import kotlinx.serialization.Serializable

/** Verification provenance for a physical runway or route measurement used in motion comparisons (TV-1249). */
@Serializable
enum class MotionVerificationStatus {
    VERIFIED,
    SYNTHETIC_FIXTURE,
    UNVERIFIED,
}

/** Display unit for lengths; internal storage and ratio derivation always use SI meters. */
@Serializable
enum class MotionLengthUnit(val symbol: String, val metersPerUnit: Double, val defaultDecimals: Int) {
    METERS("m", 1.0, 0),
    KILOMETERS("km", 1_000.0, 2),
    FEET("ft", 0.3048, 0),
    STATUTE_MILES("mi", MarginaliaFormatter.KM_PER_MILE * 1_000.0, 2),
    NAUTICAL_MILES("NM", 1_852.0, 2),
}

/** Distinguishes physical runway strips from endpoint geodesic distance and observed flight tracks. */
@Serializable
enum class MotionDistanceKind(val labelKey: String) {
    RUNWAY_STRIP_LENGTH("motion.compare.runwayStrip"),
    ENDPOINT_GREAT_CIRCLE("motion.compare.endpointDistance"),
    OBSERVED_TRACK_LENGTH("motion.compare.observedTrack"),
}

/** Distinguishes actual airborne duration from scheduled timetable time and honest unknowns. */
@Serializable
enum class MotionTimeBasis(val labelKey: String) {
    ACTUAL_AIRBORNE("motion.compare.timeActual"),
    SCHEDULED_BLOCK("motion.compare.timeScheduled"),
    UNKNOWN("motion.compare.timeUnknown"),
}

/** Optional superlative claim attached to a comparison; forbidden unless backed by matching verified scope. */
@Serializable
enum class MotionSuperlativeClaim { NONE, SHORTEST, LONGEST }

/** Scope under which a comparison or superlative claim is asserted. */
@Serializable
enum class MotionClaimScope { SYNTHETIC_EXAMPLE, SCOPED_DATASET, REVIEWED_GLOBAL }

@Serializable
enum class MotionRankOrder { ASCENDING, DESCENDING }

enum class MotionRunwayComparisonErrorCode {
    INVALID_ID,
    INVALID_SOURCE_EDITION,
    UNVERIFIED_IDENTITY,
    INVALID_MEASUREMENT,
    INVALID_DENOMINATOR,
    INVALID_DISTANCE_KIND,
    MIXED_DISTANCE_KINDS,
    INVALID_DURATION,
    INVALID_DATE,
    UNSUPPORTED_SUPERLATIVE,
    ACTIVE_ROUTE_INFERRED_FROM_RUNWAY,
    EMPTY_RANKING,
}

data class MotionRunwayComparisonError(
    val path: String,
    val code: MotionRunwayComparisonErrorCode,
    val detail: String = "",
)

/**
 * Duration in SI seconds tagged with its timing basis. Honest unknown carries `seconds == null` and never
 * impersonates zero.
 */
@Serializable
data class MotionDurationMeasure(
    val seconds: Long? = null,
    val basis: MotionTimeBasis = MotionTimeBasis.UNKNOWN,
)

/** Verified or synthetic physical runway strip length in SI meters. */
@Serializable
data class MotionRunwayMeasure(
    val airportId: String,
    val runwayId: String,
    val sourceEdition: String,
    val lengthMeters: Double,
    val verification: MotionVerificationStatus,
    val kind: MotionDistanceKind = MotionDistanceKind.RUNWAY_STRIP_LENGTH,
)

/** Verified or synthetic route distance in SI meters; never a runway strip length. */
@Serializable
data class MotionDistanceMeasure(
    val routeId: String,
    val originAirportId: String,
    val destinationAirportId: String,
    val sourceEdition: String,
    val distanceMeters: Double,
    val kind: MotionDistanceKind,
    val verification: MotionVerificationStatus,
    val duration: MotionDurationMeasure = MotionDurationMeasure(),
)

/** Typed input comparing one runway strip against one route distance (TV-1249). */
@Serializable
data class MotionRunwayComparisonInput(
    val comparisonId: String,
    val runway: MotionRunwayMeasure,
    val distance: MotionDistanceMeasure,
    val superlative: MotionSuperlativeClaim = MotionSuperlativeClaim.NONE,
    val claimScope: MotionClaimScope = MotionClaimScope.SYNTHETIC_EXAMPLE,
    val reviewedGlobalScope: Boolean = false,
    val scopeId: String? = null,
    val asOfDate: String? = null,
    val claimsActiveRouteFromRunwayOnly: Boolean = false,
)

/**
 * Validated comparison output with exact unrounded SI ratios (`exactRatio = runwayMeters / distanceMeters`).
 * Rounding happens only when formatting for display.
 */
data class MotionRunwayComparison(
    val input: MotionRunwayComparisonInput,
    val runwayMeters: Double,
    val distanceMeters: Double,
    val exactRatio: Double,
    val inverseRatio: Double,
    val superlativeAllowed: Boolean,
    val runwayLabelKey: String = MotionDistanceKind.RUNWAY_STRIP_LENGTH.labelKey,
    val distanceLabelKey: String = input.distance.kind.labelKey,
    val timeBasisLabelKey: String = input.distance.duration.basis.labelKey,
)

sealed interface MotionRunwayComparisonOutcome {
    data class Valid(val comparison: MotionRunwayComparison) : MotionRunwayComparisonOutcome
    data class Invalid(val errors: List<MotionRunwayComparisonError>) : MotionRunwayComparisonOutcome
}

@Serializable
data class MotionRankedDistanceEntry(
    val id: String,
    val distanceMeters: Double,
    val kind: MotionDistanceKind,
    val timeBasis: MotionTimeBasis = MotionTimeBasis.UNKNOWN,
    val verification: MotionVerificationStatus,
    val sourceEdition: String,
)

/** Ranked item using standard competition ranking (1, 2, 2, 4) with explicit tie metadata. */
data class MotionRankedDistanceItem(
    val entry: MotionRankedDistanceEntry,
    val rank: Int,
    val isTied: Boolean,
    val tieGroupId: String?,
    val tieGroupSize: Int,
    val tieLabelKey: String?,
)

sealed interface MotionRankingOutcome {
    data class Valid(
        val order: MotionRankOrder,
        val kind: MotionDistanceKind,
        val items: List<MotionRankedDistanceItem>,
    ) : MotionRankingOutcome

    data class Invalid(val errors: List<MotionRunwayComparisonError>) : MotionRankingOutcome
}

data class FormattedRunwayComparison(
    val locale: String,
    val unit: MotionLengthUnit,
    val runwayLabel: String,
    val runwayValue: String,
    val distanceLabel: String,
    val distanceValue: String,
    val ratioValue: String,
    val timeBasisLabel: String,
    val durationValue: String?,
)

/**
 * Pure domain contract for runway-versus-distance comparisons (TV-1249).
 *
 * All arithmetic runs on unrounded SI values (`Double` meters, `Long` seconds). Ratios are derived before
 * rounding, invalid denominators and unsupported superlatives fail closed, and display formatting supports
 * all seven shipped locales.
 */
object MotionRunwayComparisonEngine {
    const val TIE_LABEL_KEY = "motion.compare.tie"
    const val RATIO_FORMAT_KEY = "motion.compare.ratioFormat"
    private const val MAX_DECIMALS = 6
    private const val MAX_FORMATTABLE_VALUE = 1_000_000_000_000.0
    private val isoDatePattern = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

    val requiredLabelKeys: Set<String> = setOf(
        MotionDistanceKind.RUNWAY_STRIP_LENGTH.labelKey,
        MotionDistanceKind.ENDPOINT_GREAT_CIRCLE.labelKey,
        MotionDistanceKind.OBSERVED_TRACK_LENGTH.labelKey,
        MotionTimeBasis.ACTUAL_AIRBORNE.labelKey,
        MotionTimeBasis.SCHEDULED_BLOCK.labelKey,
        MotionTimeBasis.UNKNOWN.labelKey,
        RATIO_FORMAT_KEY,
        TIE_LABEL_KEY,
    )

    /** Builds a [MotionRunwayMeasure] from a validated [AirportRunwayDto], returning null when length is absent/invalid. */
    fun fromRunway(
        runway: AirportRunwayDto,
        airportId: String,
        verification: MotionVerificationStatus,
    ): MotionRunwayMeasure? {
        val meters = runway.lengthMeters?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        return MotionRunwayMeasure(
            airportId = airportId,
            runwayId = runway.runwayId,
            sourceEdition = runway.sourceEdition,
            lengthMeters = meters,
            verification = verification,
            kind = MotionDistanceKind.RUNWAY_STRIP_LENGTH,
        )
    }

    /** Validates [input] and derives exact unrounded ratios before any display rounding. */
    fun compare(input: MotionRunwayComparisonInput): MotionRunwayComparisonOutcome {
        val errors = mutableListOf<MotionRunwayComparisonError>()
        fun err(path: String, code: MotionRunwayComparisonErrorCode, detail: String = "") {
            errors += MotionRunwayComparisonError(path, code, detail)
        }

        if (!isSafeRef(input.comparisonId)) err("$.comparisonId", MotionRunwayComparisonErrorCode.INVALID_ID)
        validateRunway(input.runway, ::err)
        validateDistance(input.distance, ::err)

        if (input.claimsActiveRouteFromRunwayOnly) {
            err(
                "$.claimsActiveRouteFromRunwayOnly",
                MotionRunwayComparisonErrorCode.ACTIVE_ROUTE_INFERRED_FROM_RUNWAY,
                "a runway file cannot establish that a route operates today",
            )
        }

        if (input.asOfDate != null && !isValidIsoDate(input.asOfDate)) {
            err("$.asOfDate", MotionRunwayComparisonErrorCode.INVALID_DATE, "expected valid YYYY-MM-DD")
        }

        val superlativeAllowed = evaluateSuperlative(input, ::err)
        if (errors.isNotEmpty()) return MotionRunwayComparisonOutcome.Invalid(errors)

        val exactRatio = input.runway.lengthMeters / input.distance.distanceMeters
        val inverseRatio = input.distance.distanceMeters / input.runway.lengthMeters
        if (!exactRatio.isFinite() || exactRatio <= 0.0 || !inverseRatio.isFinite() || inverseRatio <= 0.0) {
            err("$.distance.distanceMeters", MotionRunwayComparisonErrorCode.INVALID_DENOMINATOR, "ratio is not finite")
            return MotionRunwayComparisonOutcome.Invalid(errors)
        }

        return MotionRunwayComparisonOutcome.Valid(
            MotionRunwayComparison(
                input = input,
                runwayMeters = input.runway.lengthMeters,
                distanceMeters = input.distance.distanceMeters,
                exactRatio = exactRatio,
                inverseRatio = inverseRatio,
                superlativeAllowed = superlativeAllowed,
            ),
        )
    }

    /**
     * Ranks homogeneous distance entries using standard competition ranking (1, 2, 2, 4).
     * Mixing strip lengths, endpoint distances, and observed tracks in one ranking is rejected.
     */
    fun rank(
        entries: List<MotionRankedDistanceEntry>,
        order: MotionRankOrder = MotionRankOrder.ASCENDING,
    ): MotionRankingOutcome {
        val errors = mutableListOf<MotionRunwayComparisonError>()
        fun err(path: String, code: MotionRunwayComparisonErrorCode, detail: String = "") {
            errors += MotionRunwayComparisonError(path, code, detail)
        }

        if (entries.isEmpty()) {
            err("$.entries", MotionRunwayComparisonErrorCode.EMPTY_RANKING)
            return MotionRankingOutcome.Invalid(errors)
        }

        val expectedKind = entries.first().kind
        val ids = hashSetOf<String>()
        entries.forEachIndexed { index, entry ->
            val p = "$.entries[$index]"
            if (!isSafeRef(entry.id) || !ids.add(entry.id)) {
                err("$p.id", MotionRunwayComparisonErrorCode.INVALID_ID)
            }
            if (!isSafeRef(entry.sourceEdition)) {
                err("$p.sourceEdition", MotionRunwayComparisonErrorCode.INVALID_SOURCE_EDITION)
            }
            if (entry.verification == MotionVerificationStatus.UNVERIFIED) {
                err("$p.verification", MotionRunwayComparisonErrorCode.UNVERIFIED_IDENTITY)
            }
            if (!entry.distanceMeters.isFinite() || entry.distanceMeters <= 0.0) {
                err("$p.distanceMeters", MotionRunwayComparisonErrorCode.INVALID_MEASUREMENT)
            }
            if (entry.kind != expectedKind) {
                err("$p.kind", MotionRunwayComparisonErrorCode.MIXED_DISTANCE_KINDS, "expected $expectedKind")
            }
        }
        if (errors.isNotEmpty()) return MotionRankingOutcome.Invalid(errors)

        val sorted = when (order) {
            MotionRankOrder.ASCENDING -> entries.sortedWith(compareBy<MotionRankedDistanceEntry> { it.distanceMeters }.thenBy { it.id })
            MotionRankOrder.DESCENDING -> entries.sortedWith(compareByDescending<MotionRankedDistanceEntry> { it.distanceMeters }.thenBy { it.id })
        }

        val countByDistance = sorted.groupingBy { it.distanceMeters }.eachCount()
        var currentRank = 1
        val items = sorted.mapIndexed { index, entry ->
            if (index > 0 && entry.distanceMeters != sorted[index - 1].distanceMeters) {
                currentRank = index + 1
            }
            val groupSize = countByDistance.getValue(entry.distanceMeters)
            val tied = groupSize >= 2
            MotionRankedDistanceItem(
                entry = entry,
                rank = currentRank,
                isTied = tied,
                tieGroupId = if (tied) "tie-r$currentRank" else null,
                tieGroupSize = groupSize,
                tieLabelKey = if (tied) TIE_LABEL_KEY else null,
            )
        }
        return MotionRankingOutcome.Valid(order, expectedKind, items)
    }

    /** Exact conversion from SI meters to [unit]. */
    fun convert(meters: Double, unit: MotionLengthUnit): Double {
        require(meters.isFinite() && meters >= 0.0) { "meters must be finite and non-negative" }
        return meters / unit.metersPerUnit
    }

    /** Formats a length converted from SI meters into [unit] using [locale] digit grouping and decimal mark. */
    fun formatLength(
        meters: Double,
        unit: MotionLengthUnit,
        locale: String,
        decimals: Int = unit.defaultDecimals,
    ): String {
        val converted = convert(meters, unit)
        val formatted = formatNumber(converted, decimals, locale)
        return "$formatted\u00a0${unit.symbol}"
    }

    /** Formats an already-derived unrounded ratio in [locale], rounding only for display. */
    fun formatRatio(
        ratio: Double,
        locale: String,
        decimals: Int = 2,
        template: String = "{0}×",
    ): String {
        require(ratio.isFinite() && ratio > 0.0) { "ratio must be finite and positive" }
        require("{0}" in template) { "ratio template must contain {0}" }
        return template.replace("{0}", formatNumber(ratio, decimals, locale))
    }

    /** Formats a known SI duration as `M:SS` or `H:MM:SS`; returns null when unknown. */
    fun formatDuration(measure: MotionDurationMeasure): String? {
        val total = measure.seconds ?: return null
        require(measure.basis != MotionTimeBasis.UNKNOWN && total > 0L) { "known duration must have positive seconds" }
        val hours = total / 3600L
        val minutes = (total % 3600L) / 60L
        val seconds = total % 60L
        val secText = seconds.toString().padStart(2, '0')
        return if (hours > 0L) {
            val minText = minutes.toString().padStart(2, '0')
            "$hours:$minText:$secText"
        } else {
            "$minutes:$secText"
        }
    }

    /**
     * Renders a validated [comparison] in [locale] and [unit] using [labels] loaded from the seven-locale
     * properties files. Returns null when any required label key is missing (never half-filled copy).
     */
    fun format(
        comparison: MotionRunwayComparison,
        unit: MotionLengthUnit,
        locale: String,
        labels: Map<String, String>,
        ratioDecimals: Int = 2,
        lengthDecimals: Int = unit.defaultDecimals,
    ): FormattedRunwayComparison? {
        requireLocale(locale)
        val runwayLabel = labels[comparison.runwayLabelKey] ?: return null
        val distanceLabel = labels[comparison.distanceLabelKey] ?: return null
        val timeBasisLabel = labels[comparison.timeBasisLabelKey] ?: return null
        val ratioTemplate = labels[RATIO_FORMAT_KEY] ?: return null
        return FormattedRunwayComparison(
            locale = locale,
            unit = unit,
            runwayLabel = runwayLabel,
            runwayValue = formatLength(comparison.runwayMeters, unit, locale, lengthDecimals),
            distanceLabel = distanceLabel,
            distanceValue = formatLength(comparison.distanceMeters, unit, locale, lengthDecimals),
            ratioValue = formatRatio(comparison.exactRatio, locale, ratioDecimals, ratioTemplate),
            timeBasisLabel = timeBasisLabel,
            durationValue = formatDuration(comparison.input.distance.duration),
        )
    }

    internal fun formatNumber(value: Double, decimals: Int, locale: String): String {
        requireLocale(locale)
        require(decimals in 0..MAX_DECIMALS) { "decimals must be in 0..$MAX_DECIMALS" }
        require(value.isFinite() && value >= 0.0 && value <= MAX_FORMATTABLE_VALUE) {
            "value out of formattable range: $value"
        }
        return MarginaliaFormatter.number(value, decimals, locale)
    }

    private fun validateRunway(
        runway: MotionRunwayMeasure,
        err: (String, MotionRunwayComparisonErrorCode, String) -> Unit,
    ) {
        if (!isSafeRef(runway.airportId)) err("$.runway.airportId", MotionRunwayComparisonErrorCode.INVALID_ID, "")
        if (!isSafeRef(runway.runwayId)) err("$.runway.runwayId", MotionRunwayComparisonErrorCode.INVALID_ID, "")
        if (!isSafeRef(runway.sourceEdition)) err("$.runway.sourceEdition", MotionRunwayComparisonErrorCode.INVALID_SOURCE_EDITION, "")
        if (runway.verification == MotionVerificationStatus.UNVERIFIED) {
            err("$.runway.verification", MotionRunwayComparisonErrorCode.UNVERIFIED_IDENTITY, "runway identity must be verified or synthetic fixture")
        }
        if (runway.kind != MotionDistanceKind.RUNWAY_STRIP_LENGTH) {
            err("$.runway.kind", MotionRunwayComparisonErrorCode.INVALID_DISTANCE_KIND, "runway measure must use RUNWAY_STRIP_LENGTH")
        }
        if (!runway.lengthMeters.isFinite() || runway.lengthMeters <= 0.0) {
            err("$.runway.lengthMeters", MotionRunwayComparisonErrorCode.INVALID_MEASUREMENT, "runway length must be finite and positive")
        }
    }

    private fun validateDistance(
        distance: MotionDistanceMeasure,
        err: (String, MotionRunwayComparisonErrorCode, String) -> Unit,
    ) {
        if (!isSafeRef(distance.routeId)) err("$.distance.routeId", MotionRunwayComparisonErrorCode.INVALID_ID, "")
        if (!isSafeRef(distance.originAirportId)) err("$.distance.originAirportId", MotionRunwayComparisonErrorCode.INVALID_ID, "")
        if (!isSafeRef(distance.destinationAirportId)) err("$.distance.destinationAirportId", MotionRunwayComparisonErrorCode.INVALID_ID, "")
        if (!isSafeRef(distance.sourceEdition)) err("$.distance.sourceEdition", MotionRunwayComparisonErrorCode.INVALID_SOURCE_EDITION, "")
        if (distance.verification == MotionVerificationStatus.UNVERIFIED) {
            err("$.distance.verification", MotionRunwayComparisonErrorCode.UNVERIFIED_IDENTITY, "route identity must be verified or synthetic fixture")
        }
        if (distance.kind == MotionDistanceKind.RUNWAY_STRIP_LENGTH) {
            err("$.distance.kind", MotionRunwayComparisonErrorCode.INVALID_DISTANCE_KIND, "route distance cannot use RUNWAY_STRIP_LENGTH")
        }
        if (!distance.distanceMeters.isFinite() || distance.distanceMeters <= 0.0) {
            err("$.distance.distanceMeters", MotionRunwayComparisonErrorCode.INVALID_DENOMINATOR, "comparison denominator must be finite and positive")
        }
        val duration = distance.duration
        when (duration.basis) {
            MotionTimeBasis.UNKNOWN -> if (duration.seconds != null) {
                err("$.distance.duration.seconds", MotionRunwayComparisonErrorCode.INVALID_DURATION, "unknown timing basis cannot carry seconds")
            }
            MotionTimeBasis.ACTUAL_AIRBORNE, MotionTimeBasis.SCHEDULED_BLOCK -> {
                val seconds = duration.seconds
                if (seconds == null || seconds <= 0L) {
                    err("$.distance.duration.seconds", MotionRunwayComparisonErrorCode.INVALID_DURATION, "known timing basis requires positive seconds")
                }
            }
        }
    }

    private fun evaluateSuperlative(
        input: MotionRunwayComparisonInput,
        err: (String, MotionRunwayComparisonErrorCode, String) -> Unit,
    ): Boolean {
        if (input.superlative == MotionSuperlativeClaim.NONE) return false
        val bothVerified = input.runway.verification == MotionVerificationStatus.VERIFIED &&
            input.distance.verification == MotionVerificationStatus.VERIFIED
        val hasValidDate = input.asOfDate != null && isValidIsoDate(input.asOfDate)
        val allowed = when (input.claimScope) {
            MotionClaimScope.SYNTHETIC_EXAMPLE -> false
            MotionClaimScope.SCOPED_DATASET -> bothVerified && hasValidDate && input.scopeId != null && isSafeRef(input.scopeId)
            MotionClaimScope.REVIEWED_GLOBAL -> bothVerified && hasValidDate && input.reviewedGlobalScope
        }
        if (!allowed) {
            err(
                "$.superlative",
                MotionRunwayComparisonErrorCode.UNSUPPORTED_SUPERLATIVE,
                "${input.superlative} requires verified identities, valid date, and matching scope evidence",
            )
        }
        return allowed
    }

    private fun requireLocale(locale: String) {
        require(locale in MotionLimits.locales) { "unsupported locale: $locale" }
    }

    private fun isSafeRef(value: String): Boolean = MotionLimits.refPattern.matches(value)

    private fun isValidIsoDate(value: String): Boolean {
        val match = isoDatePattern.matchEntire(value) ?: return false
        val year = match.groupValues[1].toInt()
        val month = match.groupValues[2].toInt()
        val day = match.groupValues[3].toInt()
        if (year !in 1900..9999 || month !in 1..12) return false
        val leap = (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)
        val maxDay = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (leap) 29 else 28
            else -> return false
        }
        return day in 1..maxDay
    }
}
