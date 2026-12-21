package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Stops of the Overview Era scrubber: every dated year of the user's history, oldest first, then one last stop for "all time"
 * (which also counts undated trips and visits). Position `i < years.size` means "everything up to the end of `years[i]`".
 */
internal data class EraStops(val years: List<Int>) {
    /** Index of the "all time" stop, the right end of the scrubber. */
    val allTimeIndex: Int get() = years.size

    fun throughAt(index: Int): Int? = years.getOrNull(index)

    fun indexOf(through: Int?): Int = through?.let { years.indexOf(it).takeIf { i -> i >= 0 } } ?: allTimeIndex

    companion object {
        /**
         * The logbook's dated eras together with the years the Overview figures report (they date a flight by the departure in
         * the user's time zone, the logbook by its local date), so every year either one shows is a stop; oldest first.
         */
        fun of(eraYears: List<Int>, figureYears: List<Int>): EraStops = EraStops((eraYears + figureYears).distinct().sorted())
    }
}

/** Drag or tap a year: the map, the flags and the tiles above then show everything reached up to and including that year. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverviewEraScrubber(
    stops: EraStops,
    through: Int?,
    onThroughChange: (Int?) -> Unit,
    title: String? = null,
    throughLabel: ((Int) -> String)? = null,
    hint: String? = null,
    tagPrefix: String = "overview-era",
) {
    if (stops.years.isEmpty()) return
    val strings = LocalUiStrings.current
    val index = stops.indexOf(through)
    val label = through?.let { throughLabel?.invoke(it) ?: strings.text(UiTextWorld.OVERVIEW_ERA_THROUGH, it.toString()) }
        ?: strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME)
    Column(Modifier.fillMaxWidth().testTag(tagPrefix), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title ?: strings.text(UiTextWorld.OVERVIEW_ERA_TITLE), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End,
                modifier = Modifier.testTag("$tagPrefix-label"))
        }
        // A SliderState fixes its range and steps when created, so it is rebuilt whenever the number of stops changes.
        key(stops.allTimeIndex) {
            val sliderState = rememberSliderState(
                value = index.toFloat(),
                trackRange = 0f..stops.allTimeIndex.toFloat(),
                // One stop per year plus "all time": the slider's own steps are the stops in between its two ends.
                steps = (stops.allTimeIndex - 1).coerceAtLeast(0)
            )
            LaunchedEffect(index) { if (sliderState.value != index.toFloat()) sliderState.value = index.toFloat() }
            Slider(
                state = sliderState,
                onValueChange = { value ->
                    val next = value.roundToInt().coerceIn(0, stops.allTimeIndex)
                    if (next != index) onThroughChange(stops.throughAt(next))
                },
                modifier = Modifier.fillMaxWidth().testTag("$tagPrefix-slider").semantics { stateDescription = label }
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stops.years.first().toString(), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).testTag("$tagPrefix-first-year"))
            Text(strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End,
                modifier = Modifier.weight(1f).testTag("$tagPrefix-all-time"))
        }
        Text(hint ?: strings.text(UiTextWorld.OVERVIEW_ERA_HINT), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().testTag("$tagPrefix-hint"))
    }
}
