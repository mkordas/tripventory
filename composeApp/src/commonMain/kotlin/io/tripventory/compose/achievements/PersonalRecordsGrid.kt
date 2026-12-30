package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AchievementElevationExtremaDto
import io.tripventory.shared.api.AchievementElevationExtremeDto
import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.RoadTripDistanceMethodology
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.AircraftRarity
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.records.Extreme
import io.tripventory.shared.domain.records.ObservedElevation
import io.tripventory.shared.domain.records.PersonalRecords
import io.tripventory.shared.domain.records.PersonalRecordsCalculator
import io.tripventory.shared.domain.records.RecordCountry
import io.tripventory.shared.domain.records.RecordDistanceBasis
import io.tripventory.shared.domain.records.RecordEntry
import io.tripventory.shared.domain.records.RecordFlight
import io.tripventory.shared.domain.records.RecordSite
import io.tripventory.shared.domain.records.RecordTrip
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.KSerializer
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.serialization.builtins.ListSerializer
import kotlin.math.roundToLong

/**
 * Personal all-time records (TV-243, TV-280): airport & place extremes (including Highest), rarest country/airport/place/aircraft,
 * longest/shortest flight, most-flown route/aircraft/tail/airline, busiest month/year, and longest trip (GPS vs straight-line km).
 * Derived on the device from cached and refreshed travel data; a record without qualifying data is hidden (Tier E).
 */
