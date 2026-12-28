package io.tripventory.compose.fingerprint

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.VertexMode

private val meshPaint = Paint()
private val glowPaint = Paint().apply { blendMode = BlendMode.PLUS }

internal actual fun Canvas.drawColourMesh(positions: FloatArray, colours: IntArray, indices: ShortArray, glow: Boolean): Boolean {
    // DST keeps the vertex colours: there is no shader to blend them with.
    nativeCanvas.drawVertices(VertexMode.TRIANGLES, positions, colours, null, indices, BlendMode.DST, if (glow) glowPaint else meshPaint)
    return true
}
