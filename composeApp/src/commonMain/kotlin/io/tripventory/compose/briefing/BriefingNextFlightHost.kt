package io.tripventory.compose.briefing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import io.tripventory.compose.AirportBriefingDetailsBlock
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.AppSessionController
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.FlightHistoryAvailability
import io.tripventory.shared.domain.AppRoute
import io.tripventory.compose.UiStrings
import io.tripventory.compose.airportBriefingForIdentity
import io.tripventory.compose.briefingHasPracticalDetails
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.briefing.FlightContext
import io.tripventory.shared.domain.briefing.NextFlightSelector
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/** No date-only history, stale saved correction or inferred terminal is treated as an upcoming flight. */
internal fun nextSavedBriefingFlight(rows: List<SavedFlightOption>, now: Instant, canRead: (String) -> Boolean): SavedFlightOption? {
    val eligible = rows.groupBy { it.id }.values.mapNotNull { it.singleOrNull() }.filter { row ->
        !row.dateOnly && row.timePrecision == "EXACT_INSTANT" && row.status == "PLANNED" &&
            row.actualDepartureLocal == null && row.actualDepartureOffset == null && row.actualArrivalLocal == null && canRead(row.id)
    }
    val contexts = eligible.mapNotNull { f ->
        val origin = f.originIata?.takeIf { it.matches(Regex("[A-Z0-9]{3}")) } ?: return@mapNotNull null
        val destination = f.destinationIata?.takeIf { it.matches(Regex("[A-Z0-9]{3}")) } ?: return@mapNotNull null
        val scheduled = f.scheduledDepartureInstant?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@mapNotNull null
        FlightContext(f.id, origin, destination, null, null, null, scheduled)
    }
    val selected = NextFlightSelector.selectNext(contexts, now) ?: return null
    return eligible.singleOrNull { it.id == selected.segmentId }
}

/** The route and its lazy item count use the same selected row, including all privacy gates. */
internal fun overviewGuideFlight(
    rows: List<SavedFlightOption>, now: Instant, enabled: Boolean, disconnected: Boolean,
    allowed: Boolean, availability: FlightHistoryAvailability, blocked: Set<String>,
    canRead: (String) -> Boolean,
): SavedFlightOption? {
    if (!enabled || disconnected || !allowed || availability != FlightHistoryAvailability.READY) return null
    return nextSavedBriefingFlight(rows.filterNot { it.id in blocked }, now, canRead)
}