@Composable
internal fun PersonalRecordsCard(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    aircraftTypeApi: AircraftTypeApi?,
    strings: UiStrings,
    refreshKey: Any? = null,
    travelDataApi: TravelDataApi? = null,
    roadTripApi: RoadTripApi? = null,
    onOpenEntity: ((AppRoute.EntityCard) -> Unit)? = null,
    entryFocusRequester: FocusRequester? = null,
    onFirstRecordFocusChanged: (FocusRequester?) -> Unit = {},
) {
    val disconnected by OfflineMode.disconnected.collectAsState()
    val observedDenials by readCache.privateReadDenials.collectAsState()
    val observedRevocations by readCache.privateReadRevocations.collectAsState()
    val timelineFrame = privateHistoryFrame(readCache, listOf(OfflineReadCache.KEY_VISIT_TIMELINE))
    var projection by remember(readCache) { mutableStateOf<PersonalRecordProjection?>(null) }
    var loadedOnce by remember(readCache) { mutableStateOf(false) }
    var refreshComplete by remember(readCache) { mutableStateOf(false) }
    LaunchedEffect(catalogue, readCache, outbox, aircraftTypeApi, travelDataApi, roadTripApi, refreshKey,
        disconnected, timelineFrame.key, timelineFrame.denied) {
        refreshComplete = false
        val initial = readCache.privateReadRevocations.value
        val freshScopes = mutableMapOf<String, PrivateReadRevocations>()
        fun <T> cached(key: String, serializer: KSerializer<T>): T? =
            readCache.load(key, serializer).takeUnless { readCache.privateReadDenied(key) }
        suspend fun <T : Any> refresh(key: String, serializer: KSerializer<T>, fallback: T?,
            discardOnFailure: Boolean = false, grantFresh: (suspend (Long, T) -> Boolean)? = null, fetch: suspend () -> T?): T? {
            val result = readRecordPrivateSource(readCache, key, serializer, fallback, discardOnFailure, initial.accountEpoch, grantFresh, fetch)
            result.freshRevocation?.let { freshScopes[key] = it }
            return result.value
        }
        val airports = catalogue.all()
        val visited = if (privateAirportHistoryKeys.any(readCache::privateReadDenied)) emptySet()
            else loadVisitedAirportIds(airports, readCache, outbox)
        val flown = cached(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
        var countries = cached(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())
        var sights = cached(OfflineReadCache.KEY_TOP_SIGHTS, ListSerializer(SightCatalogItemDto.serializer())).orEmpty()
        var timeline = cached(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer())).orEmpty()
        var trips = cached(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer())).orEmpty()
        val labelOf: (RoadTripDto) -> String = { roadTripDisplayName(it, strings) }
        var observed = cached(OfflineReadCache.KEY_OBSERVED_ELEVATIONS, AchievementElevationExtremaDto.serializer())

        suspend fun publish(types: List<AircraftTypeDto>) {
            currentCoroutineContext().ensureActive()
            projection = PersonalRecordProjection(readCache, initial, freshScopes.toMap(),
                buildPersonalRecords(airports, visited, flown, types, countries, sights, timeline, trips, labelOf, observed))
        }
        publish(emptyList())
        if (disconnected) {
            refreshComplete = true
            return@LaunchedEffect
        }

        val types = if (OfflineMode.disconnected.value) emptyList() else
            cancellableRunCatching { aircraftTypeApi?.types().orEmpty() }.getOrDefault(emptyList())
        if (travelDataApi != null) {
            countries = refresh(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), countries,
                grantFresh = readCache::grantCountryProgress) {
                travelDataApi.countriesProgress()
            }
            sights = refresh(OfflineReadCache.KEY_TOP_SIGHTS, ListSerializer(SightCatalogItemDto.serializer()), sights,
                grantFresh = readCache::grantTopSights) {
                travelDataApi.listTopSights()
            }.orEmpty()
            timeline = refresh(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()), timeline,
                grantFresh = readCache::grantVisitTimeline) {
                travelDataApi.listVisitTimeline()
            }.orEmpty()
            // Null is unavailable. On a later failed refresh, do not claim a stale observed elevation.
            observed = refresh(OfflineReadCache.KEY_OBSERVED_ELEVATIONS, AchievementElevationExtremaDto.serializer(),
                observed.takeUnless { loadedOnce }, discardOnFailure = loadedOnce, grantFresh = readCache::grantObservedElevations) {
                travelDataApi.attractionElevationExtrema()
            }
        }
        if (roadTripApi != null) {
            trips = refresh(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()), trips,
                grantFresh = readCache::grantRoadTrips) {
                roadTripApi.list()
            }.orEmpty()
        }
        publish(types)
        loadedOnce = true
        refreshComplete = true
    }
    // Read the live values as well as subscribing to the flows: a fast deny/regrant may
    // be coalesced, and a delayed record calculation must not make old evidence visible.
    val denials = readCache.privateReadDenials.value.let { if (it == observedDenials) observedDenials else it }
    val revocations = readCache.privateReadRevocations.value.let { if (it == observedRevocations) observedRevocations else it }
    val r = projection?.visible(readCache, denials, revocations) ?: return
    Card(
        modifier = Modifier.fillMaxWidth().testTag("personal-records"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(
            Modifier.padding(16.dp).testTag(if (refreshComplete) "personal-records-data-settled" else "personal-records-data-loading"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(strings.text(UiTextAviation.RECORDS_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextAviation.RECORDS_INTRO), style = MaterialTheme.typography.bodySmall)
            if (r.isEmpty) {
                Text(strings.text(UiTextAviation.RECORDS_EMPTY), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("records-empty"))
            } else {
                PersonalRecordsGrid(r, strings, onOpenEntity, entryFocusRequester, onFirstRecordFocusChanged)
                io.tripventory.compose.wrapped.MotionShareAction(
                    visible = io.tripventory.shared.domain.motion.MotionShareEligibility.personalRecords(r.longestFlight != null),
                    labelKey = io.tripventory.compose.wrapped.MotionShareLabels.RECORD,
                    testTag = "records-share-video",
                    launch = io.tripventory.compose.wrapped.recordStory(),
                )
            }
        }
    }
}

/**
 * A record can combine independent private sources. Only its own freshly authorized source
 * may advance that component's revocation stamp; refreshing a timeline does not reauthorize
 * previously computed airport or observed-elevation records.
 */
internal data class PersonalRecordProjection(
    val cache: OfflineReadCache,
    val initial: PrivateReadRevocations,
    val freshScopes: Map<String, PrivateReadRevocations>,
    val records: PersonalRecords,
) {
    fun visible(owner: OfflineReadCache, denied: Set<String>, current: PrivateReadRevocations): PersonalRecords? {
        if (cache !== owner || initial.accountEpoch != current.accountEpoch) return null
        fun allowed(keys: List<String>, refreshed: Set<String> = emptySet()) = keys.all { key ->
            val stamp = if (key in refreshed) freshScopes[key] ?: initial else initial
            key !in denied && stamp.currentFor(current, key)
        }
        val airport = allowed(privateAirportHistoryKeys)
        val flight = allowed(listOf(OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS))
        val country = allowed(listOf(OfflineReadCache.KEY_COUNTRIES_PROGRESS), setOf(OfflineReadCache.KEY_COUNTRIES_PROGRESS))
        val place = allowed(listOf(OfflineReadCache.KEY_TOP_SIGHTS, OfflineReadCache.KEY_VISITS, OfflineReadCache.KEY_VISIT_TIMELINE),
            setOf(OfflineReadCache.KEY_TOP_SIGHTS, OfflineReadCache.KEY_VISIT_TIMELINE))
        val observed = allowed(listOf(OfflineReadCache.KEY_OBSERVED_ELEVATIONS, OfflineReadCache.KEY_VISITS, OfflineReadCache.KEY_VISIT_TIMELINE),
            setOf(OfflineReadCache.KEY_OBSERVED_ELEVATIONS))
        val trip = allowed(listOf(OfflineReadCache.KEY_ROAD_TRIPS), setOf(OfflineReadCache.KEY_ROAD_TRIPS))
        return records.copy(
            airportExtremes = records.airportExtremes.takeIf { airport }.orEmpty(),
            rarestAirport = records.rarestAirport.takeIf { airport },
            placeExtremes = records.placeExtremes.takeIf { place }.orEmpty(),
            rarestPlace = records.rarestPlace.takeIf { place },
            observedElevations = records.observedElevations.takeIf { observed }.orEmpty(),
            rarestCountry = records.rarestCountry.takeIf { country },
            rarestAircraft = records.rarestAircraft.takeIf { flight },
            longestFlight = records.longestFlight.takeIf { flight },
            shortestFlight = records.shortestFlight.takeIf { flight },
            mostFlownRoute = records.mostFlownRoute.takeIf { flight },
            mostFlownAircraft = records.mostFlownAircraft.takeIf { flight },
            mostFlownTail = records.mostFlownTail.takeIf { flight },
            mostFlownAirline = records.mostFlownAirline.takeIf { flight },
            busiestMonth = records.busiestMonth.takeIf { flight },
            busiestYear = records.busiestYear.takeIf { flight },
            longestTrip = records.longestTrip.takeIf { trip },
        )
    }
}

internal data class RecordSourceRead<T>(val value: T?, val freshRevocation: PrivateReadRevocations? = null)

internal suspend fun <T : Any> readRecordPrivateSource(
    cache: OfflineReadCache, key: String, serializer: KSerializer<T>, fallback: T?,
    discardOnFailure: Boolean = false, expectedAccountEpoch: Long = cache.privateReadRevocations.value.accountEpoch,
    grantFresh: (suspend (Long, T) -> Boolean)? = null,
    fetch: suspend () -> T?,
): RecordSourceRead<T> {
    currentCoroutineContext().ensureActive()
    if (cache.privateReadRevocations.value.accountEpoch != expectedAccountEpoch) return RecordSourceRead(null)
    if (OfflineMode.disconnected.value) return RecordSourceRead(fallback.takeUnless { cache.privateReadDenied(key) })
    if (key == OfflineReadCache.KEY_VISIT_TIMELINE && cache.privateReadDenied(key)) return RecordSourceRead(null)
    val attempt = cache.beginPrivateRead(key)
    val result = cancellableRunCatching { fetch() }
    if (key == OfflineReadCache.KEY_VISIT_TIMELINE && isAuthoritativeDenial(result.exceptionOrNull())) {
        withContext(NonCancellable) {
            if (cache.privateReadRevocations.value.accountEpoch == expectedAccountEpoch && cache.currentPrivateRead(key, attempt))
                cache.resolvePrivateRead(key, attempt, false, listOf(key, OfflineReadCache.KEY_VISITS))
        }
        return RecordSourceRead(null)
    }
    currentCoroutineContext().ensureActive()
    if (!cache.currentPrivateRead(key, attempt) || cache.privateReadRevocations.value.accountEpoch != expectedAccountEpoch) return RecordSourceRead(null)
    val fresh = result.getOrNull()
    if (fresh != null) {
        val granted = grantFresh?.invoke(attempt, fresh) ?: cache.resolvePrivateRead(key, attempt, true, listOf(key))
        if (!granted) return RecordSourceRead(null)
        currentCoroutineContext().ensureActive()
        if (!cache.currentPrivateRead(key, attempt) || cache.privateReadDenied(key)) return RecordSourceRead(null)
        val authorized = cache.privateReadRevocations.value
        if (grantFresh == null) cache.save(key, serializer, fresh)
        if (!cache.currentPrivateRead(key, attempt) || cache.privateReadDenied(key) ||
            !authorized.currentFor(cache.privateReadRevocations.value, key)) return RecordSourceRead(null)
        return RecordSourceRead(fresh, authorized)
    }
    if (isAuthoritativeDenial(result.exceptionOrNull())) {
        cache.resolvePrivateRead(key, attempt, false, listOf(key))
        return RecordSourceRead(null)
    }
    if (discardOnFailure) cache.remove(key)
    return RecordSourceRead(fallback.takeUnless { cache.privateReadDenied(key) })
}

/** Pure assembly of all personal-record inputs from airports, flights, visited places, countries, and completed trips (TV-280). */
internal fun buildPersonalRecords(
    airports: List<AirportSnapshotEntryDto>,
    visitedAirportIds: Set<String>,
    flights: List<FlightActivityDto>,
    aircraftTypes: List<AircraftTypeDto>,
    countryProgress: CountryProgressDto?,
    sights: List<SightCatalogItemDto>,
    timeline: List<VisitTimelineEntryDto>,
    trips: List<RoadTripDto>,
    tripLabelOf: (RoadTripDto) -> String = { it.title },
    observedElevations: AchievementElevationExtremaDto? = null
): PersonalRecords {
    val byIata = airports.associateBy { it.iataCode }
    val flown = flights.filter { it.status == "COMPLETED" || it.status == "DIVERTED" }.mapNotNull { a ->
        val destination = a.actualDestinationIata ?: a.flight.destinationIata
        val ym = a.flight.scheduledDeparture.localDateTime.take(7).split("-")
        val year = ym.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
        val month = ym.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: return@mapNotNull null
        val origin = byIata[a.flight.originIata]
        val dest = byIata[destination]
        RecordFlight(
            id = a.id, originId = a.flight.originIata, destinationId = destination,
            originLabel = a.flight.originIata, destinationLabel = destination,
            originCoordinate = origin?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) },
            destinationCoordinate = dest?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) },
            year = year, month = month, aircraftType = a.flight.aircraftTypeCode, registration = a.actualAircraftRegistration,
            airline = a.flight.marketingCarrierCode ?: a.flight.operatingCarrierCode
        )
    }
    val airportSites = airports.filter { it.geoEntityId in visitedAirportIds }.map {
        RecordSite(
            id = it.geoEntityId,
            label = it.iataCode,
            coordinate = GeoCoordinate.fromNullable(it.latitude, it.longitude),
            elevationMeters = it.elevationMeters,
            tier = if (it.isVaulted) null else it.rarityTier.toRarityTier()
        )
    }
    val placeSites = mergeVisitedPlaces(sights, timeline)
    val countries = visitedRecordCountries(countryProgress)
    val recordTrips = trips.filter { it.status == "COMPLETED" }.map { trip ->
        val km = trip.distanceKm?.takeIf { it > 0.0 }
        val (gpsKm, straightLineKm) = when (trip.distanceMethodology) {
            RoadTripDistanceMethodology.GPS_TRACK -> km to null
            RoadTripDistanceMethodology.HAVERSINE, RoadTripDistanceMethodology.PARTIAL_HAVERSINE -> null to km
            else -> null to null
        }
        RecordTrip(id = trip.id, label = tripLabelOf(trip), gpsKm = gpsKm, straightLineKm = straightLineKm)
    }
    val aircraftTiers = aircraftTypes.associate { t -> t.icao to AircraftRarity.of(t.produced, t.classic)?.tier }
        .mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
    return PersonalRecordsCalculator.compute(
        airportSites, placeSites, countries, flown, recordTrips, aircraftTiers,
        observedHighest = observedElevations?.highest?.toObserved(), observedLowest = observedElevations?.lowest?.toObserved()
    )
}

