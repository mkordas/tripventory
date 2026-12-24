package io.tripventory.shared.countryprofile

import kotlin.math.round

enum class ItineraryStyle {
    EXPRESS,
    ESSENTIAL,
    DEEP_DIVE,
}

data class ItineraryDayPlan(
    val dayNumber: Int,
    val baseRegion: String?,
    val highlightIds: List<String>,
    val highlightTitles: List<String>,
    val estimatedVisitMinutes: Int,
    val qualityScore: Double,
    val logisticsVerified: Boolean,
)

data class DurationCurvePoint(
    val days: Int,
    val attainableHighlights: Int,
    val avgQuality: Double,
    val marginalGain: Double,
)

data class CountryItineraryResult(
    val style: ItineraryStyle,
    val days: Int,
    val plan: List<ItineraryDayPlan>,
    val curve: List<DurationCurvePoint>,
    val sweetSpotDays: Int,
    val logisticsHonestLabel: Boolean,
    val isRegionalInspiration: Boolean,
)

/**
 * Bounded deterministic route planner and time-to-experiences curve builder.
 * Never fabricates road times from straight-line distance: marks plans without verified
 * operator edges explicitly as regional inspiration plans.
 */
object CountryRoutePlanner {
    private const val DAILY_BUDGET_MINUTES = 480
    private val HORIZONS = listOf(1, 3, 5, 7, 14)

    fun build(
        highlights: List<CountryHighlightDto>,
        days: Int,
        style: ItineraryStyle,
        maxPerDay: Int = when (style) {
            ItineraryStyle.EXPRESS -> 4
            ItineraryStyle.ESSENTIAL -> 3
            ItineraryStyle.DEEP_DIVE -> 2
        },
        includeOnlyUnvisited: Boolean = false,
    ): CountryItineraryResult {
        val safeDays = days.coerceIn(1, 30)
        val pool = highlights
            .filter { !includeOnlyUnvisited || !it.visited }
            .sortedWith(
                compareByDescending<CountryHighlightDto> { it.rating ?: -1.0 }
                    .thenBy { it.regionName ?: "~" }
                    .thenBy { it.id }
            )

        if (pool.isEmpty()) {
            return CountryItineraryResult(
                style = style,
                days = safeDays,
                plan = emptyList(),
                curve = HORIZONS.map { DurationCurvePoint(it, 0, 0.0, 0.0) },
                sweetSpotDays = 1,
                logisticsHonestLabel = true,
                isRegionalInspiration = true,
            )
        }

        val scheduledDays = scheduleDays(pool, safeDays, maxPerDay)
        val curve = buildCurve(pool, maxPerDay)
        val sweetSpot = chooseSweetSpot(curve)

        return CountryItineraryResult(
            style = style,
            days = safeDays,
            plan = scheduledDays,
            curve = curve,
            sweetSpotDays = sweetSpot,
            logisticsHonestLabel = true,
            isRegionalInspiration = true,
        )
    }

    private fun scheduleDays(
        pool: List<CountryHighlightDto>,
        days: Int,
        maxPerDay: Int,
    ): List<ItineraryDayPlan> {
        val used = mutableSetOf<String>()
        val result = mutableListOf<ItineraryDayPlan>()
        for (day in 1..days) {
            val remaining = pool.filter { it.id !in used }
            if (remaining.isEmpty()) break
            val anchor = remaining.first()
            val dayItems = mutableListOf(anchor)
            used += anchor.id
            var minutes = (anchor.durationMinutes ?: 120).coerceIn(30, DAILY_BUDGET_MINUTES)

            // Full-day anchors (e.g. >= 360 min) occupy the whole day without rushing.
            if (minutes < 360) {
                val sameRegion = remaining.drop(1).filter {
                    anchor.regionName != null && it.regionName == anchor.regionName
                }
                val fallback = remaining.drop(1).filter { it !in sameRegion }
                for (cand in sameRegion + fallback) {
                    if (dayItems.size >= maxPerDay) break
                    val dur = (cand.durationMinutes ?: 90).coerceIn(30, DAILY_BUDGET_MINUTES)
                    if (minutes + dur + 30 > DAILY_BUDGET_MINUTES) continue
                    dayItems += cand
                    used += cand.id
                    minutes += dur + 30
                }
            }

            val avgQuality = dayItems.mapNotNull { it.rating }.let { list ->
                if (list.isEmpty()) 0.0 else list.average()
            }
            result += ItineraryDayPlan(
                dayNumber = day,
                baseRegion = anchor.regionName,
                highlightIds = dayItems.map { it.id },
                highlightTitles = dayItems.map { it.title },
                estimatedVisitMinutes = minutes,
                qualityScore = round(avgQuality * 100.0) / 100.0,
                logisticsVerified = false,
            )
        }
        return result
    }

    private fun buildCurve(pool: List<CountryHighlightDto>, maxPerDay: Int): List<DurationCurvePoint> {
        var prevScoreSum = 0.0
        return HORIZONS.map { h ->
            val plan = scheduleDays(pool, h, maxPerDay)
            val ids = plan.flatMap { it.highlightIds }.toSet()
            val selected = pool.filter { it.id in ids }
            val sum = selected.sumOf { (it.rating ?: 7.5).coerceAtLeast(0.0) }
            val avg = selected.mapNotNull { it.rating }.let { if (it.isEmpty()) 0.0 else it.average() }
            val gain = (sum - prevScoreSum).coerceAtLeast(0.0)
            prevScoreSum = sum
            DurationCurvePoint(
                days = h,
                attainableHighlights = selected.size,
                avgQuality = round(avg * 100.0) / 100.0,
                marginalGain = round(gain * 10.0) / 10.0,
            )
        }
    }

    private fun chooseSweetSpot(curve: List<DurationCurvePoint>): Int {
        if (curve.size <= 1) return 1
        var best = curve.first().days
        for (i in 1 until curve.size) {
            val prev = curve[i - 1]
            val cur = curve[i]
            val extraDays = (cur.days - prev.days).coerceAtLeast(1)
            val gainPerDay = cur.marginalGain / extraDays.toDouble()
            if (gainPerDay >= 6.0 && cur.attainableHighlights > prev.attainableHighlights) {
                best = cur.days
            }
        }
        return best
    }
}
