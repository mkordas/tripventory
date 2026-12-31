package io.tripventory.compose.autopilot

import io.tripventory.compose.FlightApi
import io.tripventory.compose.autovisit.AutoVisitArrival
import io.tripventory.compose.autovisit.AutoVisitSuggestion
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.autopilot.ActiveFlightGeoWindow
import io.tripventory.shared.autopilot.AirportGeoRef
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotRecordsSummary
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.DailyRecap
import io.tripventory.shared.autopilot.LiveTripScoreSummary
import io.tripventory.shared.autopilot.LiveTripScoringEngine
import io.tripventory.shared.autopilot.LocalPrivacyZone
import io.tripventory.shared.autopilot.PlaceGeoRef
import io.tripventory.shared.autopilot.PlannedFlightWindow
import io.tripventory.shared.autopilot.RadarCandidate
import io.tripventory.shared.autopilot.RadarFilter
import io.tripventory.shared.autopilot.RegionalCoverageReport
import io.tripventory.shared.autopilot.TravelRadarEngine
import io.tripventory.shared.autopilot.TripRecapAndCoverageEngine
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue

internal data class LoadedOfflineCatalogues(
    val airportRefs: List<AirportGeoRef>,
    val allPlaces: List<PlaceSnapshotEntryDto>,
    val placesById: Map<String, PlaceSnapshotEntryDto>,
    val placeRefs: List<PlaceGeoRef>,
    val plannedFlights: List<PlannedFlightWindow>,
    val flightWindows: List<ActiveFlightGeoWindow>
)

internal data class DerivedPanelsOutput(
    val nearbyCandidates: List<RadarCandidate>,
    val discoveries: List<ConfirmedDiscoveryFact>,
    val bestDiscovery: ConfirmedDiscoveryFact?,
    val pendingUndoRetryIds: Set<String>,
    val scoreSummary: LiveTripScoreSummary,
    val records: AutopilotRecordsSummary,
    val dailyRecaps: List<DailyRecap>,
    val coverageReport: RegionalCoverageReport?
)

/**
 * Pure catalogue loading & cached derived-panel computation extracted from
 * `AutopilotAccountController` to keep controller files well under 48 KB.
 */
