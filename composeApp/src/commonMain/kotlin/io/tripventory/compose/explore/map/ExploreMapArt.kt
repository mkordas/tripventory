package io.tripventory.compose.explore.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.art.ArtLod
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArtStore
import io.tripventory.compose.art.drawPlaceArt
import io.tripventory.compose.art.toComposePath
import io.tripventory.compose.explore.ExploreArtSupplement
import io.tripventory.compose.explore.readExploreSupplement
import io.tripventory.compose.explore.resolveExploreArtwork
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.art.PlaceArtLayerId
import io.tripventory.shared.art.PlaceArtSvgSubset

/** Map-only marker raster cache, confined to its owning composition's UI dispatcher. */
internal class ExploreMapArt(
    private val store: PlaceArtStore,
    private val maxEntries: Int = 120,
    private val maxBytes: Int = 512 * 1024,
) {
    init { require(maxEntries > 0 && maxBytes > 0) }
    private data class Key(val key: String, val state: InkState, val sizePx: Int, val darkTheme: Boolean)
    private data class Entry(val drawing: PlaceArtDrawing, val bitmap: ImageBitmap, val bytes: Long)
    private val glyphs = LinkedHashMap<Key, Entry>()
    private val supplements = mutableMapOf<ExploreArtSupplement, PlaceArtDrawing>()
    private var bytes = 0L
    private var generation = 0L

    /** Cancelled/disposed requests cannot repopulate the newly cleared cache. */
    fun clear() {
        generation++
        glyphs.clear()
        supplements.clear()
        bytes = 0L
    }

    suspend fun glyph(artKey: String, state: InkState, sizePx: Int, darkTheme: Boolean): ImageBitmap? {
        require(sizePx > 0)
        val started = generation
        val drawing = resolveExploreArtwork(store, artKey) { supplement ->
            supplements[supplement] ?: readExploreSupplement(supplement)?.also {
                if (started == generation) supplements[supplement] = it
            }
        }?.drawing ?: return null
        if (started != generation) return null
        val key = Key(drawing.artKey, state, sizePx, darkTheme)
        val existing = glyphs.remove(key)
        if (existing != null) {
            // A canonical-store eviction or replaced drawing must not resurrect stale marker art.
            if (existing.drawing === drawing) {
                glyphs[key] = existing
                return existing.bitmap
            }
            bytes -= existing.bytes
        }
        val image = renderExploreMapMarker(drawing, state, sizePx, darkTheme)
        val imageBytes = sizePx.toLong() * sizePx.toLong() * 4L
        if (imageBytes <= maxBytes && started == generation) {
            glyphs[key] = Entry(drawing, image, imageBytes)
            bytes += imageBytes
            val oldest = glyphs.entries.iterator()
            while ((glyphs.size > maxEntries || bytes > maxBytes) && oldest.hasNext()) {
                bytes -= oldest.next().value.bytes
                oldest.remove()
            }
        }
        return image
    }
}

/** Preserve the original artwork renderer for the foreground; draw a separate map contrast contour underneath. */
internal fun renderExploreMapMarker(drawing: PlaceArtDrawing, state: InkState, sizePx: Int, darkTheme: Boolean): ImageBitmap {
    require(sizePx > 0)
    val target = ImageBitmap(sizePx, sizePx)
    CanvasDrawScope().draw(
        density = Density(1f, 1f), layoutDirection = LayoutDirection.Ltr, canvas = Canvas(target),
        size = Size(sizePx.toFloat(), sizePx.toFloat()),
    ) {
        // Match the canonical ICON's 7% inset in the same 96-unit coordinate system.
        val side = size.minDimension
        val inset = side * 0.07f
        val scale = (side - inset * 2f).coerceAtLeast(1f) / PlaceArtSvgSubset.VIEWBOX_SIZE
        withTransform({
            translate(left = inset, top = inset)
            scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
        }) { drawMarkerContour(drawing, state) }
        drawPlaceArt(drawing = drawing, category = null, state = state, lod = ArtLod.ICON, darkTheme = darkTheme)
    }
    return target
}

private fun DrawScope.drawMarkerContour(drawing: PlaceArtDrawing, state: InkState) {
    val shapes = drawing.layers.filter { it.id != PlaceArtLayerId.BACKDROP }
        .flatMap { it.shapes }.map { it.toComposePath() to (it.strokeWidth?.units ?: 0f) }
    fun contour(color: Color, width: Float) {
        for ((path, stroke) in shapes) {
            drawPath(path, color, style = Stroke(width + stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    val edge = when (state) {
        InkState.INKED, InkState.GO_AGAIN -> Color(0xFFD1FBE8)
        InkState.WANT -> Color(0xFFFFD488)
        InkState.GHOST -> Color(0xFFD6DFEC)
    }
    contour(Color(0xFF0B1C2F), 10f)
    contour(edge, 5f)
}
