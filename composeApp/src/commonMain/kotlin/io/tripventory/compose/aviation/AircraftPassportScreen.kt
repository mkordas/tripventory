package io.tripventory.compose.aviation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.AircraftTypeApi
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.RouteAirspace
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.accent
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.map.FlightRouteMapPanel
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.flight.AviationAlbums
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRouteMapBuilder
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue

/** Canonical Aircraft Passport reachable from Flights, Collection, Flight Details, Achievements, and Explore. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AircraftPassportScreen(
    icao: String,
    fromFlightId: String?,
    savedFlights: List<SavedFlightOption>,
    airportCatalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    aircraftTypeApi: AircraftTypeApi?,
    refreshKey: Any?,
    historyAvailability: io.tripventory.compose.FlightHistoryAvailability,
    historyAllowed: Boolean,
    onBack: () -> Unit,
    onOpenAircraft: (String) -> Unit,
    onOpenAirport: (String) -> Unit,
    onOpenFlight: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val normalizedIcao = remember(icao) { icao.trim().uppercase() }
    val state = rememberAviationCollectionState(airportCatalogue, readCache, outbox, aircraftTypeApi, refreshKey, historyAvailability, historyAllowed)
    val entry = state.catalogByIcao[normalizedIcao]
    val record = state.aircraftRecordsByIcao[normalizedIcao]
    val collected = (record?.flights ?: 0) > 0
    val family = remember(state.families, entry) {
        entry?.let { e -> state.families.firstOrNull { it.familyKey == e.familyKey } }
    }
    val memberAlbums = remember(state.aircraftAlbums, normalizedIcao) {
        AviationAlbums.albumsForAircraft(normalizedIcao, state.aircraftAlbums)
    }
    val matchingFlights = remember(savedFlights, record, normalizedIcao, state.authoritativeFlights) {
        val ids = record?.flightIds?.toSet().orEmpty()
        savedFlights.filter { it.id in ids && state.authoritativeFlights[it.id]?.matches(it) == true }.distinctBy { it.id }
    }

    val flownByType = remember(state, record) {
        val ids = record?.flightIds?.toSet().orEmpty()
        state.flownFlights.filter { it.flightId in ids }
    }
    val routeMap = rememberPassportMap(state, flownByType)

    Column(
        modifier = Modifier.fillMaxWidth().testTag("aircraft-passport-screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TextButton(
            onClick = onBack,
            modifier = Modifier.heightIn(min = 48.dp).testTag("aircraft-passport-back"),
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                strings.text(
                    if (fromFlightId != null) UiTextAviationCollection.PASSPORT_BACK_FLIGHT
                    else UiTextAviationCollection.PASSPORT_BACK_COLLECTION
                ),
                modifier = Modifier.padding(start = 8.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (state.denied || state.historyUnavailable) {
            Text(journalText("unknown"), modifier = Modifier.testTag("aviation-history-unavailable"))
            return@Column
        }
        if (state.loading) {
            LoadingState(tag = "aircraft-passport-loading")
            return@Column
        }

        val hero: @Composable () -> Unit = {
            AircraftPassportHeroCard(normalizedIcao, entry, record, collected)
            if (entry != null && (!collected || LocalJournal.current?.goals?.contains(normalizedIcao) == true)) GoalButton(normalizedIcao)
            if (record != null && entry != null) {
                JourneyTotals(flownByType, showDistance = false)
                AircraftMilestones(record)
                AviationStory(entry.label, strings.text(UiTextAviationCollection.FLIGHT_COUNT, record.flights),
                    entry.icao, entry.tier?.accent() ?: MaterialTheme.colorScheme.primary)
            }
        }
        val personal: @Composable () -> Unit = {
            AircraftPassportPersonalSection(record, state.airportsByIata, onOpenAirport)
        }
        val familyBlock: @Composable () -> Unit = {
            if (family != null && family.variants.size > 1) {
                AircraftPassportFamilySection(family, normalizedIcao, onOpenAircraft)
            }
        }
        val specs: @Composable () -> Unit = {
            if (entry != null) AircraftPassportSpecsSection(entry)
        }
        val albumsBlock: @Composable () -> Unit = {
            if (memberAlbums.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        strings.text(UiTextAviationCollection.PASSPORT_COLLECTIONS),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    memberAlbums.forEach { album ->
                        AviationAlbumCard(album, onMemberClick = { m -> onOpenAircraft(m.key) })
                    }
                }
            }
        }
        val routesBlock: @Composable () -> Unit = {
            if (routeMap != null && routeMap.routes.isNotEmpty()) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth().testTag("aircraft-passport-routes"),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            strings.text(UiTextAviationCollection.PASSPORT_ROUTES),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlightRouteMapPanel(routeMap)
                    }
                }
            }
        }
        val flightsBlock: @Composable () -> Unit = {
            if (matchingFlights.isNotEmpty()) {
                AircraftPassportFlightsSection(matchingFlights, onOpenFlight)
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 840f
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(0.6f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        hero()
                        personal()
                        familyBlock()
                        routesBlock()
                        flightsBlock()
                    }
                    Column(Modifier.weight(0.4f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        specs()
                        albumsBlock()
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    hero()
                    personal()
                    familyBlock()
                    specs()
                    routesBlock()
                    albumsBlock()
                    flightsBlock()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AircraftPassportHeroCard(
    icao: String,
    entry: io.tripventory.shared.flight.AircraftCatalogEntry?,
    record: io.tripventory.shared.flight.CollectedAircraftRecord?,
    collected: Boolean,
) {
    val strings = LocalUiStrings.current
    val tier = entry?.tier
    val accent = when {
        entry?.isLegacy == true && collected -> TripventorySemanticColors.achievement
        tier != null -> tier.accent()
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (collected) accent.copy(alpha = 0.50f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().testTag("aircraft-passport-hero"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AircraftPassportHeroArt(
                icao = icao,
                rarity = tier,
                collected = collected,
                isLegacy = entry?.isLegacy == true,
                modifier = Modifier.fillMaxWidth().height(190.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        entry?.model ?: icao,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (tier != null) RarityBadge(tier)
                }
                val identity = listOfNotNull(
                    entry?.manufacturer?.takeIf(String::isNotBlank),
                    entry?.family?.takeIf(String::isNotBlank),
                    icao,
                ).joinToString(" · ")
                Text(
                    identity,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Status pill (non-color icon + text)
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (collected) TripventorySemanticColors.success.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (collected) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = TripventorySemanticColors.success, modifier = Modifier.size(14.dp))
                        }
                        Text(
                            strings.text(
                                if (collected) UiTextAviationCollection.COLLECTED_STATUS
                                else UiTextAviationCollection.MISSING_STATUS
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (collected) TripventorySemanticColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (entry != null) {
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Text(
                            strings.text(availabilityLabelKey(entry.availability.name)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
                if (record != null) {
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Text(
                            strings.text(UiTextAviationCollection.FLIGHT_COUNT, record.flights),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberPassportMap(
    state: AviationCollectionState,
    flights: List<io.tripventory.shared.flight.RichFlownFlight>,
): io.tripventory.shared.flight.FlightRouteMap? {
    var airspace by remember { mutableStateOf(RouteAirspace.current) }
    LaunchedEffect(Unit) { airspace = RouteAirspace.load() }
    val routeMap = remember(flights, airspace, state.airportsByIata) {
        if (flights.isEmpty()) null
        else FlightRouteMapBuilder.build(
            flights
                .mapNotNull { f ->
                    val o = f.originIata?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    val d = f.destinationIata?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    FlightRouteInput(
                        status = "COMPLETED",
                        originIata = o,
                        destinationIata = d,
                        actualDestinationIata = null,
                        departureYear = f.flownDate?.take(4)?.toIntOrNull(),
                    )
                },
            airspace = airspace,
            labelOf = { code -> state.airportsByIata[code]?.let { "${it.cityName ?: it.name} ($code)" } },
            coordinateOf = { code ->
                state.airportsByIata[code]?.let { a ->
                    val lat = a.latitude
                    val lon = a.longitude
                    if (lat != null && lon != null) GeoCoordinate(lat, lon) else null
                }
            },
        )
    }
    return routeMap
}