/** The first tied site in the server's stable order labels the record; the exact distinct tie total comes from the server. */
private fun AchievementElevationExtremeDto.toObserved(): ObservedElevation? {
    val first = sites.firstOrNull() ?: return null
    return ObservedElevation(meters, first.name, first.id, siteCount.coerceAtLeast(sites.size))
}

private fun mergeVisitedPlaces(
    sights: List<SightCatalogItemDto>,
    timeline: List<VisitTimelineEntryDto>
): List<RecordSite> {
    val byId = LinkedHashMap<String, RecordSite>()
    fun upsert(site: RecordSite) {
        val prev = byId[site.id]
        byId[site.id] = if (prev == null) site else RecordSite(
            id = site.id,
            label = prev.label.ifBlank { site.label },
            coordinate = prev.coordinate ?: site.coordinate,
            elevationMeters = prev.elevationMeters ?: site.elevationMeters,
            tier = prev.tier ?: site.tier
        )
    }
    sights.filter { it.visited }.forEach { s ->
        upsert(
            RecordSite(
                id = s.geoEntityId,
                label = s.name,
                coordinate = GeoCoordinate.fromNullable(s.latitude, s.longitude),
                elevationMeters = s.elevationMeters,
                tier = s.rarityTier.toRarityTier()
            )
        )
    }
    // Only attractions enter place records so airports, countries, and non-curated cities (OD-11) stay separate.
    timeline.filter { it.entityType == "ATTRACTION" }.forEach { entry ->
        upsert(
            RecordSite(
                id = entry.geoEntityId,
                label = entry.placeName,
                coordinate = GeoCoordinate.fromNullable(entry.latitude, entry.longitude),
                elevationMeters = entry.elevationMeters,
                tier = entry.rarityTier.toRarityTier()
            )
        )
    }
    return byId.values.toList()
}

