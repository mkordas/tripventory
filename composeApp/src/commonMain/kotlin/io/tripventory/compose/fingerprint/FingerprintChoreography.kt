package io.tripventory.compose.fingerprint

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

private const val TURN = (2 * PI).toFloat()

/**
 * New countries join the piece. The true outline is drawn in front of it, the camera tilts, the outline sinks into its
 * ring, contact sends a light wave through the older rings, and the camera returns to where it was.
 */
internal object FingerprintCelebration {
    const val SECONDS = 4.6f
    /** The moment the outline touches the piece: haptics and the ripple belong here. */
    const val CONTACT = 3.0f

    fun pose(seconds: Float, first: Int, total: Int, home: FingerprintPose): FingerprintPose {
        val t = seconds.coerceIn(0f, SECONDS)
        val away = phase(t, 0.9f, 2.2f) * (1f - phase(t, 3.15f, SECONDS))
        val settle = phase(t, 1.9f, CONTACT)
        // The old piece fits the frame until the new ring needs the room.
        val count = mix(max(first, 1).toFloat(), total.toFloat(), settle)
        return home.copy(
            count = count,
            tilt = mix(home.tilt, if (home.tilt < 0.5f) 0.82f else 0.62f, away),
            yaw = home.yaw + 0.3f * away,
            zoom = home.zoom,
            focus = -1, focusAmount = 0f,
            arrival = FingerprintArrival(
                first = first,
                trace = phase(t, 0.15f, 1.5f),
                front = 1f - settle,
                glow = 0.9f * (1f - phase(t, 1.4f, 1.8f)),
                ripple = if (t < CONTACT) -1f else (t - CONTACT) / (SECONDS - CONTACT),
            ),
        )
    }
}

/** Where playback stands between the first and the newest country. */
internal class FingerprintClock(private val moments: FloatArray, val seconds: Float) {
    val size: Int get() = moments.size

    /** Revealed layers at [progress] from 0 to 1; the fraction belongs to the ring being drawn. */
    fun count(progress: Float): Float {
        if (moments.isEmpty()) return 0f
        val p = progress.coerceIn(0f, 1f)
        var done = 0
        while (done < moments.size && moments[done] <= p + 1e-6f) done++
        if (done == moments.size) return done.toFloat()
        val previous = if (done == 0) 0f else moments[done - 1]
        val start = max(previous, moments[done] - DRAW)
        return done + ((p - start) / max(1e-6f, moments[done] - start)).coerceIn(0f, 0.999f)
    }

    /** The moment at which the first [count] layers have just been completed. */
    fun progress(count: Int): Float = if (moments.isEmpty() || count <= 0) 0f else moments[min(count, moments.size) - 1]

    companion object {
        /** Longest share of the playback in which one ring is drawn. */
        private const val DRAW = 0.05f

        private fun length(size: Int): Float = (3f + size * 0.12f).coerceIn(4f, 18f)

        /** Every country takes the same time. */
        fun even(size: Int) = FingerprintClock(FloatArray(size) { (it + 1f) / size }, length(size))

        /**
         * Quiet years pass without a new ring and busy months come in a rush. [days] are the earliest recorded days in
         * order; undated countries stand at the start, before the calendar begins.
         */
        fun calendar(days: List<Int?>): FingerprintClock {
            val dated = days.filterNotNull()
            val first = dated.minOrNull() ?: return even(days.size)
            val span = (dated.max() - first).coerceAtLeast(1)
            val undated = days.count { it == null }
            val lead = 0.04f + min(0.16f, undated * 0.01f)
            // Same-day countries still follow each other instead of appearing as one.
            val step = min(0.012f, 0.5f / days.size)
            val raw = FloatArray(days.size)
            var seen = 0
            var previous = 0f
            days.forEachIndexed { i, day ->
                val wanted = if (day == null) lead * (++seen) / (undated + 1) else lead + (1 - lead) * (day - first) / span
                raw[i] = max(wanted, previous + step)
                previous = raw[i]
            }
            return FingerprintClock(FloatArray(raw.size) { raw[it] / previous }, length(days.size) * 1.25f)
        }
    }
}

/**
 * The vertical film. It starts on the first country, grows the piece while the camera sinks to its side, walks around it,
 * rises to the fingerprint, shows the title and dives through the rings back to the first country, which is also its
 * first frame: played in a loop it has no cut.
 */
internal class FingerprintReel(private val total: Int) {
    val seconds: Float = when { total <= 3 -> 10f; total < 12 -> 12f; else -> 15f }

    private val open = if (total <= 3) 1.2f else 1.7f
    private val built = seconds * (if (total <= 1) 0.3f else 0.47f)
    private val walked = seconds * 0.67f
    private val risen = seconds * 0.845f
    private val dive = seconds - 1.25f

    fun pose(at: Float): FingerprintPose {
        val t = at.mod(seconds)
        val growth = ((t - open) / (built - open).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
        // Few countries at first, one by one, then faster and faster, easing out at the last ones.
        val paced = growth * growth * (1.9f - 0.9f * growth)
        val grown = if (total <= 1) 1f else mix(1f, total.toFloat(), paced)
        val count = if (t > dive) mix(total.toFloat(), 1f, phase(t, dive, seconds)) else grown
        val down = phase(t, open * 0.8f, built + 0.4f)
        val up = phase(t, walked - 0.3f, risen)
        val side = down * (1f - up)
        // One full turn, so the last heading is the first one.
        val yaw = TURN * ease(((t - open) / (risen - open)).coerceIn(0f, 1f))
        return FingerprintPose(
            count = count.coerceIn(min(1f, total.toFloat()), total.toFloat()),
            tilt = FingerprintMode.SCULPTURE.tilt * side,
            yaw = yaw,
            zoom = 1f + 0.06f * side,
            sheen = if (t < open + 0.6f) t / (open + 0.6f) else -1f,
        )
    }

    /** Strength of the closing title, 0 to 1. */
    fun title(at: Float): Float {
        val t = at.mod(seconds)
        return phase(t, risen - 0.35f, risen + 0.35f) * (1f - phase(t, dive - 0.1f, dive + 0.45f))
    }

    /** Strength of the running count while the piece grows. */
    fun counter(at: Float): Float {
        val t = at.mod(seconds)
        return if (total <= 1) 0f else phase(t, open - 0.4f, open + 0.4f) * (1f - phase(t, built + 0.7f, built + 1.4f))
    }

    /** A frame that shows the finished piece, for a still or a poster. */
    val poster: Float get() = risen + 0.3f
}
