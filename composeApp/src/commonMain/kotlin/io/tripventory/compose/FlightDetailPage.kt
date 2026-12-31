package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.FlightZoomedRouteMap
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.offline.airports.AirportCounters
import io.tripventory.shared.offline.airports.displayRarity
import io.tripventory.shared.api.FlightLandingDto
import io.tripventory.shared.domain.FlightCalendarFile
import io.tripventory.shared.domain.FlightShareFacts
import io.tripventory.shared.domain.FlightShareText
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.formatDuration
import io.tripventory.shared.domain.formatUtcOffset
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteMapBuilder
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Everything about one flight on its own page, opened from the flights list and reachable by its address. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightDetailPage(
    airportCatalogue: io.tripventory.shared.offline.airports.AirportOfflineCatalogue,
    flight: SavedFlightOption?,
    airports: Map<String, AirportSnapshotEntryDto>,
    api: FlightApi,
    weatherSource: AirportWeatherSource,
    strings: UiStrings,
    onBack: () -> Unit,
    onComplete: (SavedFlightOption, FlightCompletionInput) -> Unit,
    onCancel: (SavedFlightOption) -> Unit,
    onRemoved: () -> Unit,
    onCountriesChanged: () -> Unit,
    airportCounters: Map<String, AirportCounters> = emptyMap(),
    backLabel: String? = null,
    onOpenPlace: ((String) -> Unit)? = null,
    onOpenOptions: (() -> Unit)? = null,
    onQuickCapture: (() -> Unit)? = null,
    travelApi: TravelDataApi? = null,
    onVisitsChanged: () -> Unit = {},
    onAddAirportTrip: ((List<PlaceDto>) -> Unit)? = null,
    onHistoricalUpdated: () -> Unit = {},
    compactDetail: Boolean = false,
    potentialHistoryAvailability: FlightHistoryAvailability,
    onOpenJourney: ((String) -> Unit)? = null,
    /** Whether the films still belong to the person on this screen; null offers no film. */
    filmOwnerCurrent: (() -> Boolean)? = null,
    briefingReadCache: io.tripventory.shared.offline.OfflineReadCache? = null,
    briefingBlockedByPendingCorrection: Boolean = false,
    canReadBriefing: () -> Boolean = { true },
    onFlightLiveUpdated: () -> Unit = {},
    pulseHistory: List<SavedFlightOption>? = null,
    pulseOpen: ((String) -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().testTag("flight-detail-page"), verticalArrangement = Arrangement.spacedBy(if (compactDetail) 8.dp else 12.dp)) {
        Row(Modifier.fillMaxWidth().testTag("flight-detail-navigation"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack, modifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp).testTag("flight-detail-back"),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                // Size the actual clickable surface, not only Material minimum outer spacing.
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(
                        backLabel ?: strings.text(UiTextAviation.FLIGHTD_BACK),
                        modifier = Modifier.padding(start = 8.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onQuickCapture != null || onOpenOptions != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    onQuickCapture?.let {
                        IconButton(onClick = it, modifier = Modifier.testTag("global-quick-capture")) {
                            Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
                        }
                    }
                    onOpenOptions?.let {
                        IconButton(onClick = it, modifier = Modifier.testTag("navigation-options")) {
                            Icon(Icons.Filled.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE))
                        }
                    }
                }
            }
        }
        if (flight == null) {
            Text(strings.text(UiTextAviation.FLIGHTD_NOT_FOUND), modifier = Modifier.testTag("flight-detail-not-found"))
            return@Column
        }
        var names by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { FlightReferenceNames.ensureLoaded(); names = true }
        var stayRevision by remember(flight.id) { mutableStateOf(0) }
        val onStayChanged = { stayRevision++; onCountriesChanged() }
        val origin = flight.originIata.orEmpty()
        val destination = flight.destinationIata.orEmpty()
        val shownDestination = flight.actualDestinationIata?.takeIf { flight.status == "DIVERTED" } ?: destination
        val departureLocal = flight.actualDepartureLocal ?: flight.scheduledDepartureLocal
        val arrivalLocal = flight.actualArrivalLocal ?: flight.scheduledArrivalLocal

        var airspace by remember { mutableStateOf(RouteAirspace.current) }
        var airspaceReady by remember { mutableStateOf(RouteAirspace.current != null) }
        LaunchedEffect(Unit) { airspace = RouteAirspace.load(); airspaceReady = true }
        val routeMap = remember(flight, airspace, airspaceReady, airports) {
            FlightRouteMapBuilder.build(
                if (!airspaceReady) emptyList() else listOf(FlightRouteInput(if (flight.status == "CANCELLED") "PLANNED" else flight.status, origin, destination, flight.actualDestinationIata,
                    departureDate = airlineDepartureDate(departureLocal ?: flight.departureSpanStart),
                    operatorCode = flight.routeOperatorCode, departureSpanEnd = airlineDepartureDate(flight.departureSpanEnd))),
                airspace = airspace,
                airspaceUnavailable = airspaceReady && airspace == null,
                labelOf = { code -> airports[code]?.let { "${it.cityName ?: it.name} ($code)" } },
                coordinateOf = { code -> airports[code]?.let { a -> if (a.latitude != null && a.longitude != null) GeoCoordinate(a.latitude!!, a.longitude!!) else null } }
            )
        }
        val reserveMap = !airspaceReady && origin != shownDestination &&
            airports[origin]?.let { it.latitude != null && it.longitude != null } == true &&
            airports[shownDestination]?.let { it.latitude != null && it.longitude != null } == true
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val contentWidth = maxWidth
            val session = LocalPulseSession.current
            val reading = session?.get(flight)
            val detail = reading?.detail
            var expanded by remember(session, flight.id, flight.rowVersion, detail?.assignmentRevision, detail?.registration) { mutableStateOf(false) }
            val radarOpen = expanded && !briefingBlockedByPendingCorrection && detail != null && detail.operationalStatus !in setOf("DEPARTED", "CANCELLED", "DIVERTED", "RETURNED", "ARRIVED")
            val heroWide = !radarOpen && contentWidth >= 900.dp * scale && (routeMap.routes.isNotEmpty() || reserveMap)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlightHeaderCard(flight, origin, shownDestination, departureLocal, airports, airportCounters, api, strings, names, routeMap, heroWide, onOpenPlace)
                if (flight.firstTimeCountries.isNotEmpty()) {
                    Text(strings.text(UiTextWorld.ROAD_NEW_LEGEND), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("flight-detail-first-recorded-legend"))
                }
                if (flight.status == "PLANNED") io.tripventory.compose.explore.lens.NextTripChip(flight.id)
                if (!briefingBlockedByPendingCorrection) {
                    FlightProviderTimes(flight, api, strings, canReadBriefing)
                    FlightPulseSummary(flight, pulseHistory, strings)
                    PulseOnward(flight, strings, pulseOpen)
                    FlightPulseDeadline(flight, strings)
                    PulseRotation(flight, airports, strings, radarOpen, { expanded = it }, pulseOpen)
                }
                androidx.compose.runtime.key(flight.id, api, travelApi) {
                    io.tripventory.compose.live.FlightLiveStateCard(
                        flight, api, strings, onFlightLiveUpdated, travelApi = travelApi,
                        departureAirportZone = airports[origin]?.timeZoneId,
                    )
                }
                val wide = contentWidth >= 900.dp * scale
                // Measure the columns directly: weighted FlowRow children can request intrinsics
                // from nested BoxWithConstraints (SubcomposeLayout does not support intrinsics).
                val available = if (wide) contentWidth - 17.dp else contentWidth
                val primaryWidth = if (wide) available * 0.54f else available
                val secondaryWidth = if (wide) available - primaryWidth else available
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    maxItemsInEachRow = if (wide) 2 else 1,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Independent vertical columns: short supporting panels do not wait for
                    // the height of the comparison/editor before their next panel can begin.
                    Column(Modifier.width(primaryWidth).testTag("flight-detail-primary-column"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (!radarOpen && !heroWide && routeMap.routes.isNotEmpty()) {
                            FlightZoomedRouteMap(routeMap, "$origin → $shownDestination",
                                countries = routeMap.airports.keys.mapNotNull { code -> airports[code]?.countryName?.let { code to it } }.toMap())
                        } else if (!radarOpen && !heroWide && reserveMap) {
                            // Reserve the same real map extent while the known endpoints await
                            // the airspace asset; loading must not move the editor under a tap.
                            Box(Modifier.fillMaxWidth().height((primaryWidth * 0.62f).coerceIn(220.dp, 380.dp))
                                .testTag("flight-detail-map-loading"))
                        }
                        io.tripventory.compose.map.FlightRouteAirspaceNotice(routeMap)
                        io.tripventory.compose.flight.journey.FlightJourneyEntryButton(flight.id, strings, onOpenJourney)
                        if (filmOwnerCurrent != null && briefingReadCache != null)
                            io.tripventory.compose.wrapped.film.FlightFilmEntry(flight.id, briefingReadCache, airportCatalogue, filmOwnerCurrent, strings)
                        if (!briefingBlockedByPendingCorrection) {
                            io.tripventory.compose.flight.preview.BestWindowCard(
                                flight, airports, briefingReadCache, strings, onOpenPlace,
                            )
                        }
                        if (!briefingBlockedByPendingCorrection) io.tripventory.compose.flight.preview.FlownPastCard(
                            flight, briefingReadCache, strings, onOpenPlace, canReadBriefing,
                        )
                        FlightDetailPanel(
                            Modifier.testTag("flight-detail-comparison-panel"), title = strings.text(UiTextAviation.FLIGHTD_SHARE_TITLE), icon = TripventoryIcons.Flight,
                            headerAction = { FlightDetailProvenance(flight, strings) }
                        ) {
                            if (flight.dateOnly) {
                                val noteKey = when (flight.timePrecision) {
                                    "MONTH" -> UiTextAviation.FLIGHTD_MONTH_ONLY_NOTE
                                    "YEAR" -> UiTextAviation.FLIGHTD_YEAR_ONLY_NOTE
                                    else -> UiTextAviation.FLIGHTD_DATE_ONLY_NOTE
                                }
                                Text(strings.text(noteKey), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("flight-detail-date-only-note"))
                                HistoricalFlightEditor(flight, api, strings, onHistoricalUpdated)
                            } else {
                                FlightDetailSummary(flight, strings, namesLoaded = names, airports = airports)
                                if (flight.status != "CANCELLED") HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                FlightActualEditor(flight, strings, onComplete, airports, airportCatalogue)
                            }
                        }
                        if (wide) FlightWeatherCard(origin, shownDestination, airports, weatherSource, strings)
                    }
                    Column(Modifier.width(secondaryWidth).testTag("flight-detail-secondary-column"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (!briefingBlockedByPendingCorrection) {
                            if (flight.status == "COMPLETED" || flight.status == "DIVERTED") {
                                FlightRouteMarks(flight, airports, strings)
                            } else if (shouldLoadFlightPotential(flight.status, potentialHistoryAvailability)) {
                                FlightPotentialCard(flight, api, strings, airports, briefingReadCache, canReadBriefing)
                            } else if (potentialHistoryAvailability == FlightHistoryAvailability.CACHED ||
                                potentialHistoryAvailability == FlightHistoryAvailability.PARTIAL
                            ) {
                                CachedFlightBriefingCard(flight, briefingReadCache, strings, airports)
                            }
                        }
                        FlightCountryStayCard(flight, api, strings, stayRevision, onStayChanged, compactDesktop = heroWide)
                        FlightTimeZoneCard(flight, strings, airports)
                        if (flight.dateOnly && (!flight.aircraftTypeCode.isNullOrBlank() || !flight.actualAircraftRegistration.isNullOrBlank())) {
                            FlightAircraftCard(flight, strings, names)
                        }
                        if (!wide) FlightWeatherCard(origin, shownDestination, airports, weatherSource, strings)
                        FlightDetailPanel(Modifier.testTag("flight-detail-actions-panel"), title = strings.text(UiTextAviation.FLIGHTD_ACTIONS_TITLE), icon = TripventoryIcons.Tune) {
                            io.tripventory.compose.wrapped.MotionShareAction(
                                visible = io.tripventory.shared.domain.motion.MotionShareEligibility.completedFlight(flight.status),
                                labelKey = io.tripventory.compose.wrapped.MotionShareLabels.JOURNEY,
                                testTag = "flight-share-video",
                                launch = io.tripventory.compose.wrapped.activityStory(flight.id),
                            )
                            FlightActionsRow(flight, origin, shownDestination, departureLocal, arrivalLocal, airports, api, strings, onRemoved, onCancel)
                        }
                    }
                }
            }
        }
        FlightDiscoveryPrompts(flight.id, api, strings, airports, travelApi, onOpenPlace, stayRevision, onStayChanged,
            onVisitChanged = { stayRevision++; onVisitsChanged() },
            onAddAirportTrip = onAddAirportTrip)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightHeaderCard(
    flight: SavedFlightOption, origin: String, destination: String, departureLocal: String?,
    airports: Map<String, AirportSnapshotEntryDto>, airportCounters: Map<String, AirportCounters>, api: FlightApi, strings: UiStrings, namesLoaded: Boolean,
    routeMap: FlightRouteMap, heroWide: Boolean, onOpenPlace: ((String) -> Unit)? = null
) {
    val airlineDate = airlineDepartureDate(departureLocal ?: flight.departureSpanStart)
    val airline = if (namesLoaded) FlightReferenceNames.airlineIdentity(flight.carrierCode, flight.flightNumber, airlineDate) else null
    val times = flightHeaderTimes(flight)
    val zone = runCatching { TimeZone.of(flight.actualDepartureZone?.takeIf { times.actual } ?: flight.departureZone) }.getOrElse { TimeZone.currentSystemDefault() }
    val today = Clock.System.now().toLocalDateTime(zone).date
    val departureDate = if (flight.isCoarseHistorical) null else (times.departure ?: departureLocal)?.substringBefore('T')?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val countdown = departureDate?.let { flightRelativeDateLabel(it, today, flight.status, strings) }
    val duration = times.duration
    var bookingEditing by remember(flight.id) { mutableStateOf(false) }
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("flight-detail-header")
    ) {
        // The hero tag measures the visible card surface, not its padded inner content.
        // On phone, remove redundant outer vertical clearance; booking controls keep their own touch target.
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = if (heroWide) 20.dp else 16.dp, top = if (heroWide) 20.dp else 12.dp, end = if (heroWide) 20.dp else 16.dp, bottom = if (heroWide) 20.dp else 4.dp).testTag("flight-detail-header-content")) {
            val infoWidth = if (heroWide) (maxWidth - 21.dp) * 0.56f else maxWidth
            val mapWidth = maxWidth - infoWidth - 21.dp
            // Explicit region widths keep the nested responsive route free of intrinsic measurement.
            FlowRow(
                Modifier.fillMaxWidth().testTag(if (heroWide) "flight-header-wide" else "flight-header-compact"),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.width(infoWidth), verticalArrangement = Arrangement.spacedBy(if (heroWide) 10.dp else 4.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            flightDateHeader(strings, times.departure ?: departureLocal, flight.timePrecision, flight.departureSpanStart),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("flight-detail-date-header")
                        )
                        countdown?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("flight-detail-countdown")) }
                    }
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            val number = flight.flightNumber.filterNot(Char::isWhitespace)
                            Box(Modifier.testTag("flight-detail-number")) {
                                if (number.isBlank()) {
                                    Text(strings.text(UiTextAviation.FLIGHTD_NUMBER_UNKNOWN),
                                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                } else {
                                    key(flight.id, number) {
                                        HoldFlightCode(number, strings, UiTextAviation.FLIGHTD_COPY_NUMBER,
                                            "flight-detail-copy-number") { action ->
                                            Text(flight.flightNumber, modifier = action,
                                                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                            airline?.let { FlightAirlineBrandRow(it, airlineDate, it.name) }
                        }
                        FlightStatusPill(flight.status, strings)
                    }
                    FlightHeaderRoute(
                        origin, destination, airports, airportCounters, timeOf(times.departure), timeOf(times.arrival),
                        duration, strings, Modifier.fillMaxWidth(), onOpenPlace, heroWide
                    )
                    if (times.showBasis) {
                        Text(strings.text(if (times.actual) UiTextAviation.FLIGHT_DETAIL_ACTUAL else UiTextAviation.FLIGHT_DETAIL_SCHEDULED), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val hasMarks = flight.firstTimeCountries.isNotEmpty() || flight.firstTimeAirport
                    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val compactPair = !heroWide && hasMarks && infoWidth >= 280.dp * scale
                    // A real weighted Row cannot wrap its children independently.
                    // Keep the booking editor composed in the same slot while editing.
                    if (compactPair) {
                        if (bookingEditing) {
                            FlightFirstTimeMarks(flight, strings)
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!bookingEditing) {
                                FlightFirstTimeMarks(flight, strings, Modifier.weight(0.53f), fillWidth = false)
                            }
                            BookingCodeRow(
                                flight.id, api, strings, bookingEditing, { bookingEditing = it },
                                Modifier.weight(if (bookingEditing) 1f else 0.47f)
                                    .testTag("flight-header-booking-region")
                            )
                        }
                    } else {
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically
                        ) {
                            FlightFirstTimeMarks(flight, strings, Modifier.widthIn(max = infoWidth), fillWidth = false)
                            BookingCodeRow(
                                flight.id, api, strings, bookingEditing, { bookingEditing = it },
                                Modifier.widthIn(max = infoWidth).testTag("flight-header-booking-region")
                            )
                        }
                    }
                }
                if (heroWide) {
                    if (routeMap.routes.isNotEmpty()) FlightZoomedRouteMap(routeMap, "$origin → $destination", Modifier.width(mapWidth), hero = true,
                            countries = routeMap.airports.keys.mapNotNull { code -> airports[code]?.countryName?.let { code to it } }.toMap())
                    else Box(Modifier.width(mapWidth).heightIn(min = 244.dp).testTag("flight-detail-map-loading"))
                }
            }
        }
    }
}

