package io.tripventory.compose.flight.journey

import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyPositionDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Clock
import kotlin.time.Instant

private val packs = ListSerializer(FlightJourneyDto.serializer())

internal fun OfflineReadCache.currentPreparedFlight(): FlightJourneyDto? {
    val now = Clock.System.now()
    return load(OfflineReadCache.KEY_FLIGHT_PACKS, packs).orEmpty().singleOrNull { flight ->
        flight.positionSource == "ESTIMATED" && runCatching {
            now >= Instant.parse(flight.scheduledDepartureUtc.orEmpty()) &&
                now < Instant.parse(flight.scheduledArrivalUtc.orEmpty())
        }.getOrDefault(false)
    }
}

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

@Composable
internal fun JourneyOfflineActions(
    flight: FlightJourneyDto,
    cache: OfflineReadCache,
    strings: UiStrings,
    preparePlaces: suspend () -> Boolean,
    download: suspend () -> FlightJourneyDto?,
    identify: suspend () -> FlightJourneyDto?,
    onSaved: (FlightJourneyDto) -> Unit
) {
    var busy by remember(cache, flight.flightId) { mutableStateOf(false) }
    var message by remember(cache, flight.flightId) { mutableStateOf<String?>(null) }
    // Re-read after the parent invalidates a stale itinerary, including on an authoritative edit.
    var stored by remember(cache, flight.flightId, flight.scheduledDepartureUtc, flight.scheduledArrivalUtc, flight.archiveState,
        flight.status, flight.origin?.iataCode, flight.destination?.iataCode, flight.flightNumber) {
        mutableStateOf(cache.preparedJourney(flight.flightId))
    }
    val scope = rememberCoroutineScope()
    val historical = flight.replayAvailable
    val id = flight.flightId
    fun perform(remove: Boolean, link: Boolean = false) {
        busy = true
        scope.launch {
            try {
                val result = when {
                    remove -> null
                    link -> identify()
                    historical && flight.archiveState != "SAVED" -> download()
                    else -> flight
                }
                val pack = result?.takeIf { it.flightId == id }?.offlineSnapshot()
                message = when {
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
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = "network_error"
            } finally {
                busy = false
            }
        }
    }
    fun label(key: String) = strings.text("flight_journey." + key)
    val downloadLabel = label(if (historical) "archive_download" else "prepare")
    // The primary action should be directly discoverable, not hidden behind a transient popup.
    // A previous download can be removed with an explicit confirmation; no second API call.
    var managePack by remember(cache, flight.flightId) { mutableStateOf(false) }
    IconButton(
        onClick = { if (stored != null) managePack = true else perform(false) },
        enabled = !busy && (stored != null || historical || flight.offlineSnapshot() != null),
        modifier = Modifier.size(48.dp).testTag(if (stored == null) "journey-download" else "journey-manage-pack")
    ) {
        if (busy) CircularProgressIndicator()
        else if (stored != null)
            Icon(JourneyIcons.Downloaded, label("offline_menu"))
        else Icon(JourneyIcons.Download, downloadLabel)
    }
    val linkAction: @Composable () -> Unit = {
        if (flight.archiveState in setOf("LINK_AVAILABLE", "CAN_QUEUE")) {
            TextButton(
                enabled = !busy,
                onClick = { managePack = false; message = null; perform(false, link = true) },
                modifier = Modifier.testTag("journey-link-wingbits")
            ) { Text(label(if (flight.archiveState == "CAN_QUEUE") "queue" else "link")) }
        } else if (flight.archiveState in setOf("LINKED", "QUEUED")) Text(label(flight.archiveState.lowercase()))
    }
    if (managePack) {
        AlertDialog(
            onDismissRequest = { managePack = false },
            title = { Text(label("offline_menu")) },
            text = {
                linkAction()
                // An itinerary downloaded before departure can later gain a real historical track.
                if (historical && stored?.archiveState != "SAVED") {
                    TextButton(onClick = { managePack = false; perform(false) }, modifier = Modifier.testTag("journey-download-track")) { Text(downloadLabel) }
                }
            },
            confirmButton = {
                TextButton(onClick = { managePack = false; perform(true) }, modifier = Modifier.testTag("journey-remove-pack")) { Text(label("remove_pack")) }
            },
            dismissButton = { TextButton(onClick = { managePack = false }) { Text(label("close")) } },
        )
    }
    message?.let { key ->
        AlertDialog(onDismissRequest = { message = null }, text = {
            androidx.compose.foundation.layout.Column {
                Text(label(key), modifier = Modifier.testTag("journey-message-$key"))
                if (key == "pack_ready" || key == "route_only") linkAction()
            }
        },
            confirmButton = {
                TextButton(onClick = { message = null }, modifier = Modifier.testTag("journey-message-close")) {
                    Text(label("close"))
                }
            })
    }
}
