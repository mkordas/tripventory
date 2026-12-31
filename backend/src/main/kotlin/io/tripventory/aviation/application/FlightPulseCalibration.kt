package io.tripventory.aviation.application

import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow

/** Public, licensed operational history only. No user/segment identifiers or bookings. */
internal data class PulseSample(
    val occurrence: String,
    val licensed: Boolean,
    val scheduled: Instant,
    val issued: Instant,
    val available: Instant,
    val actual: Instant,
    val forecastMinutes: Int?,
    val providerMinutes: Int?,
)

internal data class PulseScore(
    val count: Int, val coverage: Double, val mae: Double, val p90: Double,
    val scheduleMae: Double, val providerCount: Int, val providerMae: Double?,
    val brier: Double, val calibrationError: Double, val intervalCoverage: Double,
)

internal data class PulseCalibration(
    val horizon: Int, val report: PulseScore?, val enabled: Boolean,
    val probabilities: List<Int>? = null, val residualBounds: IntRange? = null,
)

/**
 * Chronological holdout. Each physical occurrence contributes one pre-cutoff observation.
 * Fit a residual distribution on settled flights only. Score the frozen distribution on later
 * flights. Missing or degraded evidence always produces disabled output, including on reruns.
 */
internal object FlightPulseCalibration {
    val horizons = listOf(1440, 360, 120, 30)
    private fun bucket(minutes: Double) = when {
        minutes <= 5 -> 0
        minutes <= 30 -> 1
        else -> 2
    }
    private fun PulseSample.delay() = Duration.between(scheduled, actual).toMillis() / 60_000.0
    private fun PulseSample.residual() = delay() - requireNotNull(forecastMinutes)
    private fun List<Double>.quantile(p: Double) = sorted()[(ceil(size * p).toInt() - 1).coerceAtLeast(0)]

    fun evaluate(
        samples: List<PulseSample>, split: Instant, asOf: Instant, horizon: Int, forecastMinutes: Int,
    ): PulseCalibration {
        require(horizon in horizons && split < asOf)
        val eligible = samples.asSequence().filter {
            it.licensed && it.occurrence.isNotBlank() && it.available in it.actual..asOf
        }.groupBy { it.occurrence }.values.filter { rows ->
            rows.all { it.scheduled == rows.first().scheduled && it.actual == rows.first().actual }
        }
        fun cutoff(row: PulseSample) = row.scheduled.minusSeconds(horizon * 60L)
        fun select(rows: List<PulseSample>): PulseSample? {
            val candidates = rows.filter { it.issued < it.actual && it.issued <= cutoff(it) }
            val latest = candidates.maxOfOrNull { it.issued } ?: return null
            return candidates.filter { it.issued == latest }.distinct().singleOrNull()
        }
        val errors = eligible.mapNotNull(::select)
            .filter { it.available < split && it.forecastMinutes != null }.map { it.residual() }
        val test = eligible.filter { cutoff(it.first()) >= split }
        val covered = test.mapNotNull(::select).filter { it.issued >= split && it.forecastMinutes != null }
        if (errors.isEmpty() || covered.isEmpty()) return PulseCalibration(horizon, null, false)
        val low = errors.quantile(.1)
        val high = errors.quantile(.9)
        val distribution = errors.sorted()
        fun cdf(x: Double): Int {
            var a = 0
            var b = distribution.size
            while (a < b) {
                val mid = (a + b) ushr 1
                if (distribution[mid] <= x) a = mid + 1 else b = mid
            }
            return a
        }
        fun probabilities(prediction: Int): List<Double> {
            val first = cdf(5.0 - prediction)
            val second = cdf(30.0 - prediction)
            return listOf(first, second - first, errors.size - second).map { it.toDouble() / errors.size }
        }
        val bins = Array(3) { Array(10) { mutableListOf<Double>() } }
        val brier = covered.map { row ->
            probabilities(requireNotNull(row.forecastMinutes)).mapIndexed { index, p ->
                val error = p - if (bucket(row.delay()) == index) 1.0 else 0.0
                bins[index][(p * 10).toInt().coerceAtMost(9)].add(error)
                error.pow(2)
            }.sum()
        }.average()
        val calibration = bins.sumOf { group -> group.sumOf { abs(it.sum()) } } / (3 * covered.size)
        val absolute = covered.map { abs(it.residual()) }
        val provider = covered.filter { it.providerMinutes != null }
        val score = PulseScore(
            covered.size, covered.size.toDouble() / test.size, absolute.average(), absolute.quantile(.9),
            covered.map { abs(it.delay()) }.average(), provider.size,
            provider.takeIf { it.isNotEmpty() }?.map { abs(it.delay() - requireNotNull(it.providerMinutes)) }?.average(),
            brier, calibration, covered.count { it.residual() in low..high }.toDouble() / covered.size,
        )
        val enabled = errors.size >= 500 && score.count >= 200 && score.coverage >= .8 &&
            score.mae < score.scheduleMae && score.providerCount >= 100 &&
            provider.map { abs(it.residual()) }.average() <= requireNotNull(score.providerMae) &&
            score.calibrationError <= .05 && score.intervalCoverage in 0.75..0.85 && score.brier <= .45
        if (!enabled) return PulseCalibration(horizon, score, false)
        val raw = probabilities(forecastMinutes).map { it * 100 }
        val rounded = raw.map { it.toInt() }.toMutableList()
        raw.indices.sortedByDescending { raw[it] - rounded[it] }.take(100 - rounded.sum()).forEach { rounded[it]++ }
        return PulseCalibration(horizon, score, true, rounded, kotlin.math.floor(low).toInt()..ceil(high).toInt())
    }
}
