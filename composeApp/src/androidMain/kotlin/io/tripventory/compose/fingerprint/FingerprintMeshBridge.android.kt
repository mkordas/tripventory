package io.tripventory.compose.fingerprint

import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Build
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas

private val meshPaint = Paint()
private val glowPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }

/** Hardware canvases draw coloured triangles from Android 10; older versions get plain lines on screen. Pictures always work. */
internal actual fun Canvas.drawColourMesh(positions: FloatArray, colours: IntArray, indices: ShortArray, glow: Boolean): Boolean {
    if (nativeCanvas.isHardwareAccelerated && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    nativeCanvas.drawVertices(
        android.graphics.Canvas.VertexMode.TRIANGLES, positions.size, positions, 0, null, 0,
        colours, 0, indices, 0, indices.size, if (glow) glowPaint else meshPaint,
    )
    return true
}
