package io.tripventory.compose

import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportBoardFlightDto
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.AirportProfileDto
import io.tripventory.shared.domain.SavedFlightFilter
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

@Composable
internal fun AirportExplorerPanel(
    api: AirportDirectoryApi,
    selected: AirportDirectoryItemDto?,
    onSelectionChanged: (AirportDirectoryItemDto?) -> Unit,
    lostToTime: LostToTimeShelfState?,
    accountNamespace: String = "local",
    /** On-device airport copy and history; when given, the profile shows rarity, traits and the user's own counts. */
    collector: AirportCollectorSources? = null,
    /** Opens a recorded flight from the Lost to Time shelf; the shelf rows are plain text when absent. */
    onOpenFlight: ((String) -> Unit)? = null,
    onOpenFlights: ((SavedFlightFilter) -> Unit)? = null,
    travelDataApi: TravelDataApi? = null,
) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    var query by remember(accountNamespace) { mutableStateOf("") }
    var results by remember(accountNamespace) { mutableStateOf(emptyList<AirportDirectoryItemDto>()) }
    var resolvedDirectoryQuery by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var profile by remember(accountNamespace, selected) { mutableStateOf<AirportProfileDto?>(null) }
    val language = strings.language.code
    var knowledge by remember(accountNamespace, selected?.geoEntityId, language) { mutableStateOf<AirportKnowledgeDto?>(null) }
    var selectedBoardTab by remember(accountNamespace) { mutableStateOf("DEPARTURES") }
    var loading by remember(accountNamespace) { mutableStateOf(false) }
    var message by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var messageIsError by remember(accountNamespace) { mutableStateOf(false) }
    val airportSearchFocus = remember(accountNamespace) { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val latestSelected by rememberUpdatedState(selected)

    fun setDirectoryQuery(value: String) {
        query = value
        onSelectionChanged(null)
        profile = null
        knowledge = null
        results = emptyList()
        resolvedDirectoryQuery = null
        message = null
        messageIsError = false
    }

    val disconnected by OfflineMode.disconnected.collectAsState()
    val catalogue = collector?.catalogue
    val revision = catalogue?.revision?.collectAsState()?.value
    LaunchedEffect(query, selected, api, accountNamespace, disconnected, catalogue, revision) {
        val term = query.trim()
        resolvedDirectoryQuery = null
        if (selected != null || term.length < 2) {
            results = emptyList()
        } else {
            delay(250)
            val search = cancellableRunCatching {
                searchAirportDirectory(disconnected, { api.searchDirectory(term) }) {
                    catalogue?.takeIf { it.isAvailable() }?.search(term, limit = 15)
                }
            }
            if (latestSelected == null && query.trim() == term) {
                search.onSuccess { matches ->
                    results = matches.orEmpty()
                    resolvedDirectoryQuery = if (matches == null) null else term
                    message = if (matches == null) strings.text(UiTextAviation.MF_NO_CATALOGUE) else null
                    messageIsError = false
                }.onFailure { error ->
                    results = emptyList()
                    val status = (error as? ApiCallException)?.statusCode
                    message = strings.text(if (status == 401) UiText.AUTH_SESSION_EXPIRED else UiTextAviation.AIRPORT_LOAD_FAILED)
                    messageIsError = !isRetryableForOfflineRead(error)
                }
            }
        }
    }

    val readCache = collector?.readCache
    val denials = readCache?.privateReadDenials?.collectAsState()?.value.orEmpty()
    val entityScope = selected?.geoEntityId?.let(::entityReadScope)
    val profileScope = selected?.geoEntityId?.let(::airportProfileReadScope)
    val privateDenied = (entityScope != null && entityScope in denials) ||
        (profileScope != null && profileScope in denials) || privateAirportHistoryKeys.any { it in denials }
    val collectorView = rememberAirportPassport(selected?.geoEntityId?.takeUnless { privateDenied }, collector).data
    var crownJewelReason by remember(selected?.geoEntityId, selected?.iataCode, selected?.lifecycleStatus, strings.language.code, catalogue, revision) {
        mutableStateOf<String?>(null)
    }
    LaunchedEffect(selected?.geoEntityId, selected?.iataCode, selected?.lifecycleStatus, strings.language.code, catalogue, revision) {
        val selectedAirport = selected ?: return@LaunchedEffect
        val iata = selectedAirport.iataCode ?: return@LaunchedEffect
        if (selectedAirport.lifecycleStatus != "ACTIVE") return@LaunchedEffect
        val currentCatalogue = catalogue ?: return@LaunchedEffect
        val airports = currentCatalogue.all()
        val editionIatas = loadAirportCrownJewels().mapTo(mutableSetOf()) { it.iata }
        val member = io.tripventory.shared.offline.airports.AirportWorldSets.resolveCrownJewels(airports, editionIatas)
            .member(iata, selectedAirport.geoEntityId) ?: return@LaunchedEffect
        val reason = loadAirportCrownJewelReason(member.iataCode, strings.language.code)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (currentCatalogue.revision.value == revision) crownJewelReason = reason
    }
    val identifier = selected?.lookupIdentifier
    var useLocal by remember(accountNamespace, selected) { mutableStateOf(false) }
    LaunchedEffect(identifier, selected?.geoEntityId, api, accountNamespace, disconnected, readCache) {
        useLocal = selected != null && (disconnected || identifier == null)
        message = null
        messageIsError = false
        if (identifier == null || disconnected || profileScope == null) {
            profile = null
            knowledge = null
            loading = false
            return@LaunchedEffect
        }
        profile = null
        knowledge = null
        loading = true
        val attempt = readCache?.beginPrivateRead(profileScope)
        val response = cancellableRunCatching { api.airportProfile(identifier) }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (latestSelected?.geoEntityId != selected?.geoEntityId || latestSelected?.lookupIdentifier != identifier ||
            (attempt != null && readCache?.currentPrivateRead(profileScope, attempt) != true)) return@LaunchedEffect
        val loaded = response.getOrNull()
        if (loaded != null && loaded.airport.geoEntityId == selected?.geoEntityId) {
            if (attempt != null && readCache?.resolvePrivateRead(profileScope, attempt, true, privateAirportHistoryKeys) != true) return@LaunchedEffect
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            profile = loaded
            useLocal = false
        } else {
            val error = response.exceptionOrNull()
            val denied = isAuthoritativeDenial(error)
            val status = (error as? ApiCallException)?.statusCode
            profile = null
            knowledge = null
            useLocal = error?.let(::isRetryableForOfflineRead) == true
            if (!useLocal) {
                if (denied && attempt != null) readCache?.resolvePrivateRead(profileScope, attempt, false, privateAirportHistoryKeys)
                message = strings.text(if (status == 401) UiText.AUTH_SESSION_EXPIRED else UiTextAviation.AIRPORT_LOAD_FAILED)
                messageIsError = true
            }
        }
        loading = false
    }

    val knowledgeAirport = airportKnowledgeIata(selected, profile?.airport)
    val profileAirportId = profile?.airport?.geoEntityId
    LaunchedEffect(knowledgeAirport, profileAirportId, language, travelDataApi, accountNamespace, selected?.geoEntityId, disconnected) {
        knowledge = null
        if (!disconnected && knowledgeAirport != null && profileAirportId != null && travelDataApi != null) {
            val result = cancellableRunCatching { travelDataApi.airportKnowledge(knowledgeAirport, language) }
            if (latestSelected?.geoEntityId == profileAirportId) {
                knowledge = result.getOrNull()?.takeIf { it.airportId == null || it.airportId == profileAirportId }
            }
        }
    }

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = if (selected == null) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.background),
        modifier = Modifier.fillMaxWidth().testTag("airport-explorer")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(if (selected == null) 16.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selected == null) {
                Text(strings.text(UiTextAviation.AIRPORT_INTELLIGENCE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = query,
                    onValueChange = ::setDirectoryQuery,
                    modifier = Modifier.fillMaxWidth().focusRequester(airportSearchFocus).testTag("airport-search"),
                    shape = MaterialTheme.shapes.medium,
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus(force = true)
                                    setDirectoryQuery("")
                                    airportSearchFocus.requestFocus()
                                },
                                modifier = Modifier.testTag("airport-search-clear"),
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = strings.text("airport.search_clear"))
                            }
                        }
                    } else null,
                    label = { Text(strings.text(UiTextAviation.AIRPORT_QUERY)) },
                    placeholder = { Text("KRK · EPKK · Kraków · Heathrow") },
                    singleLine = true
                )
            }
            results.forEachIndexed { index, airport ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    onClick = {
                        focusManager.clearFocus(force = true)
                        selectedBoardTab = "DEPARTURES"
                        onSelectionChanged(airport)
                        query = airport.iataCode ?: airport.icaoCode ?: airport.sourceIdent ?: airport.name
                        results = emptyList()
                    },
                    modifier = Modifier.fillMaxWidth().testTag("airport-result-${airport.lookupIdentifier ?: airport.geoEntityId}")
                ) {
                    AirportDirectoryResult(airport)
                }
            }

            if (selected == null && resolvedDirectoryQuery == query.trim() && results.isEmpty()) {
                Text(
                    strings.text(UiTextAviation.AIRPORT_SEARCH_EMPTY),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("airport-search-empty")
                )
            }

            message?.let {
                Text(
                    it,
                    color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            if (selected == null && !disconnected && query.isBlank() && lostToTime != null) LostToTimeShelf(lostToTime, onOpenFlight)

            if (selected != null) {
                TextButton(onClick = { focusManager.clearFocus(force = true); setDirectoryQuery("") }, modifier = Modifier.testTag("airport-search-clear")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(18.dp))
                    Text(strings.text(UiTextAviation.AIRPORT_BACK), Modifier.padding(start = 8.dp))
                }
            }

            if (loading) {
                Text(strings.text(UiTextAviation.AIRPORT_LOADING), color = MaterialTheme.colorScheme.primary)
            }

            (profile?.takeUnless { profileScope != null && profileScope in denials } ?: selected?.takeIf { useLocal }?.localProfile(collectorView?.airport))?.let { current ->
                AirportProfileContent(
                    profile = current,
                    connections = {
                        if (!privateDenied) AirportConnectionsSection(api, collector, current.airport.geoEntityId, current.airport.iataCode, accountNamespace)
                    },
                    selectedBoardTab = selectedBoardTab,
                    onBoardTabChanged = { selectedBoardTab = it },
                    onOpenUrl = { url -> try { uriHandler.openUri(url) } catch (_: Throwable) {} },
                    onOpenFlights = onOpenFlights.takeUnless { privateDenied },
                    collectorView = collectorView?.takeIf { it.airport.geoEntityId == current.airport.geoEntityId },
                    crownJewelReason = crownJewelReason.takeIf {
                        catalogue?.revision?.value == revision && selected?.geoEntityId == current.airport.geoEntityId &&
                            selected?.iataCode == current.airport.iataCode && selected?.lifecycleStatus == "ACTIVE" &&
                            current.airport.lifecycleStatus == "ACTIVE"
                    },
                    knowledge = knowledge?.takeIf { knowledgeAirport != null && it.airportId == current.airport.geoEntityId },
                )
                if (current.flightBoard != null && !privateDenied) {
                    AirportConnectionsSection(api, collector, current.airport.geoEntityId, current.airport.iataCode, accountNamespace)
                }
            }
        }
    }
}

