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
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Clock
import kotlin.time.Instant

private val packs = ListSerializer(FlightJourneyDto.serializer())

/** A browser Fetch rejection can be a typed engine error rather than a Kotlin IOException. */
internal expect fun isRejectedJourneyTransport(error: Throwable): Boolean

internal fun OfflineReadCache.currentPreparedFlight(): FlightJourneyDto? {
    if (io.tripventory.compose.briefingHistoryWasDenied(this)) return null
    val now = Clock.System.now()
    return load(OfflineReadCache.KEY_FLIGHT_PACKS, packs).orEmpty().singleOrNull {
        journeyPrivateScopes(it.flightId).none(::privateReadDenied) && it.isActivePreparedEstimate(now)
    }
}

internal fun FlightJourneyDto.isActivePreparedEstimate(now: Instant): Boolean =
    positionSource == "ESTIMATED" && status !in setOf("CANCELLED", "COMPLETED", "DIVERTED") &&
        runCatching {
            val departure = Instant.parse((actualDepartureUtc ?: revisedDepartureUtc ?: scheduledDepartureUtc).orEmpty())
            val arrival = Instant.parse((actualArrivalUtc ?: revisedArrivalUtc ?: scheduledArrivalUtc).orEmpty())
            now >= departure && now < arrival
        }.getOrDefault(false)

internal fun journeyPrivateScopes(id: String): List<String> = io.tripventory.compose.privateFlightProjectionKeys +
    listOf(OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE, OfflineReadCache.flightJourneyReadScope(id))

internal fun OfflineReadCache.preparedJourney(id: String): FlightJourneyDto? =
    if (journeyPrivateScopes(id).any(::privateReadDenied) || io.tripventory.compose.briefingHistoryWasDenied(this)) null
    else load(OfflineReadCache.KEY_FLIGHT_PACKS, packs)?.firstOrNull { it.flightId == id }

/** One cold route's prepared copy. Initial controller hydration is not a denial, but any actual
 * revocation or pending correction retires this attempt even if its marker is later cleared. */
internal class InitialPreparedJourneyRead(private val cache: OfflineReadCache, private val id: String) {
    private val scopes = journeyPrivateScopes(id)
    private val initialStamp = cache.privateReadRevocations.value
    private var consumed = false

    data class Snapshot(val journey: FlightJourneyDto, val stamp: PrivateReadRevocations, val generation: Long)

    fun take(historyAuthorized: () -> Boolean, pendingCorrection: Boolean): Snapshot? {
        if (consumed) return null
        fun notRevoked(stamp: PrivateReadRevocations) =
            !io.tripventory.compose.briefingHistoryWasDenied(cache) && scopes.all {
                !cache.privateReadDenied(it) && stamp.currentFor(cache.privateReadRevocations.value, it)
            }
        if (pendingCorrection || !notRevoked(initialStamp)) {
            consumed = true
            return null
        }
        // Controller starts with access blocked until pending corrections/history are hydrated.
        // Leave this one cold read pending, rather than consuming/clearing it prematurely.
        if (!historyAuthorized()) return null
        consumed = true
        val stamp = cache.privateReadRevocations.value
        val access = cache.flightPackAccess.value
        if (!access.allowed || !notRevoked(initialStamp)) return null
        val journey = cache.preparedJourney(id)?.restoreEstimate() ?: return null
        if (!historyAuthorized() || !notRevoked(stamp) || access != cache.flightPackAccess.value) return null
        return Snapshot(journey, stamp, access.generation)
    }
}

/** Only an authoritative response for this exact journey can lift its own denial. */
internal suspend fun OfflineReadCache.authorizeJourneyResponse(id: String, attempt: Long, fetched: FlightJourneyDto?, canRead: () -> Boolean = { true }): Boolean {
    val scope = OfflineReadCache.flightJourneyReadScope(id)
    if (!canRead() || !currentPrivateRead(scope, attempt)) return false
    if (fetched == null) {
        resolvePrivateRead(scope, attempt, false)
        return false
    }
    if (fetched.flightId != id) return false
    val wasDenied = privateReadDenied(scope)
    return grantFlightJourneyRead(scope, attempt, canRead) {
        // Read the collection without granting this individual route. Unknown
        // storage is not proof that a denied old archive is absent.
        val existing = load(OfflineReadCache.KEY_FLIGHT_PACKS, packs)
        val prior = existing?.firstOrNull { it.flightId == id }
        if (prior == null) existing != null || !wasDenied || canInitializeFlightPacks()
        else if (fetched.status == "CANCELLED" || !prior.sameJourneyRoute(fetched) ||
            (prior.archiveState == "SAVED" && (fetched.archiveState != "SAVED" || !prior.isCurrentPreparationTarget(fetched)))) {
            writeJourney(id, null)
        } else true
    } && currentPrivateRead(scope, attempt) && !privateReadDenied(scope)
}

internal suspend fun OfflineReadCache.recordJourneyDenial(id: String, attempt: Long, error: Throwable): Boolean =
    (io.tripventory.compose.isAuthoritativeDenial(error) || (error as? io.tripventory.compose.ApiCallException)?.statusCode == 404) &&
        resolvePrivateRead(OfflineReadCache.flightJourneyReadScope(id), attempt, false)

