package io.tripventory.shared.domain.briefing

import io.tripventory.shared.api.BaggageCheckAggregateDto
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class TriStateCheck { YES, NO, UNKNOWN }

data class RawBaggageReport(
    val userId: String,
    val departureKey: String,
    val localDate: String,
    val dimension: TriStateCheck,
    val weight: TriStateCheck,
    val isCancelled: Boolean = false,
)

enum class WifiUsabilityRating { GOOD, LIMITED, POOR, INSUFFICIENT_DATA }

data class WifiScenarioEvaluation(
    val web: WifiUsabilityRating,
    val streamingHd: WifiUsabilityRating,
    val streaming4k: WifiUsabilityRating,
    val videoCallsIdle: WifiUsabilityRating,
    val videoCallsUnderLoad: WifiUsabilityRating,
    val gamingIdle: WifiUsabilityRating,
    val gamingUnderLoad: WifiUsabilityRating,
    val uploadMedia: WifiUsabilityRating,
    val loadLatencyWarning: Boolean,
    val packetLossMissing: Boolean,
    val estimatedUpload1GbMinutes: Double?,
)

object BaggageStatsCalculator {
    private const val Z_95 = 1.959963984540054
    private const val MIN_PUBLISHABLE_PERSONS = 5

    /** Computes Wilson 95% confidence interval [low, high] for proportion [successes] / [total]. */
    fun wilson95(successes: Int, total: Int): Pair<Double, Double> {
        if (total <= 0) return 0.0 to 0.0
        val p = successes.toDouble() / total.toDouble()
        val z2 = Z_95 * Z_95
        val denom = 1.0 + z2 / total
        val center = (p + z2 / (2.0 * total)) / denom
        val margin = (Z_95 * sqrt((p * (1.0 - p) + z2 / (4.0 * total)) / total)) / denom
        return max(0.0, center - margin) to min(1.0, center + margin)
    }

    /**
     * Aggregates reports deduplicated to one record per (userId, departureKey).
     * Enforces <5 unique-person privacy suppression and conservative "FREQUENT" thresholds.
     */
    fun aggregate(
        airportIata: String,
        operatingAirline: String,
        windowDays: Int,
        reports: List<RawBaggageReport>,
        updatedAt: String? = null,
    ): BaggageCheckAggregateDto {
        // Dedup: latest entry per (userId, departureKey), excluding cancelled flights.
        val dedup = linkedMapOf<Pair<String, String>, RawBaggageReport>()
        for (r in reports) {
            if (!r.isCancelled) {
                dedup[r.userId to r.departureKey] = r
            }
        }
        val valid = dedup.values.toList()
        val uniquePersons = valid.map { it.userId }.distinct().size
        val uniqueDepartures = valid.map { it.departureKey }.distinct().size
        val uniqueDays = valid.map { it.localDate }.distinct().size
        val publishable = uniquePersons >= MIN_PUBLISHABLE_PERSONS

        if (!publishable) {
            return BaggageCheckAggregateDto(
                airportIata = airportIata,
                operatingAirline = operatingAirline,
                windowDays = windowDays,
                uniquePersons = uniquePersons,
                uniqueDepartures = uniqueDepartures,
                uniqueDays = uniqueDays,
                publishable = false,
                dimensionLabel = "INSUFFICIENT_DATA",
                weightLabel = "INSUFFICIENT_DATA",
                updatedAt = updatedAt,
            )
        }

        val dimYes = valid.count { it.dimension == TriStateCheck.YES }
        val dimNo = valid.count { it.dimension == TriStateCheck.NO }
        val dimUnk = valid.count { it.dimension == TriStateCheck.UNKNOWN }
        val dimDenom = dimYes + dimNo
        val dimRate = if (dimDenom > 0) dimYes.toDouble() / dimDenom else null
        val dimCi = if (dimDenom > 0) wilson95(dimYes, dimDenom) else (0.0 to 0.0)

        val wYes = valid.count { it.weight == TriStateCheck.YES }
        val wNo = valid.count { it.weight == TriStateCheck.NO }
        val wUnk = valid.count { it.weight == TriStateCheck.UNKNOWN }
        val wDenom = wYes + wNo
        val wRate = if (wDenom > 0) wYes.toDouble() / wDenom else null
        val wCi = if (wDenom > 0) wilson95(wYes, wDenom) else (0.0 to 0.0)

        val maxDepShare = if (valid.isEmpty()) 0.0 else {
            valid.groupingBy { it.departureKey }.eachCount().values.max().toDouble() / valid.size.toDouble()
        }

        fun classify(yes: Int, denom: Int, ciLow: Double, rate: Double?): String = when {
            rate == null -> "UNKNOWN"
            denom >= 30 && uniquePersons >= 20 && uniqueDepartures >= 10 && uniqueDays >= 5 &&
                rate >= 0.50 && ciLow >= 0.30 && maxDepShare <= 0.25 -> "FREQUENT"
            yes > 0 -> "REPORTED"
            else -> "UNKNOWN"
        }

        val complete = valid.filter { it.dimension != TriStateCheck.UNKNOWN && it.weight != TriStateCheck.UNKNOWN }
        return BaggageCheckAggregateDto(
            airportIata = airportIata,
            operatingAirline = operatingAirline,
            windowDays = windowDays,
            uniquePersons = uniquePersons,
            uniqueDepartures = uniqueDepartures,
            uniqueDays = uniqueDays,
            publishable = true,
            dimensionYes = dimYes,
            dimensionNo = dimNo,
            dimensionUnknown = dimUnk,
            dimensionRate = dimRate,
            dimensionWilsonLow = dimCi.first.takeIf { dimDenom > 0 },
            dimensionWilsonHigh = dimCi.second.takeIf { dimDenom > 0 },
            dimensionLabel = classify(dimYes, dimDenom, dimCi.first, dimRate),
            weightYes = wYes,
            weightNo = wNo,
            weightUnknown = wUnk,
            weightRate = wRate,
            weightWilsonLow = wCi.first.takeIf { wDenom > 0 },
            weightWilsonHigh = wCi.second.takeIf { wDenom > 0 },
            weightLabel = classify(wYes, wDenom, wCi.first, wRate),
            matrixBoth = complete.count { it.dimension == TriStateCheck.YES && it.weight == TriStateCheck.YES },
            matrixDimensionOnly = complete.count { it.dimension == TriStateCheck.YES && it.weight == TriStateCheck.NO },
            matrixWeightOnly = complete.count { it.dimension == TriStateCheck.NO && it.weight == TriStateCheck.YES },
            matrixNeither = complete.count { it.dimension == TriStateCheck.NO && it.weight == TriStateCheck.NO },
            updatedAt = updatedAt,
        )
    }
}

