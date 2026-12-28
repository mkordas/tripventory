package io.tripventory.compose.fingerprint

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * [newcomers] joining a stack of [total] countries. Countries from an import can belong anywhere in the order, so each
 * one goes to its true place and the older ones make room.
 *
 * @param newcomers ascending layer indices.
 */
internal class FingerprintJoin(val total: Int, val newcomers: IntArray) {
    /** Number of countries before. */
    val before: Int = total - newcomers.size
    private val place = IntArray(total) { -1 }.also { newcomers.forEachIndexed { j, layer -> it[layer] = j } }
    private val older = IntArray(total).also { var next = 0; for (i in it.indices) it[i] = if (place[i] >= 0) -1 else next++ }

    /** Position of a layer among the newcomers, or -1. */
    fun arriving(layer: Int): Int = place[layer]

    /** Index that a layer had before, or -1 for a newcomer. */
    fun earlier(layer: Int): Int = older[layer]

    // Times in seconds. One country has time to be drawn; the more there are, the faster each follows the one before.
    private val stacked = START + 1.1f + 1.8f * (1 - exp(-(newcomers.size - 1) / 12f))
    private val sink = stacked + 0.4f
    private val spread = if (newcomers.size > 1) 0.5f else 0f
    /** The moment at which the last outline has reached its place. */
    val contact = sink + SINK + spread
    val seconds = contact + STAY + RETURN

    fun landing(j: Int): Float = START + (stacked - START) * ((j + 1f) / newcomers.size).pow(0.62f)

    /** 0 to 1 while an outline is drawn and falls onto the stack of newcomers. */
    fun drop(j: Int, at: Float): Float {
        val end = landing(j)
        val gap = end - if (j > 0) landing(j - 1) else START
        val begin = max(START, end - (gap * 1.6f).coerceIn(0.32f, 1.1f))
        return ((at - begin) / (end - begin)).coerceIn(0f, 1f)
    }

    /** 0 among the newcomers, 1 in its place. The first countries go first. */
    fun settle(j: Int, at: Float): Float {
        val delay = if (newcomers.size > 1) spread * j / (newcomers.size - 1) else 0f
        return phase(at, sink + delay, sink + delay + SINK)
    }

    /** The older countries step back while the newcomers are in front of them. */
    fun hush(at: Float): Float = phase(at, 0f, 0.55f) * (1f - phase(at, contact, contact + STAY + 0.4f))

    /** 0 is the former piece, 1 the one with a free place for everybody. The places open before anyone moves in. */
    fun room(at: Float): Float = phase(at, sink - 0.35f, sink + 0.6f)

    /** The newcomers draw together before they go. */
    fun press(at: Float): Float = if (newcomers.size > 1) phase(at, stacked, sink + 0.15f) else 0f

    /** The camera sinks to the side, where the places can be seen, and comes back. */
    fun lean(at: Float): Float = phase(at, stacked - 0.2f, sink + 0.5f) * (1f - phase(at, contact + STAY, seconds))

    /** Newcomers stay brighter until the eye has found their places. */
    fun shine(at: Float): Float = 1f - phase(at, contact + 0.2f, seconds)

    fun ripple(at: Float): Float = if (at < contact) -1f else min(1f, (at - contact) / (seconds - contact))

    /** Number of outlines that have landed. */
    fun landed(at: Float): Int { var n = 0; while (n < newcomers.size && landing(n) <= at + 1e-4f) n++; return n }

    /** The same without steps, for light that fades as more arrive. */
    fun gathered(at: Float): Float { var sum = 0f; for (j in newcomers.indices) sum += drop(j, at); return sum }

    /** Share of the full size at which an outline waits: smaller inside, so that many stay readable. */
    fun size(j: Int): Float = if (newcomers.size < 2) 1f else mix(1f - 0.42f * min(1f, (newcomers.size - 1) / 5f), 1f, j / (newcomers.size - 1f))

    private companion object {
        const val START = 0.25f
        const val SINK = 1.1f
        const val STAY = 0.25f
        const val RETURN = 0.9f
    }
}

/** Newcomers [at] seconds after the start: drawn one after another in front of the stack, then laid into their places. */
internal data class FingerprintArrival(val join: FingerprintJoin, val at: Float) {
    val room: Float get() = join.room(at)
    val landed: Int get() = join.landed(at)

    companion object {
        /** Low enough to look between the storeys. */
        private const val LEAN = 1.12f

        fun pose(join: FingerprintJoin, seconds: Float, home: FingerprintPose): FingerprintPose {
            val at = seconds.coerceIn(0f, join.seconds)
            val away = join.lean(at)
            return home.copy(
                count = mix(join.before.toFloat(), join.total.toFloat(), join.room(at)),
                tilt = mix(home.tilt, LEAN, away),
                yaw = home.yaw + 0.35f * away,
                focus = -1, focusAmount = 0f,
                arrival = FingerprintArrival(join, at),
            )
        }
    }
}