@Composable
private fun FlightHeaderRoute(
    origin: String, destination: String, airports: Map<String, AirportSnapshotEntryDto>,
    counters: Map<String, AirportCounters>, departure: String, arrival: String, duration: FlightHeaderDuration?,
    strings: UiStrings, modifier: Modifier, onOpenPlace: ((String) -> Unit)?, wide: Boolean
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (maxWidth < 244.dp * scale) {
            Column(Modifier.fillMaxWidth().testTag("flight-detail-route-stacked"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AirportColumn(origin, airports, counters[airports[origin]?.geoEntityId], departure, Modifier.fillMaxWidth(), onOpenPlace)
                FlightDetailConnector(Modifier.fillMaxWidth(), duration, strings, stacked = true)
                AirportColumn(destination, airports, counters[airports[destination]?.geoEntityId], arrival, Modifier.fillMaxWidth(), onOpenPlace)
            }
        } else {
            // Cap the route's internal line length rather than stretching text to the outer edges.
            val routeWidth = minOf(maxWidth, 608.dp * scale)
            val connectorWidth = (routeWidth * (if (wide) 0.32f else 0.20f)).coerceIn(48.dp * scale, (if (wide) 184.dp else 120.dp) * scale)
            val cardWidth = (routeWidth - connectorWidth) / 2
            Row(Modifier.width(routeWidth).testTag("flight-detail-route-horizontal"), verticalAlignment = Alignment.Top) {
                Box(Modifier.width(cardWidth).align(Alignment.Top)) {
                    AirportColumn(origin, airports, counters[airports[origin]?.geoEntityId], departure, Modifier.fillMaxWidth(), onOpenPlace, wide)
                }
                FlightDetailConnector(Modifier.width(connectorWidth).align(Alignment.CenterVertically), duration, strings, emphasis = wide)
                Box(Modifier.width(cardWidth).align(Alignment.Top)) {
                    AirportColumn(destination, airports, counters[airports[destination]?.geoEntityId], arrival, Modifier.fillMaxWidth(), onOpenPlace, wide)
                }
            }
        }
    }
}