object WifiUsabilityEvaluator {
    private fun throughputRating(value: Double?, goodThreshold: Double): WifiUsabilityRating = when {
        value == null -> WifiUsabilityRating.INSUFFICIENT_DATA
        value >= goodThreshold -> WifiUsabilityRating.GOOD
        value >= goodThreshold / 2.0 -> WifiUsabilityRating.LIMITED
        else -> WifiUsabilityRating.POOR
    }

    private fun latencyRating(value: Double?, goodMax: Double): WifiUsabilityRating = when {
        value == null -> WifiUsabilityRating.INSUFFICIENT_DATA
        value <= goodMax -> WifiUsabilityRating.GOOD
        value <= goodMax * 2.0 -> WifiUsabilityRating.LIMITED
        else -> WifiUsabilityRating.POOR
    }

    private fun combine(vararg ratings: WifiUsabilityRating): WifiUsabilityRating {
        if (ratings.any { it == WifiUsabilityRating.POOR }) return WifiUsabilityRating.POOR
        if (ratings.any { it == WifiUsabilityRating.LIMITED }) return WifiUsabilityRating.LIMITED
        if (ratings.any { it == WifiUsabilityRating.INSUFFICIENT_DATA }) return WifiUsabilityRating.INSUFFICIENT_DATA
        return WifiUsabilityRating.GOOD
    }

    private fun applyPacketLoss(base: WifiUsabilityRating, lossPct: Double?): WifiUsabilityRating = when {
        lossPct == null -> base
        lossPct > 3.0 -> WifiUsabilityRating.POOR
        lossPct > 1.0 && base == WifiUsabilityRating.GOOD -> WifiUsabilityRating.LIMITED
        else -> base
    }

    private fun applyLoadedLatency(base: WifiUsabilityRating, maxLoadedMs: Double?): WifiUsabilityRating = when {
        maxLoadedMs == null -> base
        maxLoadedMs > 500.0 -> WifiUsabilityRating.POOR
        maxLoadedMs > 250.0 && base == WifiUsabilityRating.GOOD -> WifiUsabilityRating.LIMITED
        else -> base
    }

    fun evaluate(
        downloadMbps: Double?,
        uploadMbps: Double?,
        pingIdleMs: Double?,
        latencyDownMs: Double? = null,
        latencyUpMs: Double? = null,
        jitterMs: Double? = null,
        packetLossPct: Double? = null,
    ): WifiScenarioEvaluation {
        val web = throughputRating(downloadMbps, 3.0)
        val hd = throughputRating(downloadMbps, 8.0)
        val u4k = throughputRating(downloadMbps, 25.0)
        val uploadMedia = throughputRating(uploadMbps, 10.0)

        val callsIdle = applyPacketLoss(
            combine(
                throughputRating(downloadMbps, 5.0),
                throughputRating(uploadMbps, 3.0),
                latencyRating(pingIdleMs, 150.0),
                latencyRating(jitterMs, 30.0),
            ),
            packetLossPct,
        )
        val gamesIdle = applyPacketLoss(
            combine(
                throughputRating(downloadMbps, 5.0),
                throughputRating(uploadMbps, 2.0),
                latencyRating(pingIdleMs, 60.0),
                latencyRating(jitterMs, 20.0),
            ),
            packetLossPct,
        )
        val maxLoaded = listOfNotNull(latencyDownMs, latencyUpMs).maxOrNull()
        val loadWarning = maxLoaded != null && maxLoaded > 250.0
        val upload1GbMin = if (uploadMbps != null && uploadMbps > 0.0) (8000.0 / uploadMbps) / 60.0 else null

        return WifiScenarioEvaluation(
            web = web,
            streamingHd = hd,
            streaming4k = u4k,
            videoCallsIdle = callsIdle,
            videoCallsUnderLoad = applyLoadedLatency(callsIdle, maxLoaded),
            gamingIdle = gamesIdle,
            gamingUnderLoad = applyLoadedLatency(gamesIdle, maxLoaded),
            uploadMedia = uploadMedia,
            loadLatencyWarning = loadWarning,
            packetLossMissing = packetLossPct == null,
            estimatedUpload1GbMinutes = upload1GbMin,
        )
    }
}