@Composable
internal fun rememberOverviewGuideFlight(
    controller: AppSessionController, rows: List<SavedFlightOption>, accountNamespace: String,
    enabled: Boolean, disconnected: Boolean, allowed: Boolean, availability: FlightHistoryAvailability,
    blocked: Set<String>,
): SavedFlightOption? {
    var now by remember(accountNamespace, controller, enabled) { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(accountNamespace, controller, enabled) {
        if (enabled) while (true) { now = Clock.System.now(); delay(15_000) }
    }
    return overviewGuideFlight(rows, now, enabled, disconnected, allowed, availability, blocked,
        controller::canReadFlightBriefing)
}

@Composable
internal fun OverviewGuideSlot(
    row: SavedFlightOption, controller: AppSessionController, airports: Map<String, AirportSnapshotEntryDto>,
    api: TravelDataApi, strings: UiStrings, accountNamespace: String, navigate: (AppRoute) -> Unit,
) {
    // Revalidate the exact selected row at every callback and before/after any read.
    fun current(id: String): Boolean = id == row.id && !OfflineMode.disconnected.value &&
        controller.flightHistoryAvailability.value == FlightHistoryAvailability.READY &&
        controller.canReadFlightBriefing(id) && controller.state.value.savedFlights.singleOrNull { it.id == id } == row
    if (!current(row.id)) return
    BriefingNextFlightHost(row, airports, strings, api, accountNamespace, ::current,
        { navigate(AppRoute.FlightDetail(it)) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BriefingNextFlightHost(
    row: SavedFlightOption, airports: Map<String, AirportSnapshotEntryDto>, strings: UiStrings,
    api: TravelDataApi, accountNamespace: String, canRead: (String) -> Boolean,
    onOpenFlight: (String) -> Unit,
) {
    val latestRead by rememberUpdatedState(canRead)
    if (!latestRead(row.id)) return
    val departure = Instant.parse(requireNotNull(row.scheduledDepartureInstant))
    val zone = runCatching { TimeZone.of(row.departureZone) }.getOrNull()
    val dateTime = if (zone != null) strings.dateTime(departure.toLocalDateTime(zone).toString())
        else strings.dateTime(departure.toString().removeSuffix("Z")) + " UTC"
    val origin = row.originIata?.let(airports::get)?.takeIf { it.lifecycleStatus == "ACTIVE" && it.iataCode == row.originIata }
    val generation = LocalLoungeLoginGeneration.current
    var showGuide by remember(accountNamespace, row.id, row.rowVersion, origin?.geoEntityId, api, strings.language.code,generation) { mutableStateOf(false) }
    var section by remember(accountNamespace,row.id,row.rowVersion,origin?.geoEntityId,generation) { mutableStateOf(BriefingGuideSection.ALL) }
    var facts by remember(accountNamespace,row.id,row.rowVersion,origin?.geoEntityId,api,strings.language.code,generation) { mutableStateOf<AirportKnowledgeDto?>(null) }
    // One account-bound local catalogue read for the nearest departure; no live provider call.
    LaunchedEffect(accountNamespace,row.id,row.rowVersion,origin?.geoEntityId,api,strings.language.code,generation) {
        if(origin==null||!latestRead(row.id)||OfflineMode.disconnected.value)return@LaunchedEffect
        val bound=api.forLoungeAccount(accountNamespace,generation)?:return@LaunchedEffect
        val result=cancellableRunCatching{bound.airportBriefingKnowledge(origin.iataCode,strings.language.code)}
        currentCoroutineContext().ensureActive()
        if(latestRead(row.id)&&!OfflineMode.disconnected.value) facts=result.getOrNull()?.takeIf{it.airportId==origin.geoEntityId}
    }
    fun openFlight() { if (!OfflineMode.disconnected.value && latestRead(row.id)) onOpenFlight(row.id) }
    fun openGuide(target:BriefingGuideSection) { if(origin!=null&&!OfflineMode.disconnected.value&&latestRead(row.id)){section=target;showGuide=true} }
    NextFlightOverviewCard(
        dateTime, listOfNotNull(row.originIata, row.destinationIata).joinToString(" → ") + row.flightNumber.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
        "${row.originIata} · ${strings.text("briefing.confirm_terminal")}", strings.text("briefing.open_flight"),
        origin?.let{ airportBriefingForIdentity(facts,it.geoEntityId,it.iataCode) }?.takeIf{latestRead(row.id)&&!OfflineMode.disconnected.value&&waterRefillDetails(it, departureOnly = true).isNotEmpty()}?.let{strings.text("briefing.quick.water")},null,
        row.originIata.orEmpty(), ::openFlight, ::openFlight, {openGuide(BriefingGuideSection.WATER)}, {},
        if (origin != null) ({ openGuide(BriefingGuideSection.ALL) }) else null,
        quickFacts=origin?.let{ if(latestRead(row.id)&&!OfflineMode.disconnected.value) briefingQuickFacts(facts,it.geoEntityId,it.iataCode,row,strings) else null },
        onOpenQuickFact=::openGuide,
    )
    if (showGuide && origin != null && latestRead(row.id)) {
        AirportGuideDialog(row, origin, api, strings, accountNamespace, { latestRead(row.id) },
            { showGuide = false }, "overview-airport-guide",section,facts)
    }
}

/** Same guide and exact identity/owner checks as Overview; no new flight-provider call. */
@Composable
internal fun FlightDetailGuideEntry(
    row: SavedFlightOption, airports: Map<String, AirportSnapshotEntryDto>, api: TravelDataApi,
    strings: UiStrings, accountNamespace: String, canRead: () -> Boolean,
) {
    val disconnected by OfflineMode.disconnected.collectAsState()
    if (disconnected) return
    var now by remember { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(Unit) { while (true) { now = Clock.System.now(); delay(15_000) } }
    val latestRead by rememberUpdatedState(canRead)
    fun current() = latestRead() && !OfflineMode.disconnected.value
    val origin = row.originIata?.let(airports::get)
        ?.takeIf { it.lifecycleStatus == "ACTIVE" && it.iataCode == row.originIata }
    if (current() && (baggageDepartureDate(row) != null || row.rowVersion>0)) {
        BaggageReportEntrySlot(api,accountNamespace,row,origin?.geoEntityId,origin?.iataCode,::current)
        if (baggageDepartureDate(row) != null) return
    }
    if (origin == null || nextSavedBriefingFlight(listOf(row), now) { current() } == null) return
    var showGuide by remember(accountNamespace, row.id, row.rowVersion, origin.geoEntityId, api, strings.language.code) { mutableStateOf(false) }
    OutlinedButton(
        modifier = Modifier.fillMaxWidth().testTag("flight-detail-airport-guide-open"),
        onClick = { if (current()) showGuide = true },
    ) {
        Text(strings.text("briefing.airport_title", origin.iataCode))
    }
    if (showGuide && current()) {
        AirportGuideDialog(row, origin, api, strings, accountNamespace, { current() },
            { showGuide = false }, "flight-detail-airport-guide")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AirportGuideDialog(
    row: SavedFlightOption, origin: AirportSnapshotEntryDto, api: TravelDataApi,
    strings: UiStrings, accountNamespace: String, canRead: () -> Boolean,
    onDismiss: () -> Unit, tag: String,
    initialSection:BriefingGuideSection=BriefingGuideSection.ALL,
    initialKnowledge:AirportKnowledgeDto?=null,
) {
    val disconnected by OfflineMode.disconnected.collectAsState()
    if (disconnected) return
    val latestRead by rememberUpdatedState(canRead)
    val uriHandler = LocalUriHandler.current
    var linkFailed by remember(accountNamespace, row.id, row.rowVersion, api, strings.language.code) { mutableStateOf(false) }
    fun current() = latestRead() && !OfflineMode.disconnected.value
    var section by remember(accountNamespace,row.id,row.rowVersion,origin.geoEntityId,initialSection){mutableStateOf(initialSection)}
    var knowledge by remember(accountNamespace, row.id, row.rowVersion, origin.geoEntityId, api, strings.language.code) { mutableStateOf(initialKnowledge?.takeIf{it.airportId==origin.geoEntityId}) }
    var loading by remember(accountNamespace, row.id, row.rowVersion, origin.geoEntityId, api, strings.language.code) { mutableStateOf(knowledge==null) }
    var failed by remember(accountNamespace, row.id, row.rowVersion, origin.geoEntityId, api, strings.language.code) { mutableStateOf(false) }
    LaunchedEffect(accountNamespace, row.id, row.rowVersion, origin.geoEntityId, api, strings.language.code) {
        if (!current() || knowledge!=null) return@LaunchedEffect
        val result = cancellableRunCatching { api.airportBriefingKnowledge(origin.iataCode, strings.language.code) }
        currentCoroutineContext().ensureActive()
        if (current()) {
            knowledge = result.getOrNull()?.takeIf { it.airportId == origin.geoEntityId }
            failed = result.isFailure
        }
        loading = false
    }
    if (!current()) return
    val guide = airportBriefingForIdentity(knowledge, origin.geoEntityId, origin.iataCode)
    val community = airportCommunityForIdentity(knowledge, origin.geoEntityId, origin.iataCode)
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag(tag)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text("briefing.confirm_terminal"))
            if(section!=BriefingGuideSection.ALL) androidx.compose.material3.TextButton(onClick={section=BriefingGuideSection.ALL},modifier=Modifier.testTag("briefing-guide-all")) {
                Text(strings.text("briefing.see_all_airport",origin.iataCode))
            }
            when {
                loading -> CircularProgressIndicator()
                failed -> Text(strings.text("briefing.guide_failed"))
                guide?.let(::briefingHasPracticalDetails) == true || community.hasContent -> {
                    if(section!=BriefingGuideSection.BAGGAGE) AirportBriefingDetailsBlock(guide, onOpenUrl = { url ->
                        if (current()) linkFailed = runCatching { uriHandler.openUri(url) }.isFailure
                    }, loungeAction = { lounge ->
                        LoungeVisitEntrySlot(api, accountNamespace, row, origin.geoEntityId, origin.iataCode, lounge, ::current)
                    }, wifiAction = { network ->
                        WifiReportEntrySlot(api,accountNamespace,origin.geoEntityId,origin.iataCode,network,::current)
                    },section=section,flightGuide=true)
                    val operator=row.operatingCarrierCode?.uppercase()
                    val selectedCommunity=when(section){
                        BriefingGuideSection.ALL->community.copy(baggage=community.baggage.filter{it.operatingAirline==operator})
                        BriefingGuideSection.BAGGAGE->community.copy(baggage=community.baggage.filter{it.operatingAirline==operator},wifi=emptyList())
                        BriefingGuideSection.WIFI->community.copy(baggage=emptyList())
                        else->AirportCommunityProjection(emptyList(),emptyList())
                    }
                    if(section==BriefingGuideSection.BAGGAGE&&!selectedCommunity.hasContent)Text(strings.text("briefing.quick.baggage_unknown"),style=androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                    AirportCommunitySummary(selectedCommunity)
                }
                else -> Text(strings.text("briefing.guide_unavailable"))
            }
            if (linkFailed) Text(strings.text("briefing.source_open_failed"))
        }
    }
}
