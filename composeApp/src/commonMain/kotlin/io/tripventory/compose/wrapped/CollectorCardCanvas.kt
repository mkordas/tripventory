package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.accent
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedDomain
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedLine
import io.tripventory.shared.domain.wrapped.WrappedSlide
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.domain.wrapped.WrappedValue

/** One fact tile of a slide, already localized. Names are [wide] (full row); numbers share a row two by two. */
internal data class WrappedTile(val label: String, val value: String, val detail: String? = null, val wide: Boolean = false)

/**
 * A slide with every string resolved, so drawing needs no locale. Nothing here names a rarity tier: the slides are shared with people
 * who do not use the app. [accent] is only a colour.
 */
internal data class WrappedRenderModel(
    val kicker: String,
    val title: String?,
    val titleDetail: String?,
    val heroValue: String?,
    val heroLabel: String?,
    val tiles: List<WrappedTile>,
    val accent: Color,
    val badge: String?,
    val brand: String
)

internal fun WrappedDomain.labelKey(): String = "wrapped.domain." + name.lowercase()

internal fun WrappedSlideKind.titleKey(): String = "wrapped.kind." + name.lowercase()

internal fun WrappedValue.format(strings: UiStrings): String = when (this) {
    is WrappedValue.Count -> strings.integer(value)
    is WrappedValue.Kilometres -> strings.text(UiTextWrapped.KM, strings.integer(value))
    is WrappedValue.Decimal -> strings.decimal(value, 1)
    is WrappedValue.Percent -> strings.text(UiTextWrapped.PERCENT, value)
    is WrappedValue.Year -> value.toString()
    is WrappedValue.Month -> strings.monthName(month) + (year?.let { " $it" } ?: "")
    is WrappedValue.Text -> value
    is WrappedValue.TextKey -> strings.text(key)
    is WrappedValue.Progress -> strings.text(UiTextWrapped.PROGRESS, strings.integer(collected.toLong()), strings.integer(total.toLong()))
}

private fun WrappedLine.tile(strings: UiStrings) = WrappedTile(
    label = strings.text(labelKey), value = value.format(strings), detail = detail,
    wide = value is WrappedValue.Text || value is WrappedValue.TextKey || value is WrappedValue.Month
)

internal fun WrappedSlide.toRenderModel(strings: UiStrings): WrappedRenderModel {
    val accent = (tier ?: RarityTier.COMMON).accent()
    val brand = strings.text(UiTextWrapped.BRAND)
    val badge = if (vaulted) strings.text(UiTextWrapped.CLOSED) else null
    val subjectText = subject?.value?.format(strings)
    return when (kind) {
        WrappedSlideKind.COLLECTOR_CARD -> WrappedRenderModel(
            kicker = domain?.let { strings.text(it.labelKey()) } ?: strings.text(kind.titleKey()),
            title = subjectText ?: strings.text(kind.titleKey()), titleDetail = subject?.detail,
            heroValue = null, heroLabel = null, tiles = lines.map { it.tile(strings) }, accent = accent, badge = badge, brand = brand
        )
        WrappedSlideKind.WORLD_SET_MILESTONE -> {
            val hero = lines.firstOrNull()
            WrappedRenderModel(
                kicker = strings.text(kind.titleKey()), title = subjectText, titleDetail = null,
                heroValue = hero?.value?.format(strings), heroLabel = hero?.let { strings.text(it.labelKey) },
                tiles = lines.drop(1).map { it.tile(strings) }, accent = accent, badge = badge, brand = brand
            )
        }
        else -> {
            val hero = lines.firstOrNull()
            WrappedRenderModel(
                kicker = strings.text(kind.titleKey()), title = null, titleDetail = null,
                heroValue = hero?.value?.format(strings), heroLabel = hero?.let { strings.text(it.labelKey) },
                tiles = lines.drop(1).map { it.tile(strings) }, accent = accent, badge = badge, brand = brand
            )
        }
    }
}

private val InkTop = Color(0xFF0B1220)
private val InkBottom = Color(0xFF1B2540)
private val Muted = Color(0xFFB4BED0)
private val Closed = Color(0xFFF2A100)

/**
 * Draws a slide filling the receiver's size; everything scales from a 1080 px wide design so the on-screen preview and the full-size
 * export are the same picture. The glow is clipped to the frame. Tiles that do not fit above the footer are dropped from the end.
 */
