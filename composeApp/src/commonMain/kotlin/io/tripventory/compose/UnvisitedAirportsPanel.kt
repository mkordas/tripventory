package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.LoadingState
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightMomentInputDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.api.VisitEpisodeDto
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import io.tripventory.shared.domain.parseInstantMillis
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.airports.AirportCollection
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.FlightEndpoints
import io.tripventory.shared.offline.airports.UnvisitedAirportRanking
import io.tripventory.shared.offline.airports.VisitedAirports
import io.tripventory.shared.offline.airports.displayRarity
import io.tripventory.shared.offline.streamOf
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The largest airports the user has not visited yet. Everything comes from the on-device airport copy, the offline read
 * cache and the pending queue, so it works without a connection and a flight or visit queued offline counts at once.
 */
@Composable
internal fun UnvisitedAirportsPanel(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    strings: UiStrings,
    refreshKey: Any? = null,
    historyAvailability: FlightHistoryAvailability,
    travelDataApi: TravelDataApi,
    historyAccountNamespace: String?,
    currentHistoryAccount: () -> GoogleAccount?,
    onRetryHistory: () -> Unit,
) {
    val revision by catalogue.revision.collectAsState()
    var limit by rememberSaveable(readCache) { mutableStateOf(PREVIEW_SIZE) }
    var ranked by remember(catalogue, readCache, outbox) { mutableStateOf<List<AirportSnapshotEntryDto>?>(null) }
    var hasFigures by remember(catalogue, readCache, outbox) { mutableStateOf(false) }
    var historyKnown by remember(readCache, outbox) { mutableStateOf(false) }
    var retry by remember(readCache, outbox) { mutableStateOf(0) }
    val travelRevision = LocalOfflineCopyStatus.current?.worldmarkRevision
    LaunchedEffect(catalogue, revision, readCache, outbox, refreshKey, travelRevision, historyAvailability, travelDataApi, retry) {
        fun isCurrentOwner() = historyAccountNamespace == null || currentHistoryAccount()?.subject == historyAccountNamespace
        if (!isCurrentOwner()) return@LaunchedEffect
        val airports = catalogue.all()
        hasFigures = airports.any { (it.annualPassengers ?: 0L) > 0L }
        var snapshot = loadAirportFactSnapshot(readCache, outbox)
        // The panel is lazy. Request only the missing visit history when the user reaches
        // it, rather than starting another app-wide read or inventing an empty history.
        if (hasFigures && historyAvailability.hasKnownTotal && !snapshot.visitsKnown) {
            val sameOwner = captureAirportHistoryOwnerFence(historyAccountNamespace, currentHistoryAccount)
            val onlineTimeline = if (sameOwner()) cancellableRunCatching { travelDataApi.listVisitTimeline() }.getOrNull() else null
            coroutineContext.ensureActive()
            if (!isCurrentOwner()) return@LaunchedEffect
            // The token provider may refresh or switch accounts before Compose disposes this effect.
            // Never cache or display a response from a changed authenticated session object.
            if (onlineTimeline != null && sameOwner()) {
                readCache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()), onlineTimeline)
                // A full device must not turn a successful online read into an unknown history.
                snapshot = loadAirportFactSnapshot(readCache, outbox, onlineTimeline)
            }
        }
        coroutineContext.ensureActive()
        if (!isCurrentOwner()) return@LaunchedEffect
        historyKnown = historyAvailability.hasKnownTotal && snapshot.complete
        ranked = if (historyKnown) UnvisitedAirportRanking.top(airports,
            VisitedAirports.ids(airports, snapshot.flights, snapshot.visits), UnvisitedAirportRanking.MAX_LIMIT)
            else emptyList()
    }
    val rows = ranked
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("unvisited-airports"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var showMethod by rememberSaveable { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(strings.text(UiTextAviation.UV_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (!rows.isNullOrEmpty()) {
                    Text(strings.text(UiTextAviation.FLIGHTD_BRIEFING_PASSENGER_LABEL),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            IconButton(onClick = { showMethod = !showMethod }, modifier = Modifier.testTag("unvisited-method")) {
                Icon(Icons.Default.Info, strings.text(UiTextSightAchievements.DETAILS),
                    tint = if (showMethod) colors.primary else colors.onSurfaceVariant)
            }
        }
        if (showMethod) Text(strings.text(UiTextAviation.UV_INTRO), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (rows == null) {
            LoadingState()
            return@Column
        }
        if (hasFigures && (!historyKnown || !historyAvailability.hasKnownTotal)) {
            Text(strings.text(UiTextAviation.UV_HISTORY_INCOMPLETE),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            TextButton(onClick = { onRetryHistory(); retry++ }, modifier = Modifier.testTag("unvisited-history-retry")) {
                Text(strings.text(UiText.STATE_RETRY))
            }
            return@Column
        }
        if (rows.isEmpty()) {
            Text(strings.text(if (hasFigures) UiTextAviation.UV_ALL_VISITED else UiTextAviation.UV_NO_DATA),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            return@Column
        }
        var selection by remember(rows) { mutableStateOf<AirportSnapshotEntryDto?>(null) }
        selection?.let { airport ->
            AirportChipDialog(airport.iataCode, mapOf(airport.iataCode to airport), strings) { selection = null }
        }
        if (limit > PREVIEW_SIZE) {
            TextButton(onClick = { limit = PREVIEW_SIZE }, modifier = Modifier.testTag("unvisited-collapse")) {
                Text(strings.text(UiTextWorld.OVERVIEW_FLAGS_SHOW_LESS))
            }
        }
        val peak = requireNotNull(rows.first().annualPassengers)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val gallery = maxWidth >= 768.dp * scale
            val stacked = maxWidth < 304.dp * scale
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val columns = if (gallery) PREVIEW_SIZE else 1
                rows.take(limit).chunked(columns).forEachIndexed { line, group ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.forEachIndexed { offset, airport ->
                            RankedAirport(
                                airport, line * columns + offset + 1, peak, gallery || stacked,
                                Modifier.weight(1f).fillMaxHeight()
                            ) { selection = airport }
                        }
                        repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        if (rows.size > PREVIEW_SIZE) {
            val next = when {
                limit >= rows.size -> PREVIEW_SIZE
                limit == PREVIEW_SIZE -> minOf(rows.size, UnvisitedAirportRanking.DEFAULT_LIMIT)
                else -> rows.size
            }
            TextButton(onClick = { limit = next }, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("unvisited-toggle")) {
                Text(if (next == PREVIEW_SIZE) strings.text(UiTextWorld.OVERVIEW_FLAGS_SHOW_LESS)
                    else strings.text(UiTextAviation.UV_SHOW_TOP, next))
            }
        }
    }
}

private const val PREVIEW_SIZE = 3

@Composable
private fun RankedAirport(
    airport: AirportSnapshotEntryDto,
    rank: Int,
    peak: Long,
    stacked: Boolean,
    modifier: Modifier,
    onOpen: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val passengers = requireNotNull(airport.annualPassengers)
    val accent = if (rank == 1) colors.tertiary else colors.primary
    Surface(
        onClick = onOpen, modifier = modifier.testTag("unvisited-rank-$rank"),
        shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(rank.toString().padStart(2, '0'), style = type.labelLarge, color = accent)
                Text(airport.iataCode, style = type.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(accent.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp), color = accent)
                if (stacked) Spacer(Modifier.weight(1f))
                else AirportLocation(airport, Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            }
            if (stacked) AirportLocation(airport, Modifier.fillMaxWidth())
            Spacer(Modifier.weight(1f))
            Text(groupDigits(passengers) + (airport.passengersYear?.let { "  ·  $it" } ?: ""),
                style = type.titleSmall, fontWeight = FontWeight.SemiBold)
            if (airport.displayRarity().explanation?.name.isEstimatedRarityExplanation()) AirportEstimateLabel()
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(colors.surfaceContainerHighest)) {
                Box(Modifier.fillMaxWidth(passengers.toFloat() / peak).fillMaxHeight().background(accent))
            }
        }
    }
}

@Composable
private fun AirportLocation(airport: AirportSnapshotEntryDto, modifier: Modifier) {
    Column(modifier) {
        Text(airport.cityName?.takeIf { it.isNotBlank() } ?: airport.name, style = MaterialTheme.typography.titleSmall)
        airport.countryName?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Airports the user counts as visited: synced and still-queued completed flights plus airport visits (never city/country visits). */
internal suspend fun loadVisitedAirportIds(airports: List<AirportSnapshotEntryDto>, readCache: OfflineReadCache, outbox: OfflineOutbox): Set<String> {
    val (flights, visits) = loadAirportFacts(readCache, outbox)
    return VisitedAirports.ids(airports, flights, visits)
}

/** The personal take-off / stay / transit / ground counters per airport, from the same sources as [loadVisitedAirportIds]. */
internal suspend fun loadAirportCounters(airports: List<AirportSnapshotEntryDto>, readCache: OfflineReadCache, outbox: OfflineOutbox): Map<String, AirportCounters> {
    val (flights, visits) = loadAirportFacts(readCache, outbox)
    return AirportCollection.counters(airports, flights, visits)
}

/** A lazy result is valid only for the authenticated session that started it, not just its subject. */
internal fun captureAirportHistoryOwnerFence(expectedSubject: String?, currentAccount: () -> GoogleAccount?): () -> Boolean {
    if (expectedSubject == null) return { true } // unauthenticated local/preview account
    val captured = currentAccount()
    return { captured?.subject == expectedSubject && currentAccount() === captured }
}

internal data class AirportFactSnapshot(
    val flights: List<FlightEndpoints>,
    val visits: List<String>,
    val timedKnown: Boolean,
    val historicalKnown: Boolean,
    val visitsKnown: Boolean,
) {
    val complete: Boolean get() = timedKnown && historicalKnown && visitsKnown
}

internal suspend fun loadAirportFacts(readCache: OfflineReadCache, outbox: OfflineOutbox): Pair<List<FlightEndpoints>, List<String>> =
    loadAirportFactSnapshot(readCache, outbox).let { it.flights to it.visits }

internal suspend fun loadAirportFactSnapshot(
    readCache: OfflineReadCache, outbox: OfflineOutbox,
    onlineTimeline: List<VisitTimelineEntryDto>? = null,
): AirportFactSnapshot {
    val flights = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()))
    val dateOnly = readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()))
    val timeline = onlineTimeline ?: readCache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()))
    val legacy = if (timeline == null) readCache.load(OfflineReadCache.KEY_VISITS, ListSerializer(VisitEpisodeDto.serializer())) else null
    val visits = timeline?.filter { it.eventType == "VISIT" && it.source != "DERIVED_PROPAGATION" }?.map { it.geoEntityId }
        ?: legacy?.filter { it.source != "DERIVED_PROPAGATION" }?.map { it.geoEntityId }
    val pending = outbox.pending()
    val active = projectableAirportMutations(pending)
    val queuedVisits = active.filter { it.mutationType == "VISIT_CREATE" }
        .mapNotNull { runCatching { Json.decodeFromString<VisitCreateOfflinePayload>(it.payloadJson).visit.geoEntityId }.getOrNull() }
    return AirportFactSnapshot(airportFlightFacts(flights.orEmpty(), dateOnly.orEmpty(), pending),
        visits.orEmpty() + queuedVisits, flights != null, dateOnly != null, visits != null)
}

private fun projectableAirportMutations(pending: List<PendingMutation>): List<PendingMutation> {
    val blocked = pending.filter { it.state == MutationState.CONFLICT }.map(::streamOf).toSet()
    return pending.filter { streamOf(it) !in blocked }
}

/** Replaces cached flight facts rather than counting a queued correction as a second flight. */
internal fun airportFlightFacts(flights: List<FlightActivityDto>, dateOnly: List<DateOnlyFlightDto>, pending: List<PendingMutation>): List<FlightEndpoints> {
    val active = projectableAirportMutations(pending)
    val byId = flights.associate { f ->
        f.id to FlightEndpoints(
            f.status, f.flight.originIata, f.flight.destinationIata, f.actualDestinationIata,
            departureUtcMillis = parseInstantMillis((f.actualDeparture ?: f.flight.scheduledDeparture).instantUtc),
            arrivalUtcMillis = parseInstantMillis((f.actualArrival ?: f.flight.scheduledArrival).instantUtc)
        )
    }.toMutableMap()
    val versions = flights.associate { it.id to it.rowVersion }.toMutableMap()
    // A newer historical row may replace a previously timed record. Preserve
    // its actual diversion and do not award the old scheduled airport.
    for (historical in dateOnly) {
        if (versions[historical.id]?.let { it >= historical.rowVersion } == true) continue
        byId[historical.id] = FlightEndpoints(historical.status, historical.originIata, historical.destinationIata,
            historical.actualDestinationIata)
        versions[historical.id] = historical.rowVersion
    }
    fun FlightMomentInputDto.millis(): Long? =
        runCatching { LocalDateTime.parse(localDateTime).toInstant(UtcOffset.parse(utcOffset)).toEpochMilliseconds() }.getOrNull()
    for (mutation in active.filter { it.mutationType == "FLIGHT_MANUAL_CORRECTION" }) {
        val payload = runCatching { Json.decodeFromString<FlightCorrectionSyncPayload>(mutation.payloadJson) }.getOrNull() ?: continue
        val current = byId[payload.flightId] ?: continue
        val correction = payload.flightCorrection
        if (versions[payload.flightId] != correction.expectedVersion) continue
        val status = correction.status ?: current.status
        // Match the server's terminal-state and paired-actual-time contract. A rejected
        // or stale optimistic command must not award airport visits.
        if (status != current.status && current.status in setOf("COMPLETED", "DIVERTED", "CANCELLED")) continue
        if ((correction.actualDeparture == null) != (correction.actualArrival == null)) continue
        val departure = correction.actualDeparture?.millis()
        val arrival = correction.actualArrival?.millis()
        if ((correction.actualDeparture != null && departure == null) || (correction.actualArrival != null && arrival == null)) continue
        if (departure != null && arrival != null && (departure >= arrival || status !in setOf("COMPLETED", "DIVERTED"))) continue
        if (status == "DIVERTED" && (correction.actualDestinationIata ?: current.actualDestinationIata).let { it.isNullOrBlank() || it.equals(current.destinationIata, ignoreCase = true) }) continue
        if (status != "DIVERTED" && correction.actualDestinationIata != null) continue
        byId[payload.flightId] = current.copy(
            status = status,
            actualDestinationIata = if (status == "DIVERTED") correction.actualDestinationIata ?: current.actualDestinationIata else null,
            departureUtcMillis = departure ?: current.departureUtcMillis,
            arrivalUtcMillis = arrival ?: current.arrivalUtcMillis
        )
        versions[payload.flightId] = correction.expectedVersion + 1
    }
    val queuedFlights = active.filter { it.mutationType == "FLIGHT_MANUAL_CREATE" }
        .mapNotNull { runCatching { Json.decodeFromString<ManualFlightOfflinePayload>(it.payloadJson).manualFlight }.getOrNull() }
        .map { f: ManualFlightDto -> FlightEndpoints(f.status, f.originIata, f.destinationIata) }
    return byId.values.toList() + queuedFlights
}

internal fun groupDigits(value: Long): String = value.toString().reversed().chunked(3).joinToString(" ").reversed()
