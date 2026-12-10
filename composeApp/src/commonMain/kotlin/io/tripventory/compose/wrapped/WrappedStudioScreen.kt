package io.tripventory.compose.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.tripventory.compose.encodePng
import io.tripventory.compose.rememberSaveBinaryFile
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWrapped
import io.tripventory.shared.domain.wrapped.WrappedDeckBuilder
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedRedaction

/**
 * Travel Wrapped studio (TV-270): pick the period and the 9:16 or 4:5 format, switch redactions on, page through the slides and render
 * the current one to an image at export size. Slides are rebuilt from [input] on every change and never stored.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WrappedStudioScreen(input: WrappedInput, onBack: () -> Unit) {
    val strings = LocalUiStrings.current
    val measurer = rememberTextMeasurer()
    var year by remember { mutableStateOf<Int?>(null) }
    var format by remember { mutableStateOf(WrappedFormat.STORY_9_16) }
    var redaction by remember { mutableStateOf(WrappedRedaction()) }
    var index by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    val saveFile = rememberSaveBinaryFile()
    val years = remember(input) { input.flights.map { it.year }.distinct().sortedDescending() }
    val slides = remember(input, year, redaction) { WrappedDeckBuilder.build(input, year, redaction) }
    val current = index.coerceIn(0, (slides.size - 1).coerceAtLeast(0))

    Column(Modifier.fillMaxWidth().testTag("wrapped-studio"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(strings.text(UiTextWrapped.TITLE), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack, modifier = Modifier.testTag("wrapped-back")) { Text(strings.text(UiTextWrapped.BACK)) }
        }
        Text(strings.text(UiTextWrapped.INTRO), style = MaterialTheme.typography.bodySmall)

        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().testTag("wrapped-controls")) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ControlChip(strings.text(UiTextWrapped.LIFETIME), year == null, "wrapped-period-lifetime") { year = null; index = 0; message = null }
                    years.forEach { y -> ControlChip(strings.text(UiTextWrapped.YEAR, y), year == y, "wrapped-period-$y") { year = y; index = 0; message = null } }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ControlChip(strings.text(UiTextWrapped.FORMAT_STORY), format == WrappedFormat.STORY_9_16, "wrapped-format-story") { format = WrappedFormat.STORY_9_16; message = null }
                    ControlChip(strings.text(UiTextWrapped.FORMAT_PORTRAIT), format == WrappedFormat.PORTRAIT_4_5, "wrapped-format-portrait") { format = WrappedFormat.PORTRAIT_4_5; message = null }
                    ControlChip(strings.text(UiTextWrapped.HIDE_DATES), redaction.hideDates, "wrapped-hide-dates") { redaction = redaction.copy(hideDates = !redaction.hideDates); message = null }
                    ControlChip(strings.text(UiTextWrapped.HIDE_FLIGHT_NUMBERS), redaction.hideFlightNumbers, "wrapped-hide-flight-numbers") { redaction = redaction.copy(hideFlightNumbers = !redaction.hideFlightNumbers); message = null }
                    ControlChip(strings.text(UiTextWrapped.FIGURES_ONLY), redaction.numbersOnly, "wrapped-figures-only") { redaction = redaction.copy(numbersOnly = !redaction.numbersOnly); message = null }
                }
            }
        }

        if (slides.isEmpty()) {
            Text(strings.text(UiTextWrapped.EMPTY), modifier = Modifier.testTag("wrapped-empty"))
        } else {
            val model = remember(slides, current, strings) { slides[current].toRenderModel(strings) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { index = (current - 1).coerceAtLeast(0); message = null }, enabled = current > 0, modifier = Modifier.testTag("wrapped-prev")) { Text(strings.text(UiTextWrapped.PREV)) }
                Text(strings.text(UiTextWrapped.COUNTER, current + 1, slides.size), modifier = Modifier.testTag("wrapped-counter"))
                OutlinedButton(onClick = { index = (current + 1).coerceAtMost(slides.size - 1); message = null }, enabled = current < slides.size - 1, modifier = Modifier.testTag("wrapped-next")) { Text(strings.text(UiTextWrapped.NEXT)) }
            }
            Canvas(
                Modifier.widthIn(max = 360.dp).heightIn(max = 640.dp).aspectRatio(format.widthPx.toFloat() / format.heightPx).testTag("wrapped-preview")
            ) { drawWrappedSlide(model, measurer) }
            val slide = slides[current]
            fun save(share: Boolean) {
                val bitmap = renderWrappedBitmap(model, format, measurer)
                val bytes = encodePng(bitmap)
                val name = "tripventory-wrapped-${slide.kind.name.lowercase().replace('_', '-')}-${year ?: "all-time"}-${current + 1}-${format.widthPx}x${format.heightPx}.png"
                val ok = bytes != null && saveFile(name, "image/png", bytes, share)
                message = if (ok) strings.text(UiTextWrapped.SAVED, name) else strings.text(UiTextWrapped.SAVE_FAILED)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { save(false) }, modifier = Modifier.testTag("wrapped-save")) { Text(strings.text(UiTextWrapped.SAVE)) }
                OutlinedButton(onClick = { save(true) }, modifier = Modifier.testTag("wrapped-share")) { Text(strings.text(UiTextWrapped.SHARE)) }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("wrapped-message")) }
        }
    }
}

@Composable
private fun ControlChip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(label) }, modifier = Modifier.testTag(tag),
        leadingIcon = if (selected) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }) else null
    )
}
