package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.accent
import io.tripventory.compose.labelKey
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedDomain
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedSlide
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.domain.wrapped.WrappedValue

/** One label/value row of a slide, already localized. */
internal data class WrappedRow(val label: String, val value: String)

/**
 * A slide with every string resolved, so drawing needs no locale. [heroLabel] and [heroValue] are the big figure; a Collector Card puts
 * its rarity there. [accent] is the rarity colour.
 */
internal data class WrappedRenderModel(
    val title: String,
    val heroLabel: String?,
    val heroValue: String?,
    val rows: List<WrappedRow>,
    val accent: Color,
    val vaultedLabel: String?,
    val brand: String
)

internal fun WrappedDomain.labelKey(): String = when (this) {
    WrappedDomain.COUNTRY -> UiTextAchievements.DOMAIN_COUNTRIES
    WrappedDomain.AIRPORT -> UiTextAchievements.DOMAIN_AIRPORTS
    WrappedDomain.LANDMARK -> UiTextAchievements.DOMAIN_LANDMARKS
    WrappedDomain.CAPITAL -> UiTextAchievements.DOMAIN_CAPITALS
    WrappedDomain.AIRCRAFT -> UiTextAchievements.DOMAIN_AIRCRAFT
    WrappedDomain.SET -> UiTextWrapped.DOMAIN_SET
}

internal fun WrappedSlideKind.titleKey(): String = "wrapped.kind." + name.lowercase()

internal fun WrappedValue.format(strings: UiStrings): String = when (this) {
    is WrappedValue.Count -> strings.integer(value)
    is WrappedValue.Kilometres -> strings.text(UiTextWrapped.KM, strings.integer(value))
    is WrappedValue.Year -> value.toString()
    is WrappedValue.Text -> value
    is WrappedValue.TextKey -> strings.text(key)
    is WrappedValue.Tier -> strings.text(tier.labelKey())
    is WrappedValue.Progress -> strings.text(UiTextWrapped.PROGRESS, strings.integer(collected.toLong()), strings.integer(total.toLong()))
}

internal fun WrappedSlide.toRenderModel(strings: UiStrings): WrappedRenderModel {
    val accent = (tier ?: RarityTier.COMMON).accent()
    val brand = strings.text(UiTextWrapped.BRAND)
    val vaultedLabel = if (vaulted) strings.text(UiTextWrapped.VAULTED) else null
    if (kind == WrappedSlideKind.COLLECTOR_CARD) {
        val tierLine = lines.firstOrNull { it.value is WrappedValue.Tier }
        val nameLine = lines.firstOrNull { it.value !is WrappedValue.Tier }
        return WrappedRenderModel(
            title = domain?.let { strings.text(it.labelKey()) } ?: strings.text(kind.titleKey()),
            heroLabel = null,
            heroValue = tierLine?.value?.format(strings) ?: vaultedLabel,
            rows = listOfNotNull(nameLine?.let { WrappedRow("", it.value.format(strings)) }),
            accent = accent, vaultedLabel = vaultedLabel.takeIf { tierLine != null }, brand = brand
        )
    }
    val hero = lines.firstOrNull()
    return WrappedRenderModel(
        title = strings.text(kind.titleKey()),
        heroLabel = hero?.let { strings.text(it.labelKey) },
        heroValue = hero?.value?.format(strings),
        rows = lines.drop(1).map { WrappedRow(strings.text(it.labelKey), it.value.format(strings)) },
        accent = accent, vaultedLabel = vaultedLabel, brand = brand
    )
}

private val InkTop = Color(0xFF0B1220)
private val InkBottom = Color(0xFF1B2540)
private val Muted = Color(0xFFB4BED0)

/**
 * Draws a slide filling the receiver's size; everything scales from a 1080 px wide design so the on-screen preview and the
 * full-size export are the same picture. Rows that do not fit above the footer are dropped from the bottom (never squeezed).
 */
internal fun DrawScope.drawWrappedSlide(model: WrappedRenderModel, measurer: TextMeasurer) {
    val s = size.width / 1080f
    fun sp(px: Float): TextUnit = (px * s).toSp()
    fun text(value: String, px: Float, color: Color, weight: FontWeight, maxLines: Int = 2) = measurer.measure(
        value,
        TextStyle(color = color, fontSize = sp(px), fontWeight = weight, textAlign = TextAlign.Center),
        overflow = TextOverflow.Ellipsis,
        maxLines = maxLines,
        layoutDirection = layoutDirection,
        // The measurer's own density is the screen's; measuring with this scope's keeps the 1:1 export identical to the preview.
        density = this,
        constraints = Constraints(maxWidth = (size.width - 160f * s).toInt().coerceAtLeast(1))
    )
    fun centered(layout: androidx.compose.ui.text.TextLayoutResult, y: Float): Float {
        drawText(layout, topLeft = Offset((size.width - layout.size.width) / 2f, y))
        return y + layout.size.height
    }

    drawRect(Brush.verticalGradient(listOf(InkTop, InkBottom)))
    drawCircle(
        Brush.radialGradient(listOf(model.accent.copy(alpha = 0.55f), Color.Transparent), center = Offset(size.width / 2f, size.height * 0.3f), radius = size.width * 0.9f),
        radius = size.width * 0.9f, center = Offset(size.width / 2f, size.height * 0.3f)
    )
    drawRoundRect(model.accent, Offset(40f * s, 40f * s), Size(size.width - 80f * s, size.height - 80f * s), androidx.compose.ui.geometry.CornerRadius(48f * s), style = Stroke(10f * s))

    var y = 130f * s
    y = centered(text(model.title.uppercase(), 46f, model.accent, FontWeight.Bold), y) + 24f * s
    model.vaultedLabel?.let { y = centered(text(it.uppercase(), 36f, Color(0xFFF2A100), FontWeight.Bold, 1), y) + 24f * s }
    y += size.height * 0.06f
    model.heroValue?.let { y = centered(text(it, 150f, Color.White, FontWeight.Black, 2), y) + 12f * s }
    model.heroLabel?.let { y = centered(text(it, 40f, Muted, FontWeight.Medium, 2), y) }
    y += 70f * s

    val limit = size.height - 190f * s
    for (row in model.rows) {
        val label = if (row.label.isEmpty()) null else text(row.label, 32f, Muted, FontWeight.Medium, 1)
        val value = text(row.value, if (label == null) 72f else 54f, Color.White, FontWeight.Bold, 2)
        val height = (label?.size?.height ?: 0) + value.size.height + 36f * s
        if (y + height > limit) break
        label?.let { y = centered(it, y) }
        y = centered(value, y) + 36f * s
    }
    centered(text(model.brand.uppercase(), 34f, Muted, FontWeight.SemiBold, 1), size.height - 130f * s)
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
