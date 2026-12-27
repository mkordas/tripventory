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

    val hasObservedAltitude = parts.flatten().any { (it.altitudeMeters ?: 0) > 0 }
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
    if (total <= 0.0) {
        val frame = FlightJourneyEngine.prepareReplay(listOf(part.first(), part.last()), emptyList(), emptySet())(0.0)
        return frame?.altitudeMeters?.toDouble() to frame?.recordedAtUtc?.let { runCatching { Instant.parse(it) }.getOrNull() }
    }
    val target = distanceAlongMeters.coerceIn(0.0, total)
    var cumulative = 0.0
    for (i in segDistances.indices) {
        val span = segDistances[i]
        val next = cumulative + span
        if (target <= next || i == segDistances.lastIndex) {
            val localF = if (span <= 0.0) 0.0 else ((target - cumulative) / span).coerceIn(0.0, 1.0)
            val frame = FlightJourneyEngine.prepareReplay(listOf(part[i], part[i + 1]), emptyList(), emptySet())(localF)
            val altitude = frame?.altitudeMeters?.takeIf { !frame.inGap && frame.fromRecordedTrack }?.toDouble()
            val utc = frame?.recordedAtUtc?.takeIf { !frame.inGap }?.let { runCatching { Instant.parse(it) }.getOrNull() }
            return altitude to utc
        }
        cumulative = next
    }
    return null to null
}

private fun FlightJourneyDto.matchesFlight(flight: SavedFlightOption): Boolean {
    if (status == "CANCELLED") return false
    if (origin?.iataCode != flight.originIata) return false
    if (destination?.iataCode != flight.destinationIata) return false
    if (flight.status == "DIVERTED" && flight.actualDestinationIata != null &&
        actualDestination?.iataCode != flight.actualDestinationIata
    ) {
        return false
    }
    if (flight.scheduledDepartureInstant != null && scheduledDepartureUtc != null &&
        scheduledDepartureUtc != flight.scheduledDepartureInstant
    ) {
        return false
    }
    return true
}

internal suspend fun loadFlownPast(
    flight: SavedFlightOption,
    cache: OfflineReadCache,
    catalogue: PlaceOfflineCatalogue?,
    language: String,
): FlownPastModel? {
    if (flight.status == "CANCELLED") return null
    val journey = cache.preparedJourney(flight.id) ?: return null
    if (!journey.matchesFlight(flight)) return null
    val landed = flight.status in setOf("COMPLETED", "DIVERTED") ||
        flight.actualArrivalLocal != null ||
        journey.phase == "LANDED" ||
        journey.actualArrivalUtc != null
    if (!landed) return null
    if (journey.archiveState != "SAVED") return null
    if (journey.positionSource == "ESTIMATED" || journey.positionSource == "UNAVAILABLE") return null
    if (journey.isSynthetic) return null

    val originDto = journey.origin ?: return null
    val destinationDto = (if (flight.status == "DIVERTED" || journey.status == "DIVERTED") {
        journey.actualDestination ?: journey.destination
    } else {
        journey.destination
    }) ?: return null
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
) {
    if (cache == null || flight.status == "CANCELLED") return
    val catalogue = LocalWindowCatalogue.current
    val revision = catalogue?.snapshotUpdates?.collectAsState()?.value
    key(cache, catalogue, revision, strings.language) {
        FlownPastContent(flight, strings, onOpenPlace) {
            withContext(Dispatchers.Default) { loadFlownPast(flight, cache, catalogue, strings.language.code) }
        }
    }
}

@Composable
internal fun FlownPastContent(
    flight: SavedFlightOption,
    strings: UiStrings,
    onOpenPlace: ((String) -> Unit)?,
    load: suspend () -> FlownPastModel?,
) {
    key(flight) {
        val model by produceState<FlownPastModel?>(null) {
            value = load()
        }
        model?.let { FlownPastPanel(it, strings, onOpenPlace) }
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
            if (!model.hasGaps) {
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