internal class AutopilotPanelComputer(
    private val airportCatalogue: AirportOfflineCatalogue,
    private val placeCatalogue: PlaceOfflineCatalogue,
    private val flightApi: FlightApi,
    private val scoringEngine: LiveTripScoringEngine,
    private val recapEngine: TripRecapAndCoverageEngine,
    private val radarEngine: TravelRadarEngine,
    private val discoveryProjector: AutopilotDiscoveryProjector
) {
    private var candidateCatalogue: List<PlaceSnapshotEntryDto>? = null
    private var candidateSeen = emptySet<String>()
    private var candidateWants = emptySet<String>()
    private var cachedCandidates = emptyList<RadarCandidate>()

    suspend fun loadCatalogues(): LoadedOfflineCatalogues {
        val airportRefs = runCatching {
            airportCatalogue.all().mapNotNull { a ->
                val lat = a.latitude
                val lon = a.longitude
                if (lat != null && lon != null) AirportGeoRef(a.iataCode, lat, lon) else null
            }
        }.getOrDefault(emptyList())
        val allPlaces = runCatching { placeCatalogue.all() }.getOrDefault(emptyList())
        val placesById = allPlaces.associateBy { it.geoEntityId }
        val placeRefs = allPlaces.mapNotNull { p ->
            val lat = p.latitude
            val lon = p.longitude
            if (lat != null && lon != null) {
                PlaceGeoRef(p.geoEntityId, lat, lon, p.categoryCode?.contains("PARK", ignoreCase = true) == true)
            } else null
        }
        val plannedFlights = runCatching {
            val byIata = airportRefs.associateBy { it.iata }
            flightApi.myFlights().mapNotNull { f ->
                val depMs = parseInstantMs(f.actualDeparture?.instantUtc ?: f.flight.scheduledDeparture.instantUtc) ?: return@mapNotNull null
                val arrMs = parseInstantMs(f.actualArrival?.instantUtc ?: f.flight.scheduledArrival.instantUtc) ?: return@mapNotNull null
                val dep = byIata[f.flight.originIata]
                val arr = byIata[f.actualDestinationIata ?: f.flight.destinationIata]
                PlannedFlightWindow(
                    segmentId = f.id,
                    departureIata = f.flight.originIata,
                    departureLat = dep?.latitude ?: 0.0,
                    departureLon = dep?.longitude ?: 0.0,
                    arrivalIata = f.actualDestinationIata ?: f.flight.destinationIata,
                    arrivalLat = arr?.latitude ?: 0.0,
                    arrivalLon = arr?.longitude ?: 0.0,
                    scheduledDepartureMs = depMs,
                    scheduledArrivalMs = arrMs,
                    status = f.status
                )
            }
        }.getOrDefault(emptyList())
        val flightWindows = plannedFlights.filterNot {
            it.status in setOf("CANCELLED", "DIVERTED", "UNCONFIRMED")
        }.map {
            ActiveFlightGeoWindow(it.segmentId, it.scheduledDepartureMs, it.scheduledArrivalMs, it.departureIata, it.arrivalIata)
        }
        return LoadedOfflineCatalogues(airportRefs, allPlaces, placesById, placeRefs, plannedFlights, flightWindows)
    }

    fun compute(
        trip: RoadTripDto?,
        curSegs: List<AutopilotSegment>,
        curSamples: List<AutopilotSample>,
        allPlaces: List<PlaceSnapshotEntryDto>,
        placesById: Map<String, PlaceSnapshotEntryDto>,
        explore: ExploreState,
        arrivals: List<AutoVisitArrival>,
        suggestions: List<AutoVisitSuggestion>,
        suppressedIds: Set<String>,
        privacyZones: List<LocalPrivacyZone>,
        packCountries: Set<String>,
        trips: List<RoadTripDto>,
        currentMode: AutopilotMode,
        nowMs: Long
    ): DerivedPanelsOutput {
        val activeWantIds = explore.wantEpisodesByPlace.filterValues { eps -> eps.any { it.isOpen } }.keys
        val anchor = curSamples.lastOrNull { sample ->
            privacyZones.none { it.contains(sample.latitude, sample.longitude) } &&
                curSegs.none {
                    it.isPrivate && (sample.sequenceNo in it.startSequenceNo..it.endSequenceNo ||
                        sample.epochMillis in it.startEpochMillis..it.endEpochMillis)
                }
        }
        val lifetimeSeenIds = explore.footprintBeenIds + arrivals.map { it.placeId }
        if (candidateCatalogue !== allPlaces || candidateSeen != lifetimeSeenIds || candidateWants != activeWantIds) {
            cachedCandidates = allPlaces.mapNotNull { p ->
                val lat = p.latitude ?: return@mapNotNull null
                val lon = p.longitude ?: return@mapNotNull null
                RadarCandidate(
                    p.geoEntityId, p.name, lat, lon, p.categoryCode ?: p.entityType,
                    p.explore?.publishedScore?.score?.totalTenThousandths?.div(10_000.0),
                    p.geoEntityId in lifetimeSeenIds, p.geoEntityId in activeWantIds
                )
            }
            candidateCatalogue = allPlaces
            candidateSeen = lifetimeSeenIds
            candidateWants = activeWantIds.toSet()
        }
        val candidates = cachedCandidates
        val nearby = if (anchor != null) {
            radarEngine.filter(candidates, anchor.latitude, anchor.longitude, currentMode, nowMs, RadarFilter(maxDistanceKm = 120.0))
                .map { it.first }.take(40)
        } else {
            candidates.sortedByDescending { it.score ?: -1.0 }.take(20)
        }
        val projected = discoveryProjector.project(trip, curSegs, placesById, explore, arrivals, suggestions, suppressedIds, candidates, packCountries, trips)
        return DerivedPanelsOutput(
            nearbyCandidates = nearby,
            discoveries = projected.discoveries,
            bestDiscovery = projected.bestDiscovery,
            pendingUndoRetryIds = discoveryProjector.pendingUndoRetries(),
            scoreSummary = scoringEngine.scoreTrip(projected.discoveries),
            records = scoringEngine.computeRecords(curSegs, projected.discoveries),
            dailyRecaps = recapEngine.buildDays(curSegs, projected.discoveries, curSamples),
            coverageReport = projected.coverageReport
        )
    }
}
