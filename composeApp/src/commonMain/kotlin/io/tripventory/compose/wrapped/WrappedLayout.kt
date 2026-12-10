package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/** A measured piece of text at a position (pixels of the slide). The preview overlays real, selectable text on the same spot. */
internal class PlacedText(
    val layout: TextLayoutResult, val x: Float, val y: Float, val text: String, val style: TextStyle, val width: Float, val maxLines: Int
)

internal enum class ShapeRole { LOGO, PILL, RULE, TILE, TRACK, FILL, BADGE, BAR, BAR_TOP, FOOTER }

internal class PlacedShape(val role: ShapeRole, val rect: Rect, val radius: Float)

/** Everything a slide shows, positioned. Both the on-screen preview and the PNG export draw from the same layout. */
internal class WrappedLayout(val texts: List<PlacedText>, val shapes: List<PlacedShape>, val scale: Float)

private val Muted = Color(0xFFB9C4D6)
private val Closed = Color(0xFFFFC857)
private val Ink = Color(0xFF0B1220)

/**
 * Lays [model] out on a [width] x [height] px slide. Everything scales from a 1080 px wide design. Content is stacked from the top: header
 * (logo, name, kind), title or hero figure, then the body (progress bar, chart, ranking or fact tiles) which grows to fill the free
 * space, so a slide with little data is not left empty. Tiles that cannot fit above the footer are dropped from the end.
 */
