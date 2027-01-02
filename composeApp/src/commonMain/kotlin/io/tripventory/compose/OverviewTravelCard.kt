package io.tripventory.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.countries.CountryCategorySelection
import io.tripventory.compose.countries.compareCategorySelections
import io.tripventory.compose.map.CountryMapPicker
import io.tripventory.compose.map.collectedLandmarkPins
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.timeline.LogbookApi
import io.tripventory.shared.telemetry.FunnelTelemetryController
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.offline.airports.AirportSetProgress
import io.tripventory.shared.offline.airports.AirportWorldSets
import io.tripventory.shared.offline.airports.RarestVisitedAirports
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OverviewReadGrant
import io.tripventory.shared.offline.PrivateReadRevocations
import io.tripventory.shared.offline.OverviewReadIdentity
import io.tripventory.shared.offline.grantOverviewStats
import io.tripventory.shared.offline.persistOwnedOverview
import io.tripventory.compose.story.LocalStoryScope
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import kotlin.time.Clock
import kotlinx.serialization.json.Json
import kotlinx.serialization.builtins.ListSerializer
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal data class OverviewAirportProjection(
    val rarest: AirportSnapshotEntryDto?,
    val sets: List<AirportSetProgress>,
    val historyIncomplete: Boolean,
    val crownPartialCatalogue: AirportSetProgress? = null,
    val recordVisited: Set<String> = emptySet(),
)

internal fun buildOverviewAirportProjection(
    airports: List<AirportSnapshotEntryDto>,
    visitedIds: Set<String>,
    historyKnown: Boolean = true,
    crownJewelIatas: Set<String> = emptySet(),
    recordsAuthorized: Boolean = historyKnown,
): OverviewAirportProjection {
    // A catalogue that has not loaded is not a verified partial edition.
    // Defer to the caller's loading or unavailable state until actual rows exist.
    if (airports.isEmpty()) return OverviewAirportProjection(null, emptyList(), false)
    val allSets = AirportWorldSets.progress(airports, visitedIds, crownJewelIatas, crownHistoryKnown = historyKnown)
    return OverviewAirportProjection(
        if (historyKnown && recordsAuthorized) RarestVisitedAirports.top(airports, visitedIds, limit = 1).firstOrNull() else null,
        allSets.filter { it.done > 0 },
        allSets.any { it.total > 0 } && !historyKnown,
        allSets.firstOrNull { it.set == io.tripventory.shared.offline.airports.AirportWorldSet.CROWN_JEWELS &&
            it.crownCoverage?.unavailable?.isNotEmpty() == true },
        visitedIds.takeIf { historyKnown && recordsAuthorized }.orEmpty(),
    )
}

/** Local record/route projections must refresh even if authorized rows did not change.
 * A legacy-only briefing denial can clear without a paired revocation generation change. */
internal fun recordFlightRefreshKey(refreshKey: Any?, historyKnown: Boolean, pairAllowed: Boolean): List<Any?> =
    listOf(refreshKey, historyKnown, pairAllowed)

