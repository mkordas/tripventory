package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextAirportContacts
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.AirportContactCountryDto
import io.tripventory.shared.api.CountryItemDto
import kotlinx.coroutines.launch

/**
 * Factual "visited by airport only" strip in Explore > Countries (TV-341): one flag tile per country with role icons,
 * a short detail on tap, and an optional session-only map mark. Read-only: it never changes counts or preferences.
 * A tile carries the same amber ring as its map mark, so no legend text is needed.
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
    var selectedId by remember(accountNamespace) { mutableStateOf<String?>(null) }

    LaunchedEffect(api, accountNamespace, countryPrefsVersion, active, reload) {
        if (!active) return@LaunchedEffect
        // Never show an earlier account's or earlier preferences' rows as current while the read refreshes.
        epoch++
        selectedId = null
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
    val markColor = airportContactMarkColor(dark)
    EntitySection(
        title = strings.text(UiTextAirportContacts.TITLE),
        modifier = modifier.testTag("airport-contacts-shelf"),
        trailing = {
            if (state.loaded.isNotEmpty()) MapPill(on = layerOn, markColor = markColor, onChange = { focus.clearFocus(force = true); onLayerChange(it) })
        }
    ) {
        when {
            state.loading -> Text(strings.text(UiTextAirportContacts.LOADING), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("airport-contacts-loading"))
            state.failed && state.loaded.isEmpty() -> {
                Text(strings.text(UiTextAirportContacts.ERROR), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("airport-contacts-error"))
                TextButton(onClick = { focus.clearFocus(force = true); reload++ }, modifier = Modifier.testTag("airport-contacts-retry")) {
                    Text(strings.text(UiTextAirportContacts.RETRY))
                }
            }
            else -> {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    state.loaded.forEach { item ->
                        val country = countryById[item.unitId]
                        AirportTile(
                            item = item,
                            country = country,
                            selected = selectedId == item.unitId,
                            ringed = layerOn && country?.mapKey in marked,
                            markColor = markColor,
                            onClick = { focus.clearFocus(force = true); selectedId = if (selectedId == item.unitId) null else item.unitId }
                        )
                    }
                    if (state.hasMore || state.failed) {
                        MoreTile(failed = state.failed, onClick = {
                            focus.clearFocus(force = true)
                            val page = state.nextPage
                            val startedEpoch = epoch
                            scope.launch {
                                // Stale-response guard: a reload (new preferences/account) supersedes this page.
                                cancellableRunCatching { api.airportContacts(page, AIRPORT_CONTACT_PAGE_SIZE) }
                                    .onSuccess { if (epoch == startedEpoch) state = state.withPage(it) }
                                    .onFailure { if (epoch == startedEpoch) state = state.failedKeepingRows() }
                            }
                        })
                    }
                }
                state.loaded.firstOrNull { it.unitId == selectedId }?.let { item ->
                    AirportDetail(item, onOpenFlight)
                }
                if (state.unresolvedContacts > 0) {
                    Row(Modifier.testTag("airport-contacts-unresolved"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(StatIcons.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Text(strings.text(UiTextAirportContacts.UNRESOLVED, state.unresolvedContacts), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (state.failed) {
                    Text(strings.text(UiTextAirportContacts.ERROR), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("airport-contacts-error"))
                }
            }
        }
    }
}

/** One tappable pill that turns the map marks on and off; amber when on, quiet when off. */
@Composable
private fun MapPill(on: Boolean, markColor: Color, onChange: (Boolean) -> Unit) {
    val label = LocalUiStrings.current.text(UiTextAirportContacts.LAYER_ON)
    Surface(
        shape = RoundedCornerShape(50),
        color = if (on) markColor.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (on) markColor else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.testTag("airport-contacts-layer")
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .semantics { contentDescription = label }
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(StatIcons.Public, contentDescription = null, tint = if (on) markColor else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** A passport-stamp style tile: big flag, country, and one small icon per contact role with its count. */
@Composable
private fun AirportTile(
    item: AirportContactCountryDto,
    country: CountryItemDto?,
    selected: Boolean,
    ringed: Boolean,
    markColor: Color,
    onClick: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val tint = MaterialTheme.colorScheme.tertiary
    val a11y = strings.text(UiTextAirportContacts.ROW_A11Y, item.name, item.summaryParts(strings).joinToString(" · "))
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(if (ringed) 2.dp else 1.dp, if (ringed) markColor else tint.copy(alpha = 0.3f)),
        modifier = Modifier.width(112.dp).testTag("airport-contact-${item.unitId}")
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = a11y }
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 12.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (country != null) CountryFlag(country, Modifier.size(width = 40.dp, height = 28.dp))
            else Icon(StatIcons.Flag, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
            Text(
                item.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.departures > 0) RoleCount(StatIcons.FlightTakeoff, item.departures, tint)
                if (item.transitLandings > 0) RoleCount(StatIcons.FlightLand, item.transitLandings, tint)
                if (item.stayLandings > 0) RoleCount(StatIcons.Place, item.stayLandings, tint)
            }
        }
    }
}

@Composable
private fun RoleCount(icon: ImageVector, count: Int, tint: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Text(count.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Last tile of the strip: loads the next page (or retries after an error). */
@Composable
private fun MoreTile(failed: Boolean, onClick: () -> Unit) {
    val strings = LocalUiStrings.current
    val label = strings.text(if (failed) UiTextAirportContacts.RETRY else UiTextAirportContacts.MORE)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.width(84.dp).testTag("airport-contacts-more").clickable(role = Role.Button, onClick = onClick)
    ) {
        Column(Modifier.padding(vertical = 12.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (failed) "↻" else "+", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/** Short detail for the tapped tile: one quiet line, role pills, airport codes, dates, flight chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirportDetail(item: AirportContactCountryDto, onOpenFlight: ((String) -> Unit)?) {
    val strings = LocalUiStrings.current
    val tint = MaterialTheme.colorScheme.tertiary
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(StatIcons.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Text(
                strings.text(UiTextAirportContacts.EXPLAIN), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("airport-contact-explain")
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (item.departures > 0) Pill(StatIcons.FlightTakeoff, strings.text(UiTextAirportContacts.DEPARTURES, item.departures), tint)
            if (item.transitLandings > 0) Pill(StatIcons.FlightLand, strings.text(UiTextAirportContacts.TRANSIT, item.transitLandings), tint)
            if (item.stayLandings > 0) Pill(StatIcons.Place, strings.text(UiTextAirportContacts.STAY, item.stayLandings), tint)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item.airports.forEach { Pill(null, it.iata, MaterialTheme.colorScheme.primary) }
            Pill(StatIcons.CalendarMonth, item.dateLabel(strings), MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onOpenFlight != null && item.links.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item.links.forEach { link ->
                    Pill(
                        StatIcons.FlightTakeoff, link.flightNumber, MaterialTheme.colorScheme.primary, filled = true,
                        description = strings.text(UiTextAirportContacts.FLIGHT_LINK, link.flightNumber, strings.date(link.onDate)),
                        modifier = Modifier.testTag("airport-contact-flight-${link.flightId}").clickable(role = Role.Button) { onOpenFlight(link.flightId) }
                    )
                }
            }
        }
    }
}

/** Small rounded label with an optional leading icon; the one chip shape used across the detail. */
@Composable
private fun Pill(
    icon: ImageVector?,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    description: String? = null,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = tint.copy(alpha = if (filled) 0.16f else 0.1f),
        modifier = modifier.let { if (description != null) it.semantics { contentDescription = description } else it }
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
