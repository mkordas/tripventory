package io.tripventory.compose.flight.journey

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyPositionDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Clock
import kotlin.time.Instant

private val packs = ListSerializer(FlightJourneyDto.serializer())

internal fun OfflineReadCache.currentPreparedFlight(): FlightJourneyDto? {
    val now = Clock.System.now()
    return load(OfflineReadCache.KEY_FLIGHT_PACKS, packs).orEmpty().singleOrNull { it.isActivePreparedEstimate(now) }
}

internal fun FlightJourneyDto.isActivePreparedEstimate(now: Instant): Boolean =
    positionSource == "ESTIMATED" && status !in setOf("CANCELLED", "COMPLETED", "DIVERTED") &&
        runCatching {
            val departure = Instant.parse((actualDepartureUtc ?: revisedDepartureUtc ?: scheduledDepartureUtc).orEmpty())
            val arrival = Instant.parse((actualArrivalUtc ?: revisedArrivalUtc ?: scheduledArrivalUtc).orEmpty())
            now >= departure && now < arrival
        }.getOrDefault(false)

internal fun OfflineReadCache.preparedJourney(id: String): FlightJourneyDto? =
    load(OfflineReadCache.KEY_FLIGHT_PACKS, packs)?.firstOrNull { it.flightId == id }

internal fun removePreparedJourney(cache: OfflineReadCache, id: String) {
    val key = OfflineReadCache.KEY_FLIGHT_PACKS
    val current = cache.load(key, packs) ?: return
    if (current.none { it.flightId == id }) return
    val left = current.filterNot { it.flightId == id }
    if (left.isEmpty() || cache.save(key, packs, left) != io.tripventory.shared.offline.store.LocalWriteResult.Stored) {
        cache.remove(key)
    }
}

internal suspend fun OfflineReadCache.writeJourney(id: String, snapshot: FlightJourneyDto?): Boolean {
    val key = OfflineReadCache.KEY_FLIGHT_PACKS
    val entries = load(key, packs).orEmpty().filterNot { it.flightId == id } + listOfNotNull(snapshot)
    if (save(key, packs, entries) != io.tripventory.shared.offline.store.LocalWriteResult.Stored) return false
    return confirmsPersisted(key, packs, entries)
}

/** Stable itinerary identity, independent of progress, localization or refreshed telemetry. */
internal fun FlightJourneyDto.sameJourneyRoute(other: FlightJourneyDto): Boolean {
    fun identity(airport: io.tripventory.shared.api.FlightJourneyAirportDto?) =
        airport?.let { Triple(it.iataCode, it.latitude, it.longitude) }
    return flightId == other.flightId && flightNumber == other.flightNumber &&
        scheduledDepartureUtc == other.scheduledDepartureUtc && scheduledArrivalUtc == other.scheduledArrivalUtc &&
        identity(origin) == identity(other.origin) && identity(destination) == identity(other.destination) &&
        identity(actualDestination) == identity(other.actualDestination)
}

/** A response for an edited or disappeared flight cannot overwrite the currently reviewed itinerary. */
internal fun FlightJourneyDto.isCurrentPreparationTarget(current: FlightJourneyDto?): Boolean =
    current != null && sameJourneyRoute(current) && status == current.status &&
        status != "CANCELLED" &&
        (status !in setOf("COMPLETED", "DIVERTED") ||
            (actualDepartureUtc == current.actualDepartureUtc && actualArrivalUtc == current.actualArrivalUtc))

// Store only the user's itinerary for estimates. Live telemetry has its own lifecycle.
internal fun FlightJourneyDto.offlineSnapshot(): FlightJourneyDto? {
    if (archiveState == "SESSION") return null
    if (archiveState == "SAVED") return takeIf {
        providerCode == "WINGBITS" && !isSynthetic && flownTrack.size >= 2 && status != "CANCELLED"
    }
    val start = origin ?: return null
    if (destination == null || scheduledDepartureUtc == null || scheduledArrivalUtc == null ||
        status == "CANCELLED" || replayAvailable || phase == "CANCELLED") return null
    return FlightJourneyDto(
        flightId = flightId, flightNumber = flightNumber, status = status, positionSource = "ESTIMATED",
        phase = "SCHEDULED", origin = start, destination = destination,
        currentPosition = FlightJourneyPositionDto(start.latitude, start.longitude),
        scheduledDepartureUtc = scheduledDepartureUtc, scheduledArrivalUtc = scheduledArrivalUtc,
        revisedDepartureUtc = revisedDepartureUtc, revisedArrivalUtc = revisedArrivalUtc,
        actualDepartureUtc = actualDepartureUtc,
        progress = FlightJourneyProgressDto(distanceBasis = "SCHEDULE_ESTIMATE"),
        evaluatedAtUtc = evaluatedAtUtc
    )
}

