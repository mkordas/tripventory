package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.art.PlaceArtStore
import io.tripventory.compose.explore.emblem
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.motion.CollectorMark
import io.tripventory.compose.motion.CollectorPalette
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.compose.motion.drawCollectorCard
import io.tripventory.shared.domain.wrapped.AtlasRing
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import io.tripventory.shared.domain.wrapped.WrappedDomain
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedLine
import io.tripventory.shared.domain.wrapped.WrappedSlide
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.domain.wrapped.WrappedValue

internal data class StampCaption(val name: String, val mark: CollectorMark.Place, val drawing: PlaceArtDrawing? = null)

internal suspend fun WrappedRenderModel.resolveArt(store: PlaceArtStore): WrappedRenderModel =
    if (stamps.isEmpty()) this else copy(stamps = stamps.map { it.copy(drawing = store.get(it.mark.artKey)) })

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
    val palette: CollectorPalette,
    val badge: String?,
    val brand: String,
    /** Worldmark rings of the Worldmark and Atlas Cover templates, with the legend printed under the emblem. */
    val rings: List<AtlasRing> = emptyList(),
    val legend: String? = null,
    val atlasFacts: Boolean = false,
    val stamps: List<StampCaption> = emptyList(),
    /** A single-fact card (TV-385): the sentence under [heroValue], with an optional caveat line. */
    val sentence: String? = null,
    val footnote: String? = null,
)

/** Longest display name printed on a Worldmark template. */
internal const val DISPLAY_NAME_MAX = 40

internal fun WrappedDomain.labelKey(): String = "wrapped.domain." + name.lowercase()

internal fun WrappedSlideKind.titleKey(): String = "wrapped.kind." + name.lowercase()

internal fun WrappedValue.format(strings: UiStrings): String = when (this) {
    is WrappedValue.Count -> strings.integer(value)
    is WrappedValue.Kilometres -> strings.text(UiTextWrapped.KM, strings.integer(value))
    is WrappedValue.Decimal -> strings.decimal(value, 1)
    is WrappedValue.Percent -> strings.text(UiTextWrapped.PERCENT, value)
    is WrappedValue.Year -> value.toString()
    is WrappedValue.DateRange -> if (start == end) strings.date(start.toString()) else "${strings.date(start.toString())} – ${strings.date(end.toString())}"
    is WrappedValue.Month -> strings.monthName(month) + (year?.let { " $it" } ?: "")
    is WrappedValue.Text -> value
    is WrappedValue.TextKey -> strings.text(key)
    is WrappedValue.Counted -> countedLabel(strings, unitKey, value)
    is WrappedValue.Progress -> strings.text(UiTextWrapped.PROGRESS, strings.integer(collected.toLong()), strings.integer(total.toLong()))
    is WrappedValue.Duration -> io.tripventory.compose.airTime(strings, minutes)
    is WrappedValue.AtLeast -> strings.text(io.tripventory.compose.UiTextWorld.OVERVIEW_STATS_AT_LEAST, inner.format(strings))
}


private fun countedLabel(strings: UiStrings, key: String, count: Long): String =
    strings.text(
        if (key == "wrapped.note.flights" || key == "wrapped.note.new_count") {
            key + io.tripventory.compose.countNounForm(strings.language.code, count)
        } else key,
        strings.integer(count)
    )

private fun WrappedLine.displayLabel(strings: UiStrings): String {
    val count = value as? WrappedValue.Count
    return strings.text(if (labelKey == "wrapped.line.flights" && count != null) labelKey + io.tripventory.compose.countNounForm(strings.language.code, count.value) else labelKey)
}

private fun WrappedLine.tile(strings: UiStrings) = WrappedTile(
    label = displayLabel(strings), value = value.format(strings), detail = detail,
    notes = notes.map { it.value.format(strings) },
    wide = value is WrappedValue.Text || value is WrappedValue.TextKey || value is WrappedValue.AtLeast
)

/** The achievement catalogue owns all collection title keys. Older Wrapped cards intentionally use
 * shorter local aliases when available; newly added families must never require duplicate translations.
 * A missing title in an older offline app falls back to a safe generic name rather than a raw key.
 */
internal fun wrappedCollectionTitle(key: String, strings: UiStrings): String {
    if (key.startsWith("achievement.family.") && key.endsWith(".title")) {
        val familyId = key.removePrefix("achievement.family.").removeSuffix(".title")
        val alias = "wrapped.set.$familyId"
        strings.text(alias).takeIf { it != alias }?.let { return it }
    }
    return strings.text(key).takeIf { it != key } ?: strings.text("wrapped.line.set_name")
}

