package io.tripventory.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.datetime.LocalDate
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToLong

internal data class RecordAirports(
    val entries: List<AirportSnapshotEntryDto> = emptyList(),
    val visited: Set<String> = emptySet(),
)

private data class RecordHistory(
    val flights: List<FlightActivityDto>,
    val dateOnlyFlights: List<DateOnlyFlightDto>,
    val types: List<AircraftTypeDto>,
    val timeline: List<VisitTimelineEntryDto>,
    val trips: List<RoadTripDto>,
    val observed: AchievementElevationExtremaDto?,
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
    countries: CountryProgressDto?,
    sights: List<SightCatalogItemDto>,
    readCache: OfflineReadCache,
    accountNamespace: String,
    aircraftTypeApi: AircraftTypeApi?,
    strings: UiStrings,
    refreshKey: Any? = null,
    travelDataApi: TravelDataApi? = null,
    roadTripApi: RoadTripApi? = null,
    onOpenEntity: ((AppRoute.EntityCard) -> Unit)? = null,
) {
    var history by remember(readCache, accountNamespace) { mutableStateOf<RecordHistory?>(null) }
    var loadedOnce by remember(readCache, accountNamespace) { mutableStateOf(false) }
    var refreshComplete by remember(readCache, accountNamespace) { mutableStateOf(false) }
    LaunchedEffect(readCache, accountNamespace, aircraftTypeApi, travelDataApi, roadTripApi, refreshKey) {
        refreshComplete = false
        val flown = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
        val dateOnly = readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())).orEmpty()
        var timeline = readCache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer())).orEmpty()
        var trips = readCache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer())).orEmpty()
        // Null is "unavailable" (never shown as 0 m); an extrema DTO with both sides null is a known-empty answer.
        var observed = readCache.load(OfflineReadCache.KEY_OBSERVED_ELEVATIONS, AchievementElevationExtremaDto.serializer())

        history = RecordHistory(flown, dateOnly, emptyList(), timeline, trips, observed)

        val types = cancellableRunCatching { aircraftTypeApi?.types().orEmpty() }.getOrDefault(emptyList())
        if (travelDataApi != null) {
            cancellableRunCatching { travelDataApi.listVisitTimeline() }.onSuccess {
                timeline = it
                readCache.save(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()), it)
            }
        }
        if (travelDataApi != null) {
            val fresh = cancellableRunCatching { travelDataApi.attractionElevationExtrema() }.getOrNull()
            if (fresh != null) {
                observed = fresh
                readCache.save(OfflineReadCache.KEY_OBSERVED_ELEVATIONS, AchievementElevationExtremaDto.serializer(), fresh)
            } else if (loadedOnce) {
                // The data changed (confirm/undo bumps the refresh key) and cannot be re-read: drop the copy instead of showing a stale feat.
                observed = null
                readCache.remove(OfflineReadCache.KEY_OBSERVED_ELEVATIONS)
            }
        }
        if (roadTripApi != null) {
            cancellableRunCatching { roadTripApi.list() }.onSuccess {
                trips = it
                readCache.save(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()), it)
            }
        }
        coroutineContext.ensureActive()
        history = RecordHistory(flown, dateOnly, types, timeline, trips, observed)
        loadedOnce = true
        refreshComplete = true
    }
    // Reuse the atlas projections. Catalogue hydration and country edits only recompute local records.
    val records = remember(history, airports, countries, sights, strings) {
        history?.let { data ->
            buildPersonalRecords(airports.entries, airports.visited, data.flights, data.types, countries, sights,
                data.timeline, data.trips, { roadTripDisplayName(it, strings) }, data.observed, data.dateOnlyFlights)
        }
    }
    val extras = remember(records, strings, existing) {
        records?.let { additionalRecords(recordTiles(it, strings), existing) }.orEmpty()
    }
    val period = if (lifetime) null else strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME)
    Column(Modifier.fillMaxWidth().testTag("personal-records")) {
        OverviewStatTiles(
            tiles, extras, period, onOpenEntity,
            Modifier.testTag(if (refreshComplete) "personal-records-data-settled" else "personal-records-data-loading"),
        )
    }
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
