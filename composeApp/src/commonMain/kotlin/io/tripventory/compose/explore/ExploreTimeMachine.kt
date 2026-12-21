package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.EraStops
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OverviewEraScrubber
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.explore.ExploreStats
import kotlinx.datetime.LocalDate

/** Toolbar control for toggling the retrospective Time Machine scrubber over the Explore map and list. */
@Composable
internal fun ExploreTimeMachineToggle(
    active: Boolean,
    compact: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val label = strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_TITLE)
    if (compact) {
        IconToggleButton(
            checked = active,
            onCheckedChange = { onToggle() },
            modifier = modifier.size(48.dp).testTag("explore-time-machine-toggle"),
        ) {
            Icon(
                imageVector = Icons.Filled.DateRange,
                contentDescription = label,
                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        FilterChip(
            selected = active,
            onClick = onToggle,
            label = { Text(label) },
            modifier = modifier.heightIn(min = 48.dp).testTag("explore-time-machine-toggle"),
        )
    }
}

/**
 * Interactive retrospective Time Machine bar (`TV-887`, `EXPLORE_LIVING_ATLAS.md#after-the-trip`):
 * reuses [OverviewEraScrubber] to scrub years from actual qualifying visit intervals while keeping
 * undated and boundary-crossing evidence in a separate honest counter.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreTimeMachineBar(
    uiState: ExploreUiState,
    onYearChange: (Int?) -> Unit,
    onClose: () -> Unit,
    onRetryHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val places = uiState.catalogue?.places.orEmpty()
    val state = uiState.stateSnapshot.state
    val placeIds = remember(places) { places.mapTo(HashSet(places.size * 2)) { it.id } }
    val eraYears = remember(places, state) { ExploreStats.eraYears(places, state) }

    val year = uiState.timeMachineYear
    val historical = uiState.historicalProjection
    val definiteInked = remember(places, uiState.effectiveExploreState, placeIds) {
        places.count { uiState.effectiveExploreState.project(it.id).isBeen }
    }
    val uncertainBeenCount = remember(historical, state, placeIds, eraYears) {
        when {
            historical != null -> historical.uncertainBeenPlaceIds.count { it in placeIds }
            eraYears.isEmpty() -> {
                val probe = state.projectAt(LocalDate(1900, 1, 1))
                probe.uncertainBeenPlaceIds.count { it in placeIds }
            }
            else -> 0
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = modifier.fillMaxWidth().testTag("explore-time-machine-bar"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.DateRange,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_TITLE),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onClose()
                    },
                    modifier = Modifier.size(48.dp).testTag("explore-time-machine-close"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_CLOSE),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (eraYears.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth().padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OverviewEraScrubber(
                        stops = EraStops(eraYears),
                        through = year,
                        onThroughChange = onYearChange,
                        title = strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_TITLE),
                        throughLabel = { y -> strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_THROUGH, y.toString()) },
                        hint = strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_HINT),
                        tagPrefix = "explore-time-machine-era",
                    )
                }
            } else if (uiState.stateKnown) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_TIME_MACHINE_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (uiState.stateKnown) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = strings.text(
                                UiTextWorld.EXPLORE_TIME_MACHINE_INKED_COUNT,
                                strings.integer(definiteInked.toLong()),
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).testTag("explore-time-machine-summary"),
                        )
                    }
                }
                if (uncertainBeenCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = TripventorySemanticColors.warning.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = strings.text(
                                ledgerPluralKey(
                                    count = uncertainBeenCount,
                                    languageCode = strings.language.code,
                                    one = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_BEEN_ONE,
                                    few = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_BEEN_FEW,
                                    many = UiTextWorld.EXPLORE_LEDGER_UNCERTAIN_BEEN_MANY,
                                ),
                                strings.integer(uncertainBeenCount.toLong()),
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = TripventorySemanticColors.warning,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp).testTag("explore-time-machine-uncertain"),
                        )
                    }
                }
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_LEDGER_RETROSPECTIVE),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }

            if (uiState.stateSnapshot.historyError != null && !uiState.stateSnapshot.historyLoaded) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_LEDGER_HISTORY_PARTIAL),
                        style = MaterialTheme.typography.labelSmall,
                        color = TripventorySemanticColors.warning,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onRetryHistory,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-time-machine-history-retry"),
                    ) {
                        Text(strings.text(UiText.STATE_RETRY))
                    }
                }
            }
        }
    }
}
