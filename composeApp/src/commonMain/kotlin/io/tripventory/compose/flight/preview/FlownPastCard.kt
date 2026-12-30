package io.tripventory.compose.flight.preview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightDetailPanel
import io.tripventory.compose.UiStrings
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.compose.briefingHistoryWasDenied
import io.tripventory.compose.flight.journey.journeyPrivateScopes
import io.tripventory.compose.flight.journey.preparedJourney
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.shared.flight.preview.FlownPastSight
import io.tripventory.shared.flight.preview.PreviewAirport
import io.tripventory.shared.flight.preview.PreviewEncounter
import io.tripventory.shared.flight.preview.PreviewInput
import io.tripventory.shared.flight.preview.PreviewPathKind
import io.tripventory.shared.flight.preview.PreviewPathPart
import io.tripventory.shared.flight.preview.WindowAdviceCatalogue
import io.tripventory.shared.flight.preview.WindowAdviceSide
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import kotlin.math.roundToInt
import kotlin.time.Instant

internal data class FlownPastModel(
    val sights: List<FlownPastSight>?,
    val hasGaps: Boolean,
    val hasObservedAltitude: Boolean,
)

internal data class FlownPastTrackParts(
    val parts: List<List<FlightTrackPointDto>>,
    val hasGaps: Boolean,
    val hasObservedAltitude: Boolean,
)

internal fun buildFlownPastTrackParts(track: List<FlightTrackPointDto>): FlownPastTrackParts? {
    val rawIndexed = track.mapIndexedNotNull { rawIdx, pt ->
        GeoCoordinate.fromNullable(pt.latitude, pt.longitude)?.let { rawIdx to pt }
    }
    if (rawIndexed.size < 2) return null
    val validPoints = rawIndexed.map { it.second }
    val timeGaps = FlightJourneyEngine.gapIndices(validPoints)
    val droppedBetween = buildSet {
        for (i in 1 until rawIndexed.size) {
            if (rawIndexed[i].first - rawIndexed[i - 1].first > 1) add(i)
        }
    }
    val alignedGaps = timeGaps + droppedBetween
    val hasGaps = alignedGaps.isNotEmpty() || validPoints.size < track.size

    // Verify replay treats the input as a recorded track, never a great-circle fallback.
    val replay = FlightJourneyEngine.prepareReplay(validPoints, emptyList(), alignedGaps)
    if (replay(0.0)?.fromRecordedTrack != true) return null

    val parts = mutableListOf<List<FlightTrackPointDto>>()
    var start = 0
    for (i in 1 until validPoints.size) {
        if (i in alignedGaps) {
            if (i - start >= 2) parts.add(validPoints.subList(start, i))
            start = i
        }
    }
    if (validPoints.size - start >= 2) parts.add(validPoints.subList(start, validPoints.size))
    if (parts.isEmpty()) return null

    val hasObservedAltitude = parts.any { part ->
        part.zipWithNext().any { (a, b) -> (a.altitudeMeters ?: 0) > 0 && (b.altitudeMeters ?: 0) > 0 }
    }
    return FlownPastTrackParts(parts, hasGaps, hasObservedAltitude)
}

internal fun observedTelemetryAt(
    part: List<FlightTrackPointDto>,
    distanceAlongMeters: Double,
): Pair<Double?, Instant?> {
    if (part.size < 2 || !distanceAlongMeters.isFinite()) return null to null
    val rawPoints = part.map { GeoPoint(it.latitude, it.longitude) }
    val segDistances = DoubleArray(rawPoints.lastIndex) {
        Geodesic.distanceMeters(rawPoints[it], rawPoints[it + 1]).let { d -> if (d <= 1e-6) 0.0 else d }
    }
    val total = segDistances.sum()
    if (total <= 0.0) return null to null
    val target = distanceAlongMeters.coerceIn(0.0, total)
    var cumulative = 0.0
    for (i in segDistances.indices) {
        val span = segDistances[i]
        val next = cumulative + span
        if (target <= next || i == segDistances.lastIndex) {
            val localF = if (span <= 0.0) 0.0 else ((target - cumulative) / span).coerceIn(0.0, 1.0)
            val first = part[i]
            val second = part[i + 1]
            val a = first.altitudeMeters?.takeIf { it > 0 }?.toDouble()
            val b = second.altitudeMeters?.takeIf { it > 0 }?.toDouble()
            val startUtc = runCatching { Instant.parse(first.recordedAtUtc) }.getOrNull()
            val endUtc = runCatching { Instant.parse(second.recordedAtUtc) }.getOrNull()
            if (startUtc == null || endUtc == null) return null to null
            val startMs = startUtc.toEpochMilliseconds()
            val spanMs = endUtc.toEpochMilliseconds() - startMs
            if (spanMs !in 1L..600_000L || span <= 0.0) return null to null
            // Replay may use nearest-endpoint fallback for its telemetry display. A sight
            // interior to a segment needs two observed positive heights, never that fallback.
            val altitude = when {
                localF == 0.0 -> a
                localF == 1.0 -> b
                a != null && b != null -> a + (b - a) * localF
                else -> null
            }
            val utc = Instant.fromEpochMilliseconds(startMs + (spanMs * localF).toLong())
            return altitude to utc
        }
        cumulative = next
    }
    return null to null
}

