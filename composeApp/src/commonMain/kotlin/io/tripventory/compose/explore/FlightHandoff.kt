package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.UiStrings
import io.tripventory.compose.flight.journey.UiTextFlightJourney
import io.tripventory.compose.flight.journey.preparedJourney
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.flight.preview.HandoffRoute
import io.tripventory.shared.flight.preview.HandoffSight
import io.tripventory.shared.flight.preview.HandoffView
import io.tripventory.shared.flight.preview.PreviewHandoff
import io.tripventory.shared.flight.preview.PreviewInput
import io.tripventory.shared.flight.preview.PreviewInputResult
import io.tripventory.shared.flight.preview.WindowAdviceCatalogue
import io.tripventory.shared.flight.preview.WindowAdviceSide
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.datetime.Instant as DateTimeInstant

/** Largest planned list shown in the compact panel. */
private const val MAX_PLANNED_ROWS = 5

private fun AirportSnapshotEntryDto.point() = latitude?.let { lat -> longitude?.let { GeoPoint(lat, it) } }

/**
 * Flights from the offline cache whose scheduled window contains now, each with the shared engine's planned
 * sights. Works without a network; nothing is stored and no visit is credited.
 */
internal suspend fun loadHandoffRoutes(
    cache: OfflineReadCache,
    airports: AirportOfflineCatalogue?,
    places: PlaceOfflineCatalogue?,
    language: String,
    now: Instant = Clock.System.now(),
): List<HandoffRoute> = withContext(Dispatchers.Default) {
    loadRoutes(cache, airports, places, language, now)
}

private suspend fun loadRoutes(
    cache: OfflineReadCache,
    airports: AirportOfflineCatalogue?,
    places: PlaceOfflineCatalogue?,
    language: String,
    now: Instant,
): List<HandoffRoute> {
    val flights = cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
    val nearNow = flights.filter { flight ->
        val dep = flight.flight.scheduledDeparture.instantUtc?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val arr = flight.flight.scheduledArrival.instantUtc?.let { runCatching { Instant.parse(it) }.getOrNull() }
        // Revised times may move the window; the exact check follows once the input is built.
        dep != null && arr != null && now >= dep - 24.hours && now <= arr + 24.hours
    }
    if (nearNow.isEmpty()) return emptyList()
    val byIata = airports?.all().orEmpty().associateBy { it.iataCode.uppercase() }
    val inputs = nearNow.mapNotNull { flight ->
        val journey = cache.preparedJourney(flight.id)?.takeIf {
            it.origin?.iataCode == flight.flight.originIata && it.scheduledDepartureUtc == flight.flight.scheduledDeparture.instantUtc
        }
        val result = journey?.let { PreviewInput.from(it) as? PreviewInputResult.Ready }
            ?: PreviewInput.from(
                flight,
                byIata[flight.flight.originIata.uppercase()]?.point(),
                byIata[(flight.actualDestinationIata?.takeIf { flight.status == "DIVERTED" } ?: flight.flight.destinationIata).uppercase()]?.point(),
            ) as? PreviewInputResult.Ready
        result?.input
    }
    val active = PreviewHandoff.inWindow(inputs, DateTimeInstant.fromEpochMilliseconds(now.toEpochMilliseconds()))
    if (active.isEmpty()) return emptyList()
    val advice = places?.let { local ->
        val explore = local.exploreCatalogue(language) ?: return@let null
        val cities = local.curatedCities(explore.version) ?: return@let null
        WindowAdviceCatalogue(explore.places, cities)
    }
    return active.map { input -> advice?.let { PreviewHandoff.plan(input, it.advice(input)) } ?: HandoffRoute(input, emptyList()) }
}

private fun HandoffRoute.label() = "${input.origin.iataCode} → ${input.destination.iataCode}"

/** Opt-in offer, then the planned list "Coming up". The live position, never the plan, decides side and removal. */
@Composable
internal fun PlannedHandoff(
    routes: List<HandoffRoute>,
    chosen: HandoffRoute?,
    onChoose: (HandoffRoute?) -> Unit,
    position: GeoPoint?,
    course: Double?,
    strings: UiStrings,
    open: (String) -> Unit,
) {
    fun text(key: String, vararg args: Any) = strings.text("flight_journey.$key", *args)
    if (chosen == null) {
        if (routes.isEmpty()) return
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (routes.size > 1) {
                Text(text("planned_which"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            routes.forEach { route ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onChoose(route) }
                        .testTag("flight-window-planned-offer"),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(text("planned_offer"), style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                        Text(route.label(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        return
    }
    val view = PreviewHandoff.view(chosen, position, course)
    Column(Modifier.fillMaxWidth().testTag("flight-window-planned"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(text("planned_title"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(chosen.label(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { onChoose(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(text("planned_stop")) }
        }
        when (view) {
            HandoffView.OffRoute -> Text(
                text("planned_off_route"),
                Modifier.testTag("flight-window-planned-off-route"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            is HandoffView.Coming -> {
                if (view.approximate) {
                    Text(text("planned_approx"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                if (view.sights.isEmpty()) {
                    Text(text("planned_none"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                view.sights.take(MAX_PLANNED_ROWS).forEach { PlannedRow(it, view.approximate, strings, open) }
            }
        }
    }
}

@Composable
private fun PlannedRow(item: HandoffSight, approximate: Boolean, strings: UiStrings, open: (String) -> Unit) {
    val sight = item.sight
    val side = when (item.side) {
        WindowAdviceSide.LEFT -> strings.text("flight_journey.left")
        WindowAdviceSide.RIGHT -> strings.text("flight_journey.right")
        else -> null
    }
    val detail = when {
        item.aheadMeters != null ->
            strings.text("flight_journey.planned_ahead", ((item.aheadMeters ?: 0.0) / 1000).roundToInt().toString())
        approximate && sight.approximateUtc != null -> {
            val hhmm = sight.approximateUtc.toString().substring(11, 16)
            strings.text("flight_journey.planned_time", strings.text(UiTextFlightJourney.UTC_SUFFIX, hhmm))
        }
        else -> null
    }
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { open(sight.placeId) }
            .testTag("flight-window-planned-sight"),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(sight.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val line = listOfNotNull(side, detail).joinToString(" · ")
        if (line.isNotEmpty()) {
            Text(line, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.primary)
        }
    }
}
