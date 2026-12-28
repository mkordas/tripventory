package io.tripventory.compose.aviation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.tripventory.compose.AircraftTypeApi
import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.PrivateHistoryProjection
import io.tripventory.compose.airlineBrandCode
import io.tripventory.compose.airlineDepartureDate
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.loadVisitedAirportIds
import io.tripventory.compose.privateFlightProjectionKeys
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.shared.api.AircraftTypeDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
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
): AviationCollectionState {
    val disconnected by OfflineMode.disconnected.collectAsState()
    val airportRevision by airportCatalogue.revision.collectAsState()
    val privateFrame = privateHistoryFrame(readCache, privateFlightProjectionKeys)
    var projection by remember(readCache, airportCatalogue, outbox) {
        mutableStateOf<PrivateHistoryProjection<AviationCollectionState>?>(null)
    }

    LaunchedEffect(
        airportCatalogue,
        airportRevision,
        readCache,
        outbox,
        aircraftTypeApi,
        refreshKey,
        disconnected,
        privateFrame.key,
        privateFrame.denied,
    ) {
        if (privateFrame.denied || privateFlightProjectionKeys.any(readCache::privateReadDenied)) {
            projection = null
            return@LaunchedEffect
        }
        val stamp = readCache.privateReadRevocations.value
        FlightReferenceNames.ensureLoaded()
        val airports = cancellableRunCatching { airportCatalogue.all() }.getOrDefault(emptyList())
        val airportsByIata = airports
            .filter { it.iataCode.isNotBlank() }
            .groupBy { it.iataCode.trim().uppercase() }
            .mapValues { (_, list) -> list.firstOrNull { it.lifecycleStatus != "CLOSED" } ?: list.first() }
        val visitedIds = cancellableRunCatching { loadVisitedAirportIds(airports, readCache, outbox) }.getOrDefault(emptySet())

        val cachedTypes = readCache.load(OfflineReadCache.KEY_AIRCRAFT_TYPES, ListSerializer(AircraftTypeDto.serializer())).orEmpty()
        val types = if (!disconnected && aircraftTypeApi != null) {
            cancellableRunCatching { aircraftTypeApi.types() }.getOrNull()?.also { fresh ->
                if (fresh.isNotEmpty()) {
                    readCache.save(OfflineReadCache.KEY_AIRCRAFT_TYPES, ListSerializer(AircraftTypeDto.serializer()), fresh)
                }
            } ?: cachedTypes
        } else cachedTypes

        val catalogEntries = types.map { it.toCatalogEntry() }
        val catalogByIcao = catalogEntries.associateBy { it.icao }

        val timedFlights = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
            .filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
            .map { dto ->
                val depLocal = (dto.actualDeparture ?: dto.flight.scheduledDeparture).localDateTime
                val depDate = airlineDepartureDate(depLocal)
                val dest = dto.actualDestinationIata?.takeIf { dto.status == "DIVERTED" } ?: dto.flight.destinationIata
                val code = airlineBrandCode(dto.flight.operatingCarrierCode ?: dto.flight.marketingCarrierCode, dto.flight.flightNumber)
                val resolvedAirline = code?.let { FlightReferenceNames.airlineIdentity(it, dto.flight.flightNumber, depDate) }
                RichFlownFlight(
                    flightId = dto.id,
                    typeCode = dto.flight.aircraftTypeCode,
                    registration = dto.actualAircraftRegistration,
                    originIata = dto.flight.originIata,
                    destinationIata = dest,
                    airlineCode = resolvedAirline?.code ?: code,
                    airlineName = resolvedAirline?.name ?: code,
                    flownDate = depLocal.take(10).takeIf { it.length == 10 },
                )
            }

        val dateOnlyFlights = readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())).orEmpty()
            .filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
            .map { dto ->
                val depLocal = dto.departureDate ?: dto.departureSpanStart
                val depDate = airlineDepartureDate(depLocal)
                val dest = dto.actualDestinationIata?.takeIf { dto.status == "DIVERTED" } ?: dto.destinationIata
                val code = airlineBrandCode(dto.carrierCode, dto.flightNumber.orEmpty())
                val resolvedAirline = code?.let { FlightReferenceNames.airlineIdentity(it, dto.flightNumber.orEmpty(), depDate) }
                RichFlownFlight(
                    flightId = dto.id,
                    typeCode = null,
                    registration = null,
                    originIata = dto.originIata,
                    destinationIata = dest,
                    airlineCode = resolvedAirline?.code ?: code,
                    airlineName = resolvedAirline?.name ?: code,
                    flownDate = dto.departureDate?.take(10)?.takeIf { it.length == 10 },
                )
            }

        val allFlown = timedFlights + dateOnlyFlights
        val records = AircraftCollectionBuilder.buildRecords(allFlown, catalogByIcao, airportsByIata)
        val recordsByIcao = records.associateBy { it.typeCode }
        val families = AircraftCollectionBuilder.buildFamilies(catalogEntries, recordsByIcao)
        val airlines = AircraftCollectionBuilder.buildAirlines(allFlown)
        val collectedIcaos = records.mapTo(linkedSetOf()) { it.typeCode }
        val aircraftAlbums = AviationAlbums.buildAircraftAlbums(catalogEntries, collectedIcaos)
        val airportAlbums = AviationAlbums.buildAirportAlbums(airports, visitedIds)
        val summary = AircraftCollectionBuilder.buildSummary(allFlown, records, airlines, aircraftAlbums + airportAlbums)

        currentCoroutineContext().ensureActive()
        val state = AviationCollectionState(
            loading = false,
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
        if (next.visible(readCache, privateFlightProjectionKeys) != null) projection = next
    }

    return projection?.visible(readCache, privateFlightProjectionKeys) ?: AviationCollectionState(loading = true)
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
