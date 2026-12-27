package io.tripventory.compose.mappamundi

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val MARGIN = 0.25f

/**
 * Caches viewport-independent world and country geometry during drag. Viewport-dependent overlays
 * are always drawn directly into the real viewport, never into the larger backing image.
 * Every other frame (rest, zoom, transition) is drawn directly, so a resting view never depends on its history.
 * Plain fields on purpose: writing them while drawing must not schedule another frame.
 */
internal class MappaBackdrop {
    private var image: ImageBitmap? = null
    private var imageKey: Any? = null
    private var imageOrigin = Offset.Zero
    private var lastKey: Any? = null
    private var lastOrigin = Offset.Zero

    /** [key] identifies everything except position; null means content is changing.
     * [content] must not depend on viewport bounds; [overlay] always sees the real viewport. */
    fun draw(
        scope: DrawScope, key: Any?, origin: Offset, background: Color,
        content: DrawScope.(Offset) -> Unit,
        overlay: DrawScope.(Offset) -> Unit,
    ) {
        val dragged = key != null && key == lastKey && origin != lastOrigin
        lastKey = key
        lastOrigin = origin
        if (!dragged) {
            scope.content(origin)
            scope.overlay(origin)
            return
        }

        val margin = Offset(ceil(scope.size.width * MARGIN), ceil(scope.size.height * MARGIN))
        var shift = origin - imageOrigin
        if (image == null || imageKey != key || abs(shift.x) > margin.x || abs(shift.y) > margin.y) {
            record(scope, origin, margin, background, content)
            imageKey = key
            imageOrigin = origin
            shift = Offset.Zero
        }
        // Whole pixels keep the coast sharp.
        scope.drawImage(checkNotNull(image), Offset(shift.x.roundToInt() - margin.x, shift.y.roundToInt() - margin.y))
        scope.overlay(origin)
    }

    private fun record(scope: DrawScope, origin: Offset, margin: Offset, background: Color, content: DrawScope.(Offset) -> Unit) {
        val width = ceil(scope.size.width + 2 * margin.x).toInt()
        val height = ceil(scope.size.height + 2 * margin.y).toInt()
        val target = image?.takeIf { it.width == width && it.height == height } ?: ImageBitmap(width, height)
        CanvasDrawScope().draw(scope, scope.layoutDirection, Canvas(target), Size(width.toFloat(), height.toFloat())) {
            drawRect(background)
            content(origin + margin)
        }
        image = target
    }
}