@Composable
private fun FlightDetailConnector(modifier: Modifier, duration: FlightHeaderDuration?, strings: UiStrings, stacked: Boolean = false, emphasis: Boolean = false) {
    Column(modifier.testTag("flight-detail-connector"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
            Icon(TripventoryIcons.Flight, contentDescription = null, modifier = Modifier.padding(horizontal = 4.dp).size(if (emphasis) 24.dp else 18.dp).rotate(if (stacked) 180f else 90f), tint = MaterialTheme.colorScheme.primary)
            HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
        }
        duration?.let {
            val text = formatDuration(it.minutes)
            val basis = strings.text(if (it.scheduled) UiTextAviation.FLIGHT_DETAIL_SCHEDULED else UiTextAviation.FLIGHT_DETAIL_ACTUAL)
            Text(text, style = if (emphasis) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("flight-detail-duration").semantics { contentDescription = "$basis: ${strings.text(UiTextAviation.FLIGHTD_DURATION, text)}" })
            if (it.scheduled) Text(basis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** Compact route endpoint. Its existing rarity frame carries the tier; collector details are one tap away. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirportColumn(iata: String, airports: Map<String, AirportSnapshotEntryDto>, counters: AirportCounters?, time: String, modifier: Modifier, onOpenPlace: ((String) -> Unit)? = null, hero: Boolean = false) {
    val airport = airports[iata]
    if (airport == null) {
        Column(modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            AirportRouteFacts(iata, null, time, vaulted = false, hero = hero)
        }
        return
    }
    val strings = LocalUiStrings.current
    val rarity = airport.displayRarity()
    val rarityDescription = listOfNotNull(
        rarity.tier?.let { strings.text(it.labelKey()) },
        strings.text(UiTextAviation.AIRPORT_RARITY_VAULTED).takeIf { rarity.isVaulted }
    ).joinToString(" · ")
    var showDetails by remember(airport.geoEntityId) { mutableStateOf(false) }
    fun closeDetails() {
        showDetails = false
    }
    val inset = modifier.padding(horizontal = 4.dp)
    val interaction = (if (hero) inset.clip(MaterialTheme.shapes.medium) else inset)
        .clickable(role = Role.Button, onClickLabel = strings.text(UiTextAviation.AIRPORT_PROFILE)) { showDetails = true }
        .semantics { if (rarityDescription.isNotEmpty()) stateDescription = rarityDescription }
    val airportName = airport.name.takeIf { it.isNotBlank() } ?: airport.cityName
    if (hero) {
        // The entire endpoint remains interactive, but only the airport code needs a rarity frame.
        val accent = airportRarityAccent(airport)
        Column(interaction.testTag("airport-card-$iata").padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AirportRouteFacts(iata, airportName, time, rarity.isVaulted, hero = true, accent = accent)
        }
    } else {
        AirportRarityCard(airport, interaction, compact = true) {
            AirportRouteFacts(iata, airportName, time, rarity.isVaulted, hero = false)
        }
    }
    if (showDetails) {
        DisableSelection {
            AlertDialog(
                onDismissRequest = { closeDetails() },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = airportRarityAccent(airport).copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, airportRarityAccent(airport).copy(alpha = 0.65f))
                            ) {
                                Text(iata, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                            }
                            AirportRarityBadge(airport)
                        }
                        Text(airport.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        listOfNotNull(airport.cityName, airport.countryName).filter { it.isNotBlank() && it != airport.name }.distinct()
                            .joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                    }
                },
                text = {
                    Column(
                        Modifier.fillMaxWidth().testTag("flight-airport-details-$iata").verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        airport.annualPassengers?.let { count ->
                            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(TripventoryIcons.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                                    Text(strings.passengersLine(count, airport.passengersYear), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                        AirportCollectorDetails(airport, counters, visualStats = true)
                    }
                },
                confirmButton = {
                    val dialogFocus = LocalFocusManager.current
                    FilledTonalButton(onClick = {
                        dialogFocus.clearFocus(force = true)
                        closeDetails()
                        onOpenPlace?.invoke(airport.geoEntityId)
                    }, modifier = Modifier.testTag("flight-airport-confirm-$iata")) {
                        Text(strings.text(if (onOpenPlace == null) UiTextAviation.FLIGHTD_CLOSE else UiTextAviation.AIRPORT_PROFILE))
                    }
                },
                dismissButton = if (onOpenPlace != null) {
                    {
                        val dialogFocus = LocalFocusManager.current
                        TextButton(onClick = {
                            dialogFocus.clearFocus(force = true)
                            closeDetails()
                        }, modifier = Modifier.testTag("flight-airport-close-$iata")) {
                            Text(strings.text(UiTextAviation.FLIGHTD_CLOSE))
                        }
                    }
                } else null
            )
        }
    }
}

/** Large route typography on desktop; the compact collector card is unchanged on phones. */
@Composable
private fun AirportRouteFacts(iata: String, airportName: String?, time: String, vaulted: Boolean, hero: Boolean, accent: Color? = null) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (hero) 5.dp else 3.dp)) {
        if (hero && accent != null) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = accent.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.75f))
            ) {
                AirportRouteCode(iata, vaulted, hero, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
        } else {
            AirportRouteCode(iata, vaulted, hero)
        }
        airportName?.let {
            Text(it, style = if (hero) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (time.isNotBlank()) Text(time, style = if (hero) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AirportRouteCode(iata: String, vaulted: Boolean, hero: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(iata, style = if (hero) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        if (vaulted) Text("☆", style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics {})
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookingCodeRow(
    flightId: String, api: FlightApi, strings: UiStrings, editing: Boolean,
    onEditingChanged: (Boolean) -> Unit, modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var code by remember(flightId) { mutableStateOf<String?>(null) }
    var draft by remember(flightId) { mutableStateOf("") }
    var problem by remember(flightId) { mutableStateOf<String?>(null) }
    var saving by remember(flightId) { mutableStateOf(false) }
    LaunchedEffect(flightId, api) {
        code = runCatching { api.flightBooking(flightId) }.getOrNull()
    }
    if (editing) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                draft, { draft = it.uppercase().take(8) }, singleLine = true,
                label = { Text(strings.text(UiTextAviation.FLIGHTD_BOOKING)) }, supportingText = { Text(problem ?: strings.text(UiTextAviation.FLIGHTD_BOOKING_HINT)) },
                isError = problem != null, modifier = Modifier.fillMaxWidth().testTag("flight-detail-booking-field")
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    saving = true
                    scope.launch {
                        try {
                            runCatching { api.setFlightBooking(flightId, draft) }
                                .onSuccess { code = it; onEditingChanged(false); problem = null }
                                .onFailure { problem = strings.text(UiTextAviation.FLIGHTD_BOOKING_HINT) }
                        } finally {
                            saving = false
                        }
                    }
                }, enabled = !saving && (draft.isBlank() || draft.matches(Regex("[A-Z0-9]{5,8}"))),
                    modifier = Modifier.testTag("flight-detail-booking-save")) { Text(strings.text(UiTextAviation.FLIGHTD_SAVE)) }
                TextButton(onClick = { onEditingChanged(false); problem = null }, enabled = !saving, modifier = Modifier.testTag("flight-detail-booking-cancel")) {
                    Text(strings.text(UiTextAviation.FLIGHTD_CLOSE))
                }
            }
        }
    } else {
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            code?.let { value ->
                Column(Modifier.testTag("flight-detail-booking")) {
                    Text(strings.text(UiTextAviation.FLIGHTD_BOOKING), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    key(flightId, value) {
                        HoldFlightCode(
                            value, strings, UiTextAviation.FLIGHTD_COPY_BOOKING,
                            "flight-detail-copy-booking", sensitive = true,
                        ) { action ->
                            Box(action.padding(horizontal = 10.dp)) {
                                Text("••••••", style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.clearAndSetSemantics {})
                            }
                        }
                    }
                }
            }
            val actionLabel = strings.text(if (code == null) UiTextAviation.FLIGHTD_BOOKING_ADD else UiTextAviation.FLIGHTD_BOOKING_EDIT)
            val edit: () -> Unit = { draft = code.orEmpty(); problem = null; onEditingChanged(true) }
            val editModifier = Modifier.testTag("flight-detail-booking-edit").semantics { contentDescription = actionLabel }
            if (code == null) {
                TextButton(onClick = edit, modifier = editModifier,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(strings.text(UiTextAviation.FLIGHTD_BOOKING), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
                }
            } else {
                IconButton(onClick = edit, modifier = editModifier) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** One visible value, with confirmation as text rather than a second copy control. */
@Composable
internal fun HoldFlightCode(
    value: String, strings: UiStrings, actionKey: String, tag: String, sensitive: Boolean = false,
    content: @Composable (Modifier) -> Unit,
) {
    val action = strings.text(actionKey)
    HoldToCopyCode(value, action, tag, sensitive, reportFocusInTag = true) { gesture, result ->
        val feedback = result?.let {
            strings.text(when (it) {
                HoldCopyFeedback.HoldHint -> HOLD_TO_COPY_HINT
                HoldCopyFeedback.Copied -> UiTextAviation.FLIGHTD_CHECK_IN_COPIED
                HoldCopyFeedback.Failed -> UiTextAviation.FLIGHTD_CHECK_IN_COPY_FAILED
            })
        }
        // Keep feedback below the value so the neighboring booking editor does not move sideways.
        Column(if (sensitive) Modifier.width(92.dp) else Modifier) {
            val accessibility = Modifier.semantics {
                contentDescription = feedback?.let { "$action. $it" } ?: action
                liveRegion = LiveRegionMode.Polite
            }
            DisableSelection {
                content(accessibility.then(gesture).heightIn(min = 44.dp).wrapContentHeight())
            }
            feedback?.let {
                Text(it, style = MaterialTheme.typography.labelSmall,
                    color = when (result) {
                        HoldCopyFeedback.Copied -> MaterialTheme.colorScheme.primary
                        HoldCopyFeedback.Failed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightTimeZoneCard(flight: SavedFlightOption, strings: UiStrings, airports: Map<String, AirportSnapshotEntryDto>) {
    val facts = flightTimeZoneFacts(flight) ?: return
    FlightDetailPanel(Modifier.testTag("flight-detail-timezones"), strings.text(UiTextAviation.FLIGHTD_TZ_TITLE), TripventoryIcons.Schedule) {
        FlightZoneClocks(flight, facts, airports, strings)
    }
}

@Composable
private fun FlightAircraftCard(flight: SavedFlightOption, strings: UiStrings, namesLoaded: Boolean) {
    val type = flight.aircraftTypeCode?.takeIf(String::isNotBlank)
    val registration = flight.actualAircraftRegistration?.trim()?.takeIf(String::isNotEmpty)
    FlightDetailPanel(Modifier.testTag("flight-detail-aircraft"), strings.text(UiTextAviation.FLIGHTD_PLANE_TITLE), TripventoryIcons.Flight) {
        if (type == null && registration == null) {
            Text(strings.text(UiTextAviation.FLIGHTD_PLANE_UNKNOWN), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        type?.let { FlightDetailValue(strings.text(UiTextAviation.FLIGHTD_PLANE_TYPE), (if (namesLoaded) FlightReferenceNames.aircraftName(it) else null) ?: it) }
        // A date-only row can display and copy a recorded value without an edit path.
        registration?.let { value ->
            FlightAircraftRegistrationCopyRow(value, strings) { display, action ->
                Column {
                    Text(strings.text(UiTextAviation.FLIGHTD_PLANE_REGISTRATION),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(display, modifier = action, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
internal fun FlightAircraftRegistrationCopyRow(
    value: String,
    strings: UiStrings,
    modifier: Modifier = Modifier,
    valueContent: @Composable (String, Modifier) -> Unit,
) {
    Box(modifier.testTag("flight-detail-aircraft-registration")) {
        key(value) {
            HoldFlightCode(value, strings, UiTextAviation.FLIGHTD_PLANE_COPY_REGISTRATION,
                "flight-detail-copy-aircraft-registration") { action -> valueContent(value, action) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightWeatherCard(origin: String, destination: String, airports: Map<String, AirportSnapshotEntryDto>, source: AirportWeatherSource, strings: UiStrings) {
    var showPrivacy by remember { mutableStateOf(false) }
    FlightDetailPanel(
        Modifier.testTag("flight-detail-weather"), strings.text(UiTextAviation.FLIGHTD_WEATHER_TITLE), weatherHeading = true,
        headerAction = {
            IconToggleButton(checked = showPrivacy, onCheckedChange = { showPrivacy = it }, modifier = Modifier.testTag("flight-weather-privacy-toggle")) {
                Icon(StatIcons.Info, contentDescription = strings.text(UiTextAviation.FLIGHTD_WEATHER_PRIVACY_DETAILS), modifier = Modifier.size(20.dp))
            }
        }
    ) {
        // Compare both current readings without widening their internal line lengths.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val codes = listOf(origin, destination).filter { it.isNotBlank() }.distinct()
            val inline = codes.size == 2 && maxWidth >= 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val tileWidth = if (inline) (maxWidth - 9.dp) / 2 else maxWidth
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                codes.forEach { code ->
                    FlightWeatherTile(code, airports[code], source, strings, Modifier.width(tileWidth))
                }
            }
        }
        if (showPrivacy) Text(strings.text(UiTextAviation.FLIGHTD_WEATHER_NOTE), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("flight-weather-privacy-note"))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightCountryStayCard(flight: SavedFlightOption, api: FlightApi, strings: UiStrings, stayRevision: Int, onStayChanged: () -> Unit, compactDesktop: Boolean = false) {
    val scope = rememberCoroutineScope()
    var landing by remember(flight.id, flight.rowVersion) { mutableStateOf<FlightLandingDto?>(null) }
    var loading by remember(flight.id, flight.rowVersion) { mutableStateOf(true) }
    var loadError by remember(flight.id, flight.rowVersion) { mutableStateOf<UserFacingError?>(null) }
    var reload by remember(flight.id) { mutableStateOf(0) }
    if (flight.status !in setOf("COMPLETED", "DIVERTED")) return
    LaunchedEffect(flight.id, flight.rowVersion, flight.status, reload, stayRevision, api) {
        loading = true
        loadError = null
        val result = cancellableRunCatching { api.flightLanding(flight.id) }
        currentCoroutineContext().ensureActive()
        landing = result.getOrNull()
        loadError = result.exceptionOrNull()?.let { userFacingError(it, strings.text(UiText.GENERIC_ERROR)) }
        loading = false
    }
    fun change(mode: String) {
        scope.launch {
            runCatching { api.setFlightStayOverride(flight.id, mode) }.onSuccess { onStayChanged() }
        }
    }
    FlightDetailPanel(Modifier.testTag("flight-detail-country"), strings.text(UiTextAviation.FLIGHTD_STAY_TITLE), TripventoryIcons.Public) {
        val stay = landing
        if (stay == null) {
            if (loading) {
                LoadingState(tag = "flight-detail-stay-loading")
            } else {
                RetryState(
                    error = loadError ?: UserFacingError(strings.text(UiText.GENERIC_ERROR)),
                    onRetry = { reload++ },
                    quiet = true
                )
            }
            return@FlightDetailPanel
        }
        val limit = formatDuration(stay.transitThresholdMinutes.toLong())
        val country = stay.countryMapKey?.let { key -> TerritoryNames.allFor(strings.language)[key] } ?: stay.countryName
        val text = when {
            stay.overrideMode == "COUNT" -> strings.text(UiTextAviation.FLIGHTD_OVERRIDE_FORCED_COUNT, country)
            stay.overrideMode == "TRANSIT" -> strings.text(UiTextAviation.FLIGHTD_OVERRIDE_FORCED_TRANSIT, country)
            stay.counted && stay.stayMinutes != null -> strings.text(UiTextAviation.FLIGHTD_STAY_LONG, country, formatDuration(stay.stayMinutes!!), limit)
            stay.counted -> strings.text(UiTextAviation.FLIGHTD_STAY_NO_ONWARD, stay.destinationIata ?: country)
            flight.isCoarseHistorical -> strings.text(UiTextAviation.FLIGHTD_STAY_COARSE_UNCONFIRMED, country)
            else -> strings.text(UiTextAviation.FLIGHTD_STAY_TRANSIT, stay.destinationIata ?: country, formatDuration(stay.stayMinutes ?: 0), limit)
        }
        if (stay.counted) {
            if (compactDesktop) {
                Text("✓ " + strings.text(UiTextAviation.FLIGHTD_STAY_COUNTED, country), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("flight-detail-stay-counted"))
            } else {
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
                    Text(strings.text(UiTextAviation.FLIGHTD_STAY_COUNTED, country), style = MaterialTheme.typography.titleSmall, modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("flight-detail-stay-counted"))
                }
            }
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("flight-detail-stay-text"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!stay.counted) OutlinedButton(onClick = { change("COUNT") }, modifier = Modifier.testTag("flight-stay-override-count")) { Text(strings.text(UiTextAviation.FLIGHTD_OVERRIDE_COUNT)) }
            if (stay.counted && stay.overrideMode != "TRANSIT") OutlinedButton(onClick = { change("TRANSIT") }, modifier = Modifier.testTag("flight-stay-override-transit")) { Text(strings.text(UiTextAviation.FLIGHTD_OVERRIDE_TRANSIT)) }
            if (stay.overrideMode != null) TextButton(onClick = { change("AUTO") }, modifier = Modifier.testTag("flight-stay-override-auto")) { Text(strings.text(UiTextAviation.FLIGHTD_OVERRIDE_AUTO)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightActionsRow(
    flight: SavedFlightOption, origin: String, destination: String, departureLocal: String?, arrivalLocal: String?,
    airports: Map<String, AirportSnapshotEntryDto>, api: FlightApi, strings: UiStrings, onRemoved: () -> Unit, onCancel: (SavedFlightOption) -> Unit
) {
    val scope = rememberCoroutineScope()
    val demoRestricted = io.tripventory.compose.LocalDemoPrivateActionsBlocked.current
    var notice by remember(flight.id) { mutableStateOf<String?>(null) }
    var shareText by remember(flight.id) { mutableStateOf<String?>(null) }
    val routeCopy = listOf(origin, destination).takeIf { codes ->
        codes.all { code -> code.length == 3 && code.all { it in 'A'..'Z' } }
    }?.joinToString(" → ")
    var routeCopyBusy by remember(flight.id, routeCopy) { mutableStateOf(false) }
    var routeCopyResult by remember(flight.id, routeCopy) { mutableStateOf<Boolean?>(null) }
    val saveFile = rememberSaveTextFile()
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    // The browser call first (it needs the click's gesture), then the Compose clipboard used by Android and iOS.
    suspend fun copyText(text: String): Boolean = platformCopyText(text) ||
        runCatching { clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)); true }.getOrDefault(false)
    var confirmRemove by remember(flight.id) { mutableStateOf(false) }
    suspend fun facts(includeBooking: Boolean = true) = FlightShareFacts(
        flightId = flight.id, flightNumber = flight.flightNumber, originIata = origin, destinationIata = destination,
        originName = airports[origin]?.let { "${it.cityName ?: it.name}" }, destinationName = airports[destination]?.let { listOfNotNull(it.cityName ?: it.name, it.countryName).joinToString(", ") },
        departureLocal = when (flight.timePrecision) {
            "MONTH" -> flight.departureSpanStart?.take(7).orEmpty()
            "YEAR" -> flight.departureSpanStart?.take(4).orEmpty()
            else -> departureLocal.orEmpty()
        },
        arrivalLocal = if (flight.isCoarseHistorical) "" else arrivalLocal.orEmpty(),
        departureInstantUtc = flight.scheduledDepartureInstant.orEmpty(), arrivalInstantUtc = flight.scheduledArrivalInstant.orEmpty(),
        bookingCode = if (includeBooking) runCatching { api.flightBooking(flight.id) }.getOrNull() else null
    )
    notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("flight-detail-notice")) }
    if (!demoRestricted) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FlightQuickAction(Icons.Filled.Share, strings.text("flightd.quick_share"), onClick = { scope.launch { shareText = FlightShareText.build(facts()) } }, modifier = Modifier.weight(1f).testTag("flight-detail-share"))
        if (routeCopy != null) {
            FlightQuickAction(TripventoryIcons.Route, strings.text(UiTextAviation.FLIGHTD_COPY_ROUTE),
                enabled = !routeCopyBusy,
                modifier = Modifier.weight(1f).testTag("flight-detail-copy-route"),
                onClick = {
                    if (!routeCopyBusy) {
                        routeCopyBusy = true
                        routeCopyResult = null
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                routeCopyResult = platformCopyTextConfirmed(routeCopy)
                                    ?: runCatching { clipboard.setText(androidx.compose.ui.text.AnnotatedString(routeCopy)); true }.getOrDefault(false)
                            } finally {
                                routeCopyBusy = false
                            }
                        }
                    }
                },
            )
        }
        if (!flight.isCoarseHistorical) {
            FlightQuickAction(Icons.Filled.DateRange, strings.text("flightd.quick_calendar"), onClick = {
                scope.launch {
                    val ics = if (flight.dateOnly) {
                        FlightCalendarFile.buildDateOnly(facts(includeBooking = false), Clock.System.now())
                    } else FlightCalendarFile.build(facts())
                    val filename = if (flight.dateOnly || flight.flightNumber.isBlank()) "tripventory-flight.ics" else "${flight.flightNumber}.ics"
                    notice = if (ics != null && saveFile(filename, "text/calendar", ics)) strings.text(UiTextAviation.FLIGHTD_CALENDAR_SAVED)
                    else strings.text(UiTextAviation.FLIGHTD_CALENDAR_UNAVAILABLE)
                }
            }, modifier = Modifier.weight(1f).testTag("flight-detail-calendar"))
        }
    }
    routeCopyResult?.let { copied ->
        Text(
            strings.text(if (copied) UiTextAviation.FLIGHTD_ROUTE_COPIED else UiTextAviation.FLIGHTD_ROUTE_COPY_FAILED),
            color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("flight-detail-copy-route-result").semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!flight.dateOnly && flight.status !in setOf("CANCELLED", "COMPLETED", "DIVERTED")) {
            FlightAction(Icons.Filled.Close, { onCancel(flight) }, Modifier.testTag("flight-detail-cancel"), danger = true) {
                Text(strings.text(UiText.MARK_CANCELLED))
            }
        }
        FlightAction(Icons.Filled.Delete, { confirmRemove = true }, Modifier.testTag("flight-detail-remove"), danger = true) {
            Text(strings.text(UiTextAviation.FLIGHTD_REMOVE))
        }
    }
    if (!demoRestricted) shareText?.let { text ->
        androidx.compose.foundation.text.selection.DisableSelection { AlertDialog(
            onDismissRequest = { shareText = null },
            title = { Text(strings.text(UiTextAviation.FLIGHTD_SHARE_TITLE)) },
            text = { SelectionContainer { Text(text, modifier = Modifier.testTag("flight-detail-share-text")) } },
            confirmButton = {
                TextButton(onClick = { scope.launch { if (copyText(text)) notice = strings.text(UiTextAviation.FLIGHTD_COPIED) }; shareText = null }, modifier = Modifier.testTag("flight-detail-share-copy")) {
                    Text(strings.text(UiTextAviation.FLIGHTD_SHARE))
                }
            },
            dismissButton = { TextButton(onClick = { shareText = null }) { Text(strings.text(UiTextAviation.FLIGHTD_CLOSE)) } }
        ) }
    }
    if (confirmRemove) {
        androidx.compose.foundation.text.selection.DisableSelection { AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(strings.text(UiTextAviation.FLIGHTD_REMOVE_TITLE)) },
            text = { Text(strings.text(UiTextAviation.FLIGHTD_REMOVE_BODY)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    scope.launch { runCatching { api.removeFlight(flight.id) }.onSuccess { onRemoved() }.onFailure { notice = strings.text(UiText.GENERIC_ERROR) } }
                }, modifier = Modifier.testTag("flight-detail-remove-confirm")) { Text(strings.text(UiTextAviation.FLIGHTD_REMOVE_CONFIRM)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(strings.text(UiTextAviation.FLIGHTD_KEEP)) } }
        ) }
    }
}

/** Quiet, theme-owned surface shared by the supporting sections on the flight page. */
@Composable
internal fun FlightDetailPanel(
    modifier: Modifier = Modifier,
    title: String? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    weatherHeading: Boolean = false,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            title?.let {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (weatherHeading) WeatherIllustration(UiTextAviation.WEATHER_CLOUDY, null, iconSize = 20.dp)
                    icon?.let { glyph ->
                        Icon(glyph, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    }
                    Text(it, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    headerAction?.invoke()
                }
            }
            content()
        }
    }
}

@Composable
private fun FlightDetailValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}