private fun visitedRecordCountries(progress: CountryProgressDto?): List<RecordCountry> {
    if (progress == null) return emptyList()
    val included = progress.categoryProgress.filter { it.included }.mapTo(hashSetOf()) { it.code }
    return progress.countries
        .filter { it.visited && (included.isEmpty() || it.counts(included)) }
        .map { c ->
            RecordCountry(
                code = c.isoAlpha2 ?: c.mapKey,
                label = c.name,
                tier = CountryRarity.of(c.annualVisitors)?.tier
            )
        }
}

private fun String?.toRarityTier(): RarityTier? =
    this?.let { name -> RarityTier.entries.firstOrNull { it.name == name } }

/** The records as label/value tiles, two per row. */
@Composable
internal fun PersonalRecordsGrid(
    records: PersonalRecords,
    strings: UiStrings,
    onOpenEntity: ((AppRoute.EntityCard) -> Unit)? = null,
    entryFocusRequester: FocusRequester? = null,
    onFirstRecordFocusChanged: (FocusRequester?) -> Unit = {},
) {
    val tiles = recordTiles(records, strings)
    val actionTags = actionableRecordTags(tiles, onOpenEntity != null)
    // A data refresh can add/reorder actions while the keyboard is on an existing
    // record. Keep those requester instances stable, and expose only current actions.
    val requesterCache = remember { mutableMapOf<String, FocusRequester>() }
    val requesters = recordFocusRequesters(actionTags, requesterCache)
    val first = actionTags.firstOrNull()?.let(requesters::get)
    val notifyFirst by rememberUpdatedState(onFirstRecordFocusChanged)
    // Publish only attached, real actions. When the lazy card is disposed the
    // disclosure falls back to normal traversal; a missing target is never forced.
    DisposableEffect(first) {
        notifyFirst(first)
        onDispose { notifyFirst(null) }
    }
    Column(Modifier.focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        recordTileRows(tiles).forEach { pair ->
            key(pair.map { it.tag }) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { tile ->
                        key(tile.tag) {
                            val index = actionTags.indexOf(tile.tag)
                            val previous = if (index == 0) entryFocusRequester else actionTags.getOrNull(index - 1)?.let(requesters::get)
                            val next = actionTags.getOrNull(index + 1)?.let(requesters::get)
                            RecordTile(tile, Modifier.weight(1f).fillMaxHeight(), onOpenEntity,
                                requesters[tile.tag], previous, next)
                        }
                    }
                    if (pair.size == 1 && !pair.single().wide) Column(Modifier.weight(1f)) {}
                }
            }
        }
    }
}

