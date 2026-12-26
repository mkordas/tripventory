package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import io.tripventory.shared.api.AirportSnapshotEntryDto
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import kotlinx.coroutines.ensureActive
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportConnectionDto
import io.tripventory.shared.api.AirportConnectionFlightDto
import io.tripventory.shared.api.AirportConnectionsDto
import io.tripventory.shared.offline.airports.AirportConnections

/**
 * TV-358: the user's own most frequent direct connections at the selected airport. Online it reads the grouped server
 * query; when the server cannot answer it ranks the locally cached flights with the same rules and says so. A schematic
 * list only: no map, route planning or inferred home airport.
 */
@Composable
internal fun AirportConnectionsSection(
    api: AirportDirectoryApi,
    collector: AirportCollectorSources?,
    airportId: String,
    iataCode: String?,
    accountNamespace: String
) {
    val strings = LocalUiStrings.current
    var connections by remember(accountNamespace, airportId) { mutableStateOf<AirportConnectionsDto?>(null) }
    var fromCache by remember(accountNamespace, airportId) { mutableStateOf(false) }
    var failed by remember(accountNamespace, airportId) { mutableStateOf(false) }
    var failureIsError by remember(accountNamespace, airportId) { mutableStateOf(false) }
    var failureMessageKey by remember(accountNamespace, airportId) { mutableStateOf(UiTextAviation.AIRPORT_CONNECTIONS_LOAD_FAILED) }
    var drill by remember(accountNamespace, airportId) { mutableStateOf<AirportConnectionDto?>(null) }
    var names by remember(accountNamespace) { mutableStateOf<Map<String, AirportSnapshotEntryDto>>(emptyMap()) }

    LaunchedEffect(collector) {
        // Names come from the on-device airport copy, so the list can say "London Heathrow", not only "LHR".
        names = collector?.catalogue?.all().orEmpty().filter { it.iataCode.isNotBlank() }.associateBy { it.iataCode.trim().uppercase() }
    }
    val disconnected by OfflineMode.disconnected.collectAsState()
    val readCache = collector?.readCache
    val privateScope = connectionsReadScope(airportId)
    val parentScope = entityReadScope(airportId)
    val profileScope = airportProfileReadScope(airportId)
    val denials = readCache?.privateReadDenials?.collectAsState()?.value.orEmpty()
    val parentDenied = parentScope in denials || profileScope in denials || privateAirportHistoryKeys.any { it in denials }
    val blocked = parentDenied || privateScope in denials
    LaunchedEffect(airportId, api, collector, accountNamespace, disconnected, parentDenied) {
        connections = null; fromCache = false; failed = false; failureIsError = false
        failureMessageKey = UiTextAviation.AIRPORT_CONNECTIONS_LOAD_FAILED
        drill = null
        if (parentDenied) { failed = true; failureIsError = true; return@LaunchedEffect }
        if (!disconnected) {
            val attempt = readCache?.beginPrivateRead(privateScope)
            val result = cancellableRunCatching { api.airportConnections(airportId) }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (attempt != null && readCache?.currentPrivateRead(privateScope, attempt) != true) return@LaunchedEffect
            val loaded = result.getOrNull()
            if (loaded?.airportId == airportId) {
                if (attempt != null && readCache?.resolvePrivateRead(privateScope, attempt, true, privateAirportHistoryKeys) != true) return@LaunchedEffect
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                connections = loaded
                return@LaunchedEffect
            }
            val error = result.exceptionOrNull()
            val denied = isAuthoritativeDenial(error)
            val retryable = error?.let(::isRetryableForOfflineRead) == true
            if (!retryable) {
                if (denied && attempt != null) readCache?.resolvePrivateRead(privateScope, attempt, false, privateAirportHistoryKeys)
                failureMessageKey = if ((error as? ApiCallException)?.statusCode == 401) UiText.AUTH_SESSION_EXPIRED else UiTextAviation.AIRPORT_CONNECTIONS_LOAD_FAILED
                failed = true; failureIsError = true
                return@LaunchedEffect
            }
        }
        if (readCache?.privateReadDenied(privateScope) == true || blocked) { failed = true; failureIsError = true; return@LaunchedEffect }
        val cached = if (collector != null && !iataCode.isNullOrBlank()) {
            val (flights, _) = loadAirportFacts(collector.readCache, collector.outbox)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (collector.readCache.privateReadDenied(parentScope) || collector.readCache.privateReadDenied(profileScope) || collector.readCache.privateReadDenied(privateScope) ||
                privateAirportHistoryKeys.any(collector.readCache::privateReadDenied)) null
            else AirportConnections.rank(airportId, iataCode, flights)
        } else null
        connections = cached; fromCache = cached != null; failed = cached == null; failureIsError = false
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().testTag("airport-connections")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_INTRO), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (failed) Text(
                strings.text(failureMessageKey),
                color = if (failureIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            if (fromCache && !blocked) {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.testTag("airport-connections-offline")) {
                    Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_OFFLINE), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                }
            }
            connections?.takeUnless { blocked }?.let { current ->
                if (current.neighbors.isEmpty()) Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_EMPTY), style = MaterialTheme.typography.bodyMedium)
                current.neighbors.forEachIndexed { index, neighbor ->
                    val canDrill = neighbor.otherAirportId != null && !fromCache
                    val opened = drill?.otherIataCode == neighbor.otherIataCode
                    ConnectionRow(
                        rank = index + 1, neighbor = neighbor, airport = names[neighbor.otherIataCode.trim().uppercase()],
                        counts = strings.text(UiTextAviation.AIRPORT_CONNECTIONS_ROW, neighbor.outboundCount, neighbor.inboundCount),
                        onClick = if (canDrill) ({ drill = if (opened) null else neighbor }) else null
                    )
                    if (opened) AirportConnectionFlights(api, airportId, neighbor, accountNamespace, readCache) { drill = null }
                }
                if (current.remainingDistinct > 0) Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_MORE, current.remainingDistinct), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (current.unknownEndpointFlights > 0) Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_UNKNOWN, current.unknownEndpointFlights), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** One neighbour: rank medallion, code and place, a plain from/to line and the total as the editorial number. */
