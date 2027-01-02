package io.tripventory.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.tripventory.compose.story.LocalStoryScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import io.tripventory.shared.api.AchievementElevationExtremaDto
import io.tripventory.shared.api.AchievementElevationExtremeDto
import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.DateOnlyFlightDto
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
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.compose.UnvisitedTimelineReader
import kotlinx.coroutines.async
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.datetime.LocalDate
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlin.math.roundToLong

internal data class RecordAirports(
    val entries: List<AirportSnapshotEntryDto> = emptyList(),
    val visited: Set<String> = emptySet(),
)

/** A known empty lane is evidence; a missing lane is not an all-time history. */
internal data class RecordFlightHistory(
    val timed: List<FlightActivityDto>?,
    val dateOnly: List<DateOnlyFlightDto>?,
) {
    val complete: Boolean get() = timed != null && dateOnly != null
}

// These lifetime records combine the two history lanes. Their pair authorization is
// independent of either lane's direct read and may remain denied during partial recovery.
internal val recordFlightScopes = privateFlightProjectionKeys + OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE
internal val recordAirportScopes = privateAirportHistoryKeys + OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE

internal fun readRecordFlightHistory(cache: OfflineReadCache): RecordFlightHistory {
    if (briefingHistoryWasDenied(cache)) return RecordFlightHistory(null, null)
    val stamp = cache.privateReadRevocations.value
    val history = RecordFlightHistory(
        cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())),
        cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())),
    )
    return history.takeIf {
        !briefingHistoryWasDenied(cache) && recordFlightScopes.all { key ->
            stamp.currentFor(cache.privateReadRevocations.value, key)
        }
    } ?: RecordFlightHistory(null, null)
}

private data class RecordHistory(
    val flights: List<FlightActivityDto>,
    val dateOnlyFlights: List<DateOnlyFlightDto>,
    val types: List<AircraftTypeDto>,
    val timeline: List<VisitTimelineEntryDto>,
    val trips: List<RoadTripDto>,
    val observed: AchievementElevationExtremaDto?,
    val initial: PrivateReadRevocations,
    val freshScopes: Map<String, PrivateReadRevocations>,
    val flightHistoryKnown: Boolean,
)

/**
 * Personal all-time records (TV-243, TV-280): airport & place extremes (including Highest), rarest country/airport/place/aircraft,
 * longest/shortest flight, most-flown route/aircraft/tail/airline, busiest month/year, and longest trip (GPS vs straight-line km).
 * Derived on the device from cached and refreshed travel data; a record without qualifying data is hidden (Tier E).
 */