/** Tags are bounded record categories; retain their focus identity for this grid lifetime. */
internal fun recordFocusRequesters(tags: List<String>, cache: MutableMap<String, FocusRequester>): Map<String, FocusRequester> =
    tags.associateWith { cache.getOrPut(it) { FocusRequester() } }

/** Tab order follows the displayed row order and never includes a non-link or unknown source. */
internal fun actionableRecordTags(tiles: List<RecordTileData>, navigationAvailable: Boolean): List<String> =
    if (!navigationAvailable) emptyList() else tiles.filter { AppRoutes.flightRecordSource(it.sourceId) != null }.map { it.tag }

internal data class RecordTileData(
    val tag: String, val label: String, val value: String, val note: String? = null,
    val sourceId: String? = null, val groupedHeading: String? = null, val groupedExtremes: List<String> = emptyList(),
) {
    val wide: Boolean get() = groupedExtremes.size >= 3
}

internal fun recordTileRows(tiles: List<RecordTileData>): List<List<RecordTileData>> = buildList {
    var pending: RecordTileData? = null
    for (tile in tiles) {
        if (tile.wide) {
            pending?.let { add(listOf(it)) }
            pending = null
            add(listOf(tile))
        } else {
            val previous = pending
            if (previous == null) pending = tile
            else { add(listOf(previous, tile)); pending = null }
        }
    }
    pending?.let { add(listOf(it)) }
}

