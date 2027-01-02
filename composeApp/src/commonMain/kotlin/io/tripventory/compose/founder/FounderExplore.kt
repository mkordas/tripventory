package io.tripventory.compose.founder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.shared.api.FounderMarkedPlacesDto
import io.tripventory.shared.api.FounderViewerPreferenceDto
import io.tripventory.shared.explore.ExploreFounderFacet

private fun FounderMarkedPlacesDto.byFacet(): Map<ExploreFounderFacet, Set<String>> = mapOf(
    ExploreFounderFacet.PICK to picks.toSet(), ExploreFounderFacet.VISITED to visited.toSet(), ExploreFounderFacet.WOULD_RETURN to wouldReturn.toSet(),
)

/** Refresh labels for the entire Explore surface even while its filter sheet is closed. */
@Composable
internal fun rememberFounderPlaces(
    active: Boolean,
    onRefresh: (Map<ExploreFounderFacet, Set<String>>) -> Unit,
): Map<ExploreFounderFacet, Set<String>> {
    val founder = LocalFounder.current
    val refresh by rememberUpdatedState(onRefresh)
    val disconnected by OfflineMode.disconnected.collectAsState()
    val hidden = founder?.hidden != false
    var marked by remember(founder, disconnected, hidden, active) { mutableStateOf(FounderMarkedPlacesDto()) }
    LaunchedEffect(founder, disconnected, hidden, active) {
        if (!active) return@LaunchedEffect
        refresh(FounderMarkedPlacesDto().byFacet())
        if (!disconnected && !hidden && founder != null) {
            marked = founder.loadMarked()
            refresh(marked.byFacet())
        }
    }
    return marked.byFacet()
}

/** Michał's public labels as filters beside the traveller's own status. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FounderFilterStrip(
    active: Set<ExploreFounderFacet>,
    places: Map<ExploreFounderFacet, Set<String>>,
    onToggle: (ExploreFounderFacet, Map<ExploreFounderFacet, Set<String>>) -> Unit,
) {
    val founder = LocalFounder.current ?: return
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val hidden = founder.hidden
    val shown = ExploreFounderFacet.entries.filter { it in active || !hidden && places.getValue(it).isNotEmpty() }
    if (shown.isEmpty()) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth().testTag("founder-filter-strip")) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(strings.text(UiTextFounder.FACETS), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                shown.forEach { facet ->
                    FilterChip(
                        selected = facet in active, onClick = { focus.clearFocus(force = true); onToggle(facet, places) },
                        label = { Text(strings.text(UiTextFounder.facet(facet.name))) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("founder-facet-${facet.name.lowercase()}"),
                    )
                }
            }
        }
    }
}

/** One quiet line in an empty wishlist, only while he has places he would return to. Dismissed once, it stays away on every device. */
@Composable
internal fun FounderWishlistHint(onShow: (Map<ExploreFounderFacet, Set<String>>) -> Unit) {
    val founder = LocalFounder.current ?: return
    val strings = LocalUiStrings.current
    val action = rememberFounderAction(founder)
    val disconnected by OfflineMode.disconnected.collectAsState()
    val preference = founder.preference ?: return
    if (disconnected || preference.hidden || preference.hintDismissed) return
    var marked by remember(founder) { mutableStateOf(FounderMarkedPlacesDto()) }
    LaunchedEffect(founder) { marked = founder.loadMarked() }
    if (marked.wouldReturn.isEmpty()) return
    Column(Modifier.testTag("founder-wishlist-hint"), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(strings.text(UiTextFounder.HINT), style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            FounderLink(strings.text(UiTextFounder.HINT_SHOW), Modifier.testTag("founder-hint-show")) { onShow(marked.byFacet()) }
            FounderLink(strings.text(UiTextFounder.HINT_DISMISS), Modifier.testTag("founder-hint-dismiss"), enabled = !action.busy, color = MaterialTheme.colorScheme.onSurfaceVariant) {
                action.run({ founder.savePreference(preference.copy(hintDismissed = true)) }) {}
            }
        }
    }
}

/** The traveller's switch for Michał's notes and labels. Scores and their author stay, because they belong to the catalogue. */
@Composable
internal fun FounderVisibilityChoice(founder: FounderScope) {
    val strings = LocalUiStrings.current
    val action = rememberFounderAction(founder)
    val preference: FounderViewerPreferenceDto = founder.preference ?: return
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().testTag("founder-visibility").toggleable(!preference.hidden, enabled = !action.busy, role = Role.Switch) { shown ->
                action.run({ founder.savePreference(preference.copy(hidden = !shown)) }) {}
            }.heightIn(min = 56.dp).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(strings.text(UiTextFounder.VISIBILITY), style = MaterialTheme.typography.titleSmall)
                FounderNote(strings.text(UiTextFounder.VISIBILITY_NOTE))
            }
            Switch(!preference.hidden, onCheckedChange = null, enabled = !action.busy)
        }
        action.error?.let { ErrorBanner(it) }
    }
}
