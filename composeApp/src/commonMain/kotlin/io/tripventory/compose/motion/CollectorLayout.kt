package io.tripventory.compose.motion

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle

/** A measured piece of text at a position (pixels of the slide). The preview overlays real, selectable text on the same spot. */
internal class PlacedText(
    val layout: TextLayoutResult, val x: Float, val y: Float, val text: String, val style: TextStyle, val width: Float, val maxLines: Int
)

internal enum class ShapeRole { LOGO, PILL, RULE, TILE, TRACK, FILL, BADGE, BAR, BAR_TOP, FOOTER, CORNER_MARK }

internal class PlacedShape(val role: ShapeRole, val rect: Rect, val radius: Float)

/** Everything a slide shows, positioned. Canvas and selectable preview text share these positions. */
internal class CollectorLayout(
    val texts: List<PlacedText>, val shapes: List<PlacedShape>, val scale: Float, val emblem: PlacedEmblem? = null,
    val stamps: List<PlacedStamp> = emptyList(),
)

/** The Worldmark rings of a slide (TV-351): centre and outer radius in slide pixels. */
internal class PlacedEmblem(val centerX: Float, val centerY: Float, val radius: Float, val rings: List<io.tripventory.shared.domain.wrapped.AtlasRing>)

internal object CollectorLayoutTokens {
    fun scale(width: Float): Float = width / 1080f
    fun frameMargin(scale: Float): Float = 40f * scale
    fun contentPadding(scale: Float): Float = 76f * scale
    fun bodyBottom(height: Float, scale: Float): Float = height - frameMargin(scale) - 120f * scale
}

/** Normalized conservative overlay clearance for Motion. Decorative art may extend beyond these bounds. */
internal enum class MotionSafeArea(private val left: Float, private val top: Float, private val right: Float, private val bottom: Float) {
    REELS_V1(0.08f, 0.12f, 0.15f, 0.22f);

    // The in-app player has no social overlay. Reserve just a frame and title inset.
    fun studioBounds(size: Size): Rect =
        Rect(size.width * 0.05f, size.height * 0.075f, size.width * 0.95f, size.height * 0.925f)

    // Mirror the stricter clearance on each axis without changing the platform overlay guide.
    fun centeredBounds(size: Size): Rect {
        val x = size.width * maxOf(left, right)
        val y = size.height * maxOf(top, bottom)
        return Rect(x, y, size.width - x, size.height - y)
    }

    fun bounds(size: Size): Rect = Rect(size.width * left, size.height * top, size.width * (1f - right), size.height * (1f - bottom))
}
