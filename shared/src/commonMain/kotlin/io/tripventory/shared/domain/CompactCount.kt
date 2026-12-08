package io.tripventory.shared.domain

import kotlin.math.roundToLong

/** Splits a large count into a short figure and its suffix, so 2_700 reads "2.7" + "k" 1_240_000 reads "1.2" + "M" and 1_410_000_000 reads "1.4" + "B". */
object CompactCount {
    data class Scaled(val value: Double, val suffix: String)

    fun scale(count: Long): Scaled {
        val n = count.coerceAtLeast(0)
        if (n < 1_000) return Scaled(n.toDouble(), "")
        val thousands = (n / 100.0).roundToLong() / 10.0
        if (thousands < 1_000.0) return Scaled(thousands, "k")
        val millions = (n / 100_000.0).roundToLong() / 10.0
        return if (millions < 1_000.0) Scaled(millions, "M") else Scaled((n / 100_000_000.0).roundToLong() / 10.0, "B")
    }
}