/** Retire exactly one obsolete archive. An uncertain replacement never deletes unrelated pack bytes. */
internal suspend fun removePreparedJourney(cache: OfflineReadCache, id: String) {
    val key = OfflineReadCache.KEY_FLIGHT_PACKS
    val current = cache.load(key, packs) ?: return
    if (current.none { it.flightId == id }) return
    val left = current.filterNot { it.flightId == id }
    currentCoroutineContext().ensureActive()
    if (left.isEmpty()) cache.remove(key)
    else cache.replaceJourneyPacks(left)
}

// Replacement retires the whole collection and can immediately dispose the route.
// Finish only this generation's persistence receipt, never the network or UI work.
private suspend fun OfflineReadCache.replaceJourneyPacks(entries: List<FlightJourneyDto>): Boolean {
    currentCoroutineContext().ensureActive()
    val key = OfflineReadCache.KEY_FLIGHT_PACKS
    if (save(key, packs, entries) != io.tripventory.shared.offline.store.LocalWriteResult.Stored) return false
    val confirmed = withContext(NonCancellable) { confirmsPersisted(key, packs, entries) }
    currentCoroutineContext().ensureActive()
    return confirmed
}

internal suspend fun OfflineReadCache.writeJourney(id: String, snapshot: FlightJourneyDto?): Boolean {
    val key = OfflineReadCache.KEY_FLIGHT_PACKS
    val existing = load(key, packs)
    if (existing == null && !canInitializeFlightPacks()) return false
    val entries = existing.orEmpty().filterNot { it.flightId == id } + listOfNotNull(snapshot)
    return replaceJourneyPacks(entries)
}

/** Reject captured prepared-pack controls against the live generation, not a rendered snapshot. */
internal fun journeyActionCanStart(
    cache: OfflineReadCache, fromPreparedPack: Boolean, preparedGeneration: Long, routeAllowed: Boolean,
): Boolean = routeAllowed && (!fromPreparedPack ||
    cache.flightPackAccess.value.let { it.allowed && it.generation == preparedGeneration })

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

/**
 * A prepared estimate deliberately omits provider arrival times. Rejoin only
 * durable, already-authorized personal flight history for the same timed leg.
 * An ETA, missing UTC offset, changed itinerary or diversion is not proof.
 */
internal fun FlightJourneyDto.withSavedActualTimes(saved: SavedFlightOption?): FlightJourneyDto {
    val from = origin?.iataCode ?: return this
    val to = destination?.iataCode ?: return this
    val number = flightNumber?.takeIf { it.isNotBlank() } ?: return this
    if (positionSource != "ESTIMATED" || saved == null || saved.status != "COMPLETED" || status == "CANCELLED" ||
        status == "DIVERTED" || saved.actualDestinationIata != null || actualDestination != null ||
        saved.timePrecision != "EXACT_INSTANT" || flightId != saved.id ||
        number.filterNot(Char::isWhitespace).uppercase() != saved.flightNumber.filterNot(Char::isWhitespace).uppercase() ||
        from != saved.originIata || to != saved.scheduledDestinationIata || to != saved.destinationIata) return this
    fun instant(value: String?) = value?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val start = instant(scheduledDepartureUtc) ?: return this
    val end = instant(scheduledArrivalUtc) ?: return this
    if (start != instant(saved.scheduledDepartureInstant) || end != instant(saved.scheduledArrivalInstant)) return this
    val now = instant(evaluatedAtUtc) ?: return this
    fun recorded(local: String?, offset: String?): Instant? {
        if (local == null || offset == null) return null
        return runCatching { LocalDateTime.parse(local).toInstant(UtcOffset.parse(offset)) }.getOrNull()
            ?.takeIf { it <= now }
    }
    val departure = recorded(saved.actualDepartureLocal, saved.actualDepartureOffset)
        ?: instant(actualDepartureUtc)
    val arrival = recorded(saved.actualArrivalLocal, saved.actualArrivalOffset)
        ?.takeIf { it > (departure ?: start) }
    return copy(
        actualDepartureUtc = departure?.toString(),
        actualArrivalUtc = arrival?.toString() ?: actualArrivalUtc,
        status = if (arrival != null) "COMPLETED" else status,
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
    onSaved: (FlightJourneyDto) -> Unit,
    onDenied: () -> Unit,
    canStart: () -> Boolean,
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
        if (busy || !canStart()) return
        val requested = currentFlight() ?: return
        val historical = requested.replayAvailable
        val routeScope = OfflineReadCache.flightJourneyReadScope(id)
        val networkAction = !remove && (link || (historical && requested.archiveState != "SAVED"))
        if (networkAction && io.tripventory.compose.OfflineMode.disconnected.value) {
            onNotice(JourneyOfflineNotice("network_error"))
            return
        }
        val attempt = if (networkAction) cache.beginPrivateRead(routeScope) else null
        fun stillCurrent() = requested.isCurrentPreparationTarget(currentFlight()) &&
            (attempt == null || cache.currentPrivateRead(routeScope, attempt))
        busy = true
        scope.launch {
            try {
                if (!canStart() || !stillCurrent()) {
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
                if (!canStart() || !stillCurrent() || (!remove && result != null && !requested.isCurrentPreparationTarget(result))) {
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
            } catch (error: Throwable) {
                currentCoroutineContext().ensureActive()
                if (stillCurrent()) {
                    if (attempt != null && (io.tripventory.compose.isAuthoritativeDenial(error) ||
                            (error as? io.tripventory.compose.ApiCallException)?.statusCode == 404)) {
                        onDenied()
                        cache.recordJourneyDenial(id, attempt, error)
                    } else onNotice(JourneyOfflineNotice("network_error"))
                }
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
            if (!canStart() || currentFlight() == null) return@IconButton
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
