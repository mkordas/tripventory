@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.TravelAnalyticsYearDto

/**
 * One row for the period (D13): this year, last year, all time and More. A chosen month, range or older year takes the
 * place of More with its name and a clear action.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverviewPeriodSelector(
    period: OverviewPeriod,
    currentYear: Int,
    /** Every year with dated evidence and its countries, from the lifetime figures. */
    years: List<TravelAnalyticsYearDto>,
    onSelect: (OverviewPeriod) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var sheet by remember { mutableStateOf(false) }
    val quickYears = listOf(currentYear, currentYear - 1)
    val inMore = period !is OverviewPeriod.AllTime && !(period is OverviewPeriod.Year && period.year in quickYears)
    fun choose(next: OverviewPeriod) {
        focus.clearFocus(force = true)
        sheet = false
        onSelect(next)
    }

    @Composable
    fun chip(label: String, selected: Boolean, tag: String, next: OverviewPeriod) {
        FilterChip(
            selected = selected,
            onClick = { choose(next) },
            label = { Text(label) },
            modifier = Modifier.heightIn(min = 48.dp).testTag(tag).semantics { this.selected = selected },
        )
    }

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        quickYears.forEach { year ->
            chip(year.toString(), period == OverviewPeriod.Year(year), "overview-stats-year-$year", OverviewPeriod.Year(year))
        }
        chip(strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME), period == OverviewPeriod.AllTime,
            "overview-stats-year-all", OverviewPeriod.AllTime)
        if (inMore) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = true,
                    onClick = { focus.clearFocus(force = true); sheet = true },
                    label = { Text(overviewPeriodName(strings, period)) },
                    modifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp)
                        .testTag("overview-period-more").semantics { selected = true },
                )
                IconButton(
                    onClick = { choose(OverviewPeriod.AllTime) },
                    modifier = Modifier.size(48.dp).testTag("overview-period-clear"),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = strings.text(UiTextWorld.OVERVIEW_PERIOD_CLEAR))
                }
            }
        } else {
            FilterChip(
                selected = false,
                onClick = { focus.clearFocus(force = true); sheet = true },
                label = { Text(strings.text(UiTextWorld.OVERVIEW_PERIOD_MORE)) },
                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("overview-period-more"),
            )
        }
    }

    if (!sheet) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    // Keep popup text out of the parent page's selection hierarchy on Web.
    DisableSelection {
        ModalBottomSheet(
            onDismissRequest = { sheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.testTag("overview-period-sheet"),
        ) {
            // A modal has its own focus hierarchy on Web. Release that focus and
            // finish the hide animation before replacing controls in the page.
            val sheetFocus = LocalFocusManager.current
            fun selectPeriod(next: OverviewPeriod) {
                if (closing) return
                closing = true
                sheetFocus.clearFocus(force = true)
                scope.launch {
                    try {
                        sheetState.hide()
                        if (!sheetState.isVisible) {
                            sheet = false
                            onSelect(next)
                        }
                    } finally {
                        closing = false
                    }
                }
            }
            var from by remember { mutableStateOf((period as? OverviewPeriod.Range)?.from?.toString().orEmpty()) }
            var to by remember { mutableStateOf((period as? OverviewPeriod.Range)?.to?.toString().orEmpty()) }
            Column(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().align(Alignment.CenterHorizontally)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(strings.text(UiTextWorld.OVERVIEW_PERIOD_CHOOSE), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                StepMonthField(
                    value = (period as? OverviewPeriod.Month)?.let { "${it.year}-${it.month.toString().padStart(2, '0')}" }.orEmpty(),
                    onValueChange = { value -> OverviewPeriod.month(value)?.let(::selectPeriod) },
                    label = strings.text(UiTextWorld.OVERVIEW_PERIOD_MONTH),
                    tag = "overview-period-month",
                )
                StepDateRangeField(
                    from = from, to = to,
                    onChange = { nextFrom, nextTo -> from = nextFrom; to = nextTo },
                    label = strings.text(UiTextWorld.OVERVIEW_PERIOD_RANGE),
                    tag = "overview-period-range",
                )
                OverviewPeriod.range(from, to)?.let { range ->
                    Button(
                        onClick = { selectPeriod(range) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("overview-period-range-apply"),
                    ) { Text(strings.text(UiTextWorld.OVERVIEW_PERIOD_SHOW, overviewPeriodName(strings, range))) }
                }
                years.sortedByDescending { it.year }.forEach { row ->
                    val tag = if (row.year in quickYears) "overview-period-year-${row.year}" else "overview-stats-year-${row.year}"
                    TextButton(
                        onClick = { selectPeriod(OverviewPeriod.Year(row.year)) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
                    ) {
                        Text(row.year.toString(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(strings.text(UiTextWorld.OVERVIEW_PERIOD_COUNTRIES, strings.integer(row.countries.toLong())),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
