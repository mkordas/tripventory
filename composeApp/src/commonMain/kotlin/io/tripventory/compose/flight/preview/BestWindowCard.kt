package io.tripventory.compose.flight.preview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightDetailPanel
import io.tripventory.compose.UiStrings
import io.tripventory.compose.airportLocalTime
import io.tripventory.compose.airportOffsetAt
import io.tripventory.compose.explore.currentHandoffPack
import io.tripventory.compose.flight.journey.preparedJourney
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.flight.preview.*
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.datetime.*
import kotlinx.serialization.builtins.ListSerializer
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant

internal val LocalWindowCatalogue = staticCompositionLocalOf<PlaceOfflineCatalogue?> { null }

internal fun SavedFlightOption.windowDeadline(zoneId: String?, revised: String?): Instant? {
    if (status in setOf("CANCELLED", "COMPLETED", "DIVERTED") || actualDepartureLocal != null || actualArrivalLocal != null) return null
    if (!dateOnly) return (revised ?: scheduledDepartureInstant)?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val last = departureSpanEnd ?: scheduledDepartureLocal ?: return null
    return runCatching {
        val next = LocalDate.parse(last).plus(1, DateTimeUnit.DAY)
        if (zoneId.isNullOrBlank()) return null
        val zone = runCatching { TimeZone.of(zoneId) }.getOrNull()
        if (zone != null) return next.atStartOfDayIn(zone)
        airportDayStart(next, zoneId)
    }.getOrNull()
}

// Wasm uses Intl for named zones. Find the date boundary even when local midnight is skipped.
internal fun airportDayStart(date: LocalDate, zoneId: String): Instant? {
    val midnight = date.atStartOfDayIn(TimeZone.UTC).epochSeconds
    // UTC offsets are bounded by 18 hours. Search to whole-second zone transition precision.
    var low = midnight - 18 * 3600 - 1
    var high = midnight + 18 * 3600
    while (high - low > 1) {
        val mid = low + (high - low) / 2
        val offset = airportOffsetAt(Instant.fromEpochSeconds(mid), zoneId) ?: return null
        if (mid + offset.totalSeconds < midnight) low = mid else high = mid
    }
    return Instant.fromEpochSeconds(high)
}

private fun AirportSnapshotEntryDto.point() = latitude?.let { lat -> longitude?.let { GeoPoint(lat, it) } }

internal data class WindowModel(
    val deadline: Instant,
    val zone: String?,
    val input: PreviewInput,
    val advice: WindowAdviceResult?,
)

internal suspend fun loadWindow(
    flight: SavedFlightOption,
    airports: Map<String, AirportSnapshotEntryDto>,
    cache: OfflineReadCache,
    catalogue: PlaceOfflineCatalogue?,
    language: String,
): WindowModel? {
    if (cache.privateReadDenied(OfflineReadCache.flightJourneyReadScope(flight.id))) return null
    val origin = airports[flight.originIata]
    val destination = airports[flight.destinationIata]
    val zone = origin?.timeZoneId ?: flight.departureZone.takeIf { it.isNotBlank() }
    // A prepared pack is optional evidence, never authority over current history.
    val timed = if (flight.dateOnly) null else cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()))
        ?.singleOrNull {
            it.id == flight.id && it.rowVersion == flight.rowVersion && it.status == flight.status &&
                it.actualDeparture == null && it.actualArrival == null &&
                it.flight.flightNumber == flight.flightNumber && it.flight.originIata == flight.originIata &&
                it.flight.destinationIata == flight.destinationIata &&
                it.flight.scheduledDeparture.instantUtc == flight.scheduledDepartureInstant &&
                it.flight.scheduledArrival.instantUtc == flight.scheduledArrivalInstant
        }
    if (!flight.dateOnly && timed == null) return null
    val pack = timed?.let { row -> currentHandoffPack(row,
        cache.preparedJourney(row.id)) }
    if (pack?.phase == "LANDED") return null
    val prepared = pack?.let { PreviewInput.from(it) as? PreviewInputResult.Ready }
    // Date-only evidence must never acquire a clock from an old timed pack.
    val deadline = flight.windowDeadline(zone, pack?.revisedDepartureUtc?.takeIf { prepared != null }) ?: return null
    if (deadline <= Clock.System.now()) return null
    val result = prepared ?: if (flight.dateOnly) {
        cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()))
            ?.singleOrNull {
                it.id == flight.id && it.rowVersion == flight.rowVersion && it.status == flight.status &&
                    it.originIata == flight.originIata && it.destinationIata == flight.destinationIata
            }?.let { PreviewInput.from(it, origin?.point(), destination?.point()) }
    } else timed?.let { PreviewInput.from(it, origin?.point(), destination?.point()) }
    val ready = result as? PreviewInputResult.Ready ?: return null
    val input = if (flight.dateOnly) ready.input.copy(utcBounds = null) else ready.input
    val advice = catalogue?.let { local ->
        val explore = local.exploreCatalogue(language) ?: return@let null
        val cities = local.curatedCities(explore.version) ?: return@let null
        WindowAdviceCatalogue(explore.places, cities).advice(input)
    }
    return WindowModel(deadline, zone, input, advice)
}

