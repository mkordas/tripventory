package io.tripventory.compose

import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportBoardFlightDto
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.AirportProfileDto
import io.tripventory.shared.domain.SavedFlightFilter
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.coroutines.delay

@Composable
fun AirportExplorerPanel(
    api: AirportDirectoryApi,
    selected: AirportDirectoryItemDto?,
    onSelectionChanged: (AirportDirectoryItemDto?) -> Unit,
    accountNamespace: String = "local",
    /** On-device airport copy and history; when given, the profile shows rarity, traits and the user's own counts. */
    collector: AirportCollectorSources? = null,
    /** Opens a recorded flight from the Lost to Time shelf; the shelf rows are plain text when absent. */
    onOpenFlight: ((String) -> Unit)? = null,
    onOpenFlights: ((SavedFlightFilter) -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    var query by remember(accountNamespace) { mutableStateOf("") }
    var results by remember(accountNamespace) { mutableStateOf(emptyList<AirportDirectoryItemDto>()) }
    var resolvedDirectoryQuery by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var profile by remember(accountNamespace) { mutableStateOf<AirportProfileDto?>(null) }
    var selectedBoardTab by remember(accountNamespace) { mutableStateOf("DEPARTURES") }
    var loading by remember(accountNamespace) { mutableStateOf(false) }
    var message by remember(accountNamespace) { mutableStateOf<String?>(null) }
    val airportSearchFocus = remember(accountNamespace) { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val latestSelected by rememberUpdatedState(selected)

    fun setDirectoryQuery(value: String) {
        query = value
        onSelectionChanged(null)
        profile = null
        results = emptyList()
        resolvedDirectoryQuery = null
        message = null
    }

    LaunchedEffect(query, selected, api, accountNamespace) {
        val term = query.trim()
        resolvedDirectoryQuery = null
        if (selected != null || term.length < 2) {
            results = emptyList()
        } else {
            delay(250)
            val search = cancellableRunCatching { api.searchDirectory(term) }
            if (latestSelected == null && query.trim() == term) {
                search.onSuccess {
                    results = it
                    resolvedDirectoryQuery = term
                    message = null
                }.onFailure {
                    results = emptyList()
                    message = strings.text(UiTextAviation.AIRPORT_LOAD_FAILED)
                }
            }
        }
    }

    var collectorView by remember(accountNamespace) { mutableStateOf<AirportPassportData?>(null) }
    val identifier = selected?.lookupIdentifier
    val catalogueRevision = collector?.catalogue?.revision?.collectAsState()?.value
    LaunchedEffect(identifier, collector, catalogueRevision) {
        collectorView = null
        val id = selected?.geoEntityId
        if (collector != null && id != null) {
            val airports = collector.catalogue.all()
            airports.firstOrNull { it.geoEntityId == id }?.let { entry ->
                val counters = loadAirportCounters(airports, collector.readCache, collector.outbox)[id]
                val facts = airportPassportFacts(entry.iataCode, collector.flights, collector.historyComplete).copy(counters = counters)
                collectorView = AirportPassportData(entry, facts)
            }
        }
    }
    LaunchedEffect(identifier, api, accountNamespace) {
        if (identifier == null) {
            profile = null
            loading = false
            return@LaunchedEffect
        }
        loading = true
        message = null
        val response = cancellableRunCatching { api.airportProfile(identifier) }
        if (latestSelected?.lookupIdentifier != identifier) return@LaunchedEffect
        response.onSuccess { profile = it }
            .onFailure { profile = null; message = strings.text(UiTextAviation.AIRPORT_LOAD_FAILED) }
        loading = false
    }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = if (selected == null) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background),
        modifier = Modifier.fillMaxWidth().testTag("airport-explorer")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(if (selected == null) 16.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selected == null) {
                Text(strings.text(UiTextAviation.AIRPORT_INTELLIGENCE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = query,
                    onValueChange = ::setDirectoryQuery,
                    modifier = Modifier.fillMaxWidth().focusRequester(airportSearchFocus).testTag("airport-search"),
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = {
                                    setDirectoryQuery("")
                                    airportSearchFocus.requestFocus()
                                },
                                modifier = Modifier.testTag("airport-search-clear"),
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = strings.text("airport.search_clear"))
                            }
                        }
                    } else null,
                    label = { Text(strings.text(UiTextAviation.AIRPORT_QUERY)) },
                    placeholder = { Text("KRK · EPKK · Kraków · Heathrow") },
                    singleLine = true
                )
            }
            results.forEach { airport ->
                TextButton(
                    onClick = {
                        focusManager.clearFocus()
                        selectedBoardTab = "DEPARTURES"
                        onSelectionChanged(airport)
                        query = airport.iataCode ?: airport.icaoCode ?: airport.sourceIdent ?: airport.name
                        results = emptyList()
                    },
                    modifier = Modifier.fillMaxWidth().testTag("airport-result-${airport.lookupIdentifier ?: airport.geoEntityId}")
                ) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(airport.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            listOfNotNull(airport.cityName, airport.countryName, airport.iataCode, airport.icaoCode).distinct().joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (selected == null && resolvedDirectoryQuery == query.trim() && results.isEmpty()) {
                Text(
                    strings.text(UiTextAviation.AIRPORT_SEARCH_EMPTY),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("airport-search-empty")
                )
            }

            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

            if (selected == null) LostToTimeShelf(api, accountNamespace, onOpenFlight)

            if (selected != null) {
                TextButton(onClick = { setDirectoryQuery("") }, modifier = Modifier.testTag("airport-search-clear")) {
                    Text("←  " + strings.text(UiTextAviation.AIRPORT_BACK))
                }
            }

            if (loading) {
                Text(strings.text(UiTextAviation.AIRPORT_LOADING), color = MaterialTheme.colorScheme.primary)
            }

            profile?.let { current ->
                AirportProfileContent(
                    profile = current,
                    connections = {
                        AirportConnectionsSection(api, collector, current.airport.geoEntityId, current.airport.iataCode, accountNamespace)
                    },
                    selectedBoardTab = selectedBoardTab,
                    onBoardTabChanged = { selectedBoardTab = it },
                    onOpenUrl = { url -> try { uriHandler.openUri(url) } catch (_: Throwable) {} },
                    onOpenFlights = onOpenFlights,
                    collectorView = collectorView?.takeIf { it.airport.geoEntityId == current.airport.geoEntityId }
                )
                if (current.flightBoard != null) {
                    AirportConnectionsSection(api, collector, current.airport.geoEntityId, current.airport.iataCode, accountNamespace)
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AirportProfileContent(
    connections: @Composable () -> Unit,
    profile: AirportProfileDto,
    selectedBoardTab: String,
    onBoardTabChanged: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    collectorView: AirportPassportData? = null,
    onOpenFlights: ((SavedFlightFilter) -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AirportPassport(profile, collectorView, onOpenFlights, connections, extraDetails = {
            AirportPassengerStatisticsCard(profile, onOpenUrl)
            profile.flightBoard?.delayIndex?.methodology?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        })

        val board = profile.flightBoard
        if (board != null) {
            board.delayIndex?.let { delay ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(strings.text(UiTextAviation.AIRPORT_DELAY_INDEX), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            strings.text(
                                when (delay.level) {
                                    "LOW" -> UiTextAviation.AIRPORT_DELAY_LOW
                                    "MODERATE" -> UiTextAviation.AIRPORT_DELAY_MODERATE
                                    else -> UiTextAviation.AIRPORT_DELAY_HIGH
                                }
                            ),
                            color = when (delay.level) {
                                "LOW" -> MaterialTheme.colorScheme.primary
                                "MODERATE" -> TripventorySemanticColors.warning
                                else -> MaterialTheme.colorScheme.error
                            },
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            strings.text(UiTextAviation.AIRPORT_DELAY_SUMMARY, delay.disruptedPercentage, delay.disruptedFlights, delay.totalFlights),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        delay.averageDelayMinutes?.let {
                            Text(strings.text(UiTextAviation.AIRPORT_AVERAGE_DELAY, it), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) boardContent@{
                    var showBoard by remember(profile.airport.geoEntityId) { mutableStateOf(false) }
                    AirportDisclosure(strings.text(UiTextAviation.AIRPORT_FLIGHT_BOARD), "airport-board-toggle", showBoard) {
                        showBoard = it
                    }
                    if (!showBoard) return@boardContent
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (selectedBoardTab == "DEPARTURES") Button(onClick = { onBoardTabChanged("DEPARTURES") }) {
                            Text(strings.text(UiTextAviation.AIRPORT_DEPARTURES))
                        } else OutlinedButton(onClick = { onBoardTabChanged("DEPARTURES") }) {
                            Text(strings.text(UiTextAviation.AIRPORT_DEPARTURES))
                        }
                        if (selectedBoardTab == "ARRIVALS") Button(onClick = { onBoardTabChanged("ARRIVALS") }) {
                            Text(strings.text(UiTextAviation.AIRPORT_ARRIVALS))
                        } else OutlinedButton(onClick = { onBoardTabChanged("ARRIVALS") }) {
                            Text(strings.text(UiTextAviation.AIRPORT_ARRIVALS))
                        }
                    }
                    val flights = if (selectedBoardTab == "DEPARTURES") board.departures else board.arrivals
                    if (flights.isEmpty()) {
                        Text(strings.text(UiTextAviation.AIRPORT_BOARD_EMPTY), style = MaterialTheme.typography.bodySmall)
                    } else {
                        flights.take(30).forEach { flight -> AirportBoardFlightRow(flight) }
                    }
                    Text(
                        strings.text(UiTextAviation.AIRPORT_SOURCE_NOTE, board.sourceCode, strings.dateTime(board.refreshedAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AirportPassengerStatisticsCard(profile: AirportProfileDto, onOpenUrl: (String) -> Unit) {
    val statistics = profile.passengerStatistics ?: return
    val strings = LocalUiStrings.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().testTag("airport-passenger-statistics")
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(strings.passengersLine(statistics.passengers, statistics.year), style = MaterialTheme.typography.bodySmall)
            statistics.sourceUrl?.takeIf { it.startsWith("https://") }?.let { source ->
                val attribution = when {
                    source.startsWith("https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/avia_paoa?") ->
                        strings.text(UiTextAviation.AIRPORT_EUROSTAT_ATTRIBUTION)
                    source == "https://doi.org/10.25318/2310025301-eng" ->
                        strings.text(UiTextAviation.AIRPORT_STATCAN_ATTRIBUTION, statistics.year)
                    else -> strings.text(UiTextAviation.AIRPORT_PASSENGER_DATA_SOURCE, statistics.year)
                }
                TextButton(onClick = { onOpenUrl(source) }, modifier = Modifier.testTag("airport-passenger-source")) {
                    Text(attribution, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun AirportBoardFlightRow(flight: AirportBoardFlightDto) {
    val strings = LocalUiStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val scheduled = airportBoardTime(flight.scheduledTimeLocal)
            val estimated = airportBoardTime(flight.estimatedTimeLocal)
            if (estimated != null && scheduled != null && estimated != scheduled) {
                Text(scheduled, textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(estimated, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            } else {
                Text(estimated ?: scheduled ?: "--:--", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            }
            Text(flight.flightNumber, fontWeight = FontWeight.SemiBold)
        }
        flight.airlineName?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val airportName = flight.otherAirportName?.trim()?.takeIf { it.isNotEmpty() }
        val airportCode = flight.otherAirportCode?.trim()?.takeIf { it.isNotEmpty() }
        val airportLabel = airportName ?: airportCode
        Text(
            airportLabel ?: strings.text(UiTextAviation.AIRPORT_UNKNOWN),
            style = MaterialTheme.typography.bodyMedium
        )
        val details = buildList {
            airportCode?.takeUnless { it.equals(airportLabel, ignoreCase = true) }?.let(::add)
            flight.status?.let(::add)
            flight.terminal?.let { add("${strings.text(UiTextAviation.AIRPORT_TERMINAL)} $it") }
            flight.gate?.let { add("${strings.text(UiTextAviation.AIRPORT_GATE)} $it") }
            flight.delayMinutes?.takeIf { it > 0 }?.let { add("+${it} min") }
        }
        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.fillMaxWidth().padding(top = 3.dp))
    }
}

private fun airportBoardTime(value: String?): String? {
    if (value.isNullOrBlank()) return null
    val time = if ('T' in value) value.substringAfter('T') else value.substringAfter(' ', value)
    return time.take(5)
}

/** Where the explorer finds the user's own airport history: the on-device catalogue, cached flights/visits and the pending queue. */
class AirportCollectorSources internal constructor(
    internal val catalogue: AirportOfflineCatalogue,
    internal val readCache: OfflineReadCache,
    internal val outbox: OfflineOutbox,
    internal val flights: List<SavedFlightOption> = emptyList(),
    internal val historyComplete: Boolean = true
)

@Composable
internal fun rememberAirportCollectorSources(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    flights: List<SavedFlightOption>,
    historyComplete: Boolean
): AirportCollectorSources = remember(catalogue, readCache, outbox, flights, historyComplete) {
    AirportCollectorSources(catalogue, readCache, outbox, flights, historyComplete)
}