@Composable
private fun ConnectionRow(rank: Int, neighbor: AirportConnectionDto, airport: AirportSnapshotEntryDto?, counts: String, onClick: (() -> Unit)?) {
    val place = listOfNotNull(airport?.cityName, airport?.countryName).distinct().joinToString(" · ")
    val label = "$rank. ${neighbor.otherIataCode}${airport?.name?.let { " $it" } ?: ""}, $counts"
    val clickable = if (onClick != null) Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick) else Modifier
    Row(
        Modifier.fillMaxWidth().then(clickable).heightIn(min = 56.dp).padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = label; if (onClick != null) role = Role.Button }
            .testTag("airport-connection-${neighbor.otherIataCode}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Text("$rank", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                listOfNotNull(neighbor.otherIataCode, airport?.name).joinToString(" · "),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (place.isNotEmpty()) Text(place, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(counts, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("${neighbor.totalCount}", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
    }
}

private fun connectionFlightsReadScope(airportId: String, otherAirportId: String): String =
    "airport-connection-flights:$airportId:$otherAirportId"

@Composable
private fun AirportConnectionFlights(api: AirportDirectoryApi, airportId: String, neighbor: AirportConnectionDto, accountNamespace: String,
                                     readCache: io.tripventory.shared.offline.OfflineReadCache?, onClose: () -> Unit) {
    val strings = LocalUiStrings.current
    val otherId = neighbor.otherAirportId ?: return
    val disconnected by OfflineMode.disconnected.collectAsState()
    var items by remember(accountNamespace, airportId, otherId) { mutableStateOf(emptyList<AirportConnectionFlightDto>()) }
    var nextPage by remember(accountNamespace, airportId, otherId) { mutableStateOf<Int?>(0) }
    var failed by remember(accountNamespace, airportId, otherId) { mutableStateOf(false) }
    var failureIsError by remember(accountNamespace, airportId, otherId) { mutableStateOf(false) }
    var failureMessageKey by remember(accountNamespace, airportId, otherId) { mutableStateOf(UiTextAviation.AIRPORT_CONNECTIONS_LOAD_FAILED) }
    var requested by remember(accountNamespace, airportId, otherId) { mutableStateOf(0) }

    LaunchedEffect(airportId, otherId, requested, api, disconnected, readCache) {
        val parent = connectionsReadScope(airportId)
        if (readCache?.privateReadDenied(parent) == true) {
            items = emptyList(); nextPage = null; failed = true; failureIsError = true
            failureMessageKey = UiTextAviation.AIRPORT_CONNECTIONS_LOAD_FAILED
            return@LaunchedEffect
        }
        if (disconnected) {
            if (items.isEmpty()) {
                failed = true; failureIsError = false
                failureMessageKey = UiText.STATE_NO_COPY
            }
            return@LaunchedEffect
        }
        val page = nextPage ?: return@LaunchedEffect
        if (page != items.size / PAGE_SIZE) return@LaunchedEffect
        val flightsScope = connectionFlightsReadScope(airportId, otherId)
        val attempt = readCache?.beginPrivateRead(flightsScope)
        val response = cancellableRunCatching { api.airportConnectionFlights(airportId, otherId, page, PAGE_SIZE) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (attempt != null && readCache?.currentPrivateRead(flightsScope, attempt) != true) return@LaunchedEffect
        val result = response.getOrNull()?.takeIf { it.page == page && it.pageSize == PAGE_SIZE }
        if (result != null) {
            items = items + result.items
            nextPage = if (result.hasNext) page + 1 else null
            failed = false; failureIsError = false
            failureMessageKey = UiTextAviation.AIRPORT_CONNECTIONS_LOAD_FAILED
        } else {
            val error = response.exceptionOrNull()
            val denied = isAuthoritativeDenial(error)
            val retryable = error?.let(::isRetryableForOfflineRead) == true
            failed = true
            failureIsError = !retryable
            failureMessageKey = if ((error as? ApiCallException)?.statusCode == 401) UiText.AUTH_SESSION_EXPIRED else UiTextAviation.AIRPORT_CONNECTIONS_LOAD_FAILED
            if (denied) {
                items = emptyList()
                nextPage = null
                readCache?.let { cache ->
                    val revoke = cache.beginPrivateRead(parent)
                    cache.resolvePrivateRead(parent, revoke, false, privateAirportHistoryKeys)
                }
            } else if (!retryable) {
                nextPage = null
            }
        }
    }

    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().testTag("airport-connection-flights")) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_PAGE, neighbor.otherIataCode), style = MaterialTheme.typography.labelLarge)
            if (failed) Text(
                strings.text(failureMessageKey),
                color = if (failureIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
            )
            items.forEach { flight ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(flight.effectiveDepartureDateLocal, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(88.dp))
                    Text("${flight.originIata} → ${flight.destinationIata}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    flight.flightNumber?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (nextPage != null && !disconnected) OutlinedButton(onClick = { requested++ }) { Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_LOAD_MORE)) }
                TextButton(onClick = onClose) { Text(strings.text(UiTextAviation.AIRPORT_CONNECTIONS_CLOSE)) }
            }
        }
    }
}

private const val PAGE_SIZE = 20
