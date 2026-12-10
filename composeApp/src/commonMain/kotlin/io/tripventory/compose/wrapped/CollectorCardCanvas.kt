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
import androidx.compose.ui.graphics.PathEffect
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
import io.tripventory.shared.domain.wrapped.WrappedDomain
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedLine
import io.tripventory.shared.domain.wrapped.WrappedSlide
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.domain.wrapped.WrappedValue

/** One fact tile of a slide, already localized. Names are [wide] (full row); numbers share a row two by two. */
internal data class WrappedTile(val label: String, val value: String, val detail: String? = null, val notes: List<String> = emptyList(), val wide: Boolean = false)

/**
 * A slide with every string resolved, so drawing needs no locale. Nothing here names a rarity tier: the slides are shared with people
 * who do not use the app.
 */
internal data class WrappedRenderModel(
    val kicker: String,
    val title: String?,
    val titleDetail: String?,
    val heroValue: String?,
    val heroLabel: String?,
    val tiles: List<WrappedTile>,
    val palette: WrappedPalette,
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
    is WrappedValue.Counted -> strings.text(unitKey, strings.integer(value))
    is WrappedValue.Progress -> strings.text(UiTextWrapped.PROGRESS, strings.integer(collected.toLong()), strings.integer(total.toLong()))
}

/** The colours of one kind of slide. Deliberately cool and warm neutrals: no pink or magenta. */
internal class WrappedPalette(val top: Color, val bottom: Color, val accent: Color)

internal fun WrappedSlideKind.palette(): WrappedPalette = when (this) {
    WrappedSlideKind.YEAR_PASSPORT -> WrappedPalette(Color(0xFF06222E), Color(0xFF0B4A55), Color(0xFF5EEAD4))
    WrappedSlideKind.LIFETIME_PASSPORT -> WrappedPalette(Color(0xFF0A1A33), Color(0xFF16305C), Color(0xFFF5C95C))
    WrappedSlideKind.AIRPORT_COLLECTOR -> WrappedPalette(Color(0xFF08183A), Color(0xFF15408A), Color(0xFF7CC0FF))
    WrappedSlideKind.FLEET_RECAP -> WrappedPalette(Color(0xFF0A2420), Color(0xFF14473B), Color(0xFF6EE7A8))
    WrappedSlideKind.WORLD_SET_MILESTONE -> WrappedPalette(Color(0xFF2A1708), Color(0xFF52330F), Color(0xFFFFB454))
    WrappedSlideKind.COLLECTOR_CARD -> WrappedPalette(Color(0xFF14171F), Color(0xFF2A303D), Color(0xFFEBCB7A))
}

private fun WrappedLine.tile(strings: UiStrings) = WrappedTile(
    label = strings.text(labelKey), value = value.format(strings), detail = detail,
    notes = notes.map { it.value.format(strings) },
    wide = value is WrappedValue.Text || value is WrappedValue.TextKey
)

internal fun WrappedSlide.toRenderModel(strings: UiStrings): WrappedRenderModel {
    val palette = kind.palette()
    val brand = strings.text(UiTextWrapped.BRAND)
    val badge = if (vaulted) strings.text(UiTextWrapped.CLOSED) else null
    val subjectText = subject?.value?.format(strings)
    return when (kind) {
        WrappedSlideKind.COLLECTOR_CARD -> WrappedRenderModel(
            kicker = domain?.let { strings.text(it.labelKey()) } ?: strings.text(kind.titleKey()),
            title = subjectText ?: strings.text(kind.titleKey()), titleDetail = subject?.detail,
            heroValue = null, heroLabel = null, tiles = lines.map { it.tile(strings) }, palette = palette, badge = badge, brand = brand
        )
        WrappedSlideKind.WORLD_SET_MILESTONE -> {
            val hero = lines.firstOrNull()
            WrappedRenderModel(
                kicker = strings.text(kind.titleKey()), title = subjectText, titleDetail = null,
                heroValue = hero?.value?.format(strings), heroLabel = hero?.let { strings.text(it.labelKey) },
                tiles = lines.drop(1).map { it.tile(strings) }, palette = palette, badge = badge, brand = brand
            )
        }
        else -> {
            val hero = lines.firstOrNull()
            WrappedRenderModel(
                kicker = strings.text(kind.titleKey()), title = null, titleDetail = null,
                heroValue = hero?.value?.format(strings), heroLabel = hero?.let { strings.text(it.labelKey) },
                tiles = lines.drop(1).map { it.tile(strings) }, palette = palette, badge = badge, brand = brand
            )
        }
    }
}

