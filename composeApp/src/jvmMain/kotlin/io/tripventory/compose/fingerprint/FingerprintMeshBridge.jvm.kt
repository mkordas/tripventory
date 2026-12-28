package io.tripventory.compose.fingerprint

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.VertexMode

private val meshPaint = Paint()

internal actual fun Canvas.drawColourMesh(positions: FloatArray, colours: IntArray, indices: ShortArray): Boolean {
    // DST keeps the vertex colours: there is no shader to blend them with.
    nativeCanvas.drawVertices(VertexMode.TRIANGLES, positions, colours, null, indices, BlendMode.DST, meshPaint)
    return true
}
