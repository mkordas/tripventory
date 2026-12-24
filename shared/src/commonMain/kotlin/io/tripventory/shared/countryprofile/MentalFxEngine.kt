package io.tripventory.shared.countryprofile

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToLong

enum class FxFreshness {
    SAME_CURRENCY,
    FRESH,
    DATED,
    EXPIRED_SUPPRESSED,
    UNAVAILABLE,
}

enum class FxShortcutOp {
    NONE,
    SAME_CURRENCY,
    ONE_TO_ONE,
    MULTIPLY,
    DIVIDE,
    ANCHOR,
}

data class MentalFxHint(
    val localCurrency: String,
    val homeCurrency: String,
    /** Exact HOME units per 1 LOCAL unit. Null when unavailable. */
    val rate: Double?,
    val inverseRate: Double?,
    val publicationDate: String?,
    val freshness: FxFreshness,
    val op: FxShortcutOp,
    /** Human-compact factor (e.g. 4 for "÷ 4", 3 for "× 3"). */
    val factor: Double? = null,
    val symbolLabel: String = "",
    val exampleLocal: Double? = null,
    val exampleHomeApprox: Double? = null,
    val exampleHomeExact: Double? = null,
    /** Relative shortcut error = abs(a/r - 1). */
    val relativeError: Double = 0.0,
    /** True when 0.70 <= r <= 1.30 (broad near-parity intuition cue, NEVER 1:1 unless error <= 5%). */
    val nearParityCue: Boolean = false,
    val nearParityPercentDiff: Int? = null,
    val exactMatchesApprox: Boolean = false,
    val isApproximate: Boolean = false,
    val provider: String? = null,
    val anchorCandidates: List<Pair<Double, Double>> = emptyList(),
)

/**
 * Pure-KMP mental FX conversion engine.
 * Contract: `r` is always HOME units per 1 LOCAL unit. Exact estimate = `localAmount * r`.
 * Never inverts the hint, never ships a 1:1 shortcut when relative error > 5% (e.g. 0.70 or 1.30),
 * and suppresses shortcuts when publication data is older than 7 days (168 hours).
 */
object MentalFxEngine {
    const val FRESH_HOURS = 72L
    const val SUPPRESS_HOURS = 168L // 7 days

    private val BASE_FACTORS = doubleArrayOf(
        1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0,
        12.0, 15.0, 20.0, 25.0, 30.0, 40.0, 50.0, 75.0, 100.0
    )

    private val ANCHOR_MANTISSAS = doubleArrayOf(1.0, 2.0, 5.0, 10.0)

    /** Computes a cross rate r = HOME per 1 LOCAL from same-date pivot quotes q(C) = units of C per pivot. */
    fun crossRate(
        pivotToLocal: Double?,
        pivotToHome: Double?,
        localDate: String?,
        homeDate: String?,
    ): Double? {
        if (pivotToLocal == null || pivotToHome == null) return null
        if (localDate != null && homeDate != null && localDate != homeDate) return null
        if (!pivotToLocal.isFinite() || !pivotToHome.isFinite()) return null
        if (pivotToLocal <= 0.0 || pivotToHome <= 0.0) return null
        val r = pivotToHome / pivotToLocal
        return r.takeIf { it.isFinite() && it > 0.0 }
    }