private val Muted = Color(0xFFB9C4D6)
private val Closed = Color(0xFFFFC857)

/**
 * Draws a slide filling the receiver's size; everything scales from a 1080 px wide design so the on-screen preview and the full-size
 * export are the same picture. Decoration and glow are clipped to the frame. Tiles that do not fit above the footer are dropped from the
 * end; a slide with few tiles is centred between the header and the footer.
 */
internal fun DrawScope.drawWrappedSlide(model: WrappedRenderModel, measurer: TextMeasurer) {
    val s = size.width / 1080f
    val margin = 40f * s
    val pad = 76f * s
    val innerWidth = size.width - 2 * pad
    val accent = model.palette.accent
    fun sp(px: Float): TextUnit = (px * s).toSp()
    fun text(value: String, px: Float, color: Color, weight: FontWeight, maxLines: Int, width: Float, align: TextAlign = TextAlign.Center, spacing: Float = 0f): TextLayoutResult =
        measurer.measure(
            value,
            TextStyle(color = color, fontSize = sp(px), fontWeight = weight, textAlign = align, letterSpacing = sp(spacing)),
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

    val frame = RoundRect(Rect(Offset(margin, margin), Size(size.width - 2 * margin, size.height - 2 * margin)), CornerRadius(56f * s))
    drawRect(Brush.verticalGradient(listOf(model.palette.top, model.palette.bottom)))
    clipPath(Path().apply { addRoundRect(frame) }) {
        val center = Offset(size.width / 2f, size.height * 0.2f)
        // Soft glow and fine rings behind the header, plus a dashed flight path: all stay inside the frame.
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.32f), Color.Transparent), center = center, radius = size.width * 0.75f), radius = size.width * 0.75f, center = center)
        for (i in 1..4) drawCircle(Color.White.copy(alpha = 0.05f), radius = size.width * (0.18f + 0.16f * i), center = center, style = Stroke(2f * s))
        val path = Path().apply {
            moveTo(margin, size.height * 0.30f)
            quadraticTo(size.width / 2f, size.height * 0.04f, size.width - margin, size.height * 0.30f)
        }
        drawPath(path, accent.copy(alpha = 0.28f), style = Stroke(3f * s, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f * s, 14f * s))))
        drawCircle(accent.copy(alpha = 0.6f), 8f * s, Offset(margin + 30f * s, size.height * 0.30f))
        drawCircle(accent.copy(alpha = 0.6f), 8f * s, Offset(size.width - margin - 30f * s, size.height * 0.30f))
    }
    drawRoundRect(Brush.verticalGradient(listOf(accent.copy(alpha = 0.9f), accent.copy(alpha = 0.25f))), Offset(margin, margin), Size(frame.width, frame.height), CornerRadius(56f * s), style = Stroke(5f * s))

    var y = margin + 64f * s
    y = centered(text(model.brand.uppercase(), 26f, Muted, FontWeight.SemiBold, 1, innerWidth, spacing = 6f), y) + 26f * s
    // Kicker pill.
    val kicker = text(model.kicker.uppercase(), 34f, accent, FontWeight.Bold, 1, innerWidth, TextAlign.Start, spacing = 3f)
    val pillW = kicker.size.width + 64f * s
    val pillH = kicker.size.height + 28f * s
    val pillX = (size.width - pillW) / 2f
    drawRoundRect(accent.copy(alpha = 0.14f), Offset(pillX, y), Size(pillW, pillH), CornerRadius(pillH / 2f))
    drawRoundRect(accent.copy(alpha = 0.7f), Offset(pillX, y), Size(pillW, pillH), CornerRadius(pillH / 2f), style = Stroke(2f * s))
    drawText(kicker, topLeft = Offset(pillX + 32f * s, y + 14f * s))
    y += pillH + 22f * s
    model.badge?.let { y = centered(text(it.uppercase(), 28f, Closed, FontWeight.Bold, 2, innerWidth, spacing = 2f), y) + 12f * s }
    y += 34f * s
    model.title?.let {
        y = centered(text(it, 84f, Color.White, FontWeight.Black, 3, innerWidth), y) + 10f * s
        model.titleDetail?.let { d -> y = centered(text(d, 38f, Muted, FontWeight.Medium, 2, innerWidth), y) + 10f * s }
        y += 16f * s
    }
    model.heroValue?.let { y = centered(text(it, 168f, Color.White, FontWeight.Black, 1, innerWidth), y) + 2f * s }
    model.heroLabel?.let { y = centered(text(it, 38f, Muted, FontWeight.Medium, 2, innerWidth), y) + 18f * s }
    if (model.heroValue != null || model.title != null) {
        drawRoundRect(accent, Offset(size.width / 2f - 40f * s, y), Size(80f * s, 6f * s), CornerRadius(3f * s))
        y += 6f * s
    }
    y += 40f * s

    val limit = size.height - margin - 150f * s
    val gap = 22f * s
    val half = (innerWidth - gap) / 2f
    val tilePad = 28f * s
    val tileRadius = CornerRadius(30f * s)
    class Laid(val width: Float, val wide: Boolean, val label: TextLayoutResult, val value: TextLayoutResult, val detail: TextLayoutResult?, val notes: TextLayoutResult?) {
        val height = tilePad * 2 + label.size.height + value.size.height + (detail?.size?.height ?: 0) + (notes?.size?.height ?: 0)
    }
    fun lay(t: WrappedTile, wide: Boolean): Laid {
        val w = if (wide) innerWidth else half
        val inner = w - 2 * tilePad
        return Laid(
            w, wide,
            text(t.label, 28f, Muted, FontWeight.Medium, 1, inner, TextAlign.Start),
            text(t.value, if (wide) 50f else 58f, Color.White, FontWeight.Bold, if (wide) 2 else 1, inner, TextAlign.Start),
            t.detail?.let { text(it, 28f, Muted, FontWeight.Normal, 1, inner, TextAlign.Start) },
            t.notes.takeIf { it.isNotEmpty() }?.let { text(it.joinToString("  ·  "), 30f, accent, FontWeight.SemiBold, 1, inner, TextAlign.Start) }
        )
    }
    // Rows: a wide tile alone, narrow tiles in pairs (each narrow tile pairs with the next unused narrow one).
    val used = BooleanArray(model.tiles.size)
    val rows = buildList<List<Laid>> {
        for (i in model.tiles.indices) {
            if (used[i]) continue
            used[i] = true
            val t = model.tiles[i]
            if (t.wide) { add(listOf(lay(t, true))); continue }
            val mate = (i + 1 until model.tiles.size).firstOrNull { !used[it] && !model.tiles[it].wide }
            if (mate != null) { used[mate] = true; add(listOf(lay(t, false), lay(model.tiles[mate], false))) } else add(listOf(lay(t, true)))
        }
    }
    val fitting = ArrayList<List<Laid>>()
    var used2 = 0f
    for (row in rows) {
        val h = row.maxOf { it.height }
        if (y + used2 + h > limit) break
        fitting.add(row)
        used2 += h + gap
    }
    // Few tiles: centre them in the free space instead of leaving a void at the bottom.
    y += ((limit - y - used2) / 2f).coerceIn(0f, 120f * s)
    for (row in fitting) {
        val rowHeight = row.maxOf { it.height }
        row.forEachIndexed { index, cell ->
            val x = pad + index * (half + gap)
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.05f)), startY = y, endY = y + rowHeight), Offset(x, y), Size(cell.width, rowHeight), tileRadius)
            drawRoundRect(accent.copy(alpha = 0.22f), Offset(x, y), Size(cell.width, rowHeight), tileRadius, style = Stroke(2f * s))
            var ty = y + tilePad
            drawText(cell.label, topLeft = Offset(x + tilePad, ty)); ty += cell.label.size.height
            drawText(cell.value, topLeft = Offset(x + tilePad, ty)); ty += cell.value.size.height
            cell.detail?.let { drawText(it, topLeft = Offset(x + tilePad, ty)); ty += it.size.height }
            cell.notes?.let { drawText(it, topLeft = Offset(x + tilePad, ty)) }
        }
        y += rowHeight + gap
    }
    drawRoundRect(accent.copy(alpha = 0.4f), Offset(size.width / 2f - 24f * s, size.height - margin - 96f * s), Size(48f * s, 4f * s), CornerRadius(2f * s))
}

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
