package io.tripventory.shared.experience

import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.api.MonthRangeDto
import kotlinx.datetime.LocalDate

/** A place with an optional offline [ExperienceSummaryDto] evaluated by [TripTimingAdvisor]. */
data class TripTimingPlace(
    val id: String,
    val name: String,
    val summary: ExperienceSummaryDto?,
)

/** Per-place seasonal verdict for the evaluated visit months. */
data class PlaceTimingAssessment(
    val id: String,
    val name: String,
    val verdict: SeasonTimingVerdict,
)

/**
 * Aggregated read-only seasonal timing summary across a collection or dated road trip.
 * Never mutates itineraries, scores, or visit order.
 */
data class TripTimingAdvice(
    val evaluatedMonths: Set<Int>,
    val assessments: List<PlaceTimingAssessment>,
    val bestOverlappingMonths: List<Int>,
    val bestOverlappingRanges: List<MonthRangeDto>,
    val bestOverlapHasAvoidWarnings: Boolean,
    val peakPlaces: List<PlaceTimingAssessment>,
    val avoidPlaces: List<PlaceTimingAssessment>,
    val mixedCautionPlaces: List<PlaceTimingAssessment>,
    val neutralPlaces: List<PlaceTimingAssessment>,
    val unknownCount: Int,
    val knownTimingPlaceCount: Int,
) {
    /** False when every place lacks seasonal timing data; UI should render nothing in that case. */
    val hasAnyTimingData: Boolean get() = knownTimingPlaceCount > 0
}

/**
 * Pure KMP seasonal timing advisor composing [MonthWindow.assessVisitMonths] across
 * collections, `Want` sets, and dated road trips without route planning or mutation.
 */
object TripTimingAdvisor {

    fun assess(
        places: List<TripTimingPlace>,
        selectedMonth: Int? = null,
    ): TripTimingAdvice {
        val months = if (selectedMonth == null) {
            emptySet()
        } else {
            require(selectedMonth in 1..12) { "Month must be 1..12 (found $selectedMonth)" }
            setOf(selectedMonth)
        }
        return assess(places, months)
    }

    fun assessDateSpan(
        places: List<TripTimingPlace>,
        startsOn: String?,
        endsOn: String?,
    ): TripTimingAdvice = assess(places, monthsInDateSpan(startsOn, endsOn))

    fun assess(
        places: List<TripTimingPlace>,
        visitMonths: Set<Int>,
    ): TripTimingAdvice {
        require(visitMonths.all { it in 1..12 }) { "All visit months must be 1..12" }

        val uniquePlaces = places.distinctBy { it.id }
        val knownPlaces = uniquePlaces.filter { it.summary.hasKnownTiming() }
        val assessments = uniquePlaces.map { place ->
            val summary = place.summary
            val verdict = if (!summary.hasKnownTiming() || visitMonths.isEmpty()) {
                SeasonTimingVerdict.UNKNOWN
            } else {
                MonthWindow.assessVisitMonths(
                    bestMask = summary!!.bestMonthsMask,
                    avoidMask = summary.avoidMonthsMask,
                    visitMonths = visitMonths,
                )
            }
            PlaceTimingAssessment(id = place.id, name = place.name, verdict = verdict)
        }

        val bestMonths = computeBestOverlappingMonths(knownPlaces)
        val bestRanges = compressMonthsToRanges(bestMonths)
        val unknownCount = uniquePlaces.count { !it.summary.hasKnownTiming() }

        return TripTimingAdvice(
            evaluatedMonths = visitMonths,
            assessments = assessments,
            bestOverlappingMonths = bestMonths,
            bestOverlappingRanges = bestRanges,
            bestOverlapHasAvoidWarnings = bestMonths.any { month ->
                knownPlaces.any { place -> MonthWindow.containsMonth(place.summary!!.avoidMonthsMask, month) }
            },
            peakPlaces = assessments.filter { it.verdict == SeasonTimingVerdict.PEAK_WINDOW },
            avoidPlaces = assessments.filter { it.verdict == SeasonTimingVerdict.AVOID_WINDOW },
            mixedCautionPlaces = assessments.filter { it.verdict == SeasonTimingVerdict.MIXED_CAUTION },
            neutralPlaces = assessments.filter { it.verdict == SeasonTimingVerdict.NEUTRAL },
            unknownCount = unknownCount,
            knownTimingPlaceCount = knownPlaces.size,
        )
    }

