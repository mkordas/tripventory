package io.tripventory.compose.fingerprint

import kotlin.math.PI

/**
 * Everything that decides one picture. Screens, celebrations, films and exports all evaluate the same function of it.
 *
 * @property count revealed layers; the fraction belongs to the one being drawn.
 * @property tilt 0 looks straight down, [SIDE] looks at the stack from the side.
 * @property arrival countries that are joining right now.
 * @property focus layer whose true outline is held up, with [focusAmount] from 0 to 1.
 * @property sheen place of a light that runs once around the newest outline, 0 to 1; negative without one.
 * @property presence overall strength of the light, for fades.
 */
internal data class FingerprintPose(
    val count: Float,
    val tilt: Float = 0f,
    val yaw: Float = 0f,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val focus: Int = -1,
    val focusAmount: Float = 0f,
    val arrival: FingerprintArrival? = null,
    val presence: Float = 1f,
    val sheen: Float = -1f,
) {
    companion object {
        const val MAX_TILT = 1.35f
        const val MIN_ZOOM = 0.8f
        const val MAX_ZOOM = 9f

        const val SIDE = 1.05f

        fun whole(count: Int) = FingerprintPose(count.toFloat())

        /** The same heading as [yaw], reached from [from] by the shorter way. */
        fun nearest(from: Float, yaw: Float): Float {
            val turn = (2 * PI).toFloat()
            return from + ((yaw - from + PI.toFloat()).mod(turn) - PI.toFloat())
        }
    }
}

internal fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

internal fun ease(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * x * (x * (6 * x - 15) + 10) }

/** Eased progress of [time] through [from]..[until]. */
internal fun phase(time: Float, from: Float, until: Float): Float = ease((time - from) / (until - from))