@Composable
private fun RecordTile(
    tile: RecordTileData,
    modifier: Modifier,
    onOpenEntity: ((AppRoute.EntityCard) -> Unit)?,
    requester: FocusRequester?,
    previousRequester: FocusRequester?,
    nextRequester: FocusRequester?,
) {
    // The source link exists only where an entity page can show the evidence; otherwise the tile stays plain.
    val open = AppRoutes.flightRecordSource(tile.sourceId)?.let { route -> onOpenEntity?.let { { it(route) } } }
    var focused by remember(tile.tag) { mutableStateOf(false) }
    // Keep the frame ID stable and put the focus ID on the real clickable semantics node.
    // Label semantics are merged into that node on Web and cannot reliably report focus.
    val row = Modifier.fillMaxWidth()
    val action = if (open != null) {
        row.testTag(if (focused) "record-${tile.tag}-focused" else "record-${tile.tag}-action")
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .focusProperties {
                if (previousRequester != null) previous = previousRequester
                if (nextRequester != null) next = nextRequester
            }
            .onFocusChanged { focused = it.isFocused }
            // Some browser focus traversal can leave the lazy Records group despite
            // its explicit next/previous focus properties. Consume only a real Tab
            // that successfully focuses the adjacent live record (or disclosure).
            // At either boundary the platform retains its usual traversal, and
            // modified browser shortcuts/native activation are not intercepted.
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || event.key != Key.Tab ||
                    event.isCtrlPressed || event.isMetaPressed || event.isAltPressed
                ) return@onPreviewKeyEvent false
                val target = if (event.isShiftPressed) previousRequester else nextRequester
                if (target == null) return@onPreviewKeyEvent false
                // A lazy item can detach between composition and dispatch. Never
                // consume Tab or trap focus when the current requester is detached.
                try {
                    target.requestFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                } catch (_: IllegalStateException) {
                    false
                }
            }
            .clickable(role = Role.Button, onClick = open)
    } else row
    Surface(
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
        // Keep the modifier chain unchanged as focus crosses the two records.
        border = if (open != null) BorderStroke(1.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent) else null,
        modifier = modifier.testTag("record-${tile.tag}")
    ) {
        Row(
            action.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    tile.groupedHeading ?: tile.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(tile.value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (tile.groupedExtremes.isNotEmpty()) {
                    Text(tile.groupedExtremes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                tile.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (open != null) Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp),
            )
        }
    }
}

