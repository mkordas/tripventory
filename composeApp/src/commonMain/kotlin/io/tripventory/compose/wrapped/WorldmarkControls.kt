package io.tripventory.compose.wrapped

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.labelKey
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

internal fun worldmarkRingDescription(ring: AtlasRing, strings: UiStrings): String =
    "${strings.text(ring.domain.statKey())}: ${worldmarkValueDescription(ring, strings)}"

internal fun worldmarkValueDescription(ring: AtlasRing, strings: UiStrings): String {
    val count = ring.collected
    val total = ring.total
    val value = when {
        count == null -> strings.text(UiTextWrapped.WORLDMARK_UNKNOWN_COUNT)
        total == null || total <= 0 -> strings.text(UiTextWrapped.WORLDMARK_UNKNOWN_TOTAL, strings.integer(count.toLong()))
        else -> WrappedValue.Progress(count, total).format(strings)
    }
    return value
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

/** Limit code points without cutting surrogate pairs or common joined emoji/combining sequences. */
internal fun limitWorldmarkName(value: String): String {
    var end = 0
    var count = 0
    var clusterStart = 0
    var previous = -1
    var regionalRun = 0
    while (end < value.length) {
        val start = end
        val ch = value[end++]
        val cp = if (ch in '\uD800'..'\uDBFF' && end < value.length && value[end] in '\uDC00'..'\uDFFF') {
            0x10000 + ((ch.code - 0xD800) shl 10) + value[end++].code - 0xDC00
        } else ch.code
        val regional = cp in 0x1F1E6..0x1F1FF
        val extend = ch.category in setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK) ||
            cp == 0x200D || previous == 0x200D || cp in 0x1F3FB..0x1F3FF ||
            cp in 0xE0020..0xE007F || cp in 0xE0100..0xE01EF || (regional && regionalRun % 2 == 1)
        if (!extend) clusterStart = start
        if (count == DISPLAY_NAME_MAX) return value.substring(0, if (extend) clusterStart else start)
        count++
        previous = cp
        regionalRun = if (regional) regionalRun + 1 else 0
    }
    return value
}

@Composable
internal fun WorldmarkControls(slide: WrappedSlide, selected: Set<AtlasRingDomain>?, onSelect: (Set<AtlasRingDomain>) -> Unit) {
    val strings = LocalUiStrings.current
    val choices = selected ?: defaultCoverDomains(slide)
    var expanded by remember(slide.rings) { mutableStateOf<AtlasRingDomain?>(null) }
    Column(Modifier.fillMaxWidth().testTag("wrapped-worldmark-legend")) {
        slide.rings.forEach { ring ->
            val isExpanded = expanded == ring.domain
            TextButton(
                onClick = { expanded = if (isExpanded) null else ring.domain },
                modifier = Modifier.fillMaxWidth().testTag("wrapped-ring-${ring.domain.name.lowercase()}")
            ) { Text(worldmarkRingDescription(ring, strings), style = MaterialTheme.typography.bodySmall) }
            if (isExpanded) {
                ring.fraction?.let { fraction ->
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Text(WrappedValue.Percent(kotlin.math.round(fraction * 100).toInt()).format(strings))
                }
                ring.tier?.let { Text(strings.text(it.labelKey()), style = MaterialTheme.typography.labelSmall) }
                if (ring.fraction == null) Text(strings.text(UiTextWrapped.WORLDMARK_LEGEND), style = MaterialTheme.typography.labelSmall)
            }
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