    fun evaluate(
        localCurrency: String,
        homeCurrency: String,
        rateHomePerLocal: Double?,
        publicationDate: String? = null,
        ageHours: Long? = null,
        provider: String? = null,
    ): MentalFxHint {
        val local = localCurrency.trim().uppercase()
        val home = homeCurrency.trim().uppercase()

        if (local == home && local.isNotEmpty()) {
            return MentalFxHint(
                localCurrency = local,
                homeCurrency = home,
                rate = 1.0,
                inverseRate = 1.0,
                publicationDate = publicationDate,
                freshness = FxFreshness.SAME_CURRENCY,
                op = FxShortcutOp.SAME_CURRENCY,
                symbolLabel = "1:1",
                provider = null,
            )
        }

        if (rateHomePerLocal == null || !rateHomePerLocal.isFinite() || rateHomePerLocal <= 0.0) {
            return MentalFxHint(
                localCurrency = local,
                homeCurrency = home,
                rate = null,
                inverseRate = null,
                publicationDate = publicationDate,
                freshness = FxFreshness.UNAVAILABLE,
                op = FxShortcutOp.NONE,
                provider = provider,
            )
        }

        val freshness = when {
            ageHours == null -> FxFreshness.FRESH
            ageHours > SUPPRESS_HOURS -> FxFreshness.EXPIRED_SUPPRESSED
            ageHours > FRESH_HOURS -> FxFreshness.DATED
            else -> FxFreshness.FRESH
        }

        val inverse = 1.0 / rateHomePerLocal
        val nearParity = rateHomePerLocal in 0.70..1.30
        val pctDiff = if (nearParity) round((rateHomePerLocal - 1.0) * 100.0).toInt() else null

        if (freshness == FxFreshness.EXPIRED_SUPPRESSED) {
            return MentalFxHint(
                localCurrency = local,
                homeCurrency = home,
                rate = rateHomePerLocal,
                inverseRate = inverse,
                publicationDate = publicationDate,
                freshness = freshness,
                op = FxShortcutOp.NONE,
                nearParityCue = nearParity,
                nearParityPercentDiff = pctDiff,
                provider = provider,
            )
        }

        val best = chooseBestShortcut(rateHomePerLocal)
        val anchors = buildAnchors(local, home, rateHomePerLocal)
        val exLocal = best.exampleLocal
        val exExact = exLocal * rateHomePerLocal
        val exApprox = when (best.op) {
            FxShortcutOp.ONE_TO_ONE -> exLocal
            FxShortcutOp.MULTIPLY -> exLocal * best.factor
            FxShortcutOp.DIVIDE -> exLocal / best.factor
            FxShortcutOp.ANCHOR -> best.anchorHome
            else -> exExact
        }

        return MentalFxHint(
            localCurrency = local,
            homeCurrency = home,
            rate = rateHomePerLocal,
            inverseRate = inverse,
            publicationDate = publicationDate,
            freshness = freshness,
            op = best.op,
            factor = best.factor,
            symbolLabel = best.symbolLabel,
            exampleLocal = exLocal,
            exampleHomeApprox = exApprox,
            exampleHomeExact = exExact,
            relativeError = best.error,
            nearParityCue = nearParity,
            nearParityPercentDiff = pctDiff,
            exactMatchesApprox = abs(exApprox - exExact) < 0.005,
            isApproximate = best.error > 0.0005,
            provider = provider,
            anchorCandidates = anchors,
        )
    }

    /** Exact conversion using scaled integer rounding for display decimals. */
    fun convert(amount: Double, rate: Double, targetCurrency: String): Double? {
        if (!amount.isFinite() || !rate.isFinite() || rate <= 0.0 || amount < 0.0) return null
        val result = amount * rate
        if (!result.isFinite()) return null
        val decimals = SupportedFiatCurrencies.decimalsOf(targetCurrency)
        val scale = 10.0.pow(decimals)
        return round(result * scale) / scale
    }

