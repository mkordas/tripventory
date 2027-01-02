package io.tripventory.compose.fingerprint

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * [newcomers] joining a stack of [total] countries. The stack opens into a tower, a gap opens where each newcomer belongs,
 * the newcomer slides in, and everything folds together again. The more there are, the faster each follows the one before.
 *
 * @param newcomers ascending layer indices.
 */
internal class FingerprintJoin(val total: Int, val newcomers: IntArray) {
    /** Number of countries before. */
    val before: Int = total - newcomers.size
    private val place = IntArray(total) { -1 }.also { newcomers.forEachIndexed { j, layer -> it[layer] = j } }

    /** Position of a layer among the newcomers, or -1. */
    fun arriving(layer: Int): Int = place[layer]

    // Times in seconds.
    private val stream = 2.4f * (1 - exp(-(newcomers.size - 1) / 6f))
    /** From the first line of an outline until it lies in its place. */
    private val flight = 0.75f + 1.15f / sqrt(newcomers.size.toFloat())
    /** The moment at which the last outline has reached its place. */
    val contact = FIRST + stream
    val seconds = contact + CLOSING + RETURN

    fun landing(j: Int): Float = if (newcomers.size < 2) FIRST else FIRST + stream * (j / (newcomers.size - 1f)).pow(0.62f)

    /** 0 to 1 from the first line to the place in the stack. */
    fun travel(j: Int, at: Float): Float = ((at - landing(j)) / flight + 1f).coerceIn(0f, 1f)

    /** How far the later countries have moved on for a newcomer. It ends before the newcomer comes in. */
    fun room(j: Int, at: Float): Float = landing(j).let { phase(at, it - 0.62f * flight, it - 0.22f * flight) }

    /** A gap opens for a newcomer and closes behind it. */
    fun gap(j: Int, at: Float): Float = room(j, at) * (1f - landing(j).let { phase(at, it + 0.12f, it + 0.6f) })

    /** The tower: 0 folded, 1 open. It folds a little too far and springs back. */
    fun open(at: Float): Float {
        val folded = contact + CLOSING - 0.1f
        return phase(at, 0.1f, 1.15f) * (1f - phase(at, contact + 0.2f, folded)) -
            0.3f * sin(((at - folded + 0.08f) / 0.36f).coerceIn(0f, 1f) * PI.toFloat())
    }

    /** The camera goes to the side and comes back when the tower is folded. */
    fun lean(at: Float): Float = phase(at, 0f, 1.1f) * (1f - phase(at, contact + CLOSING - 0.15f, seconds))

    /** A slow swing around the tower, so that its depth can be seen. */
    fun swing(at: Float): Float = lean(at) * mix(-0.55f, 0.45f, phase(at, 0.2f, contact + CLOSING))

    /** The older countries step back while newcomers are on their way. */
    fun hush(at: Float): Float = phase(at, 0.1f, 0.8f) * (1f - phase(at, contact, contact + CLOSING))

    /** Newcomers stay brighter until the eye has found their places. */
    fun shine(at: Float): Float = 1f - phase(at, contact + CLOSING * 0.8f, seconds)

    /** A last light that runs through the folded stack; negative before it. */
    fun ripple(at: Float): Float = (at - contact - CLOSING * 0.75f).let { if (it < 0f) -1f else min(1f, it / (RETURN + CLOSING * 0.25f)) }

    /** Number of outlines that have landed. */
    fun landed(at: Float): Int { var n = 0; while (n < newcomers.size && landing(n) <= at + 1e-4f) n++; return n }

    /** Outlines on their way, for light that is shared by all of them. */
    fun flying(at: Float): Float { var sum = 0f; for (j in newcomers.indices) sum += min(1f, min(travel(j, at), 1f - travel(j, at)) * 6f); return sum }

    private companion object {
        const val FIRST = 2.3f
        const val CLOSING = 0.8f
        const val RETURN = 0.85f
    }
}

/** Newcomers [at] seconds after the start. */
internal data class FingerprintArrival(val join: FingerprintJoin, val at: Float) {
    val landed: Int get() = join.landed(at)

    companion object {
        /** Almost from the side: storeys far apart, outlines still outlines. */
        private const val LEAN = 1.24f

        fun pose(join: FingerprintJoin, seconds: Float, home: FingerprintPose): FingerprintPose {
            val at = seconds.coerceIn(0f, join.seconds)
            var count = join.before.toFloat()
            for (j in join.newcomers.indices) count += join.room(j, at)
            return home.copy(
                count = count,
                tilt = mix(home.tilt, LEAN, join.lean(at)),
                yaw = home.yaw + join.swing(at),
                focus = -1, focusAmount = 0f,
                arrival = FingerprintArrival(join, at),
            )
        }
    }
}

/** Where every layer of an opened stack is at one moment: its place in the order and its height. */
internal class FingerprintTower(arrival: FingerprintArrival, counted: Float) {
    private val join = arrival.join
    val open = join.open(arrival.at)
    val place = FloatArray(join.total)
    val height = FloatArray(join.total)

    init {
        val at = arrival.at
        val last = join.total - 1
        val full = HEIGHT * (1f - exp(-(counted - 1f) * 0.45f))
        var gaps = 0f
        for (j in join.newcomers.indices) gaps += join.gap(j, at)
        val gap = RIFT * full / max(1f, gaps)
        val storey = if (counted > 1f) (full - gap * gaps) / (counted - 1f) else 0f
        var y = 0f
        var order = 0f
        for (i in 0..last) {
            val j = join.arriving(i)
            val rift = if (j < 0) 0f else gap * join.gap(j, at)
            val above = when (i) { 0 -> 0f; last -> rift; else -> rift / 2 }
            y += above
            place[i] = order; height[i] = y
            val share = if (j < 0) 1f else join.room(j, at)
            order += share
            y += rift - above + storey * share
        }
        val middle = height[last] / 2
        for (i in 0..last) height[i] = mix(FingerprintLayout.height(place[i], counted), middle - height[i], open)
    }

    private companion object {
        const val HEIGHT = 1.8f
        /** Share of the tower that is given to the gaps. */
        const val RIFT = 0.42f
    }
}