@Composable
internal fun OverviewStatsWithRecords(
    tiles: List<StatTileSpec>,
    existing: Set<String>,
    lifetime: Boolean,
    airports: RecordAirports,
    airportStamp: PrivateReadRevocations?,
    countries: PrivateHistoryProjection<CountryProgressDto>?,
    sights: PrivateHistoryProjection<List<SightCatalogItemDto>>?,
    readCache: OfflineReadCache,
    accountNamespace: String,
    aircraftTypeApi: AircraftTypeApi?,
    strings: UiStrings,
    refreshKey: Any? = null,
    travelDataApi: TravelDataApi? = null,
    roadTripApi: RoadTripApi? = null,
    onOpenEntity: ((AppRoute.EntityCard) -> Unit)? = null,
    timelineReader: UnvisitedTimelineReader? = null,
) {
    val login = LocalStoryScope.current
    fun ownerCurrent() = login?.current() != false
    val recordApi = remember(login, travelDataApi) { travelDataApi?.let { if (login == null) it else login.reviewApi(it) } }
    val disconnected by OfflineMode.disconnected.collectAsState()
    val observedDenials by readCache.privateReadDenials.collectAsState()
    val observedRevocations by readCache.privateReadRevocations.collectAsState()
    val flightFrame = privateHistoryFrame(readCache, recordFlightScopes)
    val timelineFrame = privateHistoryFrame(readCache, listOf(OfflineReadCache.KEY_VISIT_TIMELINE))
    var history by remember(readCache, accountNamespace, login) { mutableStateOf<RecordHistory?>(null) }
    var loadedOnce by remember(readCache, accountNamespace, login) { mutableStateOf(false) }
    var refreshComplete by remember(readCache, accountNamespace, login) { mutableStateOf(false) }
    LaunchedEffect(readCache, accountNamespace, aircraftTypeApi, recordApi, roadTripApi, refreshKey, login,
        disconnected, flightFrame.key, flightFrame.denied, timelineFrame.key, timelineFrame.denied, timelineReader) {
        refreshComplete = false
        if (!ownerCurrent()) return@LaunchedEffect
        val initial = readCache.privateReadRevocations.value
        val freshScopes = mutableMapOf<String, PrivateReadRevocations>()
        fun <T> cached(key: String, serializer: KSerializer<T>): T? =
            readCache.load(key, serializer).takeUnless { readCache.privateReadDenied(key) }
        suspend fun <T : Any> refresh(key: String, serializer: KSerializer<T>, fallback: T?,
            discardOnFailure: Boolean = false, grantFresh: (suspend (Long, T) -> Boolean)? = null, fetch: suspend () -> T?): T? {
            val result = readRecordPrivateSource(readCache, key, serializer, fallback, discardOnFailure, initial.accountEpoch, grantFresh, ownerCurrent = ::ownerCurrent, fetch = fetch)
            result.freshRevocation?.let { freshScopes[key] = it }
            return result.value
        }
        val flightHistory = readRecordFlightHistory(readCache)
        val flown = flightHistory.timed.orEmpty()
        val dateOnly = flightHistory.dateOnly.orEmpty()
        var timeline = cached(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer())).orEmpty()
        var trips = cached(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer())).orEmpty()
        var observed = cached(OfflineReadCache.KEY_OBSERVED_ELEVATIONS, AchievementElevationExtremaDto.serializer())
        fun snapshot(types: List<AircraftTypeDto>) = RecordHistory(flown, dateOnly, types, timeline, trips,
            observed, initial, freshScopes.toMap(), flightHistory.complete)
        history = snapshot(emptyList())
        if (disconnected) {
            refreshComplete = true
            return@LaunchedEffect
        }
        // Elevation is an independent private source. A held visit timeline or
        // aircraft catalogue must not delay starting this read. The child belongs
        // to the current effect; its typed grant and account epoch are unchanged.
        val observedRead = recordApi?.let { api ->
            val retainCached = !loadedOnce
            val fallback = observed.takeIf { retainCached }
            async {
                readRecordPrivateSource(readCache, OfflineReadCache.KEY_OBSERVED_ELEVATIONS,
                    AchievementElevationExtremaDto.serializer(), fallback,
                    discardOnFailure = !retainCached, expectedAccountEpoch = initial.accountEpoch,
                    grantFresh = { attempt, value -> readCache.grantObservedElevations(attempt, value, ::ownerCurrent) },
                    ownerCurrent = ::ownerCurrent) {
                    api.attractionElevationExtrema()
                }
            }
        }
        val types = if (OfflineMode.disconnected.value) emptyList() else cancellableRunCatching { aircraftTypeApi?.types().orEmpty() }.getOrDefault(emptyList())
        if (recordApi != null) {
            val timelineKey = OfflineReadCache.KEY_VISIT_TIMELINE
            val timelineSerializer = ListSerializer(VisitTimelineEntryDto.serializer())
            timeline = if (timelineReader == null) {
                refresh(timelineKey, timelineSerializer, timeline, grantFresh = { attempt, value -> readCache.grantVisitTimeline(attempt, value, ::ownerCurrent) }) {
                    recordApi.listVisitTimeline()
                }.orEmpty()
            } else {
                val fresh = timelineReader.readAutomatic(initial, refreshExisting = true) { recordApi.listVisitTimeline() }
                currentCoroutineContext().ensureActive()
                val visible = fresh?.visible(readCache, listOf(timelineKey))
                if (visible != null && fresh != null) freshScopes[timelineKey] = fresh.stamp
                (visible ?: cached(timelineKey, timelineSerializer)).orEmpty()
            }
        }
        if (roadTripApi != null) {
            trips = refresh(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()), trips,
                grantFresh = { attempt, value -> readCache.grantRoadTrips(attempt, value, ::ownerCurrent) }) {
                if (login == null) roadTripApi.list() else login.recordRoadTrips(roadTripApi)
            }.orEmpty()
        }
        // Merge only after the parent has awaited the independently fenced read.
        // Do not share the mutable stamps map with the child coroutine.
        observedRead?.await()?.let { result ->
            currentCoroutineContext().ensureActive()
            observed = result.value
            result.freshRevocation?.let { freshScopes[OfflineReadCache.KEY_OBSERVED_ELEVATIONS] = it }
        }
        currentCoroutineContext().ensureActive()
        if (!ownerCurrent() || initial.accountEpoch != readCache.privateReadRevocations.value.accountEpoch) return@LaunchedEffect
        history = snapshot(types)
        loadedOnce = true
        refreshComplete = true
    }
    // Reuse independently stamped atlas sources without letting their fresh grant reauthorize another source.
    val denials = readCache.privateReadDenials.value.let { if (it == observedDenials) observedDenials else it }
    val revocations = readCache.privateReadRevocations.value.let { if (it == observedRevocations) observedRevocations else it }
    val countryData = countries?.visible(readCache, listOf(OfflineReadCache.KEY_COUNTRIES_PROGRESS))
    val sightData = sights?.visible(readCache, listOf(OfflineReadCache.KEY_TOP_SIGHTS)).orEmpty()
    val validAirportStamp = airportStamp?.takeUnless { briefingHistoryWasDenied(readCache) }?.takeIf { stamp ->
        recordAirportScopes.all { key -> key !in denials && stamp.currentFor(revocations, key) }
    }
    val projection = remember(history, airports, validAirportStamp, countryData, countries?.stamp, sightData, sights?.stamp, strings) {
        history?.let { data ->
            val stamps = data.freshScopes.toMutableMap()
            if (countryData != null) countries?.stamp?.let { stamps[OfflineReadCache.KEY_COUNTRIES_PROGRESS] = it }
            if (sightData.isNotEmpty()) sights?.stamp?.let { stamps[OfflineReadCache.KEY_TOP_SIGHTS] = it }
            PersonalRecordProjection(readCache, data.initial, stamps,
                buildPersonalRecords(airports.entries, airports.visited.takeIf { validAirportStamp != null }.orEmpty(),
                    data.flights, data.types, countryData, sightData, data.timeline, data.trips,
                    { roadTripDisplayName(it, strings) }, data.observed, data.dateOnlyFlights),
                flightHistoryKnown = data.flightHistoryKnown, airportInitial = validAirportStamp ?: data.initial)
        }
    }
    val records = projection?.takeIf { ownerCurrent() }?.visible(readCache, denials, revocations)
    val extras = remember(records, strings, existing) {
        records?.let { additionalRecords(recordTiles(it, strings), existing) }.orEmpty()
    }
    // The target may be public, but an obsolete private record must not remain actionable after a denial.
    val openCurrentRecord: ((AppRoute.EntityCard) -> Unit)? = onOpenEntity?.let { navigate -> { route: AppRoute.EntityCard ->
        val visible = projection?.visible(readCache, readCache.privateReadDenials.value, readCache.privateReadRevocations.value)
        if (ownerCurrent() && visible != null && recordTiles(visible, strings).any { AppRoutes.flightRecordSource(it.sourceId) == route }) navigate(route)
        Unit
    } }
    val period = if (lifetime) null else strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME)
    Column(Modifier.fillMaxWidth().testTag("personal-records")) {
        OverviewStatTiles(
            tiles, extras, period, openCurrentRecord,
            Modifier.testTag(if (refreshComplete) "personal-records-data-settled" else "personal-records-data-loading"),
        )
        io.tripventory.compose.wrapped.MotionShareAction(
            visible = io.tripventory.shared.domain.motion.MotionShareEligibility.personalRecords(records?.longestFlight != null),
            labelKey = io.tripventory.compose.wrapped.MotionShareLabels.RECORD,
            testTag = "records-share-video",
            launch = io.tripventory.compose.wrapped.recordStory(),
        )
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
    val flightHistoryKnown: Boolean,
    val airportInitial: PrivateReadRevocations = initial,
) {
    fun visible(owner: OfflineReadCache, denied: Set<String>, current: PrivateReadRevocations): PersonalRecords? {
        if (cache !== owner || initial.accountEpoch != current.accountEpoch) return null
        fun allowed(keys: List<String>, refreshed: Set<String> = emptySet()) = keys.all { key ->
            val stamp = if (key in refreshed) freshScopes[key] ?: initial else initial
            key !in denied && stamp.currentFor(current, key)
        }
        val pairAllowed = !briefingHistoryWasDenied(cache)
        val airport = pairAllowed && recordAirportScopes.all { key -> key !in denied && airportInitial.currentFor(current, key) }
        val flight = flightHistoryKnown && pairAllowed && allowed(recordFlightScopes)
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
    ownerCurrent: () -> Boolean = { true },
    fetch: suspend () -> T?,
): RecordSourceRead<T> {
    currentCoroutineContext().ensureActive()
    if (!ownerCurrent() || cache.privateReadRevocations.value.accountEpoch != expectedAccountEpoch) return RecordSourceRead(null)
    if (OfflineMode.disconnected.value) return RecordSourceRead(fallback.takeUnless { cache.privateReadDenied(key) })
    if (key == OfflineReadCache.KEY_VISIT_TIMELINE && cache.privateReadDenied(key)) return RecordSourceRead(null)
    val attempt = cache.beginPrivateRead(key)
    val result = cancellableRunCatching { fetch() }
    if ((key == OfflineReadCache.KEY_VISIT_TIMELINE || key == OfflineReadCache.KEY_OBSERVED_ELEVATIONS ||
            key == OfflineReadCache.KEY_TOP_SIGHTS || key == OfflineReadCache.KEY_ROAD_TRIPS) &&
        isAuthoritativeDenial(result.exceptionOrNull())) {
        // A definitive response from a current owner/attempt must survive loss of
        // the presentation waiter. Elevations and top sights are independent typed sources.
        val evict = if (key == OfflineReadCache.KEY_VISIT_TIMELINE) listOf(key, OfflineReadCache.KEY_VISITS) else listOf(key)
        withContext(NonCancellable) {
            if (ownerCurrent() && cache.privateReadRevocations.value.accountEpoch == expectedAccountEpoch && cache.currentPrivateRead(key, attempt))
                cache.resolvePrivateRead(key, attempt, false, evict)
        }
        return RecordSourceRead(null)
    }
    currentCoroutineContext().ensureActive()
    if (!ownerCurrent() || !cache.currentPrivateRead(key, attempt) || cache.privateReadRevocations.value.accountEpoch != expectedAccountEpoch) return RecordSourceRead(null)
    val fresh = result.getOrNull()
    if (fresh != null) {
        val granted = grantFresh?.invoke(attempt, fresh) ?: cache.resolvePrivateRead(key, attempt, true, listOf(key))
        if (!granted) return RecordSourceRead(null)
        currentCoroutineContext().ensureActive()
        if (!ownerCurrent() || !cache.currentPrivateRead(key, attempt) || cache.privateReadDenied(key)) return RecordSourceRead(null)
        val authorized = cache.privateReadRevocations.value
        if (grantFresh == null) cache.save(key, serializer, fresh)
        if (!ownerCurrent() || !cache.currentPrivateRead(key, attempt) || cache.privateReadDenied(key) ||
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
    observedElevations: AchievementElevationExtremaDto? = null,
    dateOnlyFlights: List<DateOnlyFlightDto> = emptyList(),
): PersonalRecords {
    val byIata = airports.groupBy { it.iataCode }.mapValues { (_, rows) -> rows.distinctBy { it.geoEntityId }.singleOrNull() }
    // A correction can temporarily appear in both cache lanes. Use the newest
    // authoritative version before filtering status, and never count both.
    val timedVersions = flights.associate { it.id to it.rowVersion }
    val historicalVersions = dateOnlyFlights.associate { it.id to it.rowVersion }
    fun coordinate(code: String): GeoCoordinate? =
        byIata[code]?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
    fun date(value: String?): LocalDate? = value?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val timed = flights.filter { a ->
        (historicalVersions[a.id]?.let { it <= a.rowVersion } != false) &&
            (a.status == "COMPLETED" || a.status == "DIVERTED")
    }.mapNotNull { a ->
        val destination = if (a.status == "DIVERTED") a.actualDestinationIata?.takeIf { it.isNotBlank() }
            else a.flight.destinationIata
        val departure = date(a.actualDeparture?.localDateTime) ?: date(a.flight.scheduledDeparture.localDateTime)
            ?: return@mapNotNull null
        RecordFlight(
            id = a.id, originId = a.flight.originIata, destinationId = destination.orEmpty(),
            originLabel = a.flight.originIata, destinationLabel = destination.orEmpty(),
            originCoordinate = coordinate(a.flight.originIata), destinationCoordinate = destination?.let(::coordinate),
            routeKnown = destination != null,
            year = departure.year, month = departure.monthNumber,
            aircraftType = a.flight.aircraftTypeCode, registration = a.actualAircraftRegistration,
            airline = a.flight.marketingCarrierCode ?: a.flight.operatingCarrierCode
        )
    }
    val untimed = dateOnlyFlights.filter { a ->
        (timedVersions[a.id]?.let { it < a.rowVersion } != false) &&
            (a.status == "COMPLETED" || a.status == "DIVERTED")
    }.mapNotNull { a ->
        val departure = when (a.timePrecision) {
            "DATE_ONLY" -> date(a.departureDate)
            "MONTH", "YEAR" -> {
                val start = date(a.departureSpanStart) ?: return@mapNotNull null
                val end = date(a.departureSpanEnd) ?: return@mapNotNull null
                val expected = if (a.timePrecision == "MONTH") WrappedSpan.month(start.year, start.monthNumber)
                    else WrappedSpan.year(start.year)
                start.takeIf { it == expected.start && end == expected.end }
            }
            else -> null
        } ?: return@mapNotNull null
        val destination = if (a.status == "DIVERTED") a.actualDestinationIata?.takeIf { it.isNotBlank() }
            else a.destinationIata
        RecordFlight(
            id = a.id, originId = a.originIata, destinationId = destination.orEmpty(),
            originLabel = a.originIata, destinationLabel = destination.orEmpty(),
            originCoordinate = coordinate(a.originIata), destinationCoordinate = destination?.let(::coordinate),
            routeKnown = destination != null,
            year = departure.year, month = departure.monthNumber.takeUnless { a.timePrecision == "YEAR" },
            airline = a.carrierCode,
        )
    }
    val flown = timed + untimed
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

/** Tags are bounded record categories; retain their focus identity for this grid lifetime. */
internal fun recordFocusRequesters(tags: List<String>, cache: MutableMap<String, FocusRequester>): Map<String, FocusRequester> =
    tags.associateWith { cache.getOrPut(it) { FocusRequester() } }

/** Tab order follows the displayed row order and never includes a non-link or unknown source. */
internal fun actionableRecordTags(tiles: List<RecordTileData>, navigationAvailable: Boolean): List<String> =
    if (!navigationAvailable) emptyList() else tiles.filter { AppRoutes.flightRecordSource(it.sourceId) != null }.map { it.tag }

// A calendar month in a specific year differs from Overview's aggregate month of year.
private val overviewEquivalents = mapOf(
    "longest-flight" to "overview-stat-longest",
    "shortest-flight" to "overview-stat-shortest",
    "route" to "overview-stat-top-route",
    "airline" to "overview-stat-top-airline",
    "rarest-airport" to "overview-stat-rarest-airport",
    "rarest-country" to "overview-stat-rarest",
)

internal fun coveredLifetimeStats(tags: List<String>, lifetime: Boolean, tied: Boolean): Set<String> = buildSet {
    // The airport catalogue always measures lifetime visits, even when the atlas shows one year.
    tags.filterTo(this) { lifetime || it == "overview-stat-rarest-airport" }
    if (tied && "overview-stat-longest" in this) add("overview-stat-shortest")
}

internal fun additionalRecords(tiles: List<RecordTileData>, existing: Set<String>) =
    tiles.filterNot { overviewEquivalents[it.tag] in existing }

internal data class RecordTileData(
    val tag: String, val label: String, val value: String, val note: String? = null,
    val sourceId: String? = null,
    val rarity: RarityTier? = null,
)

@Composable
internal fun RecordTile(
    spec: StatTileSpec,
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
    val row = Modifier.fillMaxSize()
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
    StatTile(spec, modifier, action, focused, open != null)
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
        // A faceted accessible badge conveys the tier without visible rarity labels.
        add(RecordTileData(tag, s.text(labelKey), e.label, sourceId = e.sourceId, rarity = e.tier))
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