internal fun FlightJourneyDto.restoreEstimate(): FlightJourneyDto {
    if (archiveState == "SAVED") return this
    val now = Clock.System.now()
    return copy(evaluatedAtUtc = Instant.fromEpochMilliseconds(now.toEpochMilliseconds() - 1000).toString())
        .advanceEstimate(1).copy(evaluatedAtUtc = now.toString())
}

/** Non-blocking acknowledgement rendered in the same canvas as the journey controls. */
internal data class JourneyOfflineNotice(
    val key: String,
    val linkLabel: String? = null,
    val onLink: (() -> Unit)? = null,
    val linkStatus: String? = null,
    val managePack: Boolean = false,
    val showDownloadTrack: Boolean = false,
    val downloadLabel: String? = null,
    val onDownloadTrack: (() -> Unit)? = null,
    val onRemovePack: (() -> Unit)? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JourneyOfflineNoticeCard(
    notice: JourneyOfflineNotice,
    strings: UiStrings,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    fun label(key: String) = strings.text("flight_journey." + key)
    Surface(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (notice.managePack) TripventoryIcons.Downloaded else TripventoryIcons.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    label(notice.key),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f).testTag("journey-message-${notice.key}")
                )
            }
            notice.linkStatus?.let { Text(label(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (notice.onLink != null && notice.linkLabel != null) {
                    TextButton(
                        onClick = { focusManager.clearFocus(force = true); notice.onLink.invoke() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("journey-link-wingbits")
                    ) { Text(label(notice.linkLabel)) }
                }
                if (notice.showDownloadTrack && notice.onDownloadTrack != null && notice.downloadLabel != null) {
                    TextButton(
                        onClick = { focusManager.clearFocus(force = true); notice.onDownloadTrack.invoke() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("journey-download-track")
                    ) { Text(notice.downloadLabel) }
                }
                if (notice.onRemovePack != null) {
                    TextButton(
                        onClick = { focusManager.clearFocus(force = true); notice.onRemovePack.invoke() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("journey-remove-pack")
                    ) { Text(label("remove_pack"), color = MaterialTheme.colorScheme.error) }
                }
                TextButton(
                    onClick = { focusManager.clearFocus(force = true); onClose() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("journey-message-close")
                ) { Text(label("close")) }
            }
        }
    }
}

@Composable
internal fun JourneyOfflineActions(
    flight: FlightJourneyDto,
    cache: OfflineReadCache,
    strings: UiStrings,
    scope: kotlinx.coroutines.CoroutineScope,
    preparePlaces: suspend () -> Boolean,
    download: suspend () -> FlightJourneyDto?,
    identify: suspend () -> FlightJourneyDto?,
    onNotice: (JourneyOfflineNotice?) -> Unit,
    currentFlight: () -> FlightJourneyDto?,
    onSaved: (FlightJourneyDto) -> Unit
) {
    val focusManager = LocalFocusManager.current
    var busy by remember(cache, flight.flightId) { mutableStateOf(false) }
    // Re-read after the parent invalidates a stale itinerary, including on an authoritative edit.
    var stored by remember(cache, flight.flightId, flight.scheduledDepartureUtc, flight.scheduledArrivalUtc, flight.archiveState,
        flight.status, flight.origin, flight.destination, flight.actualDestination, flight.flightNumber,
        flight.actualDepartureUtc, flight.actualArrivalUtc, flight.revisedDepartureUtc, flight.revisedArrivalUtc) {
        mutableStateOf(cache.preparedJourney(flight.flightId))
    }
    val id = flight.flightId
    fun perform(remove: Boolean, link: Boolean = false) {
        if (busy) return
        val requested = currentFlight() ?: flight
        val historical = requested.replayAvailable
        fun stillCurrent() = requested.isCurrentPreparationTarget(currentFlight())
        busy = true
        scope.launch {
            try {
                if (!remove && !stillCurrent()) {
                    onNotice(JourneyOfflineNotice("flight_changed"))
                    return@launch
                }
                val result = when {
                    remove -> null
                    link -> identify()
                    historical && requested.archiveState != "SAVED" -> download()
                    else -> requested
                }
                currentCoroutineContext().ensureActive()
                if (!remove && (!stillCurrent() || (result != null && !requested.isCurrentPreparationTarget(result)))) {
                    onNotice(JourneyOfflineNotice("flight_changed"))
                    return@launch
                }
                val pack = result?.takeIf { it.flightId == id }?.offlineSnapshot()
                val resultMessage = when {
                    link && result?.flightId == id && result.archiveState in setOf("LINKED", "QUEUED") -> {
                        onSaved(result)
                        result.archiveState.lowercase()
                    }
                    link -> if (result?.archiveState == "LIMIT") "archive_limit" else "link_missing"
                    result?.archiveState == "SESSION" && result.flightId == id -> {
                        onSaved(result)
                        "session"
                    }
                    !remove && (pack == null || (historical && pack.archiveState != "SAVED")) -> when (result?.archiveState) {
                        "RESTRICTED" -> "archive_restricted"
                        "LIMIT" -> "archive_limit"
                        "EXPIRED" -> "expired"
                        else -> "archive_missing"
                    }
                    !cache.writeJourney(id, pack) -> "storage_error"
                    !remove && !stillCurrent() -> {
                        if (cache.preparedJourney(id) == pack) removePreparedJourney(cache, id)
                        stored = cache.preparedJourney(id)
                        "flight_changed"
                    }
                    else -> {
                        stored = pack
                        if (pack?.archiveState == "SAVED") onSaved(pack)
                        when {
                            remove -> "removed"
                            historical -> "archive_saved"
                            preparePlaces() -> "pack_ready"
                            else -> "route_only"
                        }
                    }
                }
                if (!remove && !stillCurrent()) {
                    if (pack != null && cache.preparedJourney(id) == pack) removePreparedJourney(cache, id)
                    stored = cache.preparedJourney(id)
                    onNotice(JourneyOfflineNotice("flight_changed"))
                    return@launch
                }
                val latest = currentFlight() ?: requested
                val prepared = resultMessage == "pack_ready" || resultMessage == "route_only"
                val canLink = prepared && latest.archiveState in setOf("LINK_AVAILABLE", "CAN_QUEUE")
                onNotice(JourneyOfflineNotice(
                    key = resultMessage,
                    linkLabel = if (canLink) if (latest.archiveState == "CAN_QUEUE") "queue" else "link" else null,
                    onLink = if (canLink) ({ onNotice(null); perform(false, link = true) }) else null,
                    linkStatus = if (prepared && latest.archiveState in setOf("LINKED", "QUEUED")) latest.archiveState.lowercase() else null,
                ))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                currentCoroutineContext().ensureActive()
                onNotice(JourneyOfflineNotice("network_error"))
            } finally {
                busy = false
            }
        }
    }
    fun label(key: String) = strings.text("flight_journey." + key)
    val historical = flight.replayAvailable
    val downloadLabel = label(if (historical) "archive_download" else "prepare")
    IconButton(
        onClick = {
            focusManager.clearFocus(force = true)
            if (stored != null) {
                val canLink = flight.archiveState in setOf("LINK_AVAILABLE", "CAN_QUEUE")
                onNotice(JourneyOfflineNotice(
                    key = "offline_menu",
                    managePack = true,
                    linkLabel = if (canLink) if (flight.archiveState == "CAN_QUEUE") "queue" else "link" else null,
                    onLink = if (canLink) ({ onNotice(null); perform(false, link = true) }) else null,
                    linkStatus = if (flight.archiveState in setOf("LINKED", "QUEUED")) flight.archiveState.lowercase() else null,
                    showDownloadTrack = historical && stored?.archiveState != "SAVED",
                    downloadLabel = downloadLabel,
                    onDownloadTrack = { onNotice(null); perform(false) },
                    onRemovePack = { onNotice(null); perform(true) },
                ))
            } else {
                onNotice(null)
                perform(false)
            }
        },
        enabled = !busy && (stored != null || historical || flight.offlineSnapshot() != null),
        modifier = Modifier.size(48.dp).testTag(if (stored == null) "journey-download" else "journey-manage-pack")
    ) {
        if (busy) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        else if (stored != null) Icon(TripventoryIcons.Downloaded, label("offline_menu"))
        else Icon(TripventoryIcons.Download, downloadLabel)
    }
}
