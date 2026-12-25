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

    // Integer operations first. Half steps are useful for small multipliers such as EUR → PLN.
    private val BASE_FACTORS = doubleArrayOf(
        1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0, 4.5, 5.0, 5.5, 6.0, 6.5, 7.0, 7.5, 8.0, 8.5, 9.0, 9.5,
        11.0, 12.0, 13.0, 14.0, 15.0, 16.0, 17.0, 18.0, 19.0, 22.0, 24.0, 26.0, 28.0, 32.0, 34.0, 36.0, 38.0,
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
        val anchors = if (best.op == FxShortcutOp.NONE) emptyList() else buildAnchors(home, rateHomePerLocal)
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
        val scaled = result * scale
        // The localized formatter uses a scaled Long. Avoid displaying a saturated
        // (or infinite) estimate for pasted amounts outside that representation.
        if (!scaled.isFinite() || scaled >= Long.MAX_VALUE.toDouble()) return null
        return round(scaled) / scale
    }

    /**
     * Accept plain amounts and correctly grouped decimal forms, including pasted prices.
     * With only one punctuation separator, resolve a three-digit tail using the UI locale.
     * Without a locale, ambiguous single separators are rejected rather than guessing 1,000×.
     */
    fun parseLocalizedAmount(raw: String, decimalSeparator: Char? = null): Double? {
        require(decimalSeparator == null || decimalSeparator == '.' || decimalSeparator == ',')
        val text = raw.trim().replace('\u00A0', ' ').replace('\u202F', ' ')
        if (text.isEmpty() || text.any { it !in '0'..'9' && it != ' ' && it != '.' && it != ',' }) return null

        fun integerPart(value: String): String? {
            if (value.isNotEmpty() && value.all { it in '0'..'9' }) return value
            val separators = value.filter { it !in '0'..'9' }.toSet()
            if (separators.size != 1) return null
            val groups = value.split(separators.single())
            if (groups.first().length !in 1..3 || groups.first().startsWith('0') || groups.any { it.isEmpty() || it.any { digit -> digit !in '0'..'9' } }) return null
            if (groups.drop(1).any { it.length != 3 }) return null
            return groups.joinToString("")
        }

        val punctuation = text.filter { it == '.' || it == ',' }
        val decimal = when {
            punctuation.isEmpty() -> null
            punctuation.toSet().size == 2 -> punctuation.last()
            punctuation.length > 1 -> punctuation.first().takeIf { it == decimalSeparator }
            else -> {
                val separator = punctuation.single()
                val integer = text.substringBefore(separator)
                val fraction = text.substringAfter(separator)
                val couldBeGrouping = integer.length in 1..3 && integer.all { it in '0'..'9' } &&
                    fraction.length == 3 && fraction.all { it in '0'..'9' }
                when {
                    !couldBeGrouping -> separator
                    decimalSeparator == null -> return null
                    decimalSeparator == separator -> separator
                    else -> null
                }
            }
        }
        val normalized = if (decimal == null) {
            integerPart(text) ?: return null
        } else {
            if (text.count { it == decimal } != 1) return null
            val left = integerPart(text.substringBefore(decimal)) ?: return null
            val right = text.substringAfter(decimal)
            if (right.isEmpty() || right.any { it !in '0'..'9' }) return null
            "$left.$right"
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

        // Use only factors above one. Never ask someone to divide by 0.003 or multiply by 0.00025.
        val divide = r < 1.0
        val magnitude = if (divide) 1.0 / r else r
        val exponent = floor(log10(magnitude)).toInt()
        val candidates = mutableListOf<Candidate>()
        for (power in maxOf(0, exponent - 1)..minOf(12, exponent + 1)) {
            val scale = 10.0.pow(power)
            for (base in BASE_FACTORS) {
                val factor = base * scale
                if (factor <= 1.0 || (divide && factor != round(factor))) continue
                val approx = if (divide) 1.0 / factor else factor
                val error = abs(approx / r - 1.0)
                if (error > 0.05) continue
                val cost = when {
                    factor != round(factor) -> 4
                    base <= 5 && base == round(base) -> 0
                    base > 10 -> 2
                    base == round(base) || base == 2.5 -> 1
                    else -> 2
                }
                val amount = if (divide) niceExampleForDivide(factor) else niceExampleForMultiply(factor)
                candidates += Candidate(
                    if (divide) FxShortcutOp.DIVIDE else FxShortcutOp.MULTIPLY,
                    factor, (if (divide) "÷ " else "× ") + formatCompactFactor(factor),
                    amount, amount * approx, error, cost,
                )
            }
        }
        // Prefer a round factor in the same accuracy band. At 3–5% only use simple operations.
        val best = candidates.filter { it.error <= 0.03 || it.cost <= 1 }
            .minWithOrNull(compareBy<Candidate> { it.error > 0.03 }.thenBy { it.cost }.thenBy { it.error })
        if (best != null) return best

        // e.g. 10 local ≈ 13 home is easier than multiplying by 1.3. Never present an unsafe fallback.
        for (power in 0..14) {
            val local = 10.0.pow(power)
            val exact = local * r
            if (exact < 1.0 || !exact.isFinite() || exact > 1e15) continue
            val unit = 10.0.pow(maxOf(0, floor(log10(exact)).toInt() - 2))
            val rounded = round(exact / unit) * unit
            val error = abs(rounded / exact - 1.0)
            if (error <= 0.03) return Candidate(
                FxShortcutOp.ANCHOR, local, "${formatCompactFactor(local)} ≈ ${formatCompactFactor(rounded)}",
                local, rounded, error, 0,
            )
        }
        return Candidate(FxShortcutOp.NONE, 1.0, "", 1.0, r, 0.0, 0)
    }

    private fun niceExampleForMultiply(factor: Double): Double = when {
        factor >= 100.0 -> 1.0
        factor >= 10.0 -> 10.0
        factor >= 1.0 -> if (factor in 2.0..5.0) 20.0 else 10.0
        else -> 100.0
    }

    private fun niceExampleForDivide(divisor: Double): Double = when {
        divisor >= 1000.0 && (divisor * 25.0) % 100_000.0 == 0.0 -> divisor * 25.0
        divisor >= 100.0 -> divisor * 10.0
        divisor == 4.0 -> 80.0
        divisor == 3.0 -> 90.0
        divisor == 2.0 -> 100.0
        divisor == 5.0 -> 100.0
        else -> (divisor * 10.0).roundToLong().coerceAtLeast(10L).toDouble()
    }

    private fun buildAnchors(home: String, r: Double): List<Pair<Double, Double>> {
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
