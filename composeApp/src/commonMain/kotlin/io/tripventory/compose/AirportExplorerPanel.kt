package io.tripventory.compose

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.AirportBoardFlightDto
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.AirportProfileDto
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun AirportExplorerPanel(
    api: AirportDirectoryApi,
    accountNamespace: String = "local",
    /** On-device airport copy and history; when given, the profile shows rarity, traits and the user's own counts. */
    collector: AirportCollectorSources? = null,
    /** Opens a recorded flight from the Lost to Time shelf; the shelf rows are plain text when absent. */
    onOpenFlight: ((String) -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    var query by remember(accountNamespace) { mutableStateOf("") }
    var results by remember(accountNamespace) { mutableStateOf(emptyList<AirportDirectoryItemDto>()) }
    var resolvedDirectoryQuery by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var selected by remember(accountNamespace) { mutableStateOf<AirportDirectoryItemDto?>(null) }
    var profile by remember(accountNamespace) { mutableStateOf<AirportProfileDto?>(null) }
    var selectedBoardTab by remember(accountNamespace) { mutableStateOf("DEPARTURES") }
    var loading by remember(accountNamespace) { mutableStateOf(false) }
    var message by remember(accountNamespace) { mutableStateOf<String?>(null) }
    val airportSearchFocus = remember(accountNamespace) { FocusRequester() }

    fun setDirectoryQuery(value: String) {
        query = value
        selected = null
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
            if (selected == null && query.trim() == term) {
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

    var collectorView by remember(accountNamespace) { mutableStateOf<Pair<AirportSnapshotEntryDto, AirportCounters?>?>(null) }
    val identifier = selected?.lookupIdentifier
    val catalogueRevision = collector?.catalogue?.revision?.collectAsState()?.value
    LaunchedEffect(identifier, collector, catalogueRevision) {
        collectorView = null
        val id = selected?.geoEntityId
        if (collector != null && id != null) {
            val airports = collector.catalogue.all()
            airports.firstOrNull { it.geoEntityId == id }?.let { entry ->
                collectorView = entry to loadAirportCounters(airports, collector.readCache, collector.outbox)[id]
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
        if (selected?.lookupIdentifier != identifier) return@LaunchedEffect
        response.onSuccess { profile = it }
            .onFailure { profile = null; message = strings.text(UiTextAviation.AIRPORT_LOAD_FAILED) }
        loading = false
    }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().testTag("airport-explorer")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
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
            results.forEach { airport ->
                TextButton(
                    onClick = {
                        selected = airport
                        query = listOfNotNull(airport.name, airport.iataCode ?: airport.icaoCode ?: airport.sourceIdent).joinToString(" · ")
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(strings.text(UiTextAviation.AIRPORT_PROFILE), fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { selected = null; profile = null; query = ""; message = null }) {
                        Text(strings.text(UiTextAviation.AIRPORT_BACK))
                    }
                }
            }

            if (loading) {
                Text(strings.text(UiTextAviation.AIRPORT_LOADING), color = MaterialTheme.colorScheme.primary)
            }

            profile?.let { current ->
                AirportProfileContent(
                    profile = current,
                    selectedBoardTab = selectedBoardTab,
                    onBoardTabChanged = { selectedBoardTab = it },
                    onOpenUrl = { url -> try { uriHandler.openUri(url) } catch (_: Throwable) {} },
                    collectorView = collectorView?.takeIf { it.first.geoEntityId == current.airport.geoEntityId }
                )
                AirportConnectionsSection(api, collector, current.airport.geoEntityId, current.airport.iataCode, accountNamespace)
            }
        }
    }
}

@Composable
private fun AirportProfileContent(
    profile: AirportProfileDto,
    selectedBoardTab: String,
    onBoardTabChanged: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    collectorView: Pair<AirportSnapshotEntryDto, AirportCounters?>? = null
) {
    val strings = LocalUiStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AirportProfileHeader(profile, collectorView, onOpenUrl)
        // Provenance is not part of the equal-height identity/weather header.
        AirportPassengerStatisticsCard(profile, onOpenUrl)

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
                        Text(delay.methodology, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } ?: InfoCard(
                title = strings.text(UiTextAviation.AIRPORT_DELAY_INDEX),
                body = strings.text(UiTextAviation.AIRPORT_DELAY_UNAVAILABLE)
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(strings.text(UiTextAviation.AIRPORT_FLIGHT_BOARD), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

/** Scale-aware threshold measured against the actual profile content, not the screen. */
internal fun airportProfileUsesBento(widthDp: Float, fontScale: Float): Boolean =
    widthDp / fontScale.coerceAtLeast(1f) >= 720f

/** Weather is a companion card, not a full-width dashboard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirportProfileHeader(
    profile: AirportProfileDto,
    collectorView: Pair<AirportSnapshotEntryDto, AirportCounters?>?,
    onOpenUrl: (String) -> Unit
) {
    val airport = profile.airport
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("airport-profile-header")) {
        val wide = airportProfileUsesBento(maxWidth.value, LocalDensity.current.fontScale)
        // Resolve widths before FlowRow measures heights. Weighted children can be
        // premeasured at a narrower width, inflating the equal-height row.
        val available = (maxWidth - 12.dp).coerceAtLeast(0.dp)
        val identityWidth = available * 0.54f
        val weatherWidth = available - identityWidth - 1.dp
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            maxItemsInEachRow = if (wide) 2 else 1
        ) {
            AirportIdentityCard(profile, onOpenUrl,
                modifier = if (wide) Modifier.width(identityWidth).fillMaxRowHeight() else Modifier.fillMaxWidth())
            AirportWeatherCard(profile.weather, airport.latitude, airport.longitude,
                modifier = if (wide) Modifier.width(weatherWidth).fillMaxRowHeight() else Modifier.fillMaxWidth(), expandedLayout = wide)
        }
    }
    // Reference data may arrive after the profile. Keep variable-height collection details
    // out of the equal-height identity/weather pair, regardless of catalogue timing.
    collectorView?.let { (entry, counters) ->
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth().testTag("airport-profile-collector")
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AirportRarityBadge(entry)
                AirportCollectorDetails(entry, counters)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirportIdentityCard(
    profile: AirportProfileDto,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier
) {
    val strings = LocalUiStrings.current
    val airport = profile.airport
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = MaterialTheme.shapes.large,
        modifier = modifier.testTag("airport-profile-identity")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val codes = listOfNotNull(airport.iataCode, airport.icaoCode, airport.sourceIdent).filter { it.isNotBlank() }.distinct()
            if (codes.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small) {
                        Text(codes.first(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                    if (codes.size > 1) Text(codes.drop(1).joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                }
            }
            Text(airport.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            val flag = airport.countryFlag
            val location = listOfNotNull(airport.cityName, flag?.name ?: airport.countryName, airport.countryName)
                .filter { it.isNotBlank() }.distinct().joinToString(", ")
            if (location.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (flag != null && (flag.flagEmoji != null || flag.mapKey in CUSTOM_FLAGS || flag.flagAssetKey in CUSTOM_FLAGS)) {
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
                            CountryFlag(
                                CountryItemDto(geoEntityId = flag.geoEntityId, name = flag.name, isoAlpha2 = flag.isoAlpha2,
                                    mapKey = flag.mapKey, flagEmoji = flag.flagEmoji, flagAssetKey = flag.flagAssetKey),
                                Modifier.size(width = 36.dp, height = 28.dp).testTag("airport-profile-country-flag")
                            )
                        }
                    }
                    Text(location, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (airport.lifecycleStatus == "ACTIVE" && !airport.timeZoneId.isNullOrBlank()) {
                AirportLocalTimeLine(airport.geoEntityId, airport.timeZoneId, strings)
            }
            Text(
                listOfNotNull(airport.timeZoneId, localizedAirportLifecycleStatus(strings, airport.lifecycleStatus)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                airport.iataCode?.takeIf { it.length == 3 && it.all { letter -> letter in 'A'..'Z' } }?.let { code ->
                    key(airport.geoEntityId, code) { AirportIataCopyButton(code) }
                }
                profile.mapUrl?.let { url ->
                    OutlinedButton(onClick = { onOpenUrl(url) }) { Text(strings.text(UiTextAviation.AIRPORT_MAP)) }
                }
                airport.websiteUrl?.let { url ->
                    OutlinedButton(onClick = { onOpenUrl(url) }) { Text(strings.text(UiTextAviation.AIRPORT_WEBSITE)) }
                }
                airport.wikipediaUrl?.let { url ->
                    TextButton(onClick = { onOpenUrl(url) }) { Text(strings.text(UiTextAviation.AIRPORT_WIKIPEDIA)) }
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
        Text(
            flight.otherAirportName ?: flight.otherAirportCode ?: strings.text(UiTextAviation.AIRPORT_UNKNOWN),
            style = MaterialTheme.typography.bodyMedium
        )
        val details = buildList {
            flight.otherAirportCode?.let(::add)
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

@Composable
private fun InfoCard(title: String, body: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Where the explorer finds the user's own airport history: the on-device catalogue, cached flights/visits and the pending queue. */
class AirportCollectorSources internal constructor(
    internal val catalogue: AirportOfflineCatalogue,
    internal val readCache: OfflineReadCache,
    internal val outbox: OfflineOutbox
)

@Composable
private fun AirportIataCopyButton(code: String) {
    val strings = LocalUiStrings.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copied by remember(code) { mutableStateOf<Boolean?>(null) }
    var busy by remember(code) { mutableStateOf(false) }
    OutlinedButton(
        modifier = Modifier.testTag("airport-copy-iata"),
        enabled = !busy,
        onClick = {
            if (!busy) {
                busy = true
                // Start browser clipboard access inside the originating click.
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        copied = platformCopyTextConfirmed(code)
                            ?: runCatching { clipboard.setText(AnnotatedString(code)); true }.getOrDefault(false)
                    } finally {
                        busy = false
                    }
                }
            }
        }
    ) {
        Text(strings.text(when (copied) {
            true -> UiTextAviation.AIRPORT_IATA_COPIED
            false -> UiTextAviation.AIRPORT_IATA_COPY_FAILED
            null -> UiTextAviation.AIRPORT_COPY_IATA
        }))
    }
}
