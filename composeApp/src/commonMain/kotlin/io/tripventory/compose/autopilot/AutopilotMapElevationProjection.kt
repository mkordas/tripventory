package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure elevation-driven 2D/3D map projection helper (R08 / AP08).
 *
 * Strictly honest:
 * - Reports [hasRealElevation] = true ONLY when at least 2 finite [AutopilotSample.altitudeMeters]
 *   samples exist with non-zero relief (> 1.0 m).
 * - When real altitude data is missing or flat, falls back cleanly to 2D without faking relief.
 * - Uses true vertical camera pitch + perspective foreshortening + altitude vertical offset.
 */
data class MapElevationState(
    val hasRealElevation: Boolean,
    val effective3D: Boolean,
    val minAltitudeMeters: Double?,
    val maxAltitudeMeters: Double?
) {
    val reliefMeters: Double
        get() = if (minAltitudeMeters != null && maxAltitudeMeters != null) {
            (maxAltitudeMeters - minAltitudeMeters).coerceAtLeast(0.0)
        } else 0.0
}

data class ProjectedMapPoint(val x: Float, val y: Float, val elevationRatio: Float)

object AutopilotMapElevationProjection {
    private const val PITCH_RAD = 0.62 // ~35.5° perspective tilt
    private const val MIN_RELIEF_M = 1.0
    private const val MAX_RELIEF_SHIFT_FRACTION = 0.14f

    fun analyze(samples: List<AutopilotSample>, requested3D: Boolean): MapElevationState {
        val alts = samples.mapNotNull { s -> s.altitudeMeters?.takeIf { it.isFinite() } }
        if (alts.size < 2) {
            return MapElevationState(hasRealElevation = false, effective3D = false, minAltitudeMeters = null, maxAltitudeMeters = null)
        }
        val minAlt = alts.min()
        val maxAlt = alts.max()
        val hasRelief = (maxAlt - minAlt) > MIN_RELIEF_M
        return MapElevationState(
            hasRealElevation = hasRelief,
            effective3D = requested3D && hasRelief,
            minAltitudeMeters = minAlt,
            maxAltitudeMeters = maxAlt
        )
    }

    /**
     * Project a normalized atlas coordinate offset `(dx, dy)` and optional [altitudeMeters]
     * into screen space centered at `(centerX, centerY)`.
     */
    fun projectPoint(
        dx: Float,
        dy: Float,
        altitudeMeters: Double?,
        viewportHeight: Float,
        centerX: Float,
        centerY: Float,
        state: MapElevationState
    ): ProjectedMapPoint {
        if (!state.effective3D) {
            return ProjectedMapPoint(centerX + dx, centerY + dy, 0f)
        }
        val cosP = cos(PITCH_RAD).toFloat()
        val sinP = sin(PITCH_RAD).toFloat()
        // Mild perspective foreshortening based on screen-space depth.
        val depth = (dy / viewportHeight.coerceAtLeast(1f)).coerceIn(-0.6f, 0.6f)
        val persp = (1f + depth * 0.28f * sinP).coerceIn(0.75f, 1.35f)
        val minAlt = state.minAltitudeMeters ?: 0.0
        val span = state.reliefMeters.coerceAtLeast(1.0)
        val elevRatio = if (altitudeMeters != null && altitudeMeters.isFinite()) {
            ((altitudeMeters - minAlt) / span).toFloat().coerceIn(0f, 1f)
        } else 0f
        val reliefStrength = (state.reliefMeters / 300.0).toFloat().coerceIn(0.06f, 1f)
        val elevShiftPx = elevRatio * viewportHeight * MAX_RELIEF_SHIFT_FRACTION * reliefStrength
        return ProjectedMapPoint(
            x = centerX + dx * persp,
            y = centerY + dy * cosP * persp - elevShiftPx,
            elevationRatio = elevRatio
        )
    }
}
