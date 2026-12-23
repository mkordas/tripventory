package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.explore.ExploreFilter
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/**
 * Compact Seasonal & Visit filter strip in Explore, wiring [ExploreFilter] experience predicates
 * (`bestInMonth`, `detourLevels`, `stepFreeOnly`, `excludeHighCrowdRisk`) into existing chip controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreExperienceFilterStrip(
    filter: ExploreFilter,
    onBestInMonth: (Int?) -> Unit,
    onToggleDetour: () -> Unit,
    onToggleStepFree: () -> Unit,
    onToggleExcludeHighCrowdRisk: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val currentMonth = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()).monthNumber }
    var monthPickerExpanded by remember { mutableStateOf(false) }
    val bestMonthFocus = remember { FocusRequester() }
    val activeMonth = filter.bestInMonth

    fun collapseMonthPicker() {
        focusManager.clearFocus(force = true)
        monthPickerExpanded = false
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().testTag("explore-experience-filter-strip"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = strings.text(UiTextExperience.SEASONAL_AND_VISIT),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val displayedMonth = activeMonth ?: currentMonth
                    FilterChip(
                        selected = activeMonth != null,
                        onClick = {
                            if (activeMonth == null) {
                                bestMonthFocus.requestFocus()
                                onBestInMonth(currentMonth)
                                monthPickerExpanded = true
                            } else if (monthPickerExpanded) {
                                collapseMonthPicker()
                            } else {
                                bestMonthFocus.requestFocus()
                                monthPickerExpanded = true
                            }
                        },
                        label = {
                            Text(
                                strings.text(
                                    UiTextExperience.FILTER_BEST_IN_MONTH,
                                    strings.shortMonthName(displayedMonth),
                                ),
                            )
                        },
                        modifier = Modifier
                            .focusRequester(bestMonthFocus)
                            .heightIn(min = 48.dp)
                            .testTag("explore-experience-best-month"),
                    )
                    FilterChip(
                        selected = filter.detourLevels.isNotEmpty(),
                        onClick = onToggleDetour,
                        label = { Text(strings.text(UiTextExperience.FILTER_DETOUR)) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("explore-experience-detour"),
                    )
                    FilterChip(
                        selected = filter.stepFreeOnly,
                        onClick = onToggleStepFree,
                        label = { Text(strings.text(UiTextExperience.FILTER_STEP_FREE)) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("explore-experience-step-free"),
                    )
                    FilterChip(
                        selected = filter.excludeHighCrowdRisk,
                        onClick = onToggleExcludeHighCrowdRisk,
                        label = { Text(strings.text(UiTextExperience.FILTER_AVOID_PEAK_CROWDS)) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("explore-experience-avoid-crowds"),
                    )
                }
            }
        }

        if (monthPickerExpanded) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .testTag("explore-experience-month-picker"),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = strings.text(UiTextExperience.BEST_MONTHS),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (activeMonth != null) {
                            TextButton(
                                onClick = {
                                    collapseMonthPicker()
                                    onBestInMonth(null)
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("explore-experience-month-clear"),
                            ) {
                                Text(strings.text(UiTextExperience.FILTER_RESET))
                            }
                        }
                        TextButton(
                            onClick = { collapseMonthPicker() },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("explore-experience-month-done"),
                        ) {
                            Text(strings.text(UiText.DONE))
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (month in 1..12) {
                            val selected = activeMonth == month
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    if (selected) {
                                        collapseMonthPicker()
                                        onBestInMonth(null)
                                    } else {
                                        onBestInMonth(month)
                                    }
                                },
                                label = { Text(strings.shortMonthName(month)) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("explore-experience-month-$month"),
                            )
                        }
                    }
                }
            }
        }
    }
}
