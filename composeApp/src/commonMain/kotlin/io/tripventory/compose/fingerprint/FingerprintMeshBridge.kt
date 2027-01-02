package io.tripventory.compose.fingerprint

import androidx.compose.ui.graphics.Canvas

/**
 * Draws triangles with a colour per vertex in one call. Arrays are used whole, so callers pad unused indices with zeros.
 * With [glow] the light of crossing lines adds up.
 * Returns false when the platform cannot do it; the caller then draws plain lines.
 */
internal expect fun Canvas.drawColourMesh(positions: FloatArray, colours: IntArray, indices: ShortArray, glow: Boolean): Boolean