/** Never look up current-code knowledge for a historic or mismatched physical airport. */
internal fun airportKnowledgeIata(
    selected: AirportDirectoryItemDto?,
    profile: AirportDirectoryItemDto?,
): String? {
    if (selected == null || profile == null || selected.geoEntityId != profile.geoEntityId ||
        selected.lifecycleStatus != "ACTIVE" || profile.lifecycleStatus != "ACTIVE") return null
    return profile.iataCode?.trim()?.uppercase()?.takeIf { it.matches(Regex("[A-Z0-9]{3}")) }
}

@Composable
private fun AirportDirectoryResult(airport: AirportDirectoryItemDto) {
    val code = airport.iataCode?.takeIf { it.isNotBlank() } ?: airport.icaoCode?.takeIf { it.isNotBlank() }
    val detail = listOfNotNull(airport.cityName, airport.countryName, airport.icaoCode)
        .filter { it.isNotBlank() && it != code }.distinct().joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (code != null) {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
                Text(
                    code, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(airport.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AirportProfileContent(
    connections: @Composable () -> Unit,
    profile: AirportProfileDto,
    selectedBoardTab: String,
    onBoardTabChanged: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    collectorView: AirportPassportData? = null,
    onOpenFlights: ((SavedFlightFilter) -> Unit)? = null,
    knowledge: AirportKnowledgeDto? = null,
    crownJewelReason: String? = null,
) {
    val strings = LocalUiStrings.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    AirportPassport(profile, collectorView, onOpenFlights, connections, boardContent = {
        val board = profile.flightBoard
        if (board != null) {
            var showBoard by remember(profile.airport.geoEntityId) { mutableStateOf(false) }
            AirportDisclosure(strings.text(UiTextAviation.AIRPORT_FLIGHT_BOARD), "airport-board-toggle", showBoard, TripventoryIcons.Flight) {
                showBoard = it
            }
            if (showBoard) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    board.delayIndex?.let { delay ->
                        Text(strings.text(UiTextAviation.AIRPORT_DELAY_INDEX), style = MaterialTheme.typography.titleSmall)
                        val severity = when (delay.level) {
                            "LOW" -> UiTextAviation.AIRPORT_DELAY_LOW
                            "MODERATE" -> UiTextAviation.AIRPORT_DELAY_MODERATE
                            "HIGH" -> UiTextAviation.AIRPORT_DELAY_HIGH
                            else -> null
                        }
                        if (severity != null) {
                            Text(strings.text(severity), color = when (delay.level) {
                                "LOW" -> MaterialTheme.colorScheme.onSurface
                                "MODERATE" -> TripventorySemanticColors.warning
                                else -> MaterialTheme.colorScheme.error
                            }, fontWeight = FontWeight.SemiBold)
                        }
                        if (delay.totalFlights > 0) AirportMeter(delay.disruptedFlights.toFloat() / delay.totalFlights)
                        Text(strings.text(UiTextAviation.AIRPORT_DELAY_SUMMARY, delay.disruptedPercentage, delay.disruptedFlights, delay.totalFlights),
                            style = MaterialTheme.typography.bodyMedium)
                        delay.averageDelayMinutes?.let {
                            Text(strings.text(UiTextAviation.AIRPORT_AVERAGE_DELAY, it), style = MaterialTheme.typography.bodySmall)
                        }
                        delay.methodology.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    AirportBoardSegments(selectedBoardTab) {
                        focus.clearFocus(force = true)
                        onBoardTabChanged(it)
                    }
                    val flights = if (selectedBoardTab == "DEPARTURES") board.departures else board.arrivals
                    if (flights.isEmpty()) {
                        Text(strings.text(UiTextAviation.AIRPORT_BOARD_EMPTY), style = MaterialTheme.typography.bodySmall)
                    } else {
                        flights.take(30).forEachIndexed { index, flight ->
                            if (index > 0) HorizontalDivider()
                            AirportBoardFlightRow(flight)
                        }
                    }
                    Text(
                        strings.text(UiTextAviation.AIRPORT_SOURCE_NOTE, board.sourceCode, strings.dateTime(board.refreshedAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }, extraDetails = { AirportPassengerStatisticsCard(profile, onOpenUrl) }, knowledge = knowledge,
        crownJewelReason = crownJewelReason, onOpenUrl = onOpenUrl)
}

@Composable
private fun AirportBoardSegments(current: String, onSelect: (String) -> Unit) {
    val strings = LocalUiStrings.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val inline = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 268f
        val segment: @Composable (Modifier, String, String) -> Unit = { modifier, key, title ->
            val active = key == current
            androidx.compose.foundation.layout.Box(
                modifier.heightIn(min = 48.dp).semantics { selected = active }
                    .clickable(role = androidx.compose.ui.semantics.Role.Tab) { onSelect(key) },
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(50),
                    color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = 8.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
                        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
        val departures = strings.text(UiTextAviation.AIRPORT_DEPARTURES)
        val arrivals = strings.text(UiTextAviation.AIRPORT_ARRIVALS)
        Surface(shape = if (inline) RoundedCornerShape(50) else MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            if (inline) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                    segment(Modifier.weight(1f), "DEPARTURES", departures)
                    segment(Modifier.weight(1f), "ARRIVALS", arrivals)
                }
            } else {
                Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                    segment(Modifier.fillMaxWidth(), "DEPARTURES", departures)
                    segment(Modifier.fillMaxWidth(), "ARRIVALS", arrivals)
                }
            }
        }
    }
}

@Composable
internal fun AirportPassengerStatisticsCard(profile: AirportProfileDto, onOpenUrl: (String) -> Unit) {
    val statistics = profile.passengerStatistics ?: return
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().testTag("airport-passenger-statistics")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(StatIcons.Groups, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Text(strings.passengersLine(statistics.passengers, statistics.year), style = MaterialTheme.typography.titleMedium)
        }
        Column {
            statistics.sourceUrl?.takeIf { it.startsWith("https://") }?.let { source ->
                val attribution = when {
                    source.startsWith("https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/avia_paoa?") ->
                        strings.text(UiTextAviation.AIRPORT_EUROSTAT_ATTRIBUTION)
                    source == "https://doi.org/10.25318/2310025301-eng" ->
                        strings.text(UiTextAviation.AIRPORT_STATCAN_ATTRIBUTION, statistics.year)
                    else -> strings.text(UiTextAviation.AIRPORT_PASSENGER_DATA_SOURCE, statistics.year)
                }
                TextButton(onClick = { onOpenUrl(source) }, modifier = Modifier.testTag("airport-passenger-source")) {
                    Text(attribution, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun AirportBoardFlightRow(flight: AirportBoardFlightDto) {
    val strings = LocalUiStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val scheduled = airportBoardTime(flight.scheduledTimeLocal)
            val estimated = airportBoardTime(flight.estimatedTimeLocal)
            if (estimated != null && scheduled != null && estimated != scheduled) {
                Text(scheduled, textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(estimated, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            } else {
                Text(estimated ?: scheduled ?: strings.text(UiTextAviation.AIRPORT_UNKNOWN), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            }
            Text(flight.flightNumber, fontWeight = FontWeight.SemiBold)
        }
        flight.airlineName?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val airportName = flight.otherAirportName?.trim()?.takeIf { it.isNotEmpty() }
        val airportCode = flight.otherAirportCode?.trim()?.takeIf { it.isNotEmpty() }
        val airportLabel = airportName ?: airportCode
        Text(
            airportLabel ?: strings.text(UiTextAviation.AIRPORT_UNKNOWN),
            style = MaterialTheme.typography.bodyMedium
        )
        val details = buildList {
            airportCode?.takeUnless { it.equals(airportLabel, ignoreCase = true) }?.let(::add)
            flight.status?.let(::add)
            flight.terminal?.let { add("${strings.text(UiTextAviation.AIRPORT_TERMINAL)} $it") }
            flight.gate?.let { add("${strings.text(UiTextAviation.AIRPORT_GATE)} $it") }

        }
        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        flight.delayMinutes?.takeIf { it > 0 }?.let {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(TripventoryIcons.Schedule, null, Modifier.size(16.dp), tint = TripventorySemanticColors.warning)
                Text("$it min", color = TripventorySemanticColors.warning)
            }
        }
    }
}

private fun airportBoardTime(value: String?): String? {
    if (value.isNullOrBlank()) return null
    val time = if ('T' in value) value.substringAfter('T') else value.substringAfter(' ', value)
    return time.take(5)
}

/** Where the explorer finds the user's own airport history: the on-device catalogue, cached flights/visits and the pending queue. */
class AirportCollectorSources internal constructor(
    internal val catalogue: AirportOfflineCatalogue,
    internal val readCache: OfflineReadCache,
    internal val outbox: OfflineOutbox,
    internal val flights: List<SavedFlightOption> = emptyList(),
    internal val historyComplete: Boolean = true
)

@Composable
internal fun rememberAirportCollectorSources(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    flights: List<SavedFlightOption>,
    historyComplete: Boolean
): AirportCollectorSources = remember(catalogue, readCache, outbox, flights, historyComplete) {
    AirportCollectorSources(catalogue, readCache, outbox, flights, historyComplete)
}
