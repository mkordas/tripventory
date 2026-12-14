package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextAirportContacts
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.AirportContactCountryDto
import io.tripventory.shared.api.CountryItemDto
import kotlinx.coroutines.launch

/**
 * Factual "touched by airport only" shelf in Explore > Countries (TV-341). Read-only: it never changes counts or
 * preferences, and the optional hatched map layer is session state owned by the caller (off by default).
 */
@Composable
internal fun AirportContactsShelf(
    api: TravelDataApi,
    accountNamespace: String,
    active: Boolean,
    countryPrefsVersion: Int,
    countries: List<CountryItemDto>,
    layerOn: Boolean,
    onLayerChange: (Boolean) -> Unit,
    onHatchedKeys: (Set<String>) -> Unit,
    onOpenFlight: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var state by remember(accountNamespace) { mutableStateOf(AirportContactState()) }
    var reload by remember { mutableStateOf(0) }
    var epoch by remember { mutableStateOf(0) }
    var expandedId by remember(accountNamespace) { mutableStateOf<String?>(null) }

    LaunchedEffect(api, accountNamespace, countryPrefsVersion, active, reload) {
        if (!active) return@LaunchedEffect
        // Never show an earlier account's or earlier preferences' rows as current while the read refreshes.
        epoch++
        state = AirportContactState()
        cancellableRunCatching { api.airportContacts(0, AIRPORT_CONTACT_PAGE_SIZE) }
            .onSuccess { state = state.withPage(it) }
            .onFailure { state = state.failedKeepingRows() }
    }

    val hatched = remember(state.loaded, countries) { airportContactMapKeys(state.loaded, countries) }
    LaunchedEffect(layerOn, hatched) { onHatchedKeys(if (layerOn) hatched else emptySet()) }

    if (state.hidden) return
    Column(modifier.fillMaxWidth().testTag("airport-contacts-shelf"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text(UiTextAirportContacts.TITLE), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(strings.text(UiTextAirportContacts.SUBTITLE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            state.loading -> Text(strings.text(UiTextAirportContacts.LOADING), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("airport-contacts-loading"))
            state.failed && state.loaded.isEmpty() -> {
                Text(strings.text(UiTextAirportContacts.ERROR), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("airport-contacts-error"))
                TextButton(onClick = { focus.clearFocus(force = true); reload++ }, modifier = Modifier.testTag("airport-contacts-retry")) {
                    Text(strings.text(UiTextAirportContacts.RETRY))
                }
            }
            else -> {
                if (state.loaded.isNotEmpty()) {
                    val layerLabel = strings.text(if (layerOn) UiTextAirportContacts.LAYER_OFF else UiTextAirportContacts.LAYER_ON)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(layerLabel, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = layerOn,
                            onCheckedChange = { focus.clearFocus(force = true); onLayerChange(it) },
                            modifier = Modifier.testTag("airport-contacts-layer").semantics { contentDescription = layerLabel }
                        )
                    }
                    if (layerOn) {
                        Text(strings.text(UiTextAirportContacts.LEGEND), style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("airport-contacts-legend"))
                        if (airportContactCoveragePartial(state, hatched)) {
                            Text(
                                strings.text(UiTextAirportContacts.PARTIAL, hatched.size, state.totalCount),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("airport-contacts-partial")
                            )
                        }
                    }
                }
                state.loaded.forEach { item ->
                    AirportContactRow(
                        item = item,
                        expanded = expandedId == item.unitId,
                        onToggle = { focus.clearFocus(force = true); expandedId = if (expandedId == item.unitId) null else item.unitId },
                        onOpenFlight = onOpenFlight
                    )
                }
                if (state.unresolvedContacts > 0) {
                    Text(
                        strings.text(UiTextAirportContacts.UNRESOLVED, state.unresolvedContacts),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("airport-contacts-unresolved")
                    )
                }
                if (state.failed) {
                    Text(strings.text(UiTextAirportContacts.ERROR), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("airport-contacts-error"))
                }
                if (state.hasMore || state.failed) {
                    TextButton(
                        onClick = {
                            focus.clearFocus(force = true)
                            val page = state.nextPage
                            val startedEpoch = epoch
                            scope.launch {
                                // Stale-response guard: a reload (new preferences/account) supersedes this page.
                                cancellableRunCatching { api.airportContacts(page, AIRPORT_CONTACT_PAGE_SIZE) }
                                    .onSuccess { if (epoch == startedEpoch) state = state.withPage(it) }
                                    .onFailure { if (epoch == startedEpoch) state = state.failedKeepingRows() }
                            }
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally).testTag("airport-contacts-more")
                    ) { Text(strings.text(if (state.failed) UiTextAirportContacts.RETRY else UiTextAirportContacts.MORE)) }
                }
            }
        }
    }
}

@Composable
private fun AirportContactRow(item: AirportContactCountryDto, expanded: Boolean, onToggle: () -> Unit, onOpenFlight: ((String) -> Unit)?) {
    val strings = LocalUiStrings.current
    val summary = item.summaryParts(strings).joinToString(" · ")
    val a11y = strings.text(UiTextAirportContacts.ROW_A11Y, item.name, summary)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Only the header is the merged, tappable node; the details below keep their own semantics and tags.
            Column(
                Modifier.fillMaxWidth().testTag("airport-contact-${item.unitId}")
                    .clickable(role = Role.Button, onClick = onToggle)
                    .semantics(mergeDescendants = true) { contentDescription = a11y },
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (expanded) {
                Text(strings.text(UiTextAirportContacts.EXPLAIN, item.name), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("airport-contact-explain"))
                if (item.stayLandings > 0) {
                    Text(strings.text(UiTextAirportContacts.EXPLAIN_STAY), style = MaterialTheme.typography.bodySmall)
                }
                item.airports.forEach { airport ->
                    Text(airport.label(strings), style = MaterialTheme.typography.labelMedium)
                }
                Text(
                    strings.text(UiTextAirportContacts.DATES, strings.date(item.earliestOn), strings.date(item.latestOn)),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (onOpenFlight != null) {
                    item.links.forEach { link ->
                        TextButton(onClick = { onOpenFlight(link.flightId) }, modifier = Modifier.testTag("airport-contact-flight-${link.flightId}")) {
                            Text(strings.text(UiTextAirportContacts.FLIGHT_LINK, link.flightNumber, strings.date(link.onDate)), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
