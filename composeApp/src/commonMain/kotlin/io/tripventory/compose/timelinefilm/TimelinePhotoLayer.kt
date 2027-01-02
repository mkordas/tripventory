package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.wrapped.film.YearMapCamera
import io.tripventory.compose.wrapped.YearMapPalette
import io.tripventory.shared.domain.timeline.TimelinePhotoPlace
import io.tripventory.shared.domain.timeline.TimelinePlan
import io.tripventory.shared.domain.timeline.TimelineShot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A photo grows out of its point on the map and goes back into it. It is cut or shown whole, and never stretched. */
internal class TimelinePhotoLayer(private val plan: TimelinePlan, private val photo: (String) -> ImageBitmap?) {
    /** How much of the photo is there, from 0 to 1. The map has settled before it comes, and returns before the scene ends. */
    fun shown(shot: TimelineShot, frame: Int, script: TimelineFilmScript): Float {
        val (id, _) = plan.photos[shot.scene?.id ?: return 0f] ?: return 0f
        if (photo(id) == null) return 0f
        val from = shot.start + max(script.travel(plan.shots.indexOf(shot)), shot.frames / 5) + 4
        val t = min((frame - from) / MOVE, (shot.end - 8 - frame) / MOVE).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    fun DrawScope.drawPhoto(shot: TimelineShot, shown: Float, camera: YearMapCamera, script: TimelineFilmScript) {
        val scene = shot.scene ?: return
        val (id, place) = plan.photos.getValue(scene.id)
        val image = photo(id) ?: return
        val way = script.ways.getValue(scene.id)
        val at = if (way.isEmpty()) CARD.center else camera.matrix().map(way[way.size / 2]).let { Offset(it.x.coerceIn(CARD.left, CARD.right), it.y.coerceIn(CARD.top, CARD.bottom)) }
        val part = part(image, place)
        // The frame has the shape of what is shown.
        val fit = min(CARD.width / part.width, CARD.height / part.height)
        val full = Size(part.width * fit, part.height * fit)
        val scale = .04f + .96f * shown
        val center = at + (CARD.center - at) * shown
        val box = Rect(center - Offset(full.width * scale / 2, full.height * scale / 2), Size(full.width * scale, full.height * scale))
        val alpha = (shown * 4).coerceAtMost(1f)
        val radius = CornerRadius(36f * scale)
        drawRoundRect(YearMapPalette.ink.copy(alpha = .55f * alpha), box.topLeft - Offset(10f, 4f), Size(box.width + 20f, box.height + 24f), CornerRadius(46f * scale))
        clipPath(Path().apply { addRoundRect(RoundRect(box, radius)) }) {
            drawImage(image, IntOffset(part.left.roundToInt(), part.top.roundToInt()), IntSize(part.width.roundToInt(), part.height.roundToInt()),
                IntOffset(box.left.roundToInt(), box.top.roundToInt()), IntSize(box.width.roundToInt() + 1, box.height.roundToInt() + 1), alpha, filterQuality = FilterQuality.Medium)
        }
        drawRoundRect(YearMapPalette.type.copy(alpha = .9f * alpha), box.topLeft, box.size, radius, style = Stroke(5f * scale))
    }

    companion object {
        private const val MOVE = 13f
        /** Under the name and over the lower margin of a phone screen. */
        private val CARD = Rect(110f, 585f, 970f, 1560f)

        /** The piece of the photo that is shown: all of it, or as much as fills the card, moved along its longer way. */
        fun part(image: ImageBitmap, place: TimelinePhotoPlace): Rect {
            val w = image.width.toFloat(); val h = image.height.toFloat()
            if (place.whole) return Rect(0f, 0f, w, h)
            val want = CARD.width / CARD.height
            return if (w / h > want) { val cut = h * want; Rect(Offset((w - cut) * place.focus.toFloat(), 0f), Size(cut, h)) } else { val cut = w / want; Rect(Offset(0f, (h - cut) * place.focus.toFloat()), Size(w, cut)) }
        }
    }
}