internal fun layoutWrappedSlide(
    model: WrappedRenderModel, measurer: TextMeasurer, width: Float, height: Float,
    density: Density, direction: LayoutDirection, fonts: FontFamily?
): WrappedLayout {
    val s = width / 1080f
    val margin = 40f * s
    val pad = 76f * s
    val innerWidth = width - 2 * pad
    val accent = model.palette.accent
    val texts = ArrayList<PlacedText>()
    val shapes = ArrayList<PlacedShape>()

    fun put(
        value: String, px: Float, color: Color, weight: FontWeight, maxLines: Int, x: Float, y: Float, w: Float,
        align: TextAlign = TextAlign.Center, spacing: Float = 0f, fit: Boolean = false
    ): PlacedText {
        val style = with(density) {
            TextStyle(color = color, fontSize = (px * s).toSp(), fontWeight = weight, textAlign = align, letterSpacing = (spacing * s).toSp(), fontFamily = fonts)
        }
        val maxW = w.toInt().coerceAtLeast(1)
        val layout = measurer.measure(
            value, style, overflow = TextOverflow.Ellipsis, maxLines = maxLines, layoutDirection = direction, density = density,
            constraints = Constraints(maxWidth = maxW, minWidth = if (align == TextAlign.Center && !fit) maxW else 0)
        )
        return PlacedText(layout, x, y, value, style, if (fit) layout.size.width.toFloat() else w, maxLines).also { texts.add(it) }
    }
    fun PlacedText.bottom() = y + layout.size.height
    fun move(p: PlacedText, nx: Float, ny: Float): PlacedText {
        val moved = PlacedText(p.layout, nx, ny, p.text, p.style, p.width, p.maxLines)
        texts[texts.indexOf(p)] = moved
        return moved
    }
    fun centerIn(p: PlacedText, box: Rect) { move(p, box.left, box.top + (box.height - p.layout.size.height) / 2f) }
    fun rect(x: Float, y: Float, w: Float, h: Float) = Rect(Offset(x, y), Size(w, h))

    // ---- Header: logo mark + name, then the kind of slide in a pill.
    var y = margin + 62f * s
    val brand = put(model.brand.uppercase(), 46f, Color.White, FontWeight.ExtraBold, 1, 0f, y, innerWidth, TextAlign.Start, 5f, fit = true)
    val mark = 92f * s
    val rowWidth = mark + 22f * s + brand.width
    val rowX = (width - rowWidth) / 2f
    val rowH = maxOf(mark, brand.layout.size.height.toFloat())
    move(brand, rowX + mark + 22f * s, y + (rowH - brand.layout.size.height) / 2f)
    val markRect = rect(rowX, y + (rowH - mark) / 2f, mark, mark)
    shapes.add(PlacedShape(ShapeRole.LOGO, markRect, 26f * s))
    centerIn(put("T", 64f, Ink, FontWeight.ExtraBold, 1, markRect.left, markRect.top, mark), markRect)
    y += rowH + 30f * s

    val kicker = put(model.kicker.uppercase(), 32f, accent, FontWeight.Bold, 1, 0f, y, innerWidth, TextAlign.Start, 3f, fit = true)
    val pillW = kicker.width + 64f * s
    val pillH = kicker.layout.size.height + 28f * s
    val pillX = (width - pillW) / 2f
    move(kicker, pillX + 32f * s, y + 14f * s)
    shapes.add(PlacedShape(ShapeRole.PILL, rect(pillX, y, pillW, pillH), pillH / 2f))
    y += pillH + 20f * s
    model.badge?.let { y = put(it.uppercase(), 28f, Closed, FontWeight.Bold, 2, pad, y, innerWidth, spacing = 2f).bottom() + 10f * s }
    y += 30f * s

    // ---- Title / hero figure.
    model.title?.let {
        y = put(it, 80f, Color.White, FontWeight.ExtraBold, 3, pad, y, innerWidth).bottom() + 8f * s
        model.titleDetail?.let { d -> y = put(d, 38f, Muted, FontWeight.Medium, 2, pad, y, innerWidth).bottom() + 8f * s }
        y += 14f * s
    }
    model.heroValue?.let { y = put(it, 168f, Color.White, FontWeight.ExtraBold, 1, pad, y, innerWidth).bottom() + 2f * s }
    model.heroLabel?.let { y = put(it, 36f, Muted, FontWeight.Medium, 2, pad, y, innerWidth).bottom() + 16f * s }
    if (model.heroValue != null || model.title != null) {
        shapes.add(PlacedShape(ShapeRole.RULE, rect(width / 2f - 40f * s, y, 80f * s, 6f * s), 3f * s))
        y += 6f * s
    }
    y += 34f * s

    val limit = height - margin - 120f * s
    shapes.add(PlacedShape(ShapeRole.FOOTER, rect(width / 2f - 24f * s, height - margin - 78f * s, 48f * s, 4f * s), 2f * s))

    // ---- Body: progress bar.
    model.progress?.let { p ->
        val h = 34f * s
        shapes.add(PlacedShape(ShapeRole.TRACK, rect(pad, y, innerWidth, h), h / 2f))
        if (p > 0f) shapes.add(PlacedShape(ShapeRole.FILL, rect(pad, y, maxOf(h, innerWidth * p.coerceIn(0f, 1f)), h), h / 2f))
        y += h + 40f * s
    }

    val hasTiles = model.tiles.isNotEmpty()

    // ---- Body: bar chart (flights by month or year).
    if (model.bars.isNotEmpty()) {
        val avail = limit - y
        val chartH = (if (hasTiles) avail * 0.58f else avail * 0.85f).coerceAtMost(760f * s)
        val n = model.bars.size
        val gap = 10f * s
        val bw = (innerWidth - gap * (n - 1)) / n
        val labelH = 40f * s
        val valueH = 38f * s
        val maxV = model.bars.maxOf { it.value }.coerceAtLeast(1L)
        val plotH = chartH - labelH - valueH
        val baseY = y + chartH - labelH
        model.bars.forEachIndexed { i, bar ->
            val x = pad + i * (bw + gap)
            val h = if (bar.value > 0) maxOf(10f * s, plotH * bar.value / maxV) else 4f * s
            shapes.add(PlacedShape(if (bar.value == maxV && bar.value > 0) ShapeRole.BAR_TOP else ShapeRole.BAR, rect(x, baseY - h, bw, h), minOf(bw / 2f, 12f * s)))
            if (bar.value > 0) put(bar.value.toString(), 24f, Color.White, FontWeight.Bold, 1, x, baseY - h - valueH + 6f * s, bw)
            bar.label?.let { put(it, 22f, Muted, FontWeight.Medium, 1, x, baseY + 8f * s, bw) }
        }
        y += chartH + 30f * s
    }

    // ---- Body: ranking.
    if (model.rank.isNotEmpty()) {
        val avail = limit - y
        val n = model.rank.size
        val rowH = minOf(avail / n, 240f * s)
        y += ((avail - rowH * n) / 2f).coerceIn(0f, 80f * s)
        val badge = 66f * s
        val countW = 300f * s
        model.rank.forEach { r ->
            val textX = pad + badge + 26f * s
            shapes.add(PlacedShape(ShapeRole.BADGE, rect(pad, y + 4f * s, badge, badge), badge / 2f))
            val badgeRect = rect(pad, y + 4f * s, badge, badge)
            centerIn(put(r.rank.toString(), 36f, Ink, FontWeight.ExtraBold, 1, pad, badgeRect.top, badge), badgeRect)
            var ty = y
            r.name?.let { ty = put(it, 44f, Color.White, FontWeight.Bold, 1, textX, ty, innerWidth - badge - 26f * s - countW - 12f * s, TextAlign.Start).bottom() }
            r.detail?.let { ty = put(it, 28f, Muted, FontWeight.Normal, 1, textX, ty, innerWidth - badge - 26f * s - countW - 12f * s, TextAlign.Start).bottom() }
            put(r.count, 40f, accent, FontWeight.ExtraBold, 1, pad + innerWidth - countW, y + 6f * s, countW, TextAlign.End)
            val trackY = maxOf(ty + 14f * s, y + rowH - 40f * s)
            val h = 16f * s
            shapes.add(PlacedShape(ShapeRole.TRACK, rect(textX, trackY, innerWidth - badge - 26f * s, h), h / 2f))
            shapes.add(PlacedShape(ShapeRole.FILL, rect(textX, trackY, maxOf(h, (innerWidth - badge - 26f * s) * r.fraction), h), h / 2f))
            y += rowH
        }
    }

    // ---- Body: fact tiles. Tries bigger sizes first so a slide with few facts fills the space.
    if (hasTiles) {
        val gap = 22f * s
        val half = (innerWidth - gap) / 2f
        class Cell(val w: Float, val wide: Boolean, val label: PlacedText, val value: PlacedText, val detail: PlacedText?, val notes: PlacedText?, val h: Float)
        fun layRows(k: Float, dry: Boolean): Pair<List<List<Cell>>, Float> {
            val mark = texts.size
            val tilePad = 28f * s * k
            fun cell(t: WrappedTile, wide: Boolean): Cell {
                val w = if (wide) innerWidth else half
                val inner = w - 2 * tilePad
                val label = put(t.label, 28f * k, Muted, FontWeight.Medium, 1, 0f, 0f, inner, TextAlign.Start)
                val value = put(t.value, (if (wide) 50f else 58f) * k, Color.White, FontWeight.Bold, if (wide) 2 else 1, 0f, 0f, inner, TextAlign.Start)
                val detail = t.detail?.let { put(it, 28f * k, Muted, FontWeight.Normal, 1, 0f, 0f, inner, TextAlign.Start) }
                val notes = t.notes.takeIf { it.isNotEmpty() }?.let { put(it.joinToString("  ·  "), 30f * k, accent, FontWeight.SemiBold, 1, 0f, 0f, inner, TextAlign.Start) }
                val h = tilePad * 2 + listOfNotNull(label, value, detail, notes).sumOf { it.layout.size.height.toDouble() }.toFloat()
                return Cell(w, wide, label, value, detail, notes, h)
            }
            val used = BooleanArray(model.tiles.size)
            val rows = ArrayList<List<Cell>>()
            for (i in model.tiles.indices) {
                if (used[i]) continue
                used[i] = true
                val t = model.tiles[i]
                if (t.wide) { rows.add(listOf(cell(t, true))); continue }
                val mate = (i + 1 until model.tiles.size).firstOrNull { !used[it] && !model.tiles[it].wide }
                if (mate != null) { used[mate] = true; rows.add(listOf(cell(t, false), cell(model.tiles[mate], false))) } else rows.add(listOf(cell(t, true)))
            }
            val total = rows.sumOf { r -> r.maxOf { it.h } + gap.toDouble() }.toFloat()
            if (dry) while (texts.size > mark) texts.removeAt(texts.size - 1)
            return rows to total
        }
        val avail = limit - y
        val k = listOf(1.9f, 1.65f, 1.45f, 1.25f, 1.1f, 1f).firstOrNull { layRows(it, true).second <= avail } ?: 1f
        val (rows, _) = layRows(k, false)
        var used = 0f
        val fitting = rows.takeWhile { r -> (used + r.maxOf { it.h } <= avail).also { ok -> if (ok) used += r.maxOf { it.h } + gap } }
        y += ((avail - used) / 2f).coerceIn(0f, 100f * s)
        val tilePad = 28f * s * k
        for (row in fitting) {
            val rowHeight = row.maxOf { it.h }
            row.forEachIndexed { index, cell ->
                val x = pad + index * (half + gap)
                shapes.add(PlacedShape(ShapeRole.TILE, rect(x, y, cell.w, rowHeight), 30f * s))
                var ty = y + tilePad
                val parts = listOfNotNull(cell.label, cell.value, cell.detail, cell.notes)
                parts.forEach { p ->
                    move(p, x + tilePad, ty)
                    ty += p.layout.size.height
                }
            }
            y += rowHeight + gap
        }
        // Texts of tiles that did not fit are removed.
        rows.drop(fitting.size).flatten().flatMap { listOfNotNull(it.label, it.value, it.detail, it.notes) }.forEach { dropped ->
            texts.firstOrNull { it.layout === dropped.layout }?.let { texts.remove(it) }
        }
    }
    return WrappedLayout(texts, shapes, s)
}
