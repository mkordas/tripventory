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
import androidx.compose.ui.text.font.FontFamily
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

internal data class RankRow(val rank: Int, val name: String?, val detail: String?, val count: String, val fraction: Float)

internal data class BarRow(val label: String?, val value: Long)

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
    val rank: List<RankRow> = emptyList(),
    val bars: List<BarRow> = emptyList(),
    /** 0..1 progress of a world set, drawn as a bar. */
    val progress: Float? = null,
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
    WrappedSlideKind.DISTANCE -> WrappedPalette(Color(0xFF0B1B2B), Color(0xFF1D3F5E), Color(0xFF67E8F9))
    WrappedSlideKind.FLIGHTS_BY_MONTH -> WrappedPalette(Color(0xFF0A2318), Color(0xFF14532D), Color(0xFFA3E635))
    WrappedSlideKind.FLIGHTS_BY_YEAR -> WrappedPalette(Color(0xFF1F1A08), Color(0xFF4A3B0E), Color(0xFFFACC15))
    WrappedSlideKind.TOP_ROUTES -> WrappedPalette(Color(0xFF2A120D), Color(0xFF5C2417), Color(0xFFFF9A76))
    WrappedSlideKind.TOP_AIRPORTS -> WrappedPalette(Color(0xFF111C2E), Color(0xFF283A5E), Color(0xFF93C5FD))
    WrappedSlideKind.TOP_AIRLINES -> WrappedPalette(Color(0xFF1C1B0E), Color(0xFF45431A), Color(0xFFE5E05A))
    WrappedSlideKind.TOP_AIRCRAFT -> WrappedPalette(Color(0xFF0E2430), Color(0xFF1D5A73), Color(0xFF7DD3FC))
    WrappedSlideKind.YEAR_VS_LAST -> WrappedPalette(Color(0xFF081F2E), Color(0xFF17566B), Color(0xFF4ADE80))
    WrappedSlideKind.MONTH_PATTERN -> WrappedPalette(Color(0xFF0E1236), Color(0xFF2D3A8C), Color(0xFF93A8FF))
    WrappedSlideKind.FLIGHT_LENGTHS -> WrappedPalette(Color(0xFF101820), Color(0xFF2B3B4A), Color(0xFFBEF264))
    WrappedSlideKind.TOP_LONGEST -> WrappedPalette(Color(0xFF14102E), Color(0xFF352A70), Color(0xFFFFD166))
    WrappedSlideKind.TOP_COUNTRIES -> WrappedPalette(Color(0xFF1A1236), Color(0xFF3B2A78), Color(0xFFC4B5FD))
    WrappedSlideKind.AROUND_THE_GLOBE -> WrappedPalette(Color(0xFF04262B), Color(0xFF0B5560), Color(0xFFFB923C))
    WrappedSlideKind.HABITS -> WrappedPalette(Color(0xFF0F2A1D), Color(0xFF1F6B4A), Color(0xFFFDE047))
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
            val progress = (hero?.value as? WrappedValue.Progress)?.let { if (it.total > 0) it.collected.toFloat() / it.total else null }
            WrappedRenderModel(
                kicker = strings.text(kind.titleKey()), title = subjectText, titleDetail = null,
                heroValue = hero?.value?.format(strings), heroLabel = hero?.let { strings.text(it.labelKey) },
                tiles = lines.drop(1).map { it.tile(strings) }, progress = progress, palette = palette, badge = badge, brand = brand
            )
        }
        else -> {
            val hero = lines.firstOrNull()
            val topCount = ranking.maxOfOrNull { it.count }?.coerceAtLeast(1L) ?: 1L
            WrappedRenderModel(
                kicker = strings.text(kind.titleKey()), title = null, titleDetail = null,
                heroValue = hero?.value?.format(strings), heroLabel = hero?.let { strings.text(it.labelKey) },
                tiles = lines.drop(1).map { it.tile(strings) },
                rank = ranking.mapIndexed { i, r -> RankRow(i + 1, r.name, r.detail, strings.text(r.unitKey, strings.integer(r.count)), r.count.toFloat() / topCount) },
                bars = chart.map { BarRow(it.label?.format(strings)?.let { l -> if (it.label is WrappedValue.Month) strings.shortMonthName((it.label as WrappedValue.Month).month) else l }, it.value) },
                palette = palette, badge = badge, brand = brand
            )
        }
    }
}

