package io.tripventory.compose.fingerprint

import kotlin.math.PI

/** Equal ways to look at the same countries: rings from above, rings from the side, and a pile of unchanged outlines. */
internal enum class FingerprintMode(val storageKey: String, val tilt: Float, val yaw: Float, val pile: Float = 0f) {
    FINGERPRINT("fingerprint", 0f, 0f),
    SCULPTURE("sculpture", 0.94f, 0.42f),
    OUTLINES("outlines", 0f, 0f, 1f);

    companion object {
        fun of(key: String?): FingerprintMode = entries.firstOrNull { it.storageKey == key } ?: FINGERPRINT
    }
}

/**
 * Countries that are joining. They stand upright in front of the piece as true outlines, then sink into their rings.
 *
 * @property first index of the first arriving layer; all layers from it to the newest revealed one arrive together.
 * @property trace how much of the outline is drawn, 0 to 1.
 * @property front 1 is the true outline facing the viewer, 0 is the settled ring.
 * @property glow strength of the light that runs at the tip of the trace.
 * @property ripple age of the wave that contact sends inwards, 0 to 1; negative before contact.
 */
internal data class FingerprintArrival(
    val first: Int,
    val trace: Float = 1f,
    val front: Float = 0f,
    val glow: Float = 0f,
    val ripple: Float = -1f,
)

/**
 * Everything that decides one picture. Screens, celebrations, films and exports all evaluate the same function of it.
 *
 * @property count revealed layers; the fraction belongs to the ring being drawn.
 * @property tilt 0 looks straight down (fingerprint), [FingerprintMode.SCULPTURE] looks at the vessel from the side.
 * @property focus layer whose true outline is held up, with [focusAmount] from 0 to 1.
 * @property sheen place of a light that runs once around the newest ring, 0 to 1; negative without one.
 * @property pile 0 shows the rings, 1 the pile of true outlines ([FingerprintPile]); between them the rings unbend.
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
    val pile: Float = 0f,
) {
    companion object {
        const val MAX_TILT = 1.35f
        const val MIN_ZOOM = 0.8f
        const val MAX_ZOOM = 9f

        fun of(mode: FingerprintMode, count: Int) = FingerprintPose(count.toFloat(), mode.tilt, mode.yaw, pile = mode.pile)

        fun blend(a: FingerprintPose, b: FingerprintPose, t: Float): FingerprintPose = b.copy(
            count = mix(a.count, b.count, t), tilt = mix(a.tilt, b.tilt, t), yaw = mix(a.yaw, nearest(a.yaw, b.yaw), t),
            zoom = mix(a.zoom, b.zoom, t), panX = mix(a.panX, b.panX, t), panY = mix(a.panY, b.panY, t),
            focusAmount = mix(a.focusAmount, b.focusAmount, t), presence = mix(a.presence, b.presence, t), pile = mix(a.pile, b.pile, t),
        )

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