    /** Parses user-entered amount tolerating spaces, narrow spaces, and locale `,`/`.` separators. */
    fun parseLocalizedAmount(raw: String): Double? {
        val cleaned = raw.trim()
            .replace("\u00A0", "")
            .replace("\u202F", "")
            .replace(" ", "")
        if (cleaned.isEmpty()) return null
        val lastComma = cleaned.lastIndexOf(',')
        val lastDot = cleaned.lastIndexOf('.')
        val normalized = when {
            lastComma >= 0 && lastDot >= 0 -> {
                if (lastComma > lastDot) {
                    cleaned.replace(".", "").replace(',', '.')
                } else {
                    cleaned.replace(",", "")
                }
            }
            lastComma >= 0 -> {
                val afterComma = cleaned.length - lastComma - 1
                if (cleaned.count { it == ',' } > 1 || (afterComma == 3 && cleaned.substring(0, lastComma).length in 1..3)) {
                    cleaned.replace(",", "")
                } else {
                    cleaned.replace(',', '.')
                }
            }
            else -> cleaned
        }
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
    }

    private data class Candidate(
        val op: FxShortcutOp,
        val factor: Double,
        val symbolLabel: String,
        val exampleLocal: Double,
        val anchorHome: Double,
        val error: Double,
        val cost: Int,
    )

    private fun chooseBestShortcut(r: Double): Candidate {
        val err1to1 = abs(1.0 / r - 1.0)
        // Reserve 1:1 strictly for <= 5% actual error (0.70 has 42.9% error, 1.30 has 23.1% error).
        if (err1to1 <= 0.05) {
            return Candidate(
                op = FxShortcutOp.ONE_TO_ONE,
                factor = 1.0,
                symbolLabel = "≈ 1:1",
                exampleLocal = 100.0,
                anchorHome = 100.0,
                error = err1to1,
                cost = 0,
            )
        }

        val candidates = mutableListOf<Candidate>()
        val exp = floor(log10(r)).toInt()

        // Generate multiply candidates: a ~= r
        for (p in (exp - 1)..(exp + 1)) {
            val scale = 10.0.pow(p)
            for (b in BASE_FACTORS) {
                val a = b * scale
                if (a <= 0.0 || !a.isFinite()) continue
                val err = abs(a / r - 1.0)
                if (err <= 0.05) {
                    val cost = factorCost(b, p, isDivide = false)
                    val exLocal = niceExampleForMultiply(a)
                    val label = "× ${formatCompactFactor(a)}"
                    candidates += Candidate(FxShortcutOp.MULTIPLY, a, label, exLocal, exLocal * a, err, cost)
                }
            }
        }

        // Generate divide candidates: 1/d ~= r  <=>  d ~= 1/r
        val inv = 1.0 / r
        val invExp = floor(log10(inv)).toInt()
        for (p in (invExp - 1)..(invExp + 1)) {
            val scale = 10.0.pow(p)
            for (b in BASE_FACTORS) {
                val d = b * scale
                if (d <= 0.0 || !d.isFinite()) continue
                val a = 1.0 / d
                val err = abs(a / r - 1.0)
                if (err <= 0.05) {
                    val cost = factorCost(b, p, isDivide = true)
                    val exLocal = niceExampleForDivide(d)
                    val label = "÷ ${formatCompactFactor(d)}"
                    candidates += Candidate(FxShortcutOp.DIVIDE, d, label, exLocal, exLocal / d, err, cost)
                }
            }
        }

        // Prefer single natural op within 3% error.
        val tight = candidates.filter { it.error <= 0.03 }
        if (tight.isNotEmpty()) {
            return tight.minWith(compareBy<Candidate> { it.cost }.thenBy { it.error }.thenBy { it.factor })
        }

        // Allow up to 5% single op ONLY if it is genuinely simple (cost <= 30), else try anchor <= 3%.
        val simpleRelaxed = candidates.filter { it.error <= 0.05 && it.cost <= 30 }
        val anchor = findBestAnchor(r)
        if (simpleRelaxed.isNotEmpty()) {
            val bestSimple = simpleRelaxed.minWith(compareBy<Candidate> { it.cost }.thenBy { it.error }.thenBy { it.factor })
            if (anchor == null || bestSimple.cost <= 20) return bestSimple
        }
        if (anchor != null) return anchor

        return candidates.minWithOrNull(compareBy<Candidate> { it.cost }.thenBy { it.error }.thenBy { it.factor })
            ?: Candidate(
                op = FxShortcutOp.ANCHOR,
                factor = 10.0,
                symbolLabel = "10 → ${formatCompactFactor(round(10.0 * r))}",
                exampleLocal = 10.0,
                anchorHome = round(10.0 * r),
                error = abs(round(10.0 * r) / (10.0 * r) - 1.0),
                cost = 99,
            )
    }