internal fun recordTiles(r: PersonalRecords, s: UiStrings): List<RecordTileData> = buildList {
    fun notes(vararg parts: String?) = parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null }
    fun tie(e: RecordEntry) = if (e.tieCount > 1) s.text(UiTextAviation.RECORDS_TIE, e.tieCount - 1) else null
    fun km(v: Double?) = s.text(UiTextAviation.RECORDS_VALUE_KM, (v ?: 0.0).roundToLong())
    fun times(v: Double?) = s.text(UiTextAviation.RECORDS_VALUE_TIMES, (v ?: 0.0).roundToLong())
    fun add(tag: String, labelKey: String, e: RecordEntry?, note: String? = null, value: (RecordEntry) -> String? = { null }) {
        if (e == null) return
        add(RecordTileData(tag, s.text(labelKey), e.label, note ?: value(e)))
    }
    fun group(prefix: String, heading: String, extremes: Map<Extreme, RecordEntry>) {
        listOf(
            Extreme.NORTH to UiTextAviation.RECORDS_NORTH, Extreme.SOUTH to UiTextAviation.RECORDS_SOUTH,
            Extreme.EAST to UiTextAviation.RECORDS_EAST, Extreme.WEST to UiTextAviation.RECORDS_WEST,
            Extreme.HIGHEST to UiTextAviation.RECORDS_HIGHEST
        ).mapNotNull { (ex, key) ->
            extremes[ex]?.let { e -> Triple(ex, key, e) }
        }.groupBy { (extreme, _, entry) -> entry.sourceId?.let { "id:$it" } ?: "missing:${extreme.name}" }
            .forEach { (_, heldExtremes) ->
            val sourceId = heldExtremes.first().third.sourceId
            fun noteFor(ex: Extreme, e: RecordEntry) = if (ex == Extreme.HIGHEST && prefix == "place") {
                notes(s.text(UiTextAviation.RECORDS_VALUE_M, (e.value ?: 0.0).roundToLong()), s.text(UiTextAviation.RECORDS_BASIS_CATALOGUE), tie(e))
            } else if (ex == Extreme.HIGHEST) {
                notes(s.text(UiTextAviation.RECORDS_VALUE_M, (e.value ?: 0.0).roundToLong()), tie(e))
            } else tie(e)
            if (sourceId == null) {
                heldExtremes.forEach { (ex, key, e) ->
                    add(RecordTileData("$prefix-${ex.name.lowercase()}", "$heading · ${s.text(key)}", e.label, noteFor(ex, e), e.sourceId))
                }
                return@forEach
            }
            val (firstExtreme, _, firstEntry) = heldExtremes.first()
            val extremeLabels = heldExtremes.joinToString(", ") { (_, key, _) -> s.text(key) }
            val note = heldExtremes.mapNotNull { (ex, _, e) -> noteFor(ex, e) }.distinct().joinToString(" · ").ifBlank { null }
            add(RecordTileData(
                "$prefix-${firstExtreme.name.lowercase()}", "$heading · $extremeLabels", firstEntry.label, note, firstEntry.sourceId,
                groupedHeading = heading.takeIf { heldExtremes.size > 1 },
                groupedExtremes = heldExtremes.map { (_, key, _) -> s.text(key) }.takeIf { it.size > 1 }.orEmpty(),
            ))
        }
    }
    fun observed() {
        listOf(Extreme.HIGHEST to UiTextAviation.RECORDS_OBSERVED_HIGHEST, Extreme.LOWEST to UiTextAviation.RECORDS_OBSERVED_LOWEST).forEach { (ex, key) ->
            r.observedElevations[ex]?.let { e ->
                val note = notes(s.text(UiTextAviation.RECORDS_VALUE_M, (e.value ?: 0.0).roundToLong()), s.text(UiTextAviation.RECORDS_BASIS_OBSERVED), tie(e))
                add(RecordTileData("observed-${ex.name.lowercase()}", s.text(key), e.label, note, e.sourceId))
            }
        }
    }
    group("airport", s.text(UiTextAviation.RECORDS_AIRPORTS), r.airportExtremes)
    group("place", s.text(UiTextAviation.RECORDS_PLACES), r.placeExtremes)
    observed()
    fun addRarest(tag: String, labelKey: String, e: RecordEntry?) {
        if (e == null) return
        val note = when (e.tier) {
            RarityTier.COMMON -> s.text(UiTextAviation.RECORDS_RAREST_SO_FAR, s.text(RarityTier.COMMON.labelKey()))
            else -> e.tier?.let { t -> s.text(t.labelKey()) }
        }
        add(RecordTileData(tag, s.text(labelKey), e.label, note, e.sourceId))
    }
    addRarest("rarest-country", UiTextAviation.RECORDS_RAREST_COUNTRY, r.rarestCountry)
    addRarest("rarest-airport", UiTextAviation.RECORDS_RAREST_AIRPORT, r.rarestAirport)
    addRarest("rarest-place", UiTextAviation.RECORDS_RAREST_PLACE, r.rarestPlace)
    addRarest("rarest-aircraft", UiTextAviation.RECORDS_RAREST_AIRCRAFT, r.rarestAircraft)
    add("longest-flight", UiTextAviation.RECORDS_LONGEST_FLIGHT, r.longestFlight) { km(it.value) }
    add("shortest-flight", UiTextAviation.RECORDS_SHORTEST_FLIGHT, r.shortestFlight) { km(it.value) }
    add("route", UiTextAviation.RECORDS_ROUTE, r.mostFlownRoute) { times(it.value) }
    add("aircraft", UiTextAviation.RECORDS_AIRCRAFT, r.mostFlownAircraft) { times(it.value) }
    add("tail", UiTextAviation.RECORDS_TAIL, r.mostFlownTail) { times(it.value) }
    add("airline", UiTextAviation.RECORDS_AIRLINE, r.mostFlownAirline) { times(it.value) }
    r.busiestMonth?.let { e ->
        val (y, m) = e.label.split("-").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
        add(RecordTileData("busiest-month", s.text(UiTextAviation.RECORDS_BUSIEST_MONTH), if (m in 1..12) "${s.shortMonthName(m)} $y" else e.label, times(e.value)))
    }
    add("busiest-year", UiTextAviation.RECORDS_BUSIEST_YEAR, r.busiestYear) { times(it.value) }
    add("trip", UiTextAviation.RECORDS_LONGEST_TRIP, r.longestTrip) {
        val basis = if (it.basis == RecordDistanceBasis.GPS_RECORDED) UiTextAviation.RECORDS_BASIS_GPS else UiTextAviation.RECORDS_BASIS_ESTIMATE
        "${km(it.value)} · ${s.text(basis)}"
    }
}
