package io.tripventory.compose.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.encodePng
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.inter_bold
import io.tripventory.compose.resources.inter_extrabold
import io.tripventory.compose.resources.inter_medium
import io.tripventory.shared.domain.wrapped.WrappedDeckBuilder
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedRedaction
import org.jetbrains.compose.resources.Font
import kotlin.math.roundToInt

/** The card typeface (Inter, subset to the languages of the app, bundled under `composeResources/font`). */
@Composable
private fun wrappedFontFamily(): FontFamily = FontFamily(
    Font(Res.font.inter_medium, FontWeight.Medium),
    Font(Res.font.inter_bold, FontWeight.Bold),
    Font(Res.font.inter_extrabold, FontWeight.ExtraBold)
)

/**
 * Travel Wrapped studio (TV-270): pick the period and the 9:16 or 4:5 format, switch redactions on, browse the cards (buttons, or the
 * arrow keys) and save or share the current one as a PNG. Slides are rebuilt from [input] on every change and never stored.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WrappedStudioScreen(input: WrappedInput, onBack: () -> Unit) {
    val strings = LocalUiStrings.current
    val measurer = rememberTextMeasurer()
    val fonts = wrappedFontFamily()
    var year by remember { mutableStateOf<Int?>(null) }
    var format by remember { mutableStateOf(WrappedFormat.STORY_9_16) }
    var redaction by remember { mutableStateOf(WrappedRedaction()) }
    var index by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    val saveFile = rememberSaveBinaryFile()
    val years = remember(input) { input.flights.map { it.year }.distinct().sortedDescending() }
    val slides = remember(input, year, redaction) { WrappedDeckBuilder.build(input, year, redaction) }
    val current = index.coerceIn(0, (slides.size - 1).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    fun go(to: Int) {
        index = to.coerceIn(0, (slides.size - 1).coerceAtLeast(0))
        message = null
    }

    Column(
        Modifier.fillMaxWidth().testTag("wrapped-studio").focusRequester(focus).focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || slides.isEmpty()) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionRight, Key.PageDown -> { go(current + 1); true }
                    Key.DirectionLeft, Key.PageUp -> { go(current - 1); true }
                    Key.MoveHome -> { go(0); true }
                    Key.MoveEnd -> { go(slides.size - 1); true }
                    else -> false
                }
            },
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(strings.text(UiTextWrapped.TITLE), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack, modifier = Modifier.testTag("wrapped-back")) { Text(strings.text(UiTextWrapped.BACK)) }
        }
        Text(strings.text(UiTextWrapped.INTRO), style = MaterialTheme.typography.bodySmall)

        // Same chips and card as the Overview statistics filters.
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth().testTag("wrapped-controls")
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ControlChip(strings.text(UiTextWrapped.LIFETIME), year == null, "wrapped-period-lifetime") { year = null; go(0) }
                    years.forEach { y -> ControlChip(strings.text(UiTextWrapped.YEAR, y), year == y, "wrapped-period-$y") { year = y; go(0) } }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ControlChip(strings.text(UiTextWrapped.FORMAT_STORY), format == WrappedFormat.STORY_9_16, "wrapped-format-story") { format = WrappedFormat.STORY_9_16; message = null }
                    ControlChip(strings.text(UiTextWrapped.FORMAT_PORTRAIT), format == WrappedFormat.PORTRAIT_4_5, "wrapped-format-portrait") { format = WrappedFormat.PORTRAIT_4_5; message = null }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ControlChip(strings.text(UiTextWrapped.HIDE_DATES), redaction.hideDates, "wrapped-hide-dates") { redaction = redaction.copy(hideDates = !redaction.hideDates); message = null }
                    ControlChip(strings.text(UiTextWrapped.HIDE_FLIGHT_NUMBERS), redaction.hideFlightNumbers, "wrapped-hide-flight-numbers") { redaction = redaction.copy(hideFlightNumbers = !redaction.hideFlightNumbers); message = null }
                    ControlChip(strings.text(UiTextWrapped.FIGURES_ONLY), redaction.numbersOnly, "wrapped-figures-only") { redaction = redaction.copy(numbersOnly = !redaction.numbersOnly); message = null }
                }
            }
        }

        if (slides.isEmpty()) {
            Text(strings.text(UiTextWrapped.EMPTY), modifier = Modifier.testTag("wrapped-empty"))
        } else {
            val slide = slides[current]
            val model = remember(slides, current, strings) { slide.toRenderModel(strings) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { go(current - 1) }, enabled = current > 0, modifier = Modifier.testTag("wrapped-prev")) { Text(strings.text(UiTextWrapped.PREV)) }
                Text(strings.text(UiTextWrapped.COUNTER, current + 1, slides.size), modifier = Modifier.testTag("wrapped-counter"))
                OutlinedButton(onClick = { go(current + 1) }, enabled = current < slides.size - 1, modifier = Modifier.testTag("wrapped-next")) { Text(strings.text(UiTextWrapped.NEXT)) }
            }
            Text(strings.text(UiTextWrapped.KEYS_HINT), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            WrappedPreview(model, format, fonts, Modifier.widthIn(max = 420.dp).fillMaxWidth().testTag("wrapped-preview"))
            fun save(share: Boolean) {
                val bytes = encodePng(renderWrappedBitmap(model, format, measurer, fonts))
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

/**
 * The slide on screen: shapes on a canvas and the same placed text drawn as real, selectable text on top of it, so the words on the
 * card can be selected and copied. The PNG export draws the identical layout (text included) onto a bitmap.
 */
@Composable
private fun WrappedPreview(model: WrappedRenderModel, format: WrappedFormat, fonts: FontFamily, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    BoxWithConstraints(modifier.aspectRatio(format.widthPx.toFloat() / format.heightPx)) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val layout = remember(model, w, h, fonts, density, direction) { layoutWrappedSlide(model, measurer, w, h, density, direction, fonts) }
        Canvas(Modifier.fillMaxSize()) { drawWrappedSlide(model, layout, drawTexts = false) }
        layout.texts.forEach { t ->
            BasicText(
                t.text, style = t.style, maxLines = t.maxLines, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.offset { IntOffset(t.x.roundToInt(), t.y.roundToInt()) }.width(with(density) { t.width.toDp() })
            )
        }
    }
}

@Composable
private fun ControlChip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) }, modifier = Modifier.testTag(tag))
}