internal fun DrawScope.drawWrappedSlide(model: WrappedRenderModel, measurer: TextMeasurer) {
    val s = size.width / 1080f
    val margin = 40f * s
    val pad = 70f * s
    val innerWidth = size.width - 2 * pad
    fun sp(px: Float): TextUnit = (px * s).toSp()
    fun text(value: String, px: Float, color: Color, weight: FontWeight, maxLines: Int, width: Float, align: TextAlign = TextAlign.Center): TextLayoutResult =
        measurer.measure(
            value,
            TextStyle(color = color, fontSize = sp(px), fontWeight = weight, textAlign = align),
            overflow = TextOverflow.Ellipsis,
            maxLines = maxLines,
            layoutDirection = layoutDirection,
            // The measurer's own density is the screen's; this scope's keeps the 1:1 export identical to the preview.
            density = this,
            constraints = Constraints(maxWidth = width.toInt().coerceAtLeast(1), minWidth = if (align == TextAlign.Center) width.toInt().coerceAtLeast(1) else 0)
        )
    fun centered(layout: TextLayoutResult, y: Float): Float {
        drawText(layout, topLeft = Offset(pad, y))
        return y + layout.size.height
    }

    val frame = RoundRect(Rect(Offset(margin, margin), Size(size.width - 2 * margin, size.height - 2 * margin)), CornerRadius(48f * s))
    drawRect(Brush.verticalGradient(listOf(InkTop, InkBottom)))
    // The glow is clipped to the frame so it can never spill past the margin.
    clipPath(Path().apply { addRoundRect(frame) }) {
        val center = Offset(size.width / 2f, size.height * 0.22f)
        drawCircle(Brush.radialGradient(listOf(model.accent.copy(alpha = 0.5f), Color.Transparent), center = center, radius = size.width * 0.7f), radius = size.width * 0.7f, center = center)
    }
    drawRoundRect(model.accent, frame.topLeft(), frame.size(), CornerRadius(48f * s), style = Stroke(8f * s))

    var y = margin + 70f * s
    y = centered(text(model.kicker.uppercase(), 38f, model.accent, FontWeight.Bold, 1, innerWidth), y) + 18f * s
    model.badge?.let { y = centered(text(it.uppercase(), 30f, Closed, FontWeight.Bold, 2, innerWidth), y) + 14f * s }
    y += 24f * s
    model.title?.let {
        y = centered(text(it, 86f, Color.White, FontWeight.Black, 3, innerWidth), y) + 10f * s
        model.titleDetail?.let { d -> y = centered(text(d, 40f, Muted, FontWeight.Medium, 2, innerWidth), y) + 10f * s }
        y += 20f * s
    }
    model.heroValue?.let { y = centered(text(it, 150f, Color.White, FontWeight.Black, 1, innerWidth), y) + 4f * s }
    model.heroLabel?.let { y = centered(text(it, 38f, Muted, FontWeight.Medium, 2, innerWidth), y) }
    y += 44f * s

    val limit = size.height - margin - 120f * s
    val gap = 22f * s
    val half = (innerWidth - gap) / 2f
    val tilePad = 26f * s
    val tileRadius = CornerRadius(28f * s)
    val tileColor = Color.White.copy(alpha = 0.08f)
    class Laid(val tile: WrappedTile, val width: Float, val label: TextLayoutResult, val value: TextLayoutResult, val detail: TextLayoutResult?) {
        val height = tilePad * 2 + label.size.height + value.size.height + (detail?.size?.height ?: 0)
    }
    fun lay(t: WrappedTile): Laid {
        val w = if (t.wide) innerWidth else half
        val inner = w - 2 * tilePad
        return Laid(
            t, w,
            text(t.label, 28f, Muted, FontWeight.Medium, 1, inner, TextAlign.Start),
            text(t.value, if (t.wide) 48f else 56f, Color.White, FontWeight.Bold, if (t.wide) 2 else 1, inner, TextAlign.Start),
            t.detail?.let { text(it, 28f, Muted, FontWeight.Normal, 1, inner, TextAlign.Start) }
        )
    }
    // Rows: a wide tile alone, narrow tiles in pairs (each narrow tile pairs with the next unused narrow one).
    val used = BooleanArray(model.tiles.size)
    val rows = buildList<List<Int>> {
        for (i in model.tiles.indices) {
            if (used[i]) continue
            used[i] = true
            if (model.tiles[i].wide) { add(listOf(i)); continue }
            val mate = (i + 1 until model.tiles.size).firstOrNull { !used[it] && !model.tiles[it].wide }
            if (mate != null) { used[mate] = true; add(listOf(i, mate)) } else add(listOf(i))
        }
    }
    for (row in rows) {
        val laid = row.map { lay(model.tiles[it]) }
        val height = laid.maxOf { it.height }
        if (y + height > limit) break
        // A lone narrow tile fills the row.
        val cells = if (laid.size == 1 && !laid[0].tile.wide) listOf(lay(laid[0].tile.copy(wide = true))) else laid
        val rowHeight = cells.maxOf { it.height }
        cells.forEachIndexed { index, cell ->
            val x = pad + index * (half + gap)
            drawRoundRect(tileColor, Offset(x, y), Size(cell.width, rowHeight), tileRadius)
            drawText(cell.label, topLeft = Offset(x + tilePad, y + tilePad))
            drawText(cell.value, topLeft = Offset(x + tilePad, y + tilePad + cell.label.size.height))
            cell.detail?.let { drawText(it, topLeft = Offset(x + tilePad, y + tilePad + cell.label.size.height + cell.value.size.height)) }
        }
        y += rowHeight + gap
    }
    drawText(text(model.brand.uppercase(), 30f, Muted, FontWeight.SemiBold, 1, innerWidth), topLeft = Offset(pad, size.height - margin - 90f * s))
}

private fun RoundRect.topLeft() = Offset(left, top)
private fun RoundRect.size() = Size(width, height)

/**
 * Renders [model] offscreen at the exact pixel size of [format] and returns the bitmap. Uses a 1:1 density, so the result does not
 * depend on the screen it is made on; the same drawing code as the on-screen preview.
 */
internal fun renderWrappedBitmap(model: WrappedRenderModel, format: WrappedFormat, measurer: TextMeasurer): ImageBitmap {
    val bitmap = ImageBitmap(format.widthPx, format.heightPx)
    CanvasDrawScope().draw(Density(1f, 1f), LayoutDirection.Ltr, Canvas(bitmap), Size(format.widthPx.toFloat(), format.heightPx.toFloat())) {
        drawWrappedSlide(model, measurer)
    }
    return bitmap
}
