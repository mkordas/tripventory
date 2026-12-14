package io.tripventory.compose

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportBoardFlightDto
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.AirportProfileDto
import io.tripventory.shared.api.AirportWeatherDto
import kotlinx.coroutines.delay

@Composable
fun AirportExplorerPanel(
    api: AirportDirectoryApi,
    accountNamespace: String = "local",
    /** On-device airport copy and history; when given, the profile shows rarity, traits and the user's own counts. */
    collector: AirportCollectorSources? = null
) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    var query by remember(accountNamespace) { mutableStateOf("") }
    var results by remember(accountNamespace) { mutableStateOf(emptyList<AirportDirectoryItemDto>()) }
    var selected by remember(accountNamespace) { mutableStateOf<AirportDirectoryItemDto?>(null) }
    var profile by remember(accountNamespace) { mutableStateOf<AirportProfileDto?>(null) }
    var selectedBoardTab by remember(accountNamespace) { mutableStateOf("DEPARTURES") }
    var loading by remember(accountNamespace) { mutableStateOf(false) }
    var message by remember(accountNamespace) { mutableStateOf<String?>(null) }

    LaunchedEffect(query, selected, api, accountNamespace) {
        if (selected != null || query.trim().length < 2) {
            results = emptyList()
        } else {
            delay(250)
            runCatching { api.searchDirectory(query.trim()) }
                .onSuccess { results = it; message = null }
                .onFailure { results = emptyList(); message = strings.text(UiTextAviation.AIRPORT_LOAD_FAILED) }
        }
    }

    var collectorView by remember(accountNamespace) { mutableStateOf<Pair<AirportSnapshotEntryDto, AirportCounters?>?>(null) }
    val identifier = selected?.lookupIdentifier
    LaunchedEffect(identifier, collector) {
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
        runCatching { api.airportProfile(identifier) }
            .onSuccess { profile = it }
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
                onValueChange = { query = it; selected = null; profile = null; message = null },
                modifier = Modifier.fillMaxWidth().testTag("airport-search"),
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

            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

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
    val airport = profile.airport
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(airport.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    listOfNotNull(airport.cityName, airport.countryName).joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    listOfNotNull(airport.iataCode, airport.icaoCode, airport.sourceIdent).distinct().joinToString(" · "),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    listOfNotNull(airport.timeZoneId, localizedAirportLifecycleStatus(strings, airport.lifecycleStatus)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                collectorView?.let { (entry, counters) ->
                    AirportRarityBadge(entry)
                    AirportCollectorDetails(entry, counters, Modifier.testTag("airport-profile-collector"))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

        AirportWeatherCard(profile.weather, profile.airport.latitude, profile.airport.longitude, profile.airport.iataCode ?: profile.airport.name)

        val board = profile.flightBoard
        if (board == null) {
            InfoCard(
                title = strings.text(UiTextAviation.AIRPORT_FLIGHT_BOARD),
                body = strings.text(UiTextAviation.AIRPORT_BOARD_UNAVAILABLE)
            )
        } else {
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
                                "MODERATE" -> MaterialTheme.colorScheme.tertiary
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
private fun AirportWeatherCard(weather: AirportWeatherDto?, latitude: Double?, longitude: Double?, label: String) {
    val strings = LocalUiStrings.current
    val source = remember { OpenMeteoWeatherSource() }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(strings.text(UiTextAviation.AIRPORT_WEATHER), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            // Open-Meteo is fetched on its own as the page opens, so there is a reading even without a METAR.
            AutoWeatherLine(label, latitude, longitude, source, strings, tag = "airport-weather-open-meteo")
            weather?.let {
                val facts = buildList {
                    it.temperatureC?.let { t -> add("${strings.decimal(t, 0)}°C") }
                    it.flightCategory?.let { c -> add(c) }
                    if (it.windSpeedKnots != null) {
                        val direction = it.windDirectionDegrees?.let { d -> "${d.toString().padStart(3, '0')}° " }.orEmpty()
                        add("${strings.text(UiTextAviation.AIRPORT_WIND)} $direction${it.windSpeedKnots} kt")
                    }
                    it.visibilityStatuteMiles?.let { v -> add("${strings.text(UiTextAviation.AIRPORT_VISIBILITY)} $v SM") }
                }
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "))
                it.observedAt?.let { t -> Text("${strings.text(UiTextAviation.AIRPORT_OBSERVED)} ${strings.dateTime(t)}", style = MaterialTheme.typography.labelSmall) }
                it.metarRaw?.let { m -> Text("METAR · $m", style = MaterialTheme.typography.bodySmall) }
                it.tafRaw?.let { t -> Text("TAF · $t", style = MaterialTheme.typography.bodySmall) }
                Text("NOAA Aviation Weather", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(strings.text(UiTextAviation.FLIGHTD_WEATHER_NOTE), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
