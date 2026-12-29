package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.motion.PlacedStamp
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.motion.CollectorLayout
import io.tripventory.compose.motion.CollectorLayoutTokens
import io.tripventory.compose.motion.CollectorTextMeasurer
import io.tripventory.compose.motion.CollectorTextTokens
import io.tripventory.compose.motion.PlacedEmblem
import io.tripventory.compose.motion.PlacedShape
import io.tripventory.compose.motion.PlacedText
import io.tripventory.compose.motion.ShapeRole

/**
 * Lays [model] out on a [width] x [height] px slide. Everything scales from a 1080 px wide design. Content is stacked from the top: header
 * (logo, name, kind), title or hero figure, then the body (progress bar, chart, ranking or fact tiles) which grows to fill the free
 * space, so a slide with little data is not left empty. Tiles that cannot fit above the footer are dropped from the end.
 */
internal fun layoutWrappedSlide(
    model: WrappedRenderModel, measurer: TextMeasurer, width: Float, height: Float,
    density: Density, direction: LayoutDirection, fonts: FontFamily?
): CollectorLayout {
    val s = CollectorLayoutTokens.scale(width)
    val margin = CollectorLayoutTokens.frameMargin(s)
    val pad = CollectorLayoutTokens.contentPadding(s)
    val innerWidth = width - 2 * pad
    val text = CollectorTextMeasurer(measurer, density, direction, fonts, s)
    val accent = model.palette.accent
    val muted = CollectorTextTokens.Muted
    val closed = CollectorTextTokens.Closed
    val ink = CollectorTextTokens.Ink
    val texts = ArrayList<PlacedText>()
    val shapes = ArrayList<PlacedShape>()

    fun put(
        value: String, px: Float, color: Color, weight: FontWeight, maxLines: Int, x: Float, y: Float, w: Float,
        align: TextAlign = TextAlign.Center, spacing: Float = 0f, fit: Boolean = false
    ): PlacedText = text.place(value, px, color, weight, maxLines, x, y, w, align, spacing, fit).also(texts::add)

    fun fitPx(value: String, px: Float, w: Float, weight: FontWeight, minFactor: Float = 0.5f): Float =
        text.fitPx(value, px, w, weight, minFactor)

    fun PlacedText.bottom() = y + layout.size.height
    fun move(p: PlacedText, nx: Float, ny: Float): PlacedText {
        val moved = PlacedText(p.layout, nx, ny, p.text, p.style, p.width, p.maxLines)
        texts[texts.indexOf(p)] = moved
        return moved
    }
    fun centerIn(p: PlacedText, box: Rect) { move(p, p.x, box.top + (box.height - p.layout.size.height) / 2f) }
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
    centerIn(put("T", 64f, ink, FontWeight.ExtraBold, 1, markRect.left, markRect.top, mark), markRect)
    y += rowH + 30f * s

    val kicker = put(model.kicker.uppercase(), 32f, accent, FontWeight.Bold, 1, 0f, y, innerWidth, TextAlign.Start, 3f, fit = true)
    val pillW = kicker.width + 64f * s
    val pillH = kicker.layout.size.height + 28f * s
    val pillX = (width - pillW) / 2f
    move(kicker, pillX + 32f * s, y + 14f * s)
    shapes.add(PlacedShape(ShapeRole.PILL, rect(pillX, y, pillW, pillH), pillH / 2f))
    y += pillH + 20f * s
    model.badge?.let { y = put(it.uppercase(), 28f, closed, FontWeight.Bold, 2, pad, y, innerWidth, spacing = 2f).bottom() + 10f * s }
    y += 30f * s

    // ---- A single fact (TV-385): the value large, the sentence below, a small Worldmark-style mark in the safe corner.
    model.sentence?.let { sentence ->
        val bottom = CollectorLayoutTokens.bodyBottom(height, s)
        val mark = 76f * s
        val room = bottom - y
        val gap = 36f * s
        fun block(k: Float): List<PlacedText> {
            val parts = ArrayList<PlacedText>()
            model.heroValue?.let {
                parts += put(it, fitPx(it, 210f * k, innerWidth, FontWeight.ExtraBold, 0.4f), accent, FontWeight.ExtraBold, 2, pad, 0f, innerWidth)
            }
            // The longest word sets an upper size, so no language is ever broken in the middle of a word.
            val longest = sentence.split(' ', '\n').maxBy { it.length }
            val sentencePx = fitPx(longest, (if (model.heroValue == null) 76f else 54f) * k, innerWidth, FontWeight.SemiBold, 0.4f)
            parts += put(sentence, sentencePx, Color.White, FontWeight.SemiBold, 14, pad, 0f, innerWidth)
            model.footnote?.let { parts += put(it, 30f * k, muted, FontWeight.Medium, 4, pad, 0f, innerWidth) }
            return parts
        }
        fun total(parts: List<PlacedText>) = parts.sumOf { it.layout.size.height.toDouble() }.toFloat() + gap * (parts.size - 1)
        var parts = emptyList<PlacedText>()
        for (k in listOf(1f, 0.9f, 0.8f, 0.7f, 0.6f, 0.5f)) {
            parts.forEach { texts.remove(it) }
            parts = block(k)
            if (total(parts) <= room && parts.none { it.layout.hasVisualOverflow }) break
        }
        var top = y + ((room - total(parts)) / 2f).coerceAtLeast(0f)
        parts.forEach { part ->
            move(part, pad, top)
            top += part.layout.size.height + gap
        }
        val corner = width - margin - 44f * s - mark
        shapes.add(PlacedShape(ShapeRole.CORNER_MARK, rect(corner, height - margin - 44f * s - mark, mark, mark), mark / 2f))
        shapes.add(PlacedShape(ShapeRole.FOOTER, rect(width / 2f - 24f * s, height - margin - 78f * s, 48f * s, 4f * s), 2f * s))
        return CollectorLayout(texts, shapes, s)
    }

    // ---- Title / hero figure.
    model.title?.let {
        // A display name on a Worldmark template is smaller, so the emblem and the cover tiles keep their room in 4:5.
        y = (if (model.rings.isEmpty()) put(it, 80f, Color.White, FontWeight.ExtraBold, 3, pad, y, innerWidth)
        else put(it, 52f, Color.White, FontWeight.ExtraBold, 2, pad, y, innerWidth)).bottom() + 8f * s
        model.titleDetail?.let { d -> y = put(d, 38f, muted, FontWeight.Medium, 2, pad, y, innerWidth).bottom() + 8f * s }
        y += 14f * s
    }
    model.heroValue?.let { y = put(it, fitPx(it, 168f, innerWidth, FontWeight.ExtraBold, 0.4f), Color.White, FontWeight.ExtraBold, 1, pad, y, innerWidth).bottom() + 2f * s }
    model.heroLabel?.let { y = put(it, 36f, muted, FontWeight.Medium, 2, pad, y, innerWidth).bottom() + 16f * s }
    if (model.heroValue != null || model.title != null) {
        shapes.add(PlacedShape(ShapeRole.RULE, rect(width / 2f - 40f * s, y, 80f * s, 6f * s), 3f * s))
        y += 6f * s
    }
    y += 34f * s

    val limit = CollectorLayoutTokens.bodyBottom(height, s)
    shapes.add(PlacedShape(ShapeRole.FOOTER, rect(width / 2f - 24f * s, height - margin - 78f * s, 48f * s, 4f * s), 2f * s))

    if (model.stamps.isNotEmpty()) {
        val count = model.stamps.size
        val columns = when {
            count == 1 || (count == 2 && height > width * 1.5f) -> 1
            count >= 5 && height < width * 1.5f -> 3
            else -> 2
        }
        val rows = (count + columns - 1) / columns
        val cellWidth = innerWidth / columns
        val cellHeight = (limit - y) / rows
        val captionPx = if (columns == 3) 34f else 40f
        val captions = model.stamps.map {
            put(it.name, captionPx, Color.White, FontWeight.Bold, 2, 0f, 0f, cellWidth - 24f * s)
        }
        val captionHeight = captions.maxOf { it.layout.size.height }
        val side = minOf(cellWidth - 48f * s, cellHeight - captionHeight - 60f * s).coerceAtLeast(0f)
        val stamps = model.stamps.mapIndexed { i, stamp ->
            val row = i / columns
            val rowSize = minOf(columns, count - row * columns)
            val cx = width / 2f + (i % columns + 0.5f - rowSize / 2f) * cellWidth
            val top = y + row * cellHeight + (cellHeight - side - captionHeight - 20f * s) / 2f
            move(captions[i], cx - captions[i].width / 2f, top + side + 20f * s)
            val box = rect(cx - side / 2f, top, side, side)
            // Use the same LOD at both resolutions, based on the 264 dp phone preview.
            PlacedStamp(box, stamp.mark.copy(size = (side / width * 264f).dp), stamp.drawing)
        }
        return CollectorLayout(texts, shapes, s, stamps = stamps)
    }

    if (model.atlasFacts) {
        // Keep every uncertainty label in 4:5, even when a long place name needs two lines.
        val rows = model.tiles.sortedBy { it.wide }
        val unit = minOf(230f * s, (limit - y) / (rows.size + rows.count { it.wide } * 0.6f))
        val used = unit * (rows.size + rows.count { it.wide } * 0.6f)
        y += (limit - y - used) / 2f
        for (tile in rows) {
            val h = unit * if (tile.wide) 1.6f else 1f
            if (tile.wide) {
                val label = put(tile.label, 34f, accent, FontWeight.Medium, 1, pad, 0f, innerWidth)
                val px = fitPx(tile.value, 62f, innerWidth, FontWeight.Bold, 0.68f)
                val value = put(tile.value, px, Color.White, FontWeight.Bold, 2, pad, 0f, innerWidth)
                val top = y + (h - label.layout.size.height - value.layout.size.height - 8f * s) / 2f
                move(label, pad, top)
                move(value, pad, top + label.layout.size.height + 8f * s)
            } else {
                val box = rect(pad, y + 7f * s, innerWidth, h - 14f * s)
                shapes.add(PlacedShape(ShapeRole.TILE, box, 24f * s))
                val labelWidth = innerWidth * 0.68f
                val px = fitPx(tile.label, 42f, labelWidth, FontWeight.Medium, 0.7f)
                centerIn(put(tile.label, px, Color.White, FontWeight.Medium, 2, pad + 32f * s, y, labelWidth, TextAlign.Start), box)
                val numberWidth = innerWidth * 0.22f
                val numPx = fitPx(tile.value, 68f, numberWidth, FontWeight.ExtraBold)
                centerIn(put(tile.value, numPx, accent, FontWeight.ExtraBold, 1, width - pad - numberWidth - 32f * s,
                    y, numberWidth, TextAlign.End), box)
            }
            y += h
        }
        return CollectorLayout(texts, shapes, s)
    }

    // ---- Body: the Worldmark emblem (TV-351), then its legend; Atlas Cover tiles follow in the remaining space.
    var emblem: PlacedEmblem? = null
    fun placeEmblem(tileRoom: Float) {
        if (model.rings.isEmpty()) return
        // The legend is measured first, so the emblem only takes what is left (it shrinks rather than push the legend past the footer).
        val legend = model.legend?.let { put(it, 30f, muted, FontWeight.Medium, 4, pad, 0f, innerWidth) }
        val legendH = legend?.let { it.layout.size.height + 46f * s } ?: 0f
        val room = limit - y - legendH - tileRoom - (if (legend == null) 30f * s else 0f)
        val diameter = minOf(innerWidth, room).coerceAtLeast(0f)
        emblem = if (diameter >= 60f * s) PlacedEmblem(width / 2f, y + diameter / 2f, diameter / 2f, model.rings) else null
        if (emblem != null) y += diameter + 30f * s
        legend?.let { y = move(it, pad, y).bottom() + 16f * s }
    }

    if (model.tiles.isEmpty()) placeEmblem(0f)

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
            if (bar.value > 0) {
                val v = bar.value.toString()
                put(v, fitPx(v, 24f, bw + gap, FontWeight.Bold, 0.6f), Color.White, FontWeight.Bold, 1, x - gap / 2f, baseY - h - valueH + 6f * s, bw + gap)
            }
            bar.label?.let {
                // Four-digit years become ’24 when the columns are narrow.
                val text = if (bw < 64f * s && it.length == 4 && it.all(Char::isDigit)) "’" + it.takeLast(2) else it
                put(text, fitPx(text, 22f, bw + gap, FontWeight.Medium, 0.6f), muted, FontWeight.Medium, 1, x - gap / 2f, baseY + 8f * s, bw + gap)
            }
        }
        y += chartH + 30f * s
    }

    // ---- Body: ranking. Each row is one block (name and count on a line, the bar right under it) centred in its slot.
    if (model.rank.isNotEmpty()) {
        val avail = limit - y
        val n = model.rank.size
        val rowH = minOf(avail / n, 210f * s)
        y += ((avail - rowH * n) / 2f).coerceAtLeast(0f)
        val badge = 66f * s
        val gapX = 26f * s
        val textX = pad + badge + gapX
        val textW = innerWidth - badge - gapX
        val barH = 16f * s
        model.rank.forEach { r ->
            val count = put(r.count, fitPx(r.count, 40f, textW * 0.45f, FontWeight.ExtraBold, 0.6f), accent, FontWeight.ExtraBold, 1, 0f, 0f, textW, TextAlign.End, fit = true)
            val nameW = textW - count.width - 24f * s
            val name = r.name?.let { put(it, fitPx(it, 44f, nameW, FontWeight.Bold, 0.6f), Color.White, FontWeight.Bold, 1, textX, 0f, nameW, TextAlign.Start) }
            val detail = r.detail?.let { put(it, 28f, muted, FontWeight.Normal, 1, textX, 0f, nameW, TextAlign.Start) }
            val lineH = maxOf(name?.layout?.size?.height ?: 0, count.layout.size.height).toFloat()
            val blockH = lineH + (detail?.layout?.size?.height ?: 0) + 18f * s + barH
            val top = y + (rowH - blockH) / 2f
            name?.let { move(it, textX, top + (lineH - it.layout.size.height) / 2f) }
            move(count, pad + innerWidth - count.width, top + (lineH - count.layout.size.height) / 2f)
            val afterLine = top + lineH
            detail?.let { move(it, textX, afterLine) }
            val barY = afterLine + (detail?.layout?.size?.height ?: 0) + 18f * s
            val badgeRect = rect(pad, top + (blockH - badge) / 2f, badge, badge)
            shapes.add(PlacedShape(ShapeRole.BADGE, badgeRect, badge / 2f))
            centerIn(put(r.rank.toString(), 36f, ink, FontWeight.ExtraBold, 1, badgeRect.left, badgeRect.top, badge), badgeRect)
            shapes.add(PlacedShape(ShapeRole.TRACK, rect(textX, barY, textW, barH), barH / 2f))
            shapes.add(PlacedShape(ShapeRole.FILL, rect(textX, barY, maxOf(barH, textW * r.fraction), barH), barH / 2f))
            y += rowH
        }
    }

    // ---- Body: fact tiles, centred. Bigger sizes are tried first so a slide with few facts fills the space; text shrinks to fit a tile
    // instead of being cut off, and a row shares one size so neighbours look even.
    if (hasTiles) {
        val gap = 22f * s
        val half = (innerWidth - gap) / 2f
        class Cell(val w: Float, val parts: List<PlacedText>, val h: Float)
        // Rows are planned once: wide tiles on their own, other tiles in pairs.
        val plan = ArrayList<List<Pair<WrappedTile, Boolean>>>()
        run {
            val taken = BooleanArray(model.tiles.size)
            for (i in model.tiles.indices) {
                if (taken[i]) continue
                taken[i] = true
                val t = model.tiles[i]
                if (t.wide) { plan.add(listOf(t to true)); continue }
                val mate = (i + 1 until model.tiles.size).firstOrNull { !taken[it] && !model.tiles[it].wide }
                if (mate != null) { taken[mate] = true; plan.add(listOf(t to false, model.tiles[mate] to false)) } else plan.add(listOf(t to true))
            }
        }
        fun layRows(k: Float, dry: Boolean): Pair<List<List<Cell>>, Float> {
            val mark = texts.size
            val tilePad = 28f * s * minOf(k, 1.5f)
            val small = minOf(k, 1.45f)
            val rows = plan.map { row ->
                val widths = row.map { (if (it.second) innerWidth else half) - 2 * tilePad }
                val labelPx = row.indices.minOf { i -> maxOf(fitPx(row[i].first.label, 28f * small, widths[i], FontWeight.Medium), 28f * small * 0.72f) }
                val valueBase = (if (row.size == 1 && row[0].second) 50f else 58f) * k
                val valuePx = row.indices.minOf { i ->
                    val fitted = fitPx(row[i].first.value, valueBase, widths[i], FontWeight.Bold, 0.5f)
                    if (row[i].second) maxOf(fitted, valueBase * 0.75f) else fitted
                }
                val detailPx = row.indices.minOf { i -> row[i].first.detail?.let { fitPx(it, 28f * small, widths[i], FontWeight.Normal, 0.7f) } ?: 28f * small }
                row.mapIndexed { i, (t, wide) ->
                    val w = if (wide) innerWidth else half
                    val c = TextAlign.Center
                    val parts = listOfNotNull(
                        put(t.label, labelPx, muted, FontWeight.Medium, 2, 0f, 0f, widths[i], c),
                        put(t.value, valuePx, Color.White, FontWeight.Bold, if (wide) 2 else 1, 0f, 0f, widths[i], c),
                        t.detail?.let { put(it, detailPx, muted, FontWeight.Normal, 1, 0f, 0f, widths[i], c) },
                        t.notes.takeIf { it.isNotEmpty() }?.let { put(it.joinToString("  ·  "), 30f * small, accent, FontWeight.SemiBold, 2, 0f, 0f, widths[i], c) }
                    )
                    Cell(w, parts, tilePad * 2 + parts.sumOf { it.layout.size.height.toDouble() }.toFloat() + 6f * s * (parts.size - 1))
                }
            }
            val total = rows.sumOf { r -> r.maxOf { it.h } + gap.toDouble() }.toFloat()
            if (dry) while (texts.size > mark) texts.removeAt(texts.size - 1)
            return rows to total
        }
        // Measure the actual rows, including localized labels, before assigning the emblem its space.
        placeEmblem(if (model.rings.isEmpty()) 0f else layRows(1f, true).second)
        val avail = limit - y
        val k = listOf(1.9f, 1.65f, 1.45f, 1.25f, 1.1f, 1f).firstOrNull { layRows(it, true).second <= avail } ?: 1f
        val (rows, _) = layRows(k, false)
        var used = 0f
        val fitting = rows.takeWhile { r -> (used + r.maxOf { it.h } <= avail).also { ok -> if (ok) used += r.maxOf { it.h } + gap } }
        // Spread spare height over the tiles (up to a limit) and centre the rest.
        val spare = (avail - used).coerceAtLeast(0f)
        val stretch = if (fitting.isEmpty()) 0f else minOf(spare / fitting.size, 80f * s)
        y += ((spare - stretch * fitting.size) / 2f).coerceIn(0f, 100f * s)
        for (row in fitting) {
            val rowHeight = row.maxOf { it.h } + stretch
            row.forEachIndexed { index, cell ->
                val x = pad + index * (half + gap)
                shapes.add(PlacedShape(ShapeRole.TILE, rect(x, y, cell.w, rowHeight), 30f * s))
                val content = cell.parts.sumOf { it.layout.size.height.toDouble() }.toFloat() + 6f * s * (cell.parts.size - 1)
                var ty = y + (rowHeight - content) / 2f
                cell.parts.forEach { p ->
                    move(p, x + (cell.w - p.width) / 2f, ty)
                    ty += p.layout.size.height + 6f * s
                }
            }
            y += rowHeight + gap
        }
        // Texts of tiles that did not fit are removed.
        rows.drop(fitting.size).flatten().flatMap { it.parts }.forEach { dropped ->
            texts.firstOrNull { it.layout === dropped.layout }?.let { texts.remove(it) }
        }
    }
    return CollectorLayout(texts, shapes, s, emblem)
}