    private fun findBestAnchor(r: Double): Candidate? {
        val bases = listOf(1.0, 10.0, 100.0, 1000.0, 10_000.0, 100_000.0)
        for (local in bases) {
            val exact = local * r
            if (exact < 1.0) continue
            val rounded = round(exact)
            if (rounded <= 0.0) continue
            val err = abs(rounded / exact - 1.0)
            if (err <= 0.03) {
                return Candidate(
                    op = FxShortcutOp.ANCHOR,
                    factor = local,
                    symbolLabel = "${formatCompactFactor(local)} ≈ ${formatCompactFactor(rounded)}",
                    exampleLocal = local,
                    anchorHome = rounded,
                    error = err,
                    cost = 40,
                )
            }
        }
        return null
    }

    private fun factorCost(base: Double, power: Int, isDivide: Boolean): Int {
        val baseCost = when (base.toInt()) {
            2, 3, 4, 5, 10 -> 10
            6, 8, 20, 25, 50, 100 -> 20
            7, 9, 12, 15, 30, 40, 75 -> 30
            else -> 40
        }
        val powerPenalty = if (power == 0) 0 else abs(power) * 4
        val opPenalty = if (isDivide) 1 else 0
        // Slight preference for integers >= 2 over tiny decimals like 0.25 (use ÷ 4 instead of × 0.25)
        val tinyPenalty = if (power < 0) 25 else 0
        return baseCost + powerPenalty + opPenalty + tinyPenalty
    }

    private fun niceExampleForMultiply(factor: Double): Double = when {
        factor >= 100.0 -> 1.0
        factor >= 10.0 -> 10.0
        factor >= 1.0 -> if (factor in 2.0..5.0) 20.0 else 10.0
        else -> 100.0
    }

    private fun niceExampleForDivide(divisor: Double): Double = when {
        divisor >= 1000.0 -> divisor * 25.0
        divisor >= 100.0 -> divisor * 10.0
        divisor == 4.0 -> 80.0
        divisor == 3.0 -> 90.0
        divisor == 2.0 -> 100.0
        divisor == 5.0 -> 100.0
        else -> (divisor * 10.0).roundToLong().coerceAtLeast(10L).toDouble()
    }

    private fun buildAnchors(local: String, home: String, r: Double): List<Pair<Double, Double>> {
        val targetHome = if (SupportedFiatCurrencies.decimalsOf(home) == 0) 1000.0 else 50.0
        val roughLocal = (targetHome / r).coerceAtLeast(1.0)
        val exp = floor(log10(roughLocal)).toInt()
        val unit = 10.0.pow(exp)
        return ANCHOR_MANTISSAS.take(3).map { m ->
            val l = (m * unit).roundToLong().coerceAtLeast(1L).toDouble()
            val h = convert(l, r, home) ?: (l * r)
            l to h
        }
    }

    fun formatCompactFactor(value: Double): String {
        return if (abs(value - round(value)) < 0.0001) {
            formatGroupedInt(round(value).toLong())
        } else {
            val rounded = round(value * 100.0) / 100.0
            rounded.toString()
        }
    }

    fun formatGroupedInt(value: Long): String {
        val str = value.toString()
        val sb = StringBuilder()
        var count = 0
        for (i in str.length - 1 downTo 0) {
            if (count > 0 && count % 3 == 0 && str[i] != '-') sb.append(' ')
            sb.append(str[i])
            count++
        }
        return sb.reverse().toString()
    }
}