/**
 * The Overview's one travel card: the world-explored banner, the figures as tiles (all time or one year), the months chart, the
 * flag collection (rarest first) and one interactive map with the flights of the chosen period. Selecting a country on the map
 * shows what it is and how to record a visit properly (flights and trips); marking by hand stays a small secondary action when
 * the profile allows it. Everything is cached, so the card also works offline.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverviewTravelCard(
    api: TravelDataApi,
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    accountNamespace: String,
    sightsState: OverviewSightsState,
    year: Int?,
    onYearSelected: (Int?) -> Unit,
    historyFlights: List<io.tripventory.shared.domain.SavedFlightOption>,
    flightHistoryKnown: Boolean,
    flightPairAllowed: Boolean,
    onOpenAtlasFlight: (String) -> Unit,
    onMappa: (PrivateHistoryProjection<OverviewStatsDto>?) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFlights: () -> Unit,
    onOpenTrips: () -> Unit,
    refreshKey: Any? = null,
    lifetimeStatsRefreshKey: Any? = refreshKey,
    airportCatalogueRefreshPending: Boolean = false,
    /** Bumped whenever the user changes the country definition in the settings, so the map, figures and lists follow at once. */
    countryPrefsVersion: Int = 0,
    /** Called after a quick change of the country definition made from a country card, so other screens refresh too. */
    onCountryPreferencesChanged: () -> Unit = {},
    /** Source of the Era scrubber's years (the Life Logbook's dated eras); null falls back to the years the figures report. */
    logbook: LogbookApi? = null,
    /** Account-scoped preferences shared with the last Overview item. */
    sectionPrefs: OverviewSectionPrefs,
    onToggleSection: (OverviewSection) -> Unit,
    onVisitsChanged: () -> Unit = {},
    funnelTelemetry: FunnelTelemetryController? = null,
    /** Offline place catalogue behind the pending-edit Footprint/TP hint (TV-295); null hides the hint. */
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
    /** Opens the screen that owns a Margin Note fact (TV-396). */
    onOpenMarginNoteRoute: (io.tripventory.shared.domain.AppRoute) -> Unit = {},
    aircraftTypeApi: AircraftTypeApi?,
    roadTripApi: RoadTripApi,
    timelineReader: UnvisitedTimelineReader? = null,
    onOpenRecord: (io.tripventory.shared.domain.AppRoute.EntityCard) -> Unit,
    /** The lifetime figures behind the headline, the sheet's year list and the All time view. */
    lifetime: io.tripventory.shared.api.TravelAnalyticsDto? = null,
    /** An account with no travel gets one invitation and the map, with no period row or figures (D11). */
    emptyAccount: Boolean = false,
    onCapture: () -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val login = LocalStoryScope.current
    val recordApi = remember(login, api) { if (login == null) api else login.reviewApi(api) }
    val scope = rememberCoroutineScope()
    val owner = login
    val receiptScope = LocalOverviewReceiptScope.current ?: scope
    val overviewApi = recordApi
    fun ownerCurrent() = owner?.current() != false
    fun stampCurrent(stamp: io.tripventory.shared.offline.PrivateReadRevocations, periodKey: String? = null): Boolean =
        ownerCurrent() && stamp.currentFor(readCache.privateReadRevocations.value, "overview-stats") &&
            !readCache.privateReadDenied("overview-stats") && (periodKey == null ||
            stamp.currentFor(readCache.privateReadRevocations.value, periodKey) && !readCache.privateReadDenied(periodKey))
    val landmarkPins = remember(sightsState.sights) { collectedLandmarkPins(sightsState.sights.orEmpty()) }
    var yearsStamp by remember(accountNamespace, readCache, owner) { mutableStateOf(readCache.privateReadRevocations.value) }
    var yearsSource by remember(accountNamespace, readCache, owner) { mutableStateOf<String?>(null) }
    var erasStamp by remember(accountNamespace, readCache, owner) { mutableStateOf(readCache.privateReadRevocations.value) }
    var years by remember(accountNamespace, readCache, owner) { mutableStateOf<List<Int>>(emptyList()) }
    var eraYears by remember(accountNamespace, readCache, owner) { mutableStateOf<List<Int>>(emptyList()) }
    // A month or custom range lives with this screen; a year stays with the app session as before.
    var savedCustom by rememberSaveable(accountNamespace) { mutableStateOf("") }
    val custom = OverviewPeriod.decodeCustom(savedCustom)
    val days = custom?.days()
    val from = days?.start?.toString()
    val to = days?.endInclusive?.toString()
    val selectedPeriod = custom ?: year?.let { OverviewPeriod.Year(it) } ?: OverviewPeriod.AllTime
    // Era scrubber position: cumulative "up to the end of this year", only in the all-time view; null is all time itself.
    var through by remember(accountNamespace, year, savedCustom) { mutableStateOf<Int?>(null) }
    var requestedThrough by remember(accountNamespace, year, savedCustom) { mutableStateOf<Int?>(null) }
    // Figures of another period are never shown for the chosen one: the state restarts from this period's cache on a period change.
    val overviewScope = "overview-stats"
    val countryScope = OfflineReadCache.KEY_COUNTRIES_PROGRESS
    val denials by readCache.privateReadDenials.collectAsState()
    val revocations by readCache.privateReadRevocations.collectAsState()
    val disconnected by OfflineMode.disconnected.collectAsState()
    val airportHistoryFrame = privateHistoryFrame(readCache, privateAirportHistoryKeys)
    val airportRecordFrame = privateHistoryFrame(readCache, recordAirportScopes)
    // Hydrating an empty lane or clearing a legacy-only denial may leave savedFlights unchanged.
    val flightProjectionRefreshKey = recordFlightRefreshKey(refreshKey, flightHistoryKnown, flightPairAllowed)
    val privateHistoryDenied = airportHistoryFrame.denied
    var statsStamp by remember(accountNamespace, readCache, year, savedCustom, owner) { mutableStateOf(readCache.privateReadRevocations.value) }
    var stats by remember(accountNamespace, readCache, year, savedCustom, owner) {
        mutableStateOf<OverviewStatsDto?>(readCache.load(statsKey(year, through, custom), OverviewStatsDto.serializer())
            .takeIf { stampCurrent(statsStamp, statsKey(year, through, custom)) && it != null && it.year == year && it.through == through && it.from == from && it.to == to })
    }
    var atlasHeroVisible by remember(accountNamespace, year, savedCustom, through) { mutableStateOf(false) }
    var progress by remember(readCache, login) { mutableStateOf(readCache.load(countryScope, CountryProgressDto.serializer())
        .takeUnless { readCache.privateReadDenied(countryScope) }) }
    var progressRevision by remember(readCache, login) { mutableStateOf(readCache.privateReadRevocations.value) }
    fun countryReadCurrent(stamp: PrivateReadRevocations): Boolean = countryRecordActionCurrent(readCache, stamp, ::ownerCurrent)
    fun countryActionApi(stamp: PrivateReadRevocations): TravelDataApi? =
        if (login == null) api.takeIf { countryReadCurrent(stamp) }
        else login.recordActionApi(api) { countryReadCurrent(stamp) }
    // Bind visible values and callbacks to the same rendered immutable authority.
    val renderedProgressRevision = progressRevision
    val visibleProgress = progress.takeIf { countryScope !in denials &&
        renderedProgressRevision.currentFor(revocations, countryScope) && countryReadCurrent(renderedProgressRevision) }

    var reload by remember { mutableIntStateOf(0) }
    val isLifetimeStats = year == null && requestedThrough == null && custom == null
    val statsRefreshKey = if (isLifetimeStats) lifetimeStatsRefreshKey else refreshKey
    var freshAtlasStats by remember(overviewApi, accountNamespace, readCache, owner, year, savedCustom, requestedThrough, statsRefreshKey, reload, countryPrefsVersion) { mutableStateOf(false) }
    var mappaProjection by remember(overviewApi, accountNamespace, readCache, owner, year, savedCustom, requestedThrough, statsRefreshKey, reload, countryPrefsVersion) {
        mutableStateOf<PrivateHistoryProjection<OverviewStatsDto>?>(null)
    }
    var atlasReadSettled by remember(overviewApi, accountNamespace, readCache, owner, year, savedCustom, requestedThrough, statsRefreshKey, reload, countryPrefsVersion) { mutableStateOf(false) }
    var selectedId by remember(accountNamespace, year, savedCustom, login) { mutableStateOf<String?>(null) }
    var selectionRevision by remember(login) { mutableIntStateOf(0) }
    var marking by remember(login, renderedProgressRevision) { mutableStateOf(false) }
    var showUnvisited by remember(login) { mutableStateOf(false) }
    val catalogueRevision by catalogue.revision.collectAsState()
    var airportProjection by remember(catalogue, accountNamespace, readCache, outbox, login, catalogueRevision) {
        mutableStateOf<PrivateHistoryProjection<OverviewAirportProjection>?>(null)
    }
    var recordAirportEntries by remember(catalogue, catalogueRevision, accountNamespace, login) { mutableStateOf(emptyList<AirportSnapshotEntryDto>()) }
    var airportCatalogueAvailable by remember(catalogue, accountNamespace, catalogueRevision, login) { mutableStateOf(false) }
    val timelineAdmissionRevision = timelineReader?.admittedRevision?.collectAsState()?.value ?: 0L
    LaunchedEffect(catalogue, accountNamespace, catalogueRevision, readCache, outbox, flightProjectionRefreshKey,
        airportHistoryFrame.key, privateHistoryDenied, airportRecordFrame.key, airportRecordFrame.denied,
        timelineReader, timelineAdmissionRevision, login) {
        if (!ownerCurrent()) return@LaunchedEffect
        val stamp = readCache.privateReadRevocations.value
        val requestedRevision = catalogueRevision
        val recordsAuthorizedAtRead = !briefingHistoryWasDenied(readCache)
        val airports = catalogue.all()
        val crownJewelIatas = loadAirportCrownJewels().mapTo(mutableSetOf()) { it.iata }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (catalogue.revision.value != requestedRevision) return@LaunchedEffect
        if (!ownerCurrent()) return@LaunchedEffect
        recordAirportEntries = airports
        airportCatalogueAvailable = airports.isNotEmpty()
        if (privateHistoryDenied || privateAirportHistoryKeys.any(readCache::privateReadDenied)) {
            airportProjection = null
            return@LaunchedEffect
        }
        val visitedIds = loadVisitedAirportIds(airports, readCache, outbox)
        // Missing history is not empty history; keep positive matches but mark this exact projection partial.
        val timedKnown = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())) != null
        val historicalKnown = readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())) != null
        val visitsKnown = readCache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer())) != null
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        // Do not retain lifetime winners computed while the pair was denied:
        // a grant clears its marker but does not increment the revocation epoch.
        val recordsCurrent = recordsAuthorizedAtRead && !briefingHistoryWasDenied(readCache) &&
            recordAirportScopes.all { stamp.currentFor(readCache.privateReadRevocations.value, it) }
        val next = PrivateHistoryProjection(readCache, stamp,
            buildOverviewAirportProjection(airports, visitedIds, timedKnown && historicalKnown && visitsKnown,
                crownJewelIatas = crownJewelIatas, recordsAuthorized = recordsCurrent))
        if (ownerCurrent() && catalogue.revision.value == requestedRevision && next.visible(readCache, privateAirportHistoryKeys) != null) airportProjection = next
    }
    val visibleAirportProjection = airportProjection?.takeIf { ownerCurrent() && catalogue.revision.value == catalogueRevision }?.visible(readCache, privateAirportHistoryKeys)
    // The existing positive-airport shelf remains based on its independent
    // authorized sources. Lifetime records additionally require the flight pair.
    val airportRecordProjection = airportProjection?.takeUnless { !ownerCurrent() || catalogue.revision.value != catalogueRevision || briefingHistoryWasDenied(readCache) }
        ?.takeIf { !airportRecordFrame.denied && it.visible(readCache, recordAirportScopes) != null }
    val rarestAirport = airportRecordProjection?.value?.rarest
    val airportSets = visibleAirportProjection?.sets.orEmpty()
    val airportSetsProjectionReady = visibleAirportProjection != null
    // Rarity tiers switched on in the flag legend; they narrow the flags, the map and its flight lines together.
    var activeTiers by remember(accountNamespace) { mutableStateOf(emptySet<CountryRarity>()) }

    // The settings save the new definition into the cache first, so the map and the unvisited list switch immediately; the
    // fetches below then bring the server's figures (counted countries, percentage, flags) up to date.
    LaunchedEffect(countryPrefsVersion) {
        if (countryPrefsVersion > 0 && countryReadCurrent(progressRevision))
            readCache.load(countryScope, CountryProgressDto.serializer())?.let { progress = it }
    }
    LaunchedEffect(overviewApi, accountNamespace, readCache, year, savedCustom, requestedThrough, statsRefreshKey, reload, countryPrefsVersion, disconnected, owner) {
        val target = requestedThrough
        val identity = OverviewReadIdentity.Stats((target?.let { OverviewPeriod.Through(it) } ?: selectedPeriod).analyticsPeriod())
        val periodKey = identity.key
        val cachedStamp = readCache.privateReadRevocations.value
        val cached = readCache.load(periodKey, OverviewStatsDto.serializer()).takeIf {
            it != null && identity.matches(it) && stampCurrent(cachedStamp, periodKey)
        }
        if (cached != null && target != through) {
            stats = cached
            statsStamp = cachedStamp
            through = target
        }
        freshAtlasStats = false
        mappaProjection = null
        if (disconnected) {
            through = target
            if (cached != null) { stats = cached; statsStamp = cachedStamp }
            else stats = stats?.takeIf { identity.matches(it) && stampCurrent(statsStamp, periodKey) }
            atlasReadSettled = true
            return@LaunchedEffect
        }
        if (overviewApi == null || !ownerCurrent()) return@LaunchedEffect
        val attempt = readCache.beginOverviewRead(identity)
        val zone = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        val mappaStamp = readCache.privateReadRevocations.value
        val response = if (isLifetimeStats) {
            kotlinx.coroutines.withTimeoutOrNull(io.tripventory.compose.mappamundi.LIFETIME_ATLAS_READ_TIMEOUT_MILLIS) {
                cancellableRunCatching { overviewApi.overviewStats(year, zone, target, from, to) }
            } ?: Result.failure(kotlinx.io.IOException("Lifetime atlas read timed out"))
        } else cancellableRunCatching { overviewApi.overviewStats(year, zone, target, from, to) }
        if (isAuthoritativeDenial(response.exceptionOrNull())) {
            val denied = withContext(NonCancellable) {
                if (ownerCurrent() && readCache.currentOverviewRead(attempt))
                    readCache.denyOverviewRead(attempt, ::ownerCurrent)
                else false
            }
            // The live denial observer removes revoked data; a retired response must not erase a successor.
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (denied && ownerCurrent()) atlasReadSettled = true
            return@LaunchedEffect
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!ownerCurrent() || !readCache.currentOverviewRead(attempt)) return@LaunchedEffect
        through = target
        val fresh = response.getOrNull()?.takeIf(identity::matches)
        if (fresh != null) {
            val grant = readCache.grantOverviewStats(attempt, fresh, ::ownerCurrent)
            if (grant == OverviewReadGrant.Rejected || !ownerCurrent() || !readCache.currentOverviewRead(attempt)) return@LaunchedEffect
            statsStamp = readCache.privateReadRevocations.value
            stats = fresh
            freshAtlasStats = true
            if (fresh.availableYears.isNotEmpty()) { years = fresh.availableYears; yearsStamp = statsStamp; yearsSource = periodKey }
            if (grant == OverviewReadGrant.Ordinary) {
                readCache.persistOwnedOverview(attempt, fresh, ::ownerCurrent) { observe -> receiptScope.launch { observe() } }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (isLifetimeStats && fresh.countries.all { it.mappa != null } && ownerCurrent() && readCache.currentOverviewRead(attempt)) {
                    val projection = PrivateHistoryProjection(readCache, mappaStamp, fresh)
                    if (projection.visible(readCache, io.tripventory.compose.mappamundi.mappaPrivateScopes) != null) {
                        readCache.save(OfflineReadCache.KEY_MAPPA_LIFETIME, OverviewStatsDto.serializer(), fresh)
                        mappaProjection = projection
                    }
                }
            }
        } else {
            val error = response.exceptionOrNull()
            if (isAuthoritativeDenial(error)) {
                stats = null; years = emptyList(); eraYears = emptyList()
                readCache.denyOverviewRead(attempt, ::ownerCurrent)
            } else {
                if (cached != null && stampCurrent(cachedStamp, periodKey)) { stats = cached; statsStamp = cachedStamp }
                else if (error?.let(::isRetryableForOfflineRead) != true) stats = null
                else stats = stats?.takeIf { identity.matches(it) && stampCurrent(statsStamp, periodKey) }
            }
        }
        atlasReadSettled = true
    }
    LaunchedEffect(logbook, accountNamespace, refreshKey, disconnected, overviewScope in denials, owner) {
        if (disconnected || overviewScope in denials || !ownerCurrent()) return@LaunchedEffect
        val stamp = readCache.privateReadRevocations.value
        val eras = logbook?.let { cancellableRunCatching { if (login == null) it.eras() else login.recordEras(it) }.getOrNull() } ?: return@LaunchedEffect
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (stampCurrent(stamp)) { eraYears = eras.map { it.year }; erasStamp = stamp }
    }
    LaunchedEffect(denials) {
        if (readCache.privateReadDenied(overviewScope)) { stats = null; years = emptyList(); eraYears = emptyList() }
        if (readCache.privateReadDenied(countryScope)) progress = null
    }
    val visibleYears = years.takeIf { yearsStamp.currentFor(revocations, overviewScope) && stampCurrent(yearsStamp, yearsSource) }.orEmpty()
    val visibleEras = eraYears.takeIf { erasStamp.currentFor(revocations, overviewScope) && stampCurrent(erasStamp) }.orEmpty()
    val eraStops = remember(visibleEras, visibleYears) { EraStops.of(visibleEras, visibleYears) }
    // A refresh can drop the chosen year from the stops; the scrubber then goes back to all time instead of disagreeing with the figures.
    LaunchedEffect(eraStops) { requestedThrough?.let { if (eraStops.years.isNotEmpty() && it !in eraStops.years) requestedThrough = null } }
    LaunchedEffect(recordApi, readCache, refreshKey, reload, countryPrefsVersion, disconnected, login) {
        if (!ownerCurrent() || recordApi == null) return@LaunchedEffect
        if (disconnected) {
            if (readCache.privateReadDenied(countryScope)) progress = null
            return@LaunchedEffect
        }
        if (progressRevision.accountEpoch != readCache.privateReadRevocations.value.accountEpoch) return@LaunchedEffect
        val attempt = readCache.beginPrivateRead(countryScope)
        val result = cancellableRunCatching { recordApi.countriesProgress() }
        if (isAuthoritativeDenial(result.exceptionOrNull())) {
            withContext(NonCancellable) {
                if (ownerCurrent() && readCache.currentPrivateRead(countryScope, attempt) &&
                    progressRevision.accountEpoch == readCache.privateReadRevocations.value.accountEpoch)
                    readCache.resolvePrivateRead(countryScope, attempt, false, listOf(countryScope))
            }
            return@LaunchedEffect
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!ownerCurrent() || !readCache.currentPrivateRead(countryScope, attempt)) return@LaunchedEffect
        val fresh = result.getOrNull()
        if (fresh != null) {
            if (!readCache.grantCountryProgress(attempt, fresh, ::ownerCurrent)) return@LaunchedEffect
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!ownerCurrent() || !readCache.currentPrivateRead(countryScope, attempt) || readCache.privateReadDenied(countryScope)) return@LaunchedEffect
            progressRevision = readCache.privateReadRevocations.value
            progress = fresh
        }
    }

    // Only the flights of the chosen year are drawn, like the figures above them.
    val routes = if (!ownerCurrent() || privateHistoryDenied) null else rememberFlightRouteMap(catalogue, readCache, outbox, flightProjectionRefreshKey, year, through, days)
    val selection = remember(visibleProgress) { CountryCategorySelection.fromProgress(visibleProgress) }
    val current = stats.takeIf { value ->
        val key = statsKey(year, through, custom)
        value != null && statsStamp.currentFor(revocations, overviewScope) && stampCurrent(statsStamp, key) &&
            value.year == year && value.through == through && value.from == from && value.to == to
    }
    val figuresPeriod = through?.let { OverviewPeriod.Through(it) } ?: selectedPeriod
    val figures = if (figuresPeriod == OverviewPeriod.AllTime) lifetime else rememberTravelAnalytics(
        api, readCache, accountNamespace, figuresPeriod, compare = true,
        refreshKey = listOf(refreshKey, reload, countryPrefsVersion),
    )
    // Cumulative views have no New split, like all time.
    val cumulative = figuresPeriod == OverviewPeriod.AllTime || figuresPeriod is OverviewPeriod.Through
    val periodName = overviewPeriodName(strings, figuresPeriod)
    val today = rememberToday()
    fun selectPeriod(next: OverviewPeriod) {
        selectedId = null
        savedCustom = if (next is OverviewPeriod.Month || next is OverviewPeriod.Range) next.encode() else ""
        onYearSelected((next as? OverviewPeriod.Year)?.year)
    }
    LaunchedEffect(atlasHeroVisible, freshAtlasStats, current, year, through, funnelTelemetry) {
        // This is the rendered all-time atlas, not a precomposed placeholder or cached summary.
        if (atlasHeroVisible && freshAtlasStats && year == null && custom == null && through == null && current != null) {
            funnelTelemetry?.onPersonalAtlasPresented(current.visitedCountries > 0 || current.flights > 0)
        }
    }
    // In a single-year (or Era) view the map highlights the countries of that period, not everything ever visited.
    val mapCountries = remember(visibleProgress, current, year, savedCustom, through) {
        val all = visibleProgress?.countries.orEmpty()
        if (year == null && savedCustom.isEmpty() && through == null) all
        // While a period's figures load (or offline without a copy), nothing is shown as visited rather than every visit ever.
        else if (current == null) all.map { it.copy(visited = false) }
        else {
            val names = current.countries.mapTo(hashSetOf()) { it.name }
            val isos = current.countries.mapNotNullTo(hashSetOf()) { it.isoAlpha2 }
            all.map { it.copy(visited = it.name in names || (it.isoAlpha2 != null && it.isoAlpha2 in isos)) }
        }
    }
    // A tier switched on earlier may have no country in the chosen period; it is then not shown in the legend and must not
    // keep emptying the shelf and the map, so only tiers that exist in this period filter.
    val benchmarks = remember(visibleProgress) { visibleProgress?.countries?.let { CountryBenchmarks.of(it) } }
    var definitionBusy by remember(login, renderedProgressRevision) { mutableStateOf(false) }
    var definitionFailed by remember(selectedId, selectionRevision, login, renderedProgressRevision) { mutableStateOf(false) }
    // Splitting a group (Svalbard and Jan Mayen) removes the joined entry and merging removes the parts, so the open card moves to the entry that now exists.
    fun reselectAfter(action: DefinitionAction, updated: CountryProgressDto) {
        val (composite, units) = WorldMapData.ISO_EXPANDED_GROUPS[action.group ?: return] ?: return
        val target = if (action.kind == DefinitionAction.Kind.SPLIT) units.first() else composite
        updated.countries.firstOrNull { it.mapKey == target }?.let { selectedId = it.geoEntityId }
    }
    fun markVisited(geoEntityId: String, year: Int?, manualMarkingOptedIn: Boolean) {
        // Use the all-time authoritative progress, not the selected period or optimistic map state.
        val actionRevision = renderedProgressRevision
        val scopedApi = countryActionApi(actionRevision) ?: return
        if (!countryReadCurrent(actionRevision) || visibleProgress == null) return
        val wasUnvisited = visibleProgress.countries.firstOrNull { it.geoEntityId == geoEntityId }?.visited == false
        val capturedEpoch = funnelTelemetry?.captureOnboardingFactEpoch()
        marking = true
        scope.launch {
            try {
                if (!countryReadCurrent(actionRevision)) return@launch
                val request = if (year == null) CreateVisitRequestDto(geoEntityId = geoEntityId, precision = "UNKNOWN")
                else CreateVisitRequestDto(geoEntityId = geoEntityId, precision = "YEAR", startsOn = "$year-01-01", endsOn = "$year-12-31")
                cancellableRunCatching { scopedApi.createVisit(request) }.onSuccess { visit ->
                    // The server rejects duplicate direct visits and checks manual-marking permission.
                    if (countryReadCurrent(actionRevision)) funnelTelemetry?.onManualCountryCommitSucceeded(
                        capturedEpoch, manualMarkingOptedIn,
                        newlyMarked = wasUnvisited && visit.geoEntityId == geoEntityId && visit.source == "MANUAL_USER"
                    )
                }
                if (countryReadCurrent(actionRevision)) {
                    reload++
                    onVisitsChanged()
                }
            } finally { marking = false }
        }
    }
    fun applyDefinition(action: DefinitionAction) {
        val before = visibleProgress ?: return
        val actionRevision = renderedProgressRevision
        val scopedApi = countryActionApi(actionRevision) ?: return
        if (!countryReadCurrent(actionRevision)) return
        val originalId = selectedId
        val next = normalizedPreferenceCodes(action.apply(selection.includedCodes).toList())
        val request = UpdateCountryCategoryPreferencesDto(includedCategoryCodes = next)
        definitionBusy = true
        definitionFailed = false
        scope.launch {
            try {
                if (!countryReadCurrent(actionRevision)) return@launch
                cancellableRunCatching { scopedApi.updateCountryCategoryPreferences(request) }
                    .onSuccess {
                        if (!countryReadCurrent(actionRevision)) return@onSuccess
                        progress = it
                        readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
                        if (!countryReadCurrent(actionRevision)) return@onSuccess
                        if (selectedId == originalId) reselectAfter(action, it)
                        onCountryPreferencesChanged()
                    }
                    .onFailure { error ->
                        if (!countryReadCurrent(actionRevision)) return@onFailure
                        if (isRetryableForOffline(error)) {
                            val optimistic = before.withPendingPreferences(next, request)
                            val queued = cancellableRunCatching {
                                outbox.enqueueCountryPreferencesIfCurrent(
                                    payloadJson = Json.encodeToString(CountryPreferencesOfflinePayload(request)),
                                    createdAtEpochMillis = Clock.System.now().toEpochMilliseconds(),
                                    stillCurrent = { countryReadCurrent(actionRevision) }
                                )
                            }.getOrNull()
                            // Publish optimism only for an admitted edit, never a retired waiter.
                            if (!countryReadCurrent(actionRevision)) return@onFailure
                            if (queued == null) { definitionFailed = true; return@onFailure }
                            progress = optimistic
                            if (selectedId == originalId) reselectAfter(action, optimistic)
                            readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), optimistic)
                            if (countryReadCurrent(actionRevision)) onCountryPreferencesChanged()
                        } else definitionFailed = true
                    }
            } finally { definitionBusy = false }
        }
    }
    val presentTiers = remember(current) { current?.countries.orEmpty().mapNotNullTo(hashSetOf()) { CountryRarity.of(it.annualVisitors) } }
    val tiers = remember(activeTiers, presentTiers) { activeTiers.filterTo(hashSetOf()) { it in presentTiers } }
    val shownCountries = remember(mapCountries, tiers) { withRarityFilter(mapCountries, tiers) }
    val shownRoutes = remember(routes, tiers, current) { withRarityFilter(routes, tiers, airportsOfTiers(current?.countries.orEmpty(), tiers)) }
    // Only countries the current country definition counts (and draws) are still missing; the others are not part of the 195.
    val unvisited = remember(mapCountries, selection) {
        mapCountries.distinctBy { it.geoEntityId }.filter {
            !it.visited && selection.isCounted(it) &&
                WorldMapData.isVisibleKey(it.mapKey, selection.includeUkConstituents, false, selection.includeDisputedOverlays, selection.isoExpandedGroups)
        }
    }
    val allTimeById = remember(visibleProgress) { visibleProgress?.countries.orEmpty().associateBy { it.geoEntityId } }
    val selected: CountryItemDto? = mapCountries.firstOrNull { it.geoEntityId == selectedId }
    val manualMarking = visibleProgress?.allowManualCountryMarking == true

    CompositionLocalProvider(LocalCountryBenchmarks provides benchmarks) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().testTag("overview-stats")
    ) {
        val controls = remember(accountNamespace) { AtlasControls() }
        val focusedAirports = remember(current, selectedId) {
            current?.countries?.firstOrNull { it.geoEntityId == selectedId }?.airportIatas.orEmpty().toSet()
        }
        val countryPanel: @Composable () -> Unit = {
            selected?.let { selectedCountry ->
                // In a single-year (or Era) view a country can be grey because it was visited in another year, not because it never was.
                val allTime = allTimeById[selectedCountry.geoEntityId]
                val period = year ?: through
                val inOtherYear = period != null && !selectedCountry.visited && allTime?.visited == true
                // A month or range has no "visited in another year" wording; its card shows the all-time record.
                val country = if (custom != null && allTime != null) allTime
                    else if (inOtherYear) selectedCountry.copy(lastVisitedOn = allTime.lastVisitedOn) else selectedCountry
                androidx.compose.runtime.key(country.geoEntityId, selectionRevision) {
                    CountryInfoCard(
                        country = country,
                        notVisitedInYear = if (inOtherYear) period else null,
                        eraView = through != null,
                        visits = current?.countries?.firstOrNull { it.geoEntityId == selectedCountry.geoEntityId }?.visits ?: 1,
                        dependentOf = selectedCountry.dependentOfIso?.let { iso -> visibleProgress?.countries?.firstOrNull { it.isoAlpha2 == iso }?.name },
                        definition = visibleProgress?.let { p ->
                            val included = selection.includedCodes
                            val everyone = p.countries.distinctBy { it.geoEntityId }
                            CountryDefinitionUi(
                                counted = selection.isCounted(selectedCountry),
                                actions = definitionActions(selectedCountry, included).map { action ->
                                    // Which countries the change would add to (or take off) the list, so the user knows what they are switching.
                                    val after = action.apply(included)
                                    val affected = when (action.kind) {
                                        DefinitionAction.Kind.INCLUDE -> everyone.filter { !it.counts(included) && it.counts(after) }
                                        DefinitionAction.Kind.EXCLUDE -> everyone.filter { it.counts(included) && !it.counts(after) }
                                        else -> emptyList()
                                    }.map { it.name }.distinct().sorted()
                                    val label = strings.definitionLabel(action, p)
                                    // A change that only touches this very country needs no list.
                                    DefinitionOption(action, label, affected.takeUnless { it == listOf(selectedCountry.name) }.orEmpty())
                                },
                                busy = definitionBusy, failed = definitionFailed, onApply = ::applyDefinition,
                                // Read-only: the saved definition against "every category on". Unloaded preferences (empty) show unavailable.
                                compare = CountryCompareUi(
                                    alternativeLabel = strings.text(UiTextWorld.OVERVIEW_COUNT_COMPARE_ALL),
                                    categoryName = { code -> strings.categoryName(code, p) },
                                    comparison = compareCategorySelections(p.countries, included, p.categoryProgress.mapTo(hashSetOf()) { it.code })
                                )
                            )
                        },
                        actions = CountryVisitActions(
                            onAddFlight = onOpenFlights,
                            onAddTrip = onOpenTrips,
                            onMarkVisited = { markYear -> markVisited(country.geoEntityId, markYear, manualMarking) },
                            marking = marking,
                            manualAllowed = manualMarking,
                            onAllowManualAndMark = {
                                val actionRevision = renderedProgressRevision
                                scope.launch {
                                    val scopedApi = countryActionApi(actionRevision) ?: return@launch
                                    if (!countryReadCurrent(actionRevision)) return@launch
                                    // Allow marking by hand once; the explaining dialog then never shows again.
                                    val request = UpdateCountryCategoryPreferencesDto(allowManualCountryMarking = true)
                                    cancellableRunCatching { scopedApi.updateCountryCategoryPreferences(request) }.onSuccess {
                                        if (!countryReadCurrent(actionRevision)) return@onSuccess
                                        progress = it
                                        readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
                                        if (!countryReadCurrent(actionRevision)) return@onSuccess
                                        onCountryPreferencesChanged()
                                        markVisited(country.geoEntityId, null, it.allowManualCountryMarking)
                                    }
                                }
                            }
                        ),
                        onClose = { selectedId = null }
                    )
                }
            }
        }
        val atlas: @Composable () -> Unit = {
            CountryMapPicker(
                countries = shownCountries,
                selectedCountryId = selectedId,
                description = strings.text(UiTextWorld.GM_TITLE),
                selection = selection,
                flightRoutes = shownRoutes?.takeIf { it.routes.isNotEmpty() },
                landmarkPins = landmarkPins,
                controls = controls,
                focusedAirports = focusedAirports,
                countryPanel = countryPanel,
                history = remember(historyFlights, year, savedCustom, through, onOpenAtlasFlight) {
                    AtlasHistory(historyFlights, year, through, onOpenAtlasFlight, days)
                },
                clearCountry = { selectedId = null },
                onSelect = {
                    selectedId = it.geoEntityId
                    selectionRevision++
                }
            )
        }
        val timeline: @Composable () -> Unit = {
            // The Era scrubber stays inside All time.
            if (selectedPeriod == OverviewPeriod.AllTime) {
                AtlasTime(eraStops, requestedThrough, through, current != null && requestedThrough == through,
                    changeThrough = { selectedId = null; requestedThrough = it })
            }
        }
        val title = if (emptyAccount) strings.text(UiTextWorld.OVERVIEW_STATS_TITLE)
            else if (figuresPeriod is OverviewPeriod.Range) periodName
            else "${strings.text(UiTextWorld.OVERVIEW_STATS_TITLE)} · $periodName"
        if (emptyAccount) {
            OverviewEmptyInvitation(onCapture)
        } else {
            OverviewPeriodSelector(selectedPeriod, today.year, lifetime?.byYear.orEmpty(), ::selectPeriod,
                Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        }
        // Period-specific figures do not replace lifetime records.
        val lifetimeRecords = figuresPeriod == OverviewPeriod.AllTime
        val tiles = rememberOverviewTiles(current, rarestAirport, lifetime = lifetimeRecords)
        val existing = remember(tiles, current, lifetimeRecords) {
            val tied = current?.longestFlight != null && current.longestFlight == current.shortestFlight
            coveredLifetimeStats(tiles.map { it.tag }, lifetimeRecords, tied)
        }
        Surface(color = androidx.compose.ui.graphics.Color(0xFF0D1D30)) {
            Column {
                AtlasHeader(title, controls)
                if (disconnected && !emptyAccount) {
                    Text(strings.text(UiText.STATE_OFFLINE), Modifier.padding(horizontal = 14.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!emptyAccount) {
                    OverviewPeriodHeadline(figures, cumulative, Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp))
                }
                if (!controls.full) {
                    atlas()
                    io.tripventory.compose.map.FlightRouteAirspaceNotice(
                        shownRoutes,
                        Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                    )
                    timeline()
                    io.tripventory.compose.mappamundi.MappaEntry(
                        enabled = custom != null || io.tripventory.compose.mappamundi.lifetimeMappaEntryEnabled(year, requestedThrough, atlasReadSettled)
                    ) {
                        onMappa(mappaProjection?.takeIf { isLifetimeStats && through == null && freshAtlasStats && ownerCurrent() &&
                            it.visible(readCache, io.tripventory.compose.mappamundi.mappaPrivateScopes) != null })
                    }
                }
            }
        }
        if (controls.full) {
            Dialog(onDismissRequest = { controls.full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color(0xFF0D1D30)) {
                    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        AtlasHeader(title, controls)
                        Box(Modifier.weight(1f), contentAlignment = androidx.compose.ui.Alignment.Center) { atlas() }
                        timeline()
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!emptyAccount) {
                OverviewPeriodTiles(figures, figuresPeriod, periodName, cumulative)
                if (figuresPeriod == OverviewPeriod.AllTime) {
                    OverviewByYear(figures?.byYear.orEmpty(), onSelect = { selectPeriod(OverviewPeriod.Year(it)) })
                }
            }
            if (current != null && !emptyAccount) FlagCollection(current.countries, tiers, onActiveTiersChange = {
                activeTiers = it
                selectedId = null
            }, onOpenProfile = io.tripventory.compose.countryprofile.LocalOpenCountryProfile.current)
            if (current != null && !emptyAccount) {
                WorldHero(current, onOpenUnvisited = { showUnvisited = true }, modifier = Modifier.onGloballyPositioned { coordinates ->
                    atlasHeroVisible = coordinates.isAttached && !coordinates.boundsInWindow().isEmpty
                })
                if (selectedPeriod == OverviewPeriod.AllTime && through == null && !privateHistoryDenied) {
                    androidx.compose.runtime.key(readCache, airportHistoryFrame.key) {
                        io.tripventory.compose.offline.OfflineFootprintHost(current, placeCatalogue, readCache, outbox, refreshKey)
                    }
                }
            }
            if (!emptyAccount) OverviewStatsWithRecords(
                tiles, existing, lifetime = lifetimeRecords,
                airports = RecordAirports(recordAirportEntries, airportRecordProjection?.value?.recordVisited.orEmpty()),
                airportStamp = airportRecordProjection?.stamp,
                countries = visibleProgress?.let { PrivateHistoryProjection(readCache, progressRevision, it) },
                sights = sightsState.sourceProjection,
                readCache = readCache, accountNamespace = accountNamespace, aircraftTypeApi = aircraftTypeApi, strings = strings, refreshKey = flightProjectionRefreshKey,
                travelDataApi = api, roadTripApi = roadTripApi, onOpenEntity = onOpenRecord,
                timelineReader = timelineReader,
            )
            if (current != null) {
                io.tripventory.compose.wrapped.MotionShareAction(
                    visible = io.tripventory.shared.domain.motion.MotionShareEligibility.overviewPeriod(through),
                    labelKey = io.tripventory.compose.wrapped.MotionShareLabels.OVERVIEW,
                    testTag = "overview-share-video",
                    launch = io.tripventory.compose.wrapped.overviewStory(year),
                )
            }
            if (!emptyAccount) OverviewSightsMapControl(sightsState, lifetimeOutsidePeriod = figuresPeriod != OverviewPeriod.AllTime)
            io.tripventory.compose.overview.MarginNoteCard(
                accountNamespace = accountNamespace,
                enabled = sectionPrefs.showMarginNote,
                onOpenRoute = onOpenMarginNoteRoute
            )
            val bandEnter = fadeIn(tween(180)) + expandVertically(tween(220))
            val bandExit = fadeOut(tween(140)) + shrinkVertically(tween(180))
            if (!emptyAccount) {
                if (!sectionPrefs.showActiveWorldSets) {
                    RestoreAirportCollections(onToggleSection)
                } else {
                    OverviewActiveWorldSetsBand(
                        airportSets.takeUnless { privateHistoryDenied }.orEmpty(),
                        emptyCopyKey = overviewWorldSetsEmptyKey(
                            airportSetsProjectionReady && !privateHistoryDenied, airportCatalogueRefreshPending, airportCatalogueAvailable
                        ),
                        historyIncomplete = visibleAirportProjection?.historyIncomplete == true && !privateHistoryDenied,
                        prefs = sectionPrefs,
                        onToggle = onToggleSection,
                        crownPartialCatalogue = visibleAirportProjection?.crownPartialCatalogue.takeUnless { privateHistoryDenied },
                    )
                }
            }
            // Figures cached by an older version have no months yet; the chart waits for the refresh instead of claiming no flights.
            // Twelve month columns describe a year or all years, not one month or an arbitrary range.
            val showChart = !emptyAccount && custom == null && current != null && sectionPrefs.showMonthlyChart &&
                (current.monthly.isNotEmpty() || current.flights == 0)
            AnimatedVisibility(visible = showChart, enter = bandEnter, exit = bandExit) {
                current?.let { OverviewMonthlyChart(it.monthly, year) }
            }
        }
    }
    if (showUnvisited) UnvisitedCountriesDialog(unvisited, onClose = { showUnvisited = false })
    }
}

internal fun overviewRecordProjectionCurrent(cache: OfflineReadCache, stamp: PrivateReadRevocations,
    periodKey: String?, ownerCurrent: () -> Boolean): Boolean =
    ownerCurrent() && !cache.privateReadDenied("overview-stats") &&
        stamp.currentFor(cache.privateReadRevocations.value, "overview-stats") &&
        (periodKey == null || (!cache.privateReadDenied(periodKey) &&
            stamp.currentFor(cache.privateReadRevocations.value, periodKey)))

internal fun countryRecordActionCurrent(cache: OfflineReadCache, rendered: PrivateReadRevocations,
    ownerCurrent: () -> Boolean): Boolean = ownerCurrent() &&
    !cache.privateReadDenied(OfflineReadCache.KEY_COUNTRIES_PROGRESS) &&
    rendered.currentFor(cache.privateReadRevocations.value, OfflineReadCache.KEY_COUNTRIES_PROGRESS)

internal fun statsKey(year: Int?, through: Int? = null, custom: OverviewPeriod? = null) = when {
    through != null -> "overview_stats_v3_through_$through"
    custom != null -> "overview_stats_v3_${custom.encode()}"
    else -> "overview_stats_v3_${year ?: "all"}"
}

/** D11: one invitation with the capture action, instead of rows of zeros. */
@Composable
private fun OverviewEmptyInvitation(onCapture: () -> Unit) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().padding(16.dp).testTag("overview-empty-invitation"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(strings.text(UiTextWorld.OVERVIEW_EMPTY_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(strings.text(UiTextWorld.OVERVIEW_EMPTY_BODY), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.Button(onClick = onCapture,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("overview-empty-capture")) {
            Text(strings.text(UiTextWorld.OVERVIEW_EMPTY_CAPTURE))
        }
    }
}
