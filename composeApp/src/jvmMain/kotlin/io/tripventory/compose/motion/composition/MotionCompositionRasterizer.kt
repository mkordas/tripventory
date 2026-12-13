package io.tripventory.compose.motion.composition

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/** Local host adapter. It paints the same vector commands as the live DrawScope. */
internal class MotionCompositionRasterizer(private val renderer: MotionCompositionRenderer) {
    fun render(
        frame: Int,
        reducedMotion: Boolean = false,
        width: Int = renderer.format.width,
        height: Int = renderer.format.height,
    ): ImageBitmap {
        require(frame in 0 until renderer.totalFrames)
        require(width > 0 && height > 0)
        val bitmap = ImageBitmap(width, height)
        CanvasDrawScope().draw(
            Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(width.toFloat(), height.toFloat()),
        ) {
            renderer.draw(this, frame, reducedMotion)
        }
        return bitmap
    }
}
