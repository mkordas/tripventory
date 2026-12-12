package io.tripventory.compose.motion

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import io.tripventory.shared.domain.motion.MotionEasing
import io.tripventory.shared.domain.motion.MotionEasingMath

internal data class CollectorPalette(val top: Color, val bottom: Color, val accent: Color)

internal enum class CollectorMotion { STANDARD, REDUCED }

/** Frame-local paint state. The fully revealed frame is identical to the static card. */
internal data class CollectorFrame private constructor(val fillPermille: Int) {
    fun fillRight(bounds: Rect): Float = bounds.left + bounds.width * (fillPermille / 1000f)

    companion object {
        val Still = CollectorFrame(fillPermille = 1000)

        fun at(
            localFrame: Int,
            frameCount: Int,
            motion: CollectorMotion,
            easing: MotionEasing = MotionEasing.EASE_IN_OUT_CUBIC
        ): CollectorFrame {
            require(frameCount > 0) { "A collector scene must contain at least one frame" }
            if (motion == CollectorMotion.REDUCED || frameCount == 1) return Still
            return CollectorFrame(MotionEasingMath.ease(easing, localFrame, frameCount - 1))
        }
    }
}
