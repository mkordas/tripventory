package io.tripventory.shared.domain

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Plain-English rounded counts for explanations a person reads ("42.3 million", "850 thousand", "950").
 * Pure and locale-neutral on purpose: the `because` text it feeds is English prose.
 */
object HumanCount {
    fun of(value: Long): String {
        val n = abs(value)
        val text = when {
            n >= 1_000_000_000L -> scaled(n, 1_000_000_000.0, "billion")
            n >= 1_000_000L -> scaled(n, 1_000_000.0, "million")
            n >= 10_000L -> "${(n / 1000.0).roundToLong()} thousand"
            n >= 1_000L -> scaled(n, 1000.0, "thousand")
            else -> n.toString()
        }
        return if (value < 0) "-$text" else text
    }

    /** One decimal place, dropped when it is zero; a round-up to the next unit ("1000 thousand") is avoided by the callers' thresholds. */
    private fun scaled(n: Long, unit: Double, name: String): String {
        val tenths = (n / unit * 10).roundToLong()
        val whole = tenths / 10
        val fraction = tenths % 10
        return if (fraction == 0L) "$whole $name" else "$whole.$fraction $name"
    }
}
