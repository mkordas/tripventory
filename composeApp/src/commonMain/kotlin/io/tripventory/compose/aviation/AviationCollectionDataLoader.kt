package io.tripventory.compose.aviation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.tripventory.compose.AircraftTypeApi
import io.tripventory.compose.FlightHistoryAvailability
import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.PrivateHistoryProjection
import io.tripventory.shared.flight.AviationEvidence
import io.tripventory.compose.airlineDepartureDate
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.briefingHistoryWasDenied
import io.tripventory.compose.story.LocalStoryScope
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.flight.AircraftCatalogEntry
import io.tripventory.shared.flight.AircraftCollectionBuilder
import io.tripventory.shared.flight.AircraftFamilyProgress
import io.tripventory.shared.flight.AviationAlbumProgress
import io.tripventory.shared.flight.AviationAlbums
import io.tripventory.shared.flight.AviationCollectionSummary
import io.tripventory.shared.flight.CollectedAircraftRecord
import io.tripventory.shared.flight.CollectedAirlineRecord
import io.tripventory.shared.flight.RichFlownFlight
import io.tripventory.shared.flight.toCatalogEntry
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.ListSerializer

/** Unified, offline-capable snapshot backing Flights Collection, Aircraft Passport, and Explore aviation shelves. */
internal data class AviationCollectionState(
    val loading: Boolean = true,
    val denied: Boolean = false,
    val historyUnavailable: Boolean = false,
    val authoritativeFlights: Map<String, AviationRowIdentity> = emptyMap(),
    val catalogueAvailable: Boolean = false,
    val catalogEntries: List<AircraftCatalogEntry> = emptyList(),
    val catalogByIcao: Map<String, AircraftCatalogEntry> = emptyMap(),
    val flownFlights: List<RichFlownFlight> = emptyList(),
    val aircraftRecords: List<CollectedAircraftRecord> = emptyList(),
    val aircraftRecordsByIcao: Map<String, CollectedAircraftRecord> = emptyMap(),
    val families: List<AircraftFamilyProgress> = emptyList(),
    val airlines: List<CollectedAirlineRecord> = emptyList(),
    val airports: List<AirportSnapshotEntryDto> = emptyList(),
    val airportsByIata: Map<String, AirportSnapshotEntryDto> = emptyMap(),
    val visitedAirportIds: Set<String> = emptySet(),
    val aircraftAlbums: List<AviationAlbumProgress> = emptyList(),
    val airportAlbums: List<AviationAlbumProgress> = emptyList(),
    val summary: AviationCollectionSummary = AviationCollectionSummary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
) {
    val allAlbums: List<AviationAlbumProgress> get() = aircraftAlbums + airportAlbums
}