private fun canonicalCode(code: String?): String? = code?.trim()?.uppercase()?.takeIf {
    it.matches(Regex("[A-Z0-9]{3,4}"))
}

private fun sameInstant(a: String?, b: String?): Boolean {
    if (a == null || b == null) return a == b
    val first = runCatching { Instant.parse(a) }.getOrNull() ?: return false
    val second = runCatching { Instant.parse(b) }.getOrNull() ?: return false
    return first == second
}

private fun localClockMatches(local: String?, offset: String?, utc: String?): Boolean {
    if (local == null && offset == null) return utc == null
    if (local == null || offset == null || utc == null) return false
    val instant = runCatching { LocalDateTime.parse(local).toInstant(UtcOffset.parse(offset)) }.getOrNull() ?: return false
    return sameInstant(instant.toString(), utc)
}

internal fun FlightJourneyDto.matchesFlight(flight: SavedFlightOption): Boolean {
    if (flight.dateOnly || status == "CANCELLED" || flight.status == "CANCELLED" || phase == "CANCELLED") return false
    if (flightId != flight.id || flightNumber != flight.flightNumber) return false
    if (canonicalCode(flight.originIata) == null || canonicalCode(origin?.iataCode) != canonicalCode(flight.originIata)) return false
    if (canonicalCode(flight.destinationIata) == null || canonicalCode(destination?.iataCode) != canonicalCode(flight.destinationIata)) return false
    if (flight.status == "DIVERTED" || status == "DIVERTED") {
        if (flight.status != "DIVERTED" || status != "DIVERTED") return false
        val current = canonicalCode(flight.actualDestinationIata) ?: return false
        if (current == canonicalCode(flight.destinationIata) || canonicalCode(actualDestination?.iataCode) != current) return false
    } else if (flight.actualDestinationIata != null || actualDestination != null) return false
    if (!sameInstant(scheduledDepartureUtc, flight.scheduledDepartureInstant) ||
        !sameInstant(scheduledArrivalUtc, flight.scheduledArrivalInstant) ||
        scheduledDepartureUtc == null || scheduledArrivalUtc == null) return false
    if (!localClockMatches(flight.actualDepartureLocal, flight.actualDepartureOffset, actualDepartureUtc) ||
        !localClockMatches(flight.actualArrivalLocal, flight.actualArrivalOffset, actualArrivalUtc)) return false
    if (flight.status in setOf("COMPLETED", "DIVERTED") && status != flight.status) return false
    return flight.status in setOf("COMPLETED", "DIVERTED") ||
        (flight.actualArrivalLocal != null && actualArrivalUtc != null && phase == "LANDED")
}

internal fun flownPastPrivateScopes(flightId: String) = journeyPrivateScopes(flightId)

internal suspend fun loadFlownPast(
    flight: SavedFlightOption,
    cache: OfflineReadCache,
    catalogue: PlaceOfflineCatalogue?,
    language: String,
): FlownPastModel? {
    if (flight.status == "CANCELLED" || !cache.flightPackAccess.value.allowed || briefingHistoryWasDenied(cache)) return null
    val stamp = cache.privateReadRevocations.value
    val packAccess = cache.flightPackAccess.value
    fun current() = cache.flightPackAccess.value == packAccess && packAccess.allowed && !briefingHistoryWasDenied(cache) &&
        flownPastPrivateScopes(flight.id).all { stamp.currentFor(cache.privateReadRevocations.value, it) && !cache.privateReadDenied(it) }
    val journey = cache.preparedJourney(flight.id) ?: return null
    if (!current() || !journey.matchesFlight(flight)) return null
    if (journey.archiveState != "SAVED" || journey.providerCode != "WINGBITS" || journey.isSynthetic ||
        journey.positionSource != "RECORDED_TRAJECTORY") return null

    val originDto = journey.origin ?: return null
    val destinationDto = (if (flight.status == "DIVERTED") journey.actualDestination else journey.destination) ?: return null
    val origin = PreviewAirport(originDto.iataCode.trim().uppercase(), GeoPoint(originDto.latitude, originDto.longitude))
    val destination = PreviewAirport(destinationDto.iataCode.trim().uppercase(), GeoPoint(destinationDto.latitude, destinationDto.longitude))
    if (!origin.point.isValid || !destination.point.isValid) return null

    val trackParts = buildFlownPastTrackParts(journey.flownTrack) ?: return null
    val input = PreviewInput(
        flightId = journey.flightId,
        origin = origin,
        destination = destination,
        geometry = trackParts.parts.map { part -> PreviewPathPart(part.map { GeoPoint(it.latitude, it.longitude) }) },
        pathKind = PreviewPathKind.FILED,
    )
    val sights = catalogue?.let { local ->
        val explore = local.exploreCatalogue(language) ?: return@let null
        val cities = local.curatedCities(explore.version) ?: return@let null
        val telemetryCache = HashMap<PreviewEncounter, Pair<Double?, Instant?>>()
        fun telemetry(encounter: PreviewEncounter): Pair<Double?, Instant?> =
            telemetryCache.getOrPut(encounter) {
                val part = trackParts.parts.getOrNull(encounter.pathPartIndex) ?: return@getOrPut null to null
                observedTelemetryAt(part, encounter.pass.distanceAlongMeters)
            }
        WindowAdviceCatalogue(explore.places, cities).flownPast(
            input = input,
            observedHeightAt = { telemetry(it).first },
            observedUtcAt = { telemetry(it).second },
        )
    }
    currentCoroutineContext().ensureActive()
    if (!current()) return null
    return FlownPastModel(
        sights = sights,
        hasGaps = trackParts.hasGaps,
        hasObservedAltitude = trackParts.hasObservedAltitude,
    )
}