/** [displayName] is an optional, session-only title for the Worldmark templates; it is never part of a file name or a slide. */
internal fun WrappedSlide.toRenderModel(strings: UiStrings, displayName: String? = null, coverDomains: Set<AtlasRingDomain>? = null): WrappedRenderModel {
    val palette = kind.palette()
    val brand = strings.text(UiTextWrapped.BRAND)
    val badge = if (vaulted) strings.text(UiTextWrapped.CLOSED) else null
    val subjectText = subject?.value?.let { value ->
        if (kind == WrappedSlideKind.WORLD_SET_MILESTONE && value is WrappedValue.TextKey) {
            wrappedCollectionTitle(value.key, strings)
        } else value.format(strings)
    }
    return when (kind) {
        WrappedSlideKind.EXPLORE, WrappedSlideKind.STAMP_SHEET -> {
            val sheet = kind == WrappedSlideKind.STAMP_SHEET
            val hero = lines.firstOrNull()
            val page = (hero?.value as? WrappedValue.Progress)?.takeIf { it.total > 1 }?.format(strings)
            WrappedRenderModel(
                kicker = listOfNotNull(strings.text(kind.titleKey()), page).joinToString(" · "),
                title = null, titleDetail = null, badge = subjectText, brand = brand, palette = palette,
                heroValue = if (sheet) null else hero?.value?.format(strings),
                heroLabel = if (sheet) null else hero?.displayLabel(strings),
                tiles = lines.drop(1).map { it.tile(strings) }, atlasFacts = !sheet,
                stamps = stamps.map { stamp ->
                    val category = CollectibleCategory.fromPlaceCode(stamp.categoryCode)
                        ?: stamp.unescoKind?.emblem() ?: CollectibleCategory.LANDMARK
                    StampCaption(stamp.name, CollectorMark.Place(stamp.artKey, category = category, rarity = stamp.rarity))
                },
            )
        }
        WrappedSlideKind.COLLECTOR_CARD -> WrappedRenderModel(
            kicker = domain?.let { strings.text(it.labelKey()) } ?: strings.text(kind.titleKey()),
            title = subjectText ?: strings.text(kind.titleKey()), titleDetail = subject?.detail,
            heroValue = null, heroLabel = null, tiles = lines.map { it.tile(strings) }, palette = palette, badge = badge, brand = brand
        )
        WrappedSlideKind.WORLDMARK, WrappedSlideKind.ATLAS_COVER -> WrappedRenderModel(
            kicker = strings.text(kind.titleKey()), title = displayName?.trim()?.let(::limitWorldmarkName)?.ifEmpty { null }, titleDetail = null,
            heroValue = null, heroLabel = null, tiles = if (kind == WrappedSlideKind.ATLAS_COVER) coverLines(this, coverDomains).map { it.tile(strings) } else emptyList(),
            palette = palette, badge = null, brand = brand, rings = rings,
            legend = if (kind == WrappedSlideKind.WORLDMARK) strings.text(UiTextWrapped.WORLDMARK_LEGEND) else null
        )
        WrappedSlideKind.WORLD_SET_MILESTONE -> {
            val hero = lines.firstOrNull()
            val progress = (hero?.value as? WrappedValue.Progress)?.let { if (it.total > 0) it.collected.toFloat() / it.total else null }
            WrappedRenderModel(
                kicker = strings.text(kind.titleKey()), title = subjectText, titleDetail = null,
                heroValue = hero?.value?.format(strings), heroLabel = hero?.displayLabel(strings),
                tiles = lines.drop(1).map { it.tile(strings) }, progress = progress, palette = palette, badge = badge, brand = brand
            )
        }
        else -> {
            // A journey deck is titled with its dates ("Your journey · 3 May – 5 May"); with dates hidden it is just "Your journey".
            val period = (lines.firstOrNull { it.value is WrappedValue.DateRange }?.value as? WrappedValue.DateRange)?.takeIf { kind == WrappedSlideKind.JOURNEY_PASSPORT }
            val title = period?.let { strings.text(UiTextWrapped.JOURNEY_TITLE, it.format(strings)) } ?: strings.text(kind.titleKey())
            val kicker = if (timedFlightSubset) "$title · ${strings.text("wrapped.scope.recordedTimes")}" else title
            // The dates already sit in the title, so the hero is the first other figure.
            val recordsStartLine = if (kind == WrappedSlideKind.YEAR_DISCOVERIES) {
                lines.firstOrNull { it.labelKey == "wrapped.slide.year_discoveries.records_start" }
            } else null
            val body = when (kind) {
                WrappedSlideKind.JOURNEY_PASSPORT -> lines.filter { it.value !is WrappedValue.DateRange }
                WrappedSlideKind.YEAR_DISCOVERIES -> lines.filter { it.labelKey != "wrapped.slide.year_discoveries.records_start" }
                else -> lines
            }
            val hero = body.firstOrNull()
            val topCount = ranking.maxOfOrNull { it.count }?.coerceAtLeast(1L) ?: 1L
            val heroProgress = (hero?.value as? WrappedValue.Progress)?.let { if (it.total > 0) it.collected.toFloat() / it.total else null }
            val heroLabelText = if (recordsStartLine != null) {
                strings.text("wrapped.slide.year_discoveries.records_start", recordsStartLine.value.format(strings))
            } else {
                hero?.displayLabel(strings)
            }
            WrappedRenderModel(
                kicker = kicker, title = null, titleDetail = null,
                heroValue = hero?.value?.format(strings), heroLabel = heroLabelText,
                tiles = body.drop(1).map { it.tile(strings) },
                rank = ranking.mapIndexed { i, r ->
                    val name = r.nameKey?.let { key ->
                        if (kind == WrappedSlideKind.CLOSEST_SETS) wrappedCollectionTitle(key, strings) else strings.text(key)
                    } ?: r.name
                    RankRow(i + 1, name, r.detail, countedLabel(strings, r.unitKey, r.count),
                        r.fraction ?: (r.count.toFloat() / topCount))
                },
                bars = chart.map { BarRow(it.label?.format(strings)?.let { l -> if (it.label is WrappedValue.Month) strings.shortMonthName((it.label as WrappedValue.Month).month) else l }, it.value) },
                progress = heroProgress, palette = palette, badge = badge, brand = brand
            )
        }
    }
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
        drawCollectorCard(model.palette, layout)
    }
    return bitmap
}
