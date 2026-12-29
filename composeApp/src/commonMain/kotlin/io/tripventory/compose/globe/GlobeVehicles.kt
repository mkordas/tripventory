package io.tripventory.compose.globe

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The white silhouettes on the active route, mostly seen from above. Each is a rough class of craft and resembles no single model.
 * Outlines run from nose to tail; +y is forward and the longer side is about 1.
 */
internal enum class GlobeTravellerKind(
    /** Usual size in dp, and the smallest share of it on a route between two near places. */
    val sizeDp: Float,
    val smallest: Float = 0.6f,
) {
    LIGHT_PLANE(29f, 0.75f), TURBOPROP(32f), PLANE(34f), WIDE_PLANE(43f),
    BOAT(27f, 0.8f), CATAMARAN(32f, 0.65f), SHIP(40f),
    CAR(27f), MOTORCYCLE(32f, 0.9f), HELICOPTER(46f, 0.9f)
}

internal class GlobeVehicleShape(
    val body: FloatArray,
    /** Windows, decks and a helmet in the dark colour of the sea. */
    val dark: List<FloatArray> = emptyList(),
    /** Places of the propellers at the right side; each has a twin at the left. */
    val propellers: List<Pair<Float, Float>> = emptyList(),
    /** Width of the dark rim, in dp, and how strong it is. */
    val rim: Float = 3f,
    val rimAlpha: Float = 0.55f,
    /** Where the wake leaves the hull; null for everything that is not afloat. */
    val stern: Pair<Float, Float>? = null,
    /** Further white parts over the body. */
    val more: List<FloatArray> = emptyList(),
    /** Seen from the side and standing on the route: +x is forward and +y is up. */
    val upright: Boolean = false,
) {
    companion object {
        /** Half the length of a propeller seen from above. */
        const val BLADE = 0.085f

        /** Mirrors the right half (nose to tail) of an outline that points along +y. */
        fun mirrored(vararg half: Float): FloatArray {
            val right = half.toList().chunked(2)
            return (right + right.reversed().map { (x, y) -> listOf(-x, y) }).flatten().toFloatArray()
        }

        private fun circle(x: Float, y: Float, radius: Float) = FloatArray(40) { i ->
            val angle = i / 2 * PI / 10
            (if (i % 2 == 0) x + cos(angle) * radius else y + sin(angle) * radius).toFloat()
        }

        /** The helicopter has its own drawing because of the turning rotor; this is only its body. */
        fun of(kind: GlobeTravellerKind): GlobeVehicleShape = shapes.getValue(kind)

        private val shapes: Map<GlobeTravellerKind, GlobeVehicleShape> = mapOf(
            // A straight wing with two propellers and a short, wide body: the small aircraft between islands.
            GlobeTravellerKind.LIGHT_PLANE to GlobeVehicleShape(
                mirrored(0.0f, 0.42f, 0.04f, 0.40f, 0.066f, 0.33f, 0.07f, 0.20f, 0.155f, 0.195f, 0.158f, 0.265f, 0.202f, 0.265f, 0.205f, 0.19f, 0.50f, 0.175f, 0.50f, 0.06f,
                    0.07f, 0.055f, 0.05f, -0.22f, 0.036f, -0.32f, 0.20f, -0.33f, 0.20f, -0.42f, 0.025f, -0.43f, 0.0f, -0.46f),
                dark = listOf(mirrored(0.0f, 0.345f, 0.045f, 0.325f, 0.05f, 0.285f, 0.0f, 0.295f)), propellers = listOf(0.18f to 0.285f), rim = 1.8f, rimAlpha = 0.45f),
            // A long body below a slender straight wing.
            GlobeTravellerKind.TURBOPROP to GlobeVehicleShape(
                mirrored(0.0f, 0.50f, 0.035f, 0.475f, 0.054f, 0.41f, 0.056f, 0.13f, 0.145f, 0.12f, 0.15f, 0.205f, 0.19f, 0.205f, 0.195f, 0.115f, 0.50f, 0.07f, 0.50f, 0.005f,
                    0.056f, -0.02f, 0.05f, -0.28f, 0.03f, -0.42f, 0.185f, -0.445f, 0.185f, -0.51f, 0.022f, -0.50f, 0.0f, -0.52f),
                propellers = listOf(0.17f to 0.225f), rim = 1.6f, rimAlpha = 0.40f),
            GlobeTravellerKind.PLANE to GlobeVehicleShape(
                mirrored(0.0f, 0.50f, 0.030f, 0.470f, 0.050f, 0.41f, 0.056f, 0.34f, 0.056f, 0.16f,
                    0.17f, 0.065f, 0.172f, 0.115f, 0.215f, 0.115f, 0.218f, 0.025f, 0.485f, -0.185f, 0.50f, -0.245f, 0.27f, -0.165f, 0.056f, -0.115f,
                    0.044f, -0.33f, 0.185f, -0.435f, 0.19f, -0.485f, 0.035f, -0.445f, 0.0f, -0.48f),
                rim = 1.6f, rimAlpha = 0.40f),
            // Long swept wings with raked tips, large engines and a wide body.
            GlobeTravellerKind.WIDE_PLANE to GlobeVehicleShape(
                mirrored(0.0f, 0.54f, 0.034f, 0.52f, 0.058f, 0.46f, 0.066f, 0.38f, 0.066f, 0.19f, 0.155f, 0.10f, 0.155f, 0.165f, 0.168f, 0.18f, 0.205f, 0.18f, 0.218f, 0.165f, 0.22f, 0.045f,
                    0.46f, -0.145f, 0.535f, -0.265f, 0.44f, -0.195f, 0.27f, -0.125f, 0.066f, -0.085f, 0.052f, -0.36f, 0.20f, -0.465f, 0.215f, -0.52f, 0.04f, -0.475f, 0.0f, -0.53f),
                rim = 1.8f, rimAlpha = 0.40f),
            GlobeTravellerKind.BOAT to GlobeVehicleShape(
                mirrored(0.0f, 0.52f, 0.07f, 0.40f, 0.135f, 0.22f, 0.165f, 0.02f, 0.165f, -0.34f, 0.135f, -0.40f),
                dark = listOf(mirrored(0.075f, 0.16f, 0.105f, 0.02f), mirrored(0.105f, -0.05f, 0.105f, -0.20f)), stern = 0.16f to -0.28f),
            // Two bows: the fast ferry of the longer crossings.
            GlobeTravellerKind.CATAMARAN to GlobeVehicleShape(
                mirrored(0.0f, 0.33f, 0.065f, 0.36f, 0.115f, 0.60f, 0.165f, 0.42f, 0.195f, 0.18f, 0.195f, -0.46f, 0.095f, -0.47f, 0.085f, -0.37f, 0.0f, -0.37f),
                dark = listOf(mirrored(0.095f, 0.24f, 0.13f, 0.14f), mirrored(0.13f, 0.07f, 0.13f, -0.02f), mirrored(0.13f, -0.09f, 0.13f, -0.27f)), stern = 0.18f to -0.38f),
            GlobeTravellerKind.SHIP to GlobeVehicleShape(
                mirrored(0.0f, 0.62f, 0.07f, 0.50f, 0.13f, 0.34f, 0.165f, 0.14f, 0.17f, -0.42f, 0.14f, -0.50f),
                dark = listOf(mirrored(0.075f, 0.25f, 0.10f, 0.15f), mirrored(0.11f, 0.09f, 0.11f, 0.02f), mirrored(0.11f, -0.04f, 0.11f, -0.11f), mirrored(0.045f, -0.18f, 0.045f, -0.25f), mirrored(0.11f, -0.32f, 0.11f, -0.40f)),
                stern = 0.17f to -0.36f),
            GlobeTravellerKind.CAR to GlobeVehicleShape(
                mirrored(0.0f, 0.50f, 0.13f, 0.485f, 0.195f, 0.43f, 0.215f, 0.33f, 0.215f, -0.38f, 0.19f, -0.47f, 0.12f, -0.50f, 0.0f, -0.50f),
                dark = listOf(mirrored(0.0f, 0.235f, 0.12f, 0.215f, 0.165f, 0.17f, 0.135f, 0.05f, 0.0f, 0.065f), mirrored(0.0f, -0.27f, 0.13f, -0.255f, 0.155f, -0.36f, 0.0f, -0.385f))),
            // From above it would look like a small aircraft, so it stands upright: two wheels, the machine, the rider and a helmet.
            GlobeTravellerKind.MOTORCYCLE to GlobeVehicleShape(
                floatArrayOf(-0.40f, 0.33f, -0.36f, 0.38f, -0.10f, 0.33f, 0.02f, 0.41f, 0.15f, 0.42f, 0.18f, 0.53f, 0.24f, 0.51f, 0.23f, 0.40f, 0.35f, 0.18f, 0.29f, 0.16f,
                    0.17f, 0.32f, 0.12f, 0.11f, -0.10f, 0.10f, -0.30f, 0.15f, -0.30f, 0.20f, -0.14f, 0.24f),
                dark = listOf(circle(-0.31f, 0.17f, 0.095f), circle(0.32f, 0.17f, 0.095f), floatArrayOf(0.075f, 0.80f, 0.155f, 0.795f, 0.145f, 0.745f, 0.09f, 0.75f)),
                more = listOf(circle(-0.31f, 0.17f, 0.175f), circle(0.32f, 0.17f, 0.175f),
                    floatArrayOf(-0.20f, 0.36f, -0.17f, 0.53f, -0.05f, 0.69f, 0.05f, 0.69f, 0.10f, 0.59f, 0.21f, 0.55f, 0.20f, 0.49f, 0.06f, 0.52f, 0.0f, 0.57f, -0.02f, 0.45f, 0.09f, 0.42f, 0.06f, 0.18f, -0.01f, 0.18f, 0.0f, 0.34f),
                    circle(0.06f, 0.78f, 0.095f)),
                rim = 2.4f, upright = true),
            GlobeTravellerKind.HELICOPTER to GlobeVehicleShape(
                mirrored(0.0f, 0.44f, 0.09f, 0.41f, 0.155f, 0.32f, 0.18f, 0.17f, 0.165f, 0.0f, 0.10f, -0.12f, 0.048f, -0.20f, 0.036f, -0.48f,
                    0.15f, -0.50f, 0.15f, -0.57f, 0.034f, -0.59f, 0.026f, -0.68f, 0.0f, -0.69f),
                dark = listOf(mirrored(0.0f, 0.385f, 0.07f, 0.36f, 0.115f, 0.28f, 0.10f, 0.21f, 0.0f, 0.195f)), rim = 2.6f, rimAlpha = 0.50f),
        )
    }
}