@Composable
internal fun FlownPastCard(
    flight: SavedFlightOption,
    cache: OfflineReadCache?,
    strings: UiStrings,
    onOpenPlace: ((String) -> Unit)?,
    canRead: () -> Boolean,
) {
    if (cache == null || flight.status == "CANCELLED" || !canRead()) return
    val privateFrame = privateHistoryFrame(cache, flownPastPrivateScopes(flight.id))
    val observedPackAccess by cache.flightPackAccess.collectAsState()
    val packAccess = cache.flightPackAccess.value.let { if (it == observedPackAccess) observedPackAccess else it }
    if (privateFrame.denied || !cache.flightPackAccess.value.allowed || briefingHistoryWasDenied(cache)) return
    val stamp = cache.privateReadRevocations.value
    fun current() = canRead() && cache.flightPackAccess.value == packAccess && packAccess.allowed && !briefingHistoryWasDenied(cache) &&
        flownPastPrivateScopes(flight.id).all { stamp.currentFor(cache.privateReadRevocations.value, it) && !cache.privateReadDenied(it) }
    val catalogue = LocalWindowCatalogue.current
    val revision = catalogue?.snapshotUpdates?.collectAsState()?.value
    key(cache, privateFrame.key, packAccess, catalogue, revision, strings.language) {
        FlownPastContent(flight, strings, onOpenPlace?.let { open -> { id: String -> if (current()) open(id) } }, ::current) {
            withContext(Dispatchers.Default) { loadFlownPast(flight, cache, catalogue, strings.language.code) }
        }
    }
}

@Composable
internal fun FlownPastContent(
    flight: SavedFlightOption,
    strings: UiStrings,
    onOpenPlace: ((String) -> Unit)?,
    isCurrent: () -> Boolean = { true },
    load: suspend () -> FlownPastModel?,
) {
    key(flight) {
        val model by produceState<FlownPastModel?>(null) {
            val loaded = load()
            currentCoroutineContext().ensureActive()
            value = loaded.takeIf { isCurrent() }
        }
        model?.takeIf { isCurrent() }?.let { FlownPastPanel(it, strings, onOpenPlace) }
    }
}

@Composable
internal fun FlownPastPanel(
    model: FlownPastModel,
    strings: UiStrings,
    open: ((String) -> Unit)?,
) {
    FlightDetailPanel(
        modifier = Modifier.testTag("flight-flown-past"),
        title = strings.text("flown_past.title"),
    ) {
        val sights = model.sights
        if (sights == null) {
            Text(strings.text("flight_journey.no_catalogue"), style = MaterialTheme.typography.bodyMedium)
            return@FlightDetailPanel
        }
        if (model.hasGaps) {
            androidx.compose.material3.Surface(
                modifier = Modifier.fillMaxWidth().testTag("flight-flown-past-gaps"),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                ),
            ) {
                Text(
                    strings.text("flown_past.gaps"),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (sights.isEmpty()) {
            if (!model.hasGaps || !model.hasObservedAltitude) {
                val emptyKey = if (model.hasObservedAltitude) "flown_past.empty" else "flown_past.missing_altitude"
                Text(
                    strings.text(emptyKey),
                    modifier = Modifier.testTag("flight-flown-past-empty"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Column(Modifier.fillMaxWidth()) {
                sights.forEachIndexed { index, sight ->
                    if (index > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    }
                    val place = sight.place
                    val sideLabel = strings.text(if (sight.side == WindowAdviceSide.LEFT) "window.left" else "window.right")
                    val km = (sight.pass.pass.distanceMeters / 1000.0).roundToInt()
                    val detail = "$sideLabel · $km km"
                    val spoken = "${place.name}, $sideLabel, $km km"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("flight-flown-past-sight-${place.id}")
                            .semantics(mergeDescendants = true) { contentDescription = spoken }
                            .clickable(enabled = open != null, role = Role.Button) { open?.invoke(place.id) }
                            .heightIn(min = 48.dp)
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                place.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (open != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                detail,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (open != null) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
        if (sights.isNotEmpty() || model.hasObservedAltitude) {
            Text(
                strings.text("flown_past.note"),
                modifier = Modifier.testTag("flight-flown-past-note"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
