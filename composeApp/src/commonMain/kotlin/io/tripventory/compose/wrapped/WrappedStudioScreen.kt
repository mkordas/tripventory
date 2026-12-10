package io.tripventory.compose.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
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
@Composable
internal fun WrappedStudioScreen(input: WrappedInput, onBack: () -> Unit) {
    val strings = LocalUiStrings.current
    val measurer = rememberTextMeasurer()
    var year by remember { mutableStateOf<Int?>(null) }
    var format by remember { mutableStateOf(WrappedFormat.STORY_9_16) }
    var redaction by remember { mutableStateOf(WrappedRedaction()) }
    var index by remember { mutableStateOf(0) }
    var rendered by remember { mutableStateOf<Pair<ImageBitmap, WrappedFormat>?>(null) }
    val years = remember(input) { input.flights.map { it.year }.distinct().sortedDescending() }
    val slides = remember(input, year, redaction) { WrappedDeckBuilder.build(input, year, redaction) }
    val current = index.coerceIn(0, (slides.size - 1).coerceAtLeast(0))

    Column(Modifier.fillMaxWidth().testTag("wrapped-studio"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(strings.text(UiTextWrapped.TITLE), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack, modifier = Modifier.testTag("wrapped-back")) { Text(strings.text(UiTextWrapped.BACK)) }
        }
        Text(strings.text(UiTextWrapped.INTRO), style = MaterialTheme.typography.bodyMedium)

        Text(strings.text(UiTextWrapped.PERIOD), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = year == null, onClick = { year = null; index = 0; rendered = null }, label = { Text(strings.text(UiTextWrapped.LIFETIME)) }, modifier = Modifier.testTag("wrapped-period-lifetime"))
            years.forEach { y ->
                FilterChip(selected = year == y, onClick = { year = y; index = 0; rendered = null }, label = { Text(strings.text(UiTextWrapped.YEAR, y)) }, modifier = Modifier.testTag("wrapped-period-$y"))
            }
        }
        Text(strings.text(UiTextWrapped.FORMAT), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = format == WrappedFormat.STORY_9_16, onClick = { format = WrappedFormat.STORY_9_16; rendered = null }, label = { Text(strings.text(UiTextWrapped.FORMAT_STORY)) }, modifier = Modifier.testTag("wrapped-format-story"))
            FilterChip(selected = format == WrappedFormat.PORTRAIT_4_5, onClick = { format = WrappedFormat.PORTRAIT_4_5; rendered = null }, label = { Text(strings.text(UiTextWrapped.FORMAT_PORTRAIT)) }, modifier = Modifier.testTag("wrapped-format-portrait"))
        }
        Text(strings.text(UiTextWrapped.PRIVACY), style = MaterialTheme.typography.labelLarge)
        RedactionSwitch(UiTextWrapped.HIDE_DATES, redaction.hideDates, "wrapped-hide-dates") { redaction = redaction.copy(hideDates = it); rendered = null }
        RedactionSwitch(UiTextWrapped.HIDE_FLIGHT_NUMBERS, redaction.hideFlightNumbers, "wrapped-hide-flight-numbers") { redaction = redaction.copy(hideFlightNumbers = it); rendered = null }
        RedactionSwitch(UiTextWrapped.FIGURES_ONLY, redaction.figuresAndRarityOnly, "wrapped-figures-only") { redaction = redaction.copy(figuresAndRarityOnly = it); rendered = null }

        if (slides.isEmpty()) {
            Text(strings.text(UiTextWrapped.EMPTY), modifier = Modifier.testTag("wrapped-empty"))
        } else {
            val model = remember(slides, current, strings) { slides[current].toRenderModel(strings) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { index = (current - 1).coerceAtLeast(0); rendered = null }, enabled = current > 0, modifier = Modifier.testTag("wrapped-prev")) { Text(strings.text(UiTextWrapped.PREV)) }
                Text(strings.text(UiTextWrapped.COUNTER, current + 1, slides.size), modifier = Modifier.testTag("wrapped-counter"))
                OutlinedButton(onClick = { index = (current + 1).coerceAtMost(slides.size - 1); rendered = null }, enabled = current < slides.size - 1, modifier = Modifier.testTag("wrapped-next")) { Text(strings.text(UiTextWrapped.NEXT)) }
            }
            Canvas(
                Modifier.widthIn(max = 360.dp).heightIn(max = 640.dp).aspectRatio(format.widthPx.toFloat() / format.heightPx).testTag("wrapped-preview")
            ) { drawWrappedSlide(model, measurer) }
            Button(onClick = { rendered = renderWrappedBitmap(model, format, measurer) to format }, modifier = Modifier.testTag("wrapped-export")) { Text(strings.text(UiTextWrapped.EXPORT)) }
            rendered?.let { (bitmap, f) ->
                Text(strings.text(UiTextWrapped.EXPORTED, f.widthPx, f.heightPx), modifier = Modifier.testTag("wrapped-exported"))
                Image(bitmap, contentDescription = null, modifier = Modifier.widthIn(max = 120.dp).aspectRatio(f.widthPx.toFloat() / f.heightPx).testTag("wrapped-exported-image"))
            }
        }
    }
}

@Composable
private fun RedactionSwitch(labelKey: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    val strings = LocalUiStrings.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(strings.text(labelKey), modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}