    /**
     * Resolves all calendar months (`1..12`) covered by an ISO date span (`YYYY-MM-DD` or ISO timestamp).
     * Handles wrap-around spans such as `2026-12-20` to `2027-01-05` accurately.
     */
    fun monthsInDateSpan(startsOn: String?, endsOn: String?): Set<Int> {
        val start = parseIsoDatePrefix(startsOn)
        val end = parseIsoDatePrefix(endsOn)
        return when {
            start == null && end == null -> emptySet()
            start != null && end == null -> setOf(start.monthNumber)
            start == null && end != null -> setOf(end.monthNumber)
            start != null && end != null -> {
                if (end < start) return emptySet()
                val months = linkedSetOf<Int>()
                var year = start.year
                var month = start.monthNumber
                while (months.size < 12) {
                    months += month
                    if (year == end.year && month == end.monthNumber) break
                    if (month == 12) {
                        year += 1
                        month = 1
                    } else {
                        month += 1
                    }
                }
                months
            }
            else -> emptySet()
        }
    }

    /** Expands a month-only range (including wrap-around like `12` to `1`) into `1..12` month numbers. */
    fun monthsInMonthRange(startMonth: Int, endMonth: Int): Set<Int> {
        require(startMonth in 1..12 && endMonth in 1..12) {
            "Months must be 1..12 (found $startMonth..$endMonth)"
        }
        val months = linkedSetOf<Int>()
        var month = startMonth
        while (true) {
            months += month
            if (month == endMonth) break
            month = if (month == 12) 1 else month + 1
        }
        return months
    }

    private fun ExperienceSummaryDto?.hasKnownTiming(): Boolean =
        this != null && (bestMonthsMask != 0 || avoidMonthsMask != 0)

    private fun parseIsoDatePrefix(raw: String?): LocalDate? {
        val trimmed = raw?.trim()?.takeIf { it.length >= 10 } ?: return null
        return runCatching { LocalDate.parse(trimmed.substring(0, 10)) }.getOrNull()
    }

    private data class MonthScore(val month: Int, val peak: Int, val avoid: Int)

    private fun computeBestOverlappingMonths(knownPlaces: List<TripTimingPlace>): List<Int> {
        if (knownPlaces.isEmpty()) return emptyList()
        val candidates = (1..12).mapNotNull { month ->
            var peak = 0
            var avoid = 0
            for (place in knownPlaces) {
                val summary = place.summary ?: continue
                if (MonthWindow.containsMonth(summary.bestMonthsMask, month)) peak++
                if (MonthWindow.containsMonth(summary.avoidMonthsMask, month)) avoid++
            }
            if (peak > 0) MonthScore(month, peak, avoid) else null
        }
        if (candidates.isEmpty()) return emptyList()
        val pool = candidates.filter { it.avoid == 0 }.ifEmpty { candidates }
        val bestNet = pool.maxOf { it.peak - it.avoid }
        val netPool = pool.filter { (it.peak - it.avoid) == bestNet }
        val bestPeak = netPool.maxOf { it.peak }
        return netPool.filter { it.peak == bestPeak }.map { it.month }.sorted()
    }

    private fun compressMonthsToRanges(sortedMonths: List<Int>): List<MonthRangeDto> {
        if (sortedMonths.isEmpty()) return emptyList()
        if (sortedMonths.size == 12) return listOf(MonthRangeDto(1, 12))

        val runs = mutableListOf<Pair<Int, Int>>()
        var start = sortedMonths.first()
        var prev = start
        for (index in 1 until sortedMonths.size) {
            val current = sortedMonths[index]
            if (current == prev + 1) {
                prev = current
            } else {
                runs += start to prev
                start = current
                prev = current
            }
        }
        runs += start to prev

        if (runs.size > 1 && runs.first().first == 1 && runs.last().second == 12) {
            val merged = runs.last().first to runs.first().second
            val middle = runs.subList(1, runs.size - 1)
            return (listOf(merged) + middle).map { (s, e) -> MonthRangeDto(s, e) }
        }
        return runs.map { (s, e) -> MonthRangeDto(s, e) }
    }
}
