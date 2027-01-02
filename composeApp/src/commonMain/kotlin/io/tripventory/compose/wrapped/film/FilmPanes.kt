package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.ceil

/**
 * Light and shade that stay the same from picture to picture. Without a graphics card large gradients take more than half
 * of the time of a picture, so a film in full size paints each of them once. Only for pictures of 1080 x 1920, one by one.
 */
internal class FilmPanes {
    private class Pane(val image: ImageBitmap, val at: Offset)
    private val kept = HashMap<String, Pair<Any, Pane?>>()

    /** Paints [name] for [state] over [area]: directly the first time, kept from the second time on. */
    fun DrawScope.pane(name: String, state: Any, area: Rect, draw: DrawScope.() -> Unit) {
        val known = kept[name]
        if (known == null || known.first != state) { kept[name] = state to null; draw(); return }
        val pane = known.second ?: make(area, draw).also { kept[name] = state to it }
        drawImage(pane.image, topLeft = pane.at)
    }

    private fun make(area: Rect, draw: DrawScope.() -> Unit): Pane {
        val at = IntOffset(area.left.toInt(), area.top.toInt())
        val image = ImageBitmap(ceil(area.right).toInt() - at.x, ceil(area.bottom).toInt() - at.y)
        CanvasDrawScope().draw(Density(1f, 1f), LayoutDirection.Ltr, Canvas(image), FilmGround.PICTURE) { translate(-at.x.toFloat(), -at.y.toFloat(), draw) }
        return Pane(image, Offset(at.x.toFloat(), at.y.toFloat()))
    }
}

/** [draw], kept in [panes] when there are any. */
internal fun DrawScope.pane(panes: FilmPanes?, name: String, state: Any, area: Rect, draw: DrawScope.() -> Unit) =
    if (panes == null) draw() else with(panes) { pane(name, state, area, draw) }
