package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.StatIcons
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
 * preferences, and the optional map marks is session state owned by the caller (off by default).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirportContactsShelf(
    api: TravelDataApi,
    accountNamespace: String,
    active: Boolean,
    countryPrefsVersion: Int,
    countries: List<CountryItemDto>,
    layerOn: Boolean,
    onLayerChange: (Boolean) -> Unit,
    onMarkedKeys: (Set<String>) -> Unit,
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

    val marked = remember(state.loaded, countries) { airportContactMapKeys(state.loaded, countries) }
    LaunchedEffect(layerOn, marked) { onMarkedKeys(if (layerOn) marked else emptySet()) }
    val countryById = remember(countries) { countries.associateBy { it.geoEntityId } }

    if (state.hidden) return
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    EntitySection(
        title = strings.text(UiTextAirportContacts.TITLE),
        modifier = modifier.testTag("airport-contacts-shelf"),
        trailing = {
            if (state.totalCount > 0) {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(
                        state.totalCount.toString(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                    )
                }
            }
        }
    ) {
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
                    val layerLabel = strings.text(UiTextAirportContacts.LAYER_ON)
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(StatIcons.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                Text(layerLabel, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Switch(
                                    checked = layerOn,
                                    onCheckedChange = { focus.clearFocus(force = true); onLayerChange(it) },
                                    modifier = Modifier.testTag("airport-contacts-layer").semantics { contentDescription = layerLabel }
                                )
                            }
                            if (layerOn) {
                                Row(
                                    Modifier.padding(bottom = 6.dp).testTag("airport-contacts-legend"),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(Modifier.size(10.dp).background(airportContactMarkColor(dark), CircleShape))
                                    Text(strings.text(UiTextAirportContacts.LEGEND), style = MaterialTheme.typography.labelMedium)
                                }
                                if (airportContactCoveragePartial(state, marked)) {
                                    Text(
                                        strings.text(UiTextAirportContacts.PARTIAL, marked.size, state.totalCount),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(bottom = 6.dp).testTag("airport-contacts-partial")
                                    )
                                }
                            }
                        }
                    }
                }
                state.loaded.forEach { item ->
                    AirportContactRow(
                        item = item,
                        country = countryById[item.unitId],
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirportContactRow(
    item: AirportContactCountryDto,
    country: CountryItemDto?,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenFlight: ((String) -> Unit)?
) {
    val strings = LocalUiStrings.current
    val tint = MaterialTheme.colorScheme.tertiary
    val a11y = strings.text(UiTextAirportContacts.ROW_A11Y, item.name, item.summaryParts(strings).joinToString(" · "))
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Only the header is the merged, tappable node; the details below keep their own semantics and tags.
            Row(
                Modifier.fillMaxWidth().testTag("airport-contact-${item.unitId}")
                    .clickable(role = Role.Button, onClick = onToggle)
                    .semantics(mergeDescendants = true) { contentDescription = a11y },
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top
            ) {
                if (country != null) CountryFlag(country, Modifier.size(32.dp))
                else Icon(StatIcons.Flag, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (item.departures > 0) RoleChip(StatIcons.FlightTakeoff, strings.text(UiTextAirportContacts.DEPARTURES, item.departures), tint)
                        if (item.transitLandings > 0) RoleChip(StatIcons.FlightLand, strings.text(UiTextAirportContacts.TRANSIT, item.transitLandings), tint)
                        if (item.stayLandings > 0) RoleChip(StatIcons.Place, strings.text(UiTextAirportContacts.STAY, item.stayLandings), tint)
                    }
                }
            }
            if (expanded) {
                Column(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(12.dp)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(strings.text(UiTextAirportContacts.EXPLAIN, item.name), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("airport-contact-explain"))
                    if (item.stayLandings > 0) {
                        Text(strings.text(UiTextAirportContacts.EXPLAIN_STAY), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    item.airports.forEach { airport ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(StatIcons.FlightTakeoff, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                            Text(airport.label(strings), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(StatIcons.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Text(
                            strings.text(UiTextAirportContacts.DATES, strings.date(item.earliestOn), strings.date(item.latestOn)),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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
}

/** Compact pill naming one contact role: a small icon plus its localized count text. */
@Composable
private fun RoleChip(icon: ImageVector, label: String, tint: androidx.compose.ui.graphics.Color) {
    Surface(shape = RoundedCornerShape(50), color = tint.copy(alpha = 0.12f)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
