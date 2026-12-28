package io.tripventory.compose.fingerprint

import androidx.compose.ui.graphics.Canvas

/**
 * Draws triangles with a colour per vertex in one call. Arrays are used whole, so callers pad unused indices with zeros.
 * Returns false when the platform cannot do it; the caller then draws plain lines.
 */
internal expect fun Canvas.drawColourMesh(positions: FloatArray, colours: IntArray, indices: ShortArray): Boolean