@Composable
internal fun BestWindowCard(
    flight: SavedFlightOption,
    airports: Map<String, AirportSnapshotEntryDto>,
    cache: OfflineReadCache?,
    strings: UiStrings,
    onOpenPlace: ((String) -> Unit)?,
) {
    if (cache == null || flight.status in setOf("CANCELLED", "COMPLETED", "DIVERTED")) return
    val catalogue = LocalWindowCatalogue.current
    val revision = catalogue?.snapshotUpdates?.collectAsState()?.value
    val scopes = io.tripventory.compose.explore.handoffPrivateScopes + OfflineReadCache.flightJourneyReadScope(flight.id)
    val packAccess = cache.flightPackAccess.collectAsState().value
    val frame = io.tripventory.compose.privateHistoryFrame(cache, scopes)
    val stamp = cache.privateReadRevocations.value
    if (frame.denied || !io.tripventory.compose.explore.handoffFlightReadCurrent(cache, stamp, flight.id)) return
    val latestFlight by rememberUpdatedState(flight)
    val latestCache by rememberUpdatedState(cache)
    val guardedOpen: ((String) -> Unit)? = onOpenPlace?.let { open ->
        { placeId ->
            if (latestFlight == flight && latestCache === cache &&
                cache.flightPackAccess.value == packAccess &&
                io.tripventory.compose.explore.handoffFlightReadCurrent(cache, stamp, flight.id)) open(placeId)
        }
    }
    key(airports, cache, catalogue, revision, strings.language, frame.key, packAccess) {
        WindowContent(flight, strings, guardedOpen) {
            withContext(Dispatchers.Default) {
                val result = loadWindow(flight, airports, cache, catalogue, strings.language.code)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                result.takeIf { cache.flightPackAccess.value == packAccess &&
                    io.tripventory.compose.explore.handoffFlightReadCurrent(cache, stamp, flight.id) }
            }
        }
    }
}

@Composable
internal fun WindowContent(
    flight: SavedFlightOption,
    strings: UiStrings,
    onOpenPlace: ((String) -> Unit)?,
    load: suspend () -> WindowModel?,
) {
    key(flight) {
        val model by produceState<WindowModel?>(null) {
            val result = load() ?: return@produceState
            val remaining = result.deadline - Clock.System.now()
            if (remaining.isPositive()) {
                value = result
                delay(remaining)
                value = null
            }
        }
        model?.let { WindowPanel(it, strings, onOpenPlace) }
    }
}

internal fun WindowAdviceResult.verdictText(strings: UiStrings, kind: PreviewPathKind): String {
    val route = strings.text(if (kind == PreviewPathKind.FILED) "window.planned" else "window.estimated")
    val suffix = when (verdict) {
        WindowAdviceVerdict.FIRM -> if (side == WindowAdviceSide.LEFT) "left_firm" else "right_firm"
        WindowAdviceVerdict.LIKELY -> if (side == WindowAdviceSide.LEFT) "left_likely" else "right_likely"
        WindowAdviceVerdict.DEPENDS -> "depends"
        WindowAdviceVerdict.COMPARABLE -> "similar"
        WindowAdviceVerdict.NO_SIGHTS -> when {
            daylightKnown && darkSights.isNotEmpty() -> "dark"
            nightCitySights.isNotEmpty() -> "empty_daytime"
            else -> "empty"
        }
    }
    return strings.text("window.$suffix", route)
}

