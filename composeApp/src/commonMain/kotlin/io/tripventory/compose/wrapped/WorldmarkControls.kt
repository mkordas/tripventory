package io.tripventory.compose.wrapped

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWrapped
import io.tripventory.shared.domain.wrapped.AtlasRing
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import io.tripventory.shared.domain.wrapped.WrappedLine
import io.tripventory.shared.domain.wrapped.WrappedLineKind
import io.tripventory.shared.domain.wrapped.WrappedRedaction
import io.tripventory.shared.domain.wrapped.WrappedSlide
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.domain.wrapped.WrappedValue

internal fun AtlasRingDomain.statKey(): String = when (this) {
    AtlasRingDomain.COUNTRIES -> "wrapped.line.countries"
    AtlasRingDomain.AIRPORTS -> "wrapped.line.airports"
    AtlasRingDomain.PLACES -> "wrapped.line.sights_seen"
    AtlasRingDomain.SETS -> "wrapped.line.sets_completed"
    AtlasRingDomain.AIRCRAFT -> "wrapped.line.aircraft_types"
}

internal fun worldmarkRingDescription(ring: AtlasRing, strings: UiStrings): String {
    val count = ring.collected
    val total = ring.total
    val value = when {
        count == null -> strings.text(UiTextWrapped.WORLDMARK_UNKNOWN_COUNT)
        total == null || total <= 0 -> strings.text(UiTextWrapped.WORLDMARK_UNKNOWN_TOTAL, strings.integer(count.toLong()))
        else -> WrappedValue.Progress(count, total).format(strings)
    }
    return "${strings.text(ring.domain.statKey())}: $value"
}

internal fun defaultCoverDomains(slide: WrappedSlide): Set<AtlasRingDomain> =
    slide.rings.filter { (it.collected ?: 0) > 0 }.take(3).map { it.domain }.toSet()

/** Keep the same choice in the preview, individual export and batch export. */
internal fun coverLines(slide: WrappedSlide, selected: Set<AtlasRingDomain>?): List<WrappedLine> {
    if (selected == null) return slide.lines
    return slide.rings.filter { it.domain in selected && it.collected != null }.take(3).map {
        WrappedLine(it.domain.statKey(), WrappedValue.Count(it.collected!!.toLong()), WrappedLineKind.FIGURE)
    } + slide.lines.filter { it.labelKey == "wrapped.line.lens" }
}

/** Stable source indices survive privacy filters that remove preceding cards. */
internal fun redactedEntries(slides: List<WrappedSlide>, privacy: WrappedRedaction): List<Pair<Int, WrappedSlide>> =
    slides.mapIndexedNotNull { i, raw ->
        val slide = privacy.apply(raw)
        (i to slide).takeIf { slide.lines.isNotEmpty() || slide.subject != null || slide.ranking.isNotEmpty() ||
            slide.chart.isNotEmpty() || slide.kind == WrappedSlideKind.COLLECTOR_CARD }
    }

/** Count Unicode code points, never split a surrogate pair at the display-name limit. */
internal fun limitWorldmarkName(value: String): String {
    var end = 0
    var count = 0
    while (end < value.length && count < DISPLAY_NAME_MAX) {
        val ch = value[end++]
        if (ch in '\uD800'..'\uDBFF' && end < value.length && value[end] in '\uDC00'..'\uDFFF') end++
        count++
    }
    return value.substring(0, end)
}

@Composable
internal fun WorldmarkControls(slide: WrappedSlide, selected: Set<AtlasRingDomain>?, onSelect: (Set<AtlasRingDomain>) -> Unit) {
    val strings = LocalUiStrings.current
    val choices = selected ?: defaultCoverDomains(slide)
    Column(Modifier.fillMaxWidth().testTag("wrapped-worldmark-legend")) {
        slide.rings.forEach { ring ->
            Text(worldmarkRingDescription(ring, strings), style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("wrapped-ring-${ring.domain.name.lowercase()}"))
        }
        if (slide.kind == WrappedSlideKind.ATLAS_COVER) {
            WrappedFilterGroup(strings.text(UiTextWrapped.WORLDMARK_CHOOSE_TOTALS), "${choices.size}/3") {
                slide.rings.filter { it.collected != null }.forEach { ring ->
                    FilterChip(
                        selected = ring.domain in choices, enabled = ring.domain in choices || choices.size < 3,
                        onClick = { onSelect(if (ring.domain in choices) choices - ring.domain else choices + ring.domain) },
                        label = { Text(strings.text(ring.domain.statKey())) },
                        modifier = Modifier.testTag("wrapped-cover-${ring.domain.name.lowercase()}")
                    )
                }
            }
        }
    }
}