/** Shared loader reusing cached flights, date-only flights, aircraft types cache, and local airport snapshot. */
@Composable
internal fun rememberAviationCollectionState(
    airportCatalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    aircraftTypeApi: AircraftTypeApi?,
    refreshKey: Any? = null,
    historyAvailability: FlightHistoryAvailability,
    historyAllowed: Boolean,
): AviationCollectionState {
    val disconnected by OfflineMode.disconnected.collectAsState()
    val airportRevision by airportCatalogue.revision.collectAsState()
    val login = LocalStoryScope.current
    fun ownerCurrent() = login?.current() != false
    val privateFrame = privateHistoryFrame(readCache, aviationHistoryScopes)
    // Shared history writes also wake collection readers when empty rows do not change savedFlights.
    val historyRevision by readCache.travelFilmHistoryRevision.collectAsState()
    val denied = privateFrame.denied || briefingHistoryWasDenied(readCache) || !ownerCurrent()
    val inputKey = listOf(airportRevision, refreshKey, disconnected, privateFrame.key,
        denied, historyAvailability, historyAllowed, login, historyRevision)
    // A changed source, login or authority may not continue displaying an old
    // earned count during the next asynchronous lookup.
    var projection by remember(readCache, airportCatalogue, outbox, aircraftTypeApi, inputKey) {
        mutableStateOf<PrivateHistoryProjection<AviationCollectionState>?>(null)
    }
    var unavailable by remember(readCache, inputKey) { mutableStateOf(false) }
    val gate = aviationHistoryGate(historyAvailability, historyAllowed, denied)
    LaunchedEffect(readCache, airportCatalogue, outbox, aircraftTypeApi, inputKey) {
        if (gate != AviationHistoryGate.ALLOWED || !ownerCurrent()) return@LaunchedEffect
        val history = loadAviationFlightHistory(readCache, ::ownerCurrent)
        if (history == null) {
            unavailable = true
            return@LaunchedEffect
        }
        val selected = authoritativeAviationRows(history.timed, history.dated)
        if (selected == null) {
            // Equal-version contradictory rows cannot establish lifetime totals.
            unavailable = true
            return@LaunchedEffect
        }
        val stamp = history.stamp
        cancellableRunCatching { FlightReferenceNames.ensureLoaded() }
        if (!history.currentFor(readCache, ::ownerCurrent)) return@LaunchedEffect
        val airports = cancellableRunCatching { airportCatalogue.all() }.getOrDefault(emptyList())
        if (!history.currentFor(readCache, ::ownerCurrent)) return@LaunchedEffect
        val airportsByIata = airports
            .filter { it.iataCode.isNotBlank() }
            .groupBy { it.iataCode.trim().uppercase() }
            .mapNotNull { (code, matches) -> matches.distinctBy { it.geoEntityId }.singleOrNull()?.let { code to it } }.toMap()


        val cachedTypes = readCache.load(OfflineReadCache.KEY_AIRCRAFT_TYPES, ListSerializer(AircraftTypeDto.serializer())).orEmpty()
        val types = if (!disconnected && aircraftTypeApi != null) {
            cancellableRunCatching { aircraftTypeApi.types() }.getOrNull()?.takeIf { it.isNotEmpty() }?.also { fresh ->
                if (fresh.isNotEmpty()) {
                    readCache.save(OfflineReadCache.KEY_AIRCRAFT_TYPES, ListSerializer(AircraftTypeDto.serializer()), fresh)
                }
            } ?: cachedTypes
        } else cachedTypes

        currentCoroutineContext().ensureActive()
        if (!history.currentFor(readCache, ::ownerCurrent)) return@LaunchedEffect
        val catalogEntries = types.map { it.toCatalogEntry() }
        val catalogByIcao = catalogEntries.associateBy { it.icao }

        val timedFlights = selected.timed
            .filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
            .map { dto ->
                val depLocal = (dto.actualDeparture ?: dto.flight.scheduledDeparture).localDateTime
                val depDate = airlineDepartureDate(depLocal)
                val dest = AviationEvidence.destination(dto.status, dto.actualDestinationIata, dto.flight.destinationIata)
                val era = AviationEvidence.carrier(
                    dto.flight.operatingCarrierCode?.takeIf(String::isNotBlank) ?: dto.flight.marketingCarrierCode, depDate?.year,
                )
                RichFlownFlight(
                    flightId = dto.id,
                    typeCode = dto.flight.aircraftTypeCode,
                    departureUtc = (dto.actualDeparture ?: dto.flight.scheduledDeparture).instantUtc,
                    elapsedMinutes = dto.actualDeparture?.let { departure ->
                        dto.actualArrival?.let { arrival ->
                            runCatching {
                                (kotlin.time.Instant.parse(arrival.instantUtc) -
                                    kotlin.time.Instant.parse(departure.instantUtc)).inWholeMinutes
                            }.getOrNull()?.takeIf { it > 0L }
                        }
                    },
                    registration = dto.actualAircraftRegistration,
                    originIata = dto.flight.originIata,
                    destinationIata = dest,
                    airlineCode = era?.code,
                    airlineName = era?.name,
                    carrierEra = era,
                    flownDate = depLocal.take(10).takeIf { it.length == 10 },
                )
            }

        val dateOnlyFlights = selected.dated
            .filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
            .map { dto ->
                val depLocal = dto.departureDate ?: dto.departureSpanStart
                val depDate = airlineDepartureDate(depLocal)
                val dest = AviationEvidence.destination(dto.status, dto.actualDestinationIata, dto.destinationIata)
                val era = AviationEvidence.carrier(
                    dto.carrierCode, depDate?.year,
                )
                RichFlownFlight(
                    flightId = dto.id,
                    typeCode = null,
                    registration = null,
                    originIata = dto.originIata,
                    destinationIata = dest,
                    airlineCode = era?.code,
                    airlineName = era?.name,
                    carrierEra = era,
                    flownDate = dto.departureDate?.take(10)?.takeIf { it.length == 10 },
                )
            }

        fun canonical(raw: String?): String? {
            val code = raw?.trim()?.uppercase()?.takeIf(String::isNotEmpty) ?: return null
            val alias = io.tripventory.shared.offline.airports.AirportIataAliases.target(code) ?: return code
            val airport = airportsByIata[alias.iata] ?: return null
            if (airports.any { it.iataCode == code && it.geoEntityId != airport.geoEntityId }) return null
            return alias.iata.takeIf { alias.matches(airport.iataCode, airport.icaoCode, airport.lifecycleStatus) }
        }
        val allFlown = (timedFlights + dateOnlyFlights).map { f ->
            val origin = canonical(f.originIata)
            val destination = canonical(f.destinationIata)
            val start = origin?.let { airportsByIata[it] }
            val end = destination?.let { airportsByIata[it] }
            val distance = if (start != null && end != null) runCatching {
                io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(
                    io.tripventory.shared.domain.GeoCoordinate(requireNotNull(start.latitude), requireNotNull(start.longitude)),
                    io.tripventory.shared.domain.GeoCoordinate(requireNotNull(end.latitude), requireNotNull(end.longitude)),
                )
            }.getOrNull() else null
            f.copy(originIata = origin, destinationIata = destination, distanceKm = distance)
        }
        // Do not award ownership for queued writes. Resolve each physical endpoint once.
        val visitedIds = io.tripventory.shared.offline.airports.VisitedAirports.ids(
            airports, allFlown.map { f ->
                io.tripventory.shared.offline.airports.FlightEndpoints(
                    "COMPLETED", f.originIata.orEmpty(), f.destinationIata.orEmpty(),
                )
            }, emptySet(),
        ).intersect(airportsByIata.values.mapTo(hashSetOf()) { it.geoEntityId })
        val records = AircraftCollectionBuilder.buildRecords(allFlown, catalogByIcao, airportsByIata)
        val recordsByIcao = records.associateBy { it.typeCode }
        val families = AircraftCollectionBuilder.buildFamilies(catalogEntries, recordsByIcao)
        val airlines = AircraftCollectionBuilder.buildAirlines(allFlown)
        val collectedIcaos = records.mapTo(linkedSetOf()) { it.typeCode }
        val aircraftAlbums = AviationAlbums.buildAircraftAlbums(catalogEntries, collectedIcaos)
        val airportAlbums = AviationAlbums.buildAirportAlbums(airports, visitedIds)
        val summary = AircraftCollectionBuilder.buildSummary(allFlown, records, airlines, aircraftAlbums + airportAlbums)
            .copy(distinctAirports = visitedIds.size)

        currentCoroutineContext().ensureActive()
        val state = AviationCollectionState(
            loading = false,
            authoritativeFlights = selected.identities(),
            catalogueAvailable = catalogEntries.isNotEmpty(),
            catalogEntries = catalogEntries,
            catalogByIcao = catalogByIcao,
            flownFlights = allFlown,
            aircraftRecords = records,
            aircraftRecordsByIcao = recordsByIcao,
            families = families,
            airlines = airlines,
            airports = airports,
            airportsByIata = airportsByIata,
            visitedAirportIds = visitedIds,
            aircraftAlbums = aircraftAlbums,
            airportAlbums = airportAlbums,
            summary = summary,
        )
        val next = PrivateHistoryProjection(readCache, stamp, state)
        if (history.currentFor(readCache, ::ownerCurrent) &&
            next.visible(readCache, aviationHistoryScopes) != null) projection = next
    }

    if (gate == AviationHistoryGate.DENIED || briefingHistoryWasDenied(readCache) || !ownerCurrent()) {
        return AviationCollectionState(loading = false, denied = true)
    }
    if (gate == AviationHistoryGate.INCOMPLETE || unavailable) {
        return AviationCollectionState(loading = false, historyUnavailable = true)
    }
    if (gate != AviationHistoryGate.ALLOWED) return AviationCollectionState(loading = true)
    return projection?.visible(readCache, aviationHistoryScopes) ?: AviationCollectionState(loading = true)
}

internal fun availabilityLabelKey(raw: String): String = when (raw.uppercase()) {
    "SCHEDULED_PASSENGER" -> UiTextAviationCollection.AVAIL_SCHEDULED
    "LIMITED_PASSENGER" -> UiTextAviationCollection.AVAIL_LIMITED
    "CHARTER" -> UiTextAviationCollection.AVAIL_CHARTER
    "SPECIAL_EXPERIENCE" -> UiTextAviationCollection.AVAIL_SPECIAL
    "HISTORICAL" -> UiTextAviationCollection.AVAIL_HISTORICAL
    "NON_PASSENGER" -> UiTextAviationCollection.AVAIL_NON_PASSENGER
    else -> UiTextAviationCollection.AVAIL_UNKNOWN
}