internal fun WindowNightAdvice.verdictText(strings: UiStrings, kind: PreviewPathKind): String {
    val route = strings.text(if (kind == PreviewPathKind.FILED) "window.planned" else "window.estimated")
    val suffix = when (verdict) {
        WindowAdviceVerdict.FIRM -> if (side == WindowAdviceSide.LEFT) "night_left_firm" else "night_right_firm"
        WindowAdviceVerdict.LIKELY -> if (side == WindowAdviceSide.LEFT) "night_left_likely" else "night_right_likely"
        WindowAdviceVerdict.DEPENDS -> "night_depends"
        WindowAdviceVerdict.COMPARABLE -> "night_similar"
        WindowAdviceVerdict.NO_SIGHTS -> "empty"
    }
    return strings.text("window.$suffix", route)
}

@Composable
internal fun WindowPanel(model: WindowModel, strings: UiStrings, open: ((String) -> Unit)?) {
    FlightDetailPanel(Modifier.testTag("flight-best-window"), title = strings.text("window.title")) {
        val advice = model.advice
        if (advice == null) {
            Text(strings.text("flight_journey.no_catalogue"))
            return@FlightDetailPanel
        }
        val zone = model.zone?.takeIf { model.input.utcBounds != null }
        val kind = model.input.pathKind
        val verdict = advice.verdictText(strings, kind)
        val route = strings.text(if (kind == PreviewPathKind.FILED) "window.planned" else "window.estimated")
        val spoken = if (route in verdict) verdict else "$route: $verdict"
        Text(verdict, Modifier.testTag("flight-best-window-verdict").semantics { contentDescription = spoken },
            style = MaterialTheme.typography.titleLarge)
        if (zone != null) {
            Text(strings.text("window.zone", model.input.origin.iataCode, zone), style = MaterialTheme.typography.labelLarge)
        } else if (model.input.utcBounds == null) {
            Text(strings.text("window.unknown"), style = MaterialTheme.typography.bodyMedium)
        }
        val both = advice.verdict == WindowAdviceVerdict.DEPENDS || advice.verdict == WindowAdviceVerdict.COMPARABLE
        for (left in listOf(true, false)) {
            val sights = if (left) advice.leftSights else advice.rightSights
            if (sights.isEmpty() || (!both && left != (advice.side == WindowAdviceSide.LEFT))) continue
            if (both) Text(strings.text(if (left) "window.left" else "window.right"), style = MaterialTheme.typography.titleMedium)
            for (sight in sights.take(if (both) 2 else 3)) {
                WindowSightRow(sight, zone, strings, open, "flight-best-window-sight-${sight.place.id}")
            }
        }
        if (zone != null) advice.sunEvents.firstOrNull { it.windowSide != null }?.let { event ->
            val sun = if (event.rising) "rise" else "set"
            val side = if (event.windowSide == PreviewSunWindowSide.LEFT) "left" else "right"
            val time = airportLocalTime(event.approximateUtc, zone)?.time ?: return@let
            Text(strings.text("window.${sun}_$side", time),
                Modifier.testTag("flight-best-window-sun"), style = MaterialTheme.typography.bodyLarge)
        }
        if (advice.nightCitySights.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().testTag("flight-best-window-city-lights"),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(strings.text("window.city_lights"), style = MaterialTheme.typography.titleMedium)
                advice.nightAdvice?.let { night ->
                    val nightVerdict = night.verdictText(strings, kind)
                    val nightSpoken = if (route in nightVerdict) nightVerdict else "$route: $nightVerdict"
                    Text(nightVerdict, Modifier.testTag("flight-best-window-night-advice")
                        .semantics { contentDescription = nightSpoken },
                        style = MaterialTheme.typography.bodyLarge)
                }
                for (sight in advice.nightCitySights.take(3)) {
                    WindowSightRow(sight, zone, strings, open, "flight-best-window-city-${sight.place.id}")
                }
                Text(strings.text("window.city_lights_note"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(strings.text("window.note"), Modifier.testTag("flight-best-window-note"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WindowSightRow(
    sight: WindowAdviceSight,
    zone: String?,
    strings: UiStrings,
    open: ((String) -> Unit)?,
    tag: String,
) {
    val place = sight.place
    val km = (sight.pass.pass.distanceMeters / 1000).roundToInt()
    val time = zone?.let { sight.approximatePassUtc?.let { pass -> airportLocalTime(pass, it)?.time } }
    Row(Modifier.fillMaxWidth().testTag(tag)
        .clickable(enabled = open != null, role = Role.Button) { open?.invoke(place.id) }
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(place.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(if (time == null) "$km km" else strings.text("window.pass", km, time),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open != null) Icon(Icons.AutoMirrored.Filled.ArrowForward, null,
            Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}