/** Draws the background decoration and every placed shape of [layout]; with [drawTexts] also the texts (the export does, the preview overlays real text). */
internal fun DrawScope.drawWrappedSlide(model: WrappedRenderModel, layout: WrappedLayout, drawTexts: Boolean) {
    val s = layout.scale
    val margin = 40f * s
    val accent = model.palette.accent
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
        drawPath(path, accent.copy(alpha = 0.22f), style = Stroke(3f * s, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f * s, 14f * s))))
    }
    drawRoundRect(Brush.verticalGradient(listOf(accent.copy(alpha = 0.9f), accent.copy(alpha = 0.25f))), Offset(margin, margin), Size(frame.width, frame.height), CornerRadius(56f * s), style = Stroke(5f * s))
    layout.shapes.forEach { shape ->
        val r = shape.rect
        val radius = CornerRadius(shape.radius)
        when (shape.role) {
            ShapeRole.LOGO -> drawRoundRect(Brush.linearGradient(listOf(Color.White, accent), r.topLeft, r.bottomRight), r.topLeft, r.size, radius)
            ShapeRole.PILL -> {
                drawRoundRect(accent.copy(alpha = 0.14f), r.topLeft, r.size, radius)
                drawRoundRect(accent.copy(alpha = 0.7f), r.topLeft, r.size, radius, style = Stroke(2f * s))
            }
            ShapeRole.RULE -> drawRoundRect(accent, r.topLeft, r.size, radius)
            ShapeRole.TILE -> {
                drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.05f)), startY = r.top, endY = r.bottom), r.topLeft, r.size, radius)
                drawRoundRect(accent.copy(alpha = 0.22f), r.topLeft, r.size, radius, style = Stroke(2f * s))
            }
            ShapeRole.TRACK -> drawRoundRect(Color.White.copy(alpha = 0.12f), r.topLeft, r.size, radius)
            ShapeRole.FILL -> drawRoundRect(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.65f), accent), startX = r.left, endX = r.right), r.topLeft, r.size, radius)
            ShapeRole.BADGE -> drawRoundRect(accent, r.topLeft, r.size, radius)
            ShapeRole.BAR -> drawRoundRect(accent.copy(alpha = 0.45f), r.topLeft, r.size, radius)
            ShapeRole.BAR_TOP -> drawRoundRect(Brush.verticalGradient(listOf(accent, accent.copy(alpha = 0.7f)), startY = r.top, endY = r.bottom), r.topLeft, r.size, radius)
            ShapeRole.FOOTER -> drawRoundRect(accent.copy(alpha = 0.4f), r.topLeft, r.size, radius)
        }
    }
    if (drawTexts) layout.texts.forEach { drawText(it.layout, topLeft = Offset(it.x, it.y)) }
}

/**
 * Renders [model] offscreen at the exact pixel size of [format] and returns the bitmap. Uses a 1:1 density, so the result does not
 * depend on the screen it is made on; the same layout as the on-screen preview.
 */
internal fun renderWrappedBitmap(model: WrappedRenderModel, format: WrappedFormat, measurer: TextMeasurer, fonts: FontFamily?): ImageBitmap {
    val bitmap = ImageBitmap(format.widthPx, format.heightPx)
    val density = Density(1f, 1f)
    val layout = layoutWrappedSlide(model, measurer, format.widthPx.toFloat(), format.heightPx.toFloat(), density, LayoutDirection.Ltr, fonts)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(format.widthPx.toFloat(), format.heightPx.toFloat())) {
        drawWrappedSlide(model, layout, drawTexts = true)
    }
    return bitmap
}
