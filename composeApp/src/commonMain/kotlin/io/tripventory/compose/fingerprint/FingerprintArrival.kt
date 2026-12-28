package io.tripventory.compose.fingerprint

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The piece before and after [newcomers] joined. Countries from an import can belong anywhere in the order, so older
 * rings may have to make room. Making one can take a while: it belongs off the frame.
 *
 * @param newcomers ascending layer indices of [layout].
 */
internal class FingerprintJoin(val layout: FingerprintLayout, val newcomers: IntArray) {
    val total: Int get() = layout.size
    /** Number of countries before. */
    val before: Int = total - newcomers.size
    private val outer = newcomers.isEmpty() || newcomers.first() == before

    /** Rings depend only on earlier ones, so new outer rings change nothing and need no second geometry. */
    val previous: FingerprintLayout =
        if (outer) layout else FingerprintLayout.of(layout.layers.filterIndexed { i, _ -> newcomers.binarySearchIn(i) < 0 }.map { it.outline })
    val previousPile by lazy { FingerprintPile(previous) }

    private val place = IntArray(total) { newcomers.binarySearchIn(it) }
    private val older = IntArray(total).also { var next = 0; for (i in it.indices) it[i] = if (place[i] >= 0) -1 else next++ }

    /** Position of a layer among the newcomers, or a negative number. */
    fun arriving(layer: Int): Int = place[layer]

    /** Index that a layer had before, or -1 for a newcomer. */
    fun earlier(layer: Int): Int = older[layer]

    /** The closest ring below that was there before, or -1. */
    fun below(layer: Int): Int { var i = layer - 1; while (i >= 0 && older[i] < 0) i--; return i }

    // Times in seconds. One country has time to be drawn; the more there are, the faster each follows the one before.
    private val stacked = START + 1.1f + 2.2f * (1 - exp(-(newcomers.size - 1) / 12f))
    private val sink = stacked + if (newcomers.size > 1) 0.5f else 0.35f
    /** The moment at which the last outline has become a ring. */
    val contact = sink + SINK
    val seconds = contact + 1.05f

    fun landing(j: Int): Float = START + (stacked - START) * ((j + 1f) / newcomers.size).pow(0.62f)

    /** 0 to 1 while an outline is drawn and falls onto the stack. */
    fun drop(j: Int, at: Float): Float {
        val end = landing(j)
        val gap = end - if (j > 0) landing(j - 1) else START
        val begin = max(START, end - (gap * 1.6f).coerceIn(0.32f, 1.1f))
        return ((at - begin) / (end - begin)).coerceIn(0f, 1f)
    }

    /** 0 on the stack, 1 as a ring. The inner ones go first. */
    fun settle(j: Int, at: Float): Float {
        val delay = if (newcomers.size > 1) 0.28f * j / (newcomers.size - 1) else 0f
        return phase(at, sink + delay, sink + delay + SINK - if (newcomers.size > 1) 0.28f else 0f)
    }

    /** The older piece steps back while the stack is in front of it. */
    fun hush(at: Float): Float = phase(at, 0f, 0.55f) * (1f - phase(at, sink + 0.1f, contact))

    /** 0 is the former piece, 1 the one with everybody in it. */
    fun room(at: Float): Float = phase(at, sink - 0.3f, contact - 0.1f)

    /** The stack draws together before it goes. */
    fun press(at: Float): Float = if (newcomers.size > 1) phase(at, stacked, sink + 0.15f) else 0f

    fun lean(at: Float): Float = phase(at, stacked - 0.15f, sink + 0.6f) * (1f - phase(at, contact + 0.1f, seconds))

    fun ripple(at: Float): Float = if (at < contact) -1f else min(1f, (at - contact) / (seconds - contact))

    /** Number of outlines on the stack. */
    fun landed(at: Float): Int { var n = 0; while (n < newcomers.size && landing(n) <= at + 1e-4f) n++; return n }

    /** The same without steps, for light that fades as the stack grows. */
    fun gathered(at: Float): Float { var sum = 0f; for (j in newcomers.indices) sum += drop(j, at); return sum }

    /** Share of the full size at which an outline lies on the stack: smaller inside, so that many stay readable. */
    fun size(j: Int): Float = if (newcomers.size < 2) 1f else mix(1f - 0.42f * min(1f, (newcomers.size - 1) / 5f), 1f, j / (newcomers.size - 1f))

    private companion object {
        const val START = 0.25f
        const val SINK = 1.15f
    }
}

/** Newcomers [at] seconds after the start: drawn one after another onto a stack that then sinks into the piece. */
internal data class FingerprintArrival(val join: FingerprintJoin, val at: Float) {
    val room: Float get() = join.room(at)
    val landed: Int get() = join.landed(at)

    companion object {
        fun pose(join: FingerprintJoin, seconds: Float, home: FingerprintPose): FingerprintPose {
            val at = seconds.coerceIn(0f, join.seconds)
            val away = join.lean(at)
            return home.copy(
                count = mix(join.before.toFloat(), join.total.toFloat(), join.room(at)).coerceAtLeast(min(1f, join.total.toFloat())),
                tilt = mix(home.tilt, if (home.tilt < 0.5f) 0.82f else 0.62f, away),
                yaw = home.yaw + 0.3f * away,
                focus = -1, focusAmount = 0f,
                arrival = FingerprintArrival(join, at),
            )
        }
    }
}

private fun IntArray.binarySearchIn(value: Int): Int {
    var low = 0
    var high = lastIndex
    while (low <= high) {
        val mid = (low + high) / 2
        if (this[mid] == value) return mid
        if (this[mid] < value) low = mid + 1 else high = mid - 1
    }
    return -1
}
