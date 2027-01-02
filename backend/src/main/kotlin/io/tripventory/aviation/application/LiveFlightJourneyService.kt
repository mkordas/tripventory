package io.tripventory.aviation.application

import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.aviation.domain.DateOnlyFlight
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.infrastructure.jdbc.ExpiredLiveFlightTrackException
import io.tripventory.aviation.infrastructure.jdbc.StoredLiveFlightTrack
import io.tripventory.common.NotFoundException
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.api.FlightJourneyAirportDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyPositionDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.journey.DistanceBasis
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.shared.flight.journey.FlightJourneyPhase
import io.tripventory.shared.flight.journey.LIVE_POSITION_FRESHNESS_SECONDS
import io.tripventory.shared.flight.journey.PositionSource
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** Persistence port for shared live flight tracks. */
interface LiveFlightTrackStore {
    fun findByKey(key: LiveFlightKey, includePoints: Boolean = true): StoredLiveFlightTrack?
    fun findProviderByKey(key: LiveFlightKey, providerCode: String, includePoints: Boolean = true): StoredLiveFlightTrack? =
        findByKey(key, includePoints)?.takeIf { it.providerCode == providerCode }
    fun deferPoll(
        track: StoredLiveFlightTrack,
        nextPollAfter: Instant?,
        trackingStopped: Boolean,
        attemptedAt: Instant = track.lastPolledAt,
    ): StoredLiveFlightTrack? =
        if (attemptedAt.isBefore(track.lastPolledAt) || track.trackingStopped) track
        else track.copy(lastPolledAt = attemptedAt, nextPollAfter = nextPollAfter, trackingStopped = trackingStopped)
    fun upsert(
        track: StoredLiveFlightTrack,
        newPoints: List<TrackPointSnapshot>,
    ): StoredLiveFlightTrack
}

/**
 * Cost-efficient, provider-independent Live Flight Journey service.
 * - Shares polled state and recorded trajectories across all users observing the same physical leg.
 * - Coalesces concurrent requests per canonical leg key via bounded striped locks to avoid duplicate upstream calls.
 * - Uses adaptive polling intervals based on flight phase and permanently stops polling after completion.
 * - Gracefully degrades to LAST_KNOWN or schedule ESTIMATED on provider outages without fabricating telemetry.
 */
@Service
class LiveFlightJourneyService(
    private val flightRepository: FlightActivityRepository,
    private val airportCatalog: AirportCatalog,
    private val trackStore: LiveFlightTrackStore,
    private val provider: LiveFlightTrackingProvider,
    private val metrics: MeterRegistry,
    private val clock: Clock,
    private val archive: PersonalFlightArchivePort? = null,
    private val detailTimes: FlightDetailTimes? = null,
) {
    companion object {
        val PRE_DEPARTURE_POLL_WINDOW: Duration = Duration.ofHours(3)
        val ACTIVE_TERMINAL_WINDOW: Duration = Duration.ofMinutes(30)
        const val POLL_PRE_DEPARTURE_SECONDS = 900
        const val POLL_ACTIVE_TERMINAL_SECONDS = 60
        const val POLL_CRUISE_SECONDS = 180
        const val POLL_BACKOFF_SECONDS = 120
        const val LOW_ALTITUDE_METERS = 3_000
        const val WINGBITS_BATCH_LIMIT = 25
        val WINGBITS_DELAY_GRACE: Duration = Duration.ofHours(3)
        private const val LOCK_STRIPES = 64
    }

    private val lockStripes = Array(LOCK_STRIPES) { Any() }

    fun getJourney(userId: UUID, flightId: UUID, download: Boolean = false, identify: Boolean = false): FlightJourneyDto {
        val now = clock.instant()
        metrics.counter("tripventory.flight.journey.requests").increment()

        val timed = flightRepository.findByIdForUser(userId, flightId)
        if (timed != null) {
            return if (download || identify) {
                val lock = lockStripes[Math.floorMod(flightId.hashCode(), LOCK_STRIPES)]
                synchronized(lock) { buildTimedJourney(timed, now, download, identify) }
            } else {
                buildTimedJourney(timed, now, false, false)
            }
        }
        val dateOnly = flightRepository.findDateOnlyByIdForUser(userId, flightId)
            ?: throw NotFoundException("Flight was not found")
        return buildDateOnlyJourney(dateOnly, now)
    }

    private fun buildDateOnlyJourney(flight: DateOnlyFlight, now: Instant): FlightJourneyDto {
        // The saved physical airport identity is authoritative even when IATA
        // was transferred to a different airport. Never substitute today's holder.
        val ids = flightRepository.journeyAirportIds(flight.userId, flight.id)
        val airports = ids?.let { airportCatalog.findForRarity(setOfNotNull(it.first, it.second, it.third)).associateBy(Airport::geoEntityId) }.orEmpty()
        val origin = if (ids == null) lookupAirport(flight.originIata) else airports[ids.first]
        val destination = if (ids == null) lookupAirport(flight.destinationIata) else airports[ids.second]
        val actual = ids?.third?.let { airports[it] }
        val originDto = origin?.toDto(flight.originIata)
        val destDto = destination?.toDto(flight.destinationIata)
        val target = if (flight.status == FlightStatus.DIVERTED) actual else destination
        val originCoord = origin?.coord()
        val destCoord = target?.coord()
        val isCancelled = flight.status == FlightStatus.CANCELLED
        val isDiverted = flight.status == FlightStatus.DIVERTED
        val totalKm = if (!isCancelled && originCoord != null && destCoord != null) {
            FlightDistanceCalculator.greatCircleKm(originCoord, destCoord)
        } else null

        val source = when {
            isCancelled -> PositionSource.UNAVAILABLE
            originCoord != null && destCoord != null -> PositionSource.ESTIMATED_HISTORICAL_ROUTE
            else -> PositionSource.UNAVAILABLE
        }
        val phase = when {
            isCancelled -> FlightJourneyPhase.CANCELLED
            isDiverted -> FlightJourneyPhase.DIVERTED
            else -> FlightJourneyPhase.LANDED
        }
        return FlightJourneyDto(
            flightId = flight.id.toString(),
            flightNumber = flight.flightNumber,
            status = flight.status.name,
            positionSource = source.name,
            phase = phase.name,
            providerCode = null,
            origin = originDto,
            destination = destDto,
            actualDestination = actual?.toDto(flight.actualDestinationIata),
            currentPosition = null,
            flownTrack = emptyList(),
            scheduledDepartureUtc = null,
            scheduledArrivalUtc = null,
            actualDepartureUtc = null,
            actualArrivalUtc = null,
            revisedDepartureUtc = null,
            revisedArrivalUtc = null,
            progress = FlightJourneyProgressDto(
                distanceTraveledKm = totalKm,
                distanceRemainingKm = 0.0.takeIf { totalKm != null },
                totalDistanceKm = totalKm,
                progressFraction = 1.0.takeIf { totalKm != null },
                distanceBasis = if (totalKm != null) DistanceBasis.SCHEDULE_ESTIMATE.name else DistanceBasis.UNAVAILABLE.name,
                estimatedArrivalUtc = null,
                arrivalDelayMinutes = null
            ),
            holdingPatternDetected = false,
            replayAvailable = !isCancelled && originCoord != null && destCoord != null,
            pollAfterSeconds = null,
            aircraftTypeCode = null,
            aircraftRegistration = null,
            evaluatedAtUtc = now.toString()
        )
    }

    private fun legKey(flight: FlightActivity): LiveFlightKey {
        val candidate = flight.candidate
        return LiveFlightKey(
            flightNumber = candidate.flightNumber.trim().uppercase(),
            departureDateUtc = candidate.scheduledDeparture.instant.atZone(ZoneOffset.UTC).toLocalDate(),
            originIata = candidate.originIata.uppercase(),
            destinationIata = candidate.destinationIata.uppercase(),
            scheduledDepartureAt = candidate.scheduledDeparture.instant
        )
    }

    // Only explicit requests are eligible. Never call the historical endpoint from this worker.
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 30_000L)
    fun resolveRequestedAircraft() {
        if (!provider.enabled || provider.providerCode != "WINGBITS") return
        val store = archive ?: return
        repeat(WINGBITS_BATCH_LIMIT) {
            val request = store.claimDue() ?: return
            val flight = flightRepository.findByIdForUser(request.owner, request.id) ?: return@repeat
            val key = legKey(flight)
            val now = clock.instant()
            val effectiveCutoff = flight.actualArrival?.instant
                ?: flight.candidate.scheduledArrival.instant.plus(WINGBITS_DELAY_GRACE)
            if (key.cacheKey() != request.leg || flight.status in setOf(FlightStatus.CANCELLED, FlightStatus.COMPLETED) ||
                flight.actualArrival != null || now < (flight.actualDeparture ?: flight.candidate.scheduledDeparture).instant ||
                now >= effectiveCutoff
            ) return@repeat
            val airportIds = flightRepository.journeyAirportIds(request.owner, request.id)
            if (airportIds != null) {
                val expectedIds = setOfNotNull(airportIds.first, airportIds.second, airportIds.third)
                if (!airportCatalog.findForRarity(expectedIds).map(Airport::geoEntityId).containsAll(expectedIds)) return@repeat
            }
            if (store.boundAircraft(request.id, request.owner, request.leg) != null ||
                !store.reserve(request.id, "bind|${request.leg}")
            ) return@repeat
            val hex = provider.resolveAircraft(key) ?: return@repeat
            store.bind(request.id, request.owner, request.leg, hex)
        }
    }

    private fun buildTimedJourney(flight: FlightActivity, now: Instant, download: Boolean, identify: Boolean): FlightJourneyDto {
        val candidate = flight.candidate
        // Prefer physical airport UUIDs persisted on the flight so transferred/retired historical IATA codes stay exact.
        val airportIds = flightRepository.journeyAirportIds(flight.userId, flight.id)
        val physicalAirports = airportIds?.let {
            airportCatalog.findForRarity(setOfNotNull(it.first, it.second, it.third)).associateBy(Airport::geoEntityId)
        }.orEmpty()
        val origin = if (airportIds == null) lookupAirport(candidate.originIata) else physicalAirports[airportIds.first]
        val scheduledDest = if (airportIds == null) lookupAirport(candidate.destinationIata) else physicalAirports[airportIds.second]
        val storedActualDest = airportIds?.third?.let { physicalAirports[it] }
        val unresolvedPhysicalAirport = airportIds != null &&
            (origin == null || scheduledDest == null || (airportIds.third != null && storedActualDest == null))
        val effectiveDep = flight.actualDeparture?.instant ?: candidate.scheduledDeparture.instant
        val effectiveArr = flight.actualArrival?.instant ?: candidate.scheduledArrival.instant
        val trackableNumber = candidate.flightNumber.isNotBlank() &&
            !candidate.flightNumber.equals("UNKNOWN", ignoreCase = true)
        val canTrack = provider.providerCode != "WINGBITS" && provider.enabled &&
            flight.status != FlightStatus.CANCELLED && trackableNumber && !unresolvedPhysicalAirport

        val key = legKey(flight)

        val finished = flight.status != FlightStatus.CANCELLED &&
            (flight.status == FlightStatus.COMPLETED || flight.actualArrival?.instant?.let { !it.isAfter(now) } == true)
        val leg = key.cacheKey() + "|" + flight.actualDestinationIata.orEmpty()
        var saved = if (finished) archive?.read(flight.id, flight.userId, leg) else null
        var state = "NONE"
        val wingbits = provider.enabled && provider.providerCode == "WINGBITS"
        val bindingKey = key.cacheKey()
        if (wingbits && archive != null && !finished && trackableNumber && !unresolvedPhysicalAirport &&
            flight.status != FlightStatus.CANCELLED &&
            now < effectiveArr && effectiveDep < effectiveArr) {
            state = when {
                archive.boundAircraft(flight.id, flight.userId, bindingKey) != null -> "LINKED"
                archive.scheduled(flight.id, flight.userId, bindingKey) -> "QUEUED"
                now < effectiveDep && !identify -> "CAN_QUEUE"
                now < effectiveDep -> {
                    val due = effectiveDep.plus(Duration.between(effectiveDep, effectiveArr).dividedBy(2))
                    archive.schedule(flight.id, flight.userId, bindingKey, due)
                    "QUEUED"
                }
                !identify -> "LINK_AVAILABLE"
                !archive.reserve(flight.id, "bind|$bindingKey") -> "LIMIT"
                else -> provider.resolveAircraft(key)?.let { hex ->
                    archive.bind(flight.id, flight.userId, bindingKey, hex)
                    "LINKED"
                } ?: "UNAVAILABLE"
            }
        }
        if (download && finished && saved == null) {
            val store = archive
            val target = if (airportIds?.third != null) {
                storedActualDest
            } else {
                flight.actualDestinationIata?.let(::lookupAirport) ?: scheduledDest
            }
            state = when {
                unresolvedPhysicalAirport || !trackableNumber || origin?.icaoCode == null || target?.icaoCode == null ||
                    (flight.status == FlightStatus.DIVERTED && flight.actualDestinationIata == null) ||
                    (flight.actualDestinationIata != null && target.iataCode != flight.actualDestinationIata) ||
                    effectiveArr.isAfter(now) || !effectiveArr.isAfter(effectiveDep) -> "UNAVAILABLE"
                !wingbits || store == null -> "RESTRICTED"
                !store.reserve(flight.id, leg) -> "LIMIT"
                else -> {
                    val context = LiveFlightLookupContext(
                        key, origin, target, candidate.scheduledDeparture.instant, candidate.scheduledArrival.instant,
                        flight.status.name, candidate.localDepartureDate(), historical = true,
                        actualDepartureAt = flight.actualDeparture?.instant, actualArrivalAt = flight.actualArrival?.instant,
                        boundAircraft = store.boundAircraft(flight.id, flight.userId, bindingKey)
                    )
                    val result = try {
                        provider.fetch(context)
                    } catch (_: ServiceUnavailableException) {
                        null
                    }
                    val observations = result?.takeIf { it.providerCode == "WINGBITS" }?.historicalTrack.orEmpty()
                        .filter { it.recordedAt <= now && it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
                        .distinctBy { it.recordedAt }.sortedBy { it.recordedAt }
                        .map { FlightTrackPointDto(it.recordedAt.toString(), it.latitude, it.longitude,
                            it.altitudeMeters, it.groundSpeedKmh, it.headingDegrees, it.verticalSpeedMps) }
                    if (observations.size >= 2 && !store.permitted) {
                        saved = observations
                        "SESSION"
                    } else if (observations.size >= 2) {
                        store.save(flight.id, flight.userId, leg, observations)
                        saved = store.read(flight.id, flight.userId, leg)
                        if (saved != null) "SAVED" else "UNAVAILABLE"
                    } else "UNAVAILABLE"
                }
            }
        }
        if (saved != null && state != "SESSION") state = "SAVED"

        // Reading a completed flight must not consume an operational historical request.
        val manualOnly = finished && provider.providerCode == "AERODATABOX"
        val sharedTrack = if (saved != null || wingbits) null else if (canTrack && !manualOnly && !download && !identify) {
            fetchOrUseCache(key, flight, origin, scheduledDest, effectiveDep, effectiveArr, now)
        } else if (manualOnly || ((download || identify) && canTrack)) {
            trackStore.findProviderByKey(key, provider.providerCode, includePoints = true)
                ?.takeIf { it.isEligibleForFactualJourney(now) }
        } else if (trackableNumber && flight.status != FlightStatus.CANCELLED) {
            trackStore.findByKey(key, includePoints = true)?.takeIf { it.isEligibleForFactualJourney(now) }
        } else {
            null
        }

        val actualDestIata = flight.actualDestinationIata ?: sharedTrack?.actualDestinationIata
        val actualDest = when {
            storedActualDest != null -> storedActualDest.takeUnless {
                airportIds != null && it.geoEntityId == airportIds.second
            }
            airportIds?.third != null -> null
            actualDestIata != null && !actualDestIata.equals(candidate.destinationIata, ignoreCase = true) ->
                lookupAirport(actualDestIata)
            else -> null
        }
        val targetDest = if (airportIds?.third != null && storedActualDest == null) null else actualDest ?: scheduledDest
        val targetCoord = targetDest?.coord()
        val originCoord = origin?.coord()

        val trackDtos = saved ?: sharedTrack?.points.orEmpty().filter {
            !it.recordedAt.isAfter(now) &&
                (sharedTrack?.providerCode != "AERODATABOX" || it.recordedAt.isAfter(now.minus(Duration.ofDays(7))))
        }.map { pt ->
            FlightTrackPointDto(
                recordedAtUtc = pt.recordedAt.toString(),
                latitude = pt.latitude,
                longitude = pt.longitude,
                altitudeMeters = pt.altitudeMeters,
                groundSpeedKmh = pt.groundSpeedKmh,
                headingDegrees = pt.headingDegrees,
                verticalSpeedMps = pt.verticalSpeedMps
            )
        }

        val isDiverted = flight.status == FlightStatus.DIVERTED ||
            sharedTrack?.operationalStatus == "DIVERTED" ||
            actualDest != null
        val isCancelled = flight.status == FlightStatus.CANCELLED || sharedTrack?.operationalStatus == "CANCELED" || sharedTrack?.operationalStatus == "CANCELLED"
        val isSynthetic = sharedTrack?.providerCode == "DEMO_SYNTHETIC"
        val revisedDep = sharedTrack?.revisedDepartureAt
        val revisedArr = sharedTrack?.revisedArrivalAt
        val actualDep = (flight.actualDeparture?.instant ?: sharedTrack?.runwayDepartureAt)?.takeUnless { it.isAfter(now) }
        fun validArrival(at: Instant?) = at?.takeUnless {
            it.isAfter(now) || !it.isAfter(actualDep ?: candidate.scheduledDeparture.instant)
        }
        val actualArr = validArrival(flight.actualArrival?.instant)
            ?: validArrival(sharedTrack?.runwayArrivalAt)
            ?: if (!isCancelled && !isDiverted) validArrival(detailTimes?.cachedConfirmedArrival(flight)) else null
        // Diversion changes the destination, not whether the aircraft has arrived.
        val isCompleted = flight.status == FlightStatus.COMPLETED || actualArr != null ||
            sharedTrack?.operationalStatus in setOf("ARRIVED", "LANDED")
        val estArrival = actualArr ?: revisedArr ?: candidate.scheduledArrival.instant
        val delayMinutes = computeDelayMinutes(candidate.scheduledArrival.instant, estArrival)

        val observedAt = sharedTrack?.observedAt?.takeUnless { it.isAfter(now) }
        val observedCoord = if (observedAt != null && sharedTrack?.latitude != null && sharedTrack.longitude != null) {
            GeoCoordinate.fromNullable(sharedTrack.latitude, sharedTrack.longitude)
        } else null
        val freshnessSeconds = observedAt?.let { Duration.between(it, now).seconds }
        val isFresh = canTrack && freshnessSeconds != null && freshnessSeconds <= LIVE_POSITION_FRESHNESS_SECONDS

        val positionSource: PositionSource
        val currentPosition: FlightJourneyPositionDto?
        val progress: FlightJourneyProgressDto
        val phase: FlightJourneyPhase

        when {
            isCancelled -> {
                positionSource = PositionSource.UNAVAILABLE
                currentPosition = null
                phase = FlightJourneyPhase.CANCELLED
                val totalKm = pairDistance(originCoord, targetCoord)
                progress = FlightJourneyProgressDto(
                    distanceTraveledKm = 0.0.takeIf { totalKm != null },
                    distanceRemainingKm = totalKm,
                    totalDistanceKm = totalKm,
                    progressFraction = 0.0.takeIf { totalKm != null },
                    distanceBasis = if (totalKm != null) DistanceBasis.SCHEDULE_ESTIMATE.name else DistanceBasis.UNAVAILABLE.name,
                    estimatedArrivalUtc = null,
                    arrivalDelayMinutes = null
                )
            }

            originCoord == null || targetCoord == null -> {
                positionSource = PositionSource.UNAVAILABLE
                currentPosition = observedCoord?.let {
                    FlightJourneyPositionDto(
                        latitude = it.latitude,
                        longitude = it.longitude,
                        headingDegrees = sharedTrack?.headingDegrees,
                        altitudeMeters = sharedTrack?.altitudeMeters?.takeIf { isFresh || isSynthetic },
                        groundSpeedKmh = sharedTrack?.groundSpeedKmh?.takeIf { isFresh || isSynthetic },
                        verticalSpeedMps = sharedTrack?.verticalSpeedMps?.takeIf { isFresh || isSynthetic },
                        observedAtUtc = observedAt?.toString(),
                        freshnessSeconds = freshnessSeconds
                    )
                }
                phase = if (isDiverted) FlightJourneyPhase.DIVERTED else if (isCompleted) FlightJourneyPhase.LANDED else FlightJourneyPhase.UNKNOWN
                progress = FlightJourneyProgressDto(
                    distanceBasis = DistanceBasis.UNAVAILABLE.name,
                    estimatedArrivalUtc = estArrival.toString(),
                    arrivalDelayMinutes = delayMinutes
                )
            }

            isCompleted -> {
                val hasTrack = trackDtos.size >= 2
                positionSource = if (hasTrack) PositionSource.RECORDED_TRAJECTORY else PositionSource.ESTIMATED_HISTORICAL_ROUTE
                phase = if (isDiverted) FlightJourneyPhase.DIVERTED else FlightJourneyPhase.LANDED
                val lastPt = trackDtos.lastOrNull()
                // Do not show touchdown speed/altitude as current live state on a landed flight.
                currentPosition = if (hasTrack && lastPt != null) {
                    FlightJourneyPositionDto(
                        latitude = lastPt.latitude,
                        longitude = lastPt.longitude,
                        headingDegrees = lastPt.headingDegrees,
                        observedAtUtc = lastPt.recordedAtUtc
                    )
                } else {
                    val endHeading = FlightJourneyEngine.interpolateGreatCircle(originCoord, targetCoord, 1.0).second
                    FlightJourneyPositionDto(
                        latitude = targetCoord.latitude,
                        longitude = targetCoord.longitude,
                        headingDegrees = endHeading
                    )
                }
                val traveledKm = if (hasTrack) {
                    FlightJourneyEngine.polylineDistanceKm(trackDtos,
                    if (saved != null) FlightJourneyEngine.gapIndices(trackDtos) else emptySet())
                } else {
                    FlightDistanceCalculator.greatCircleKm(originCoord, targetCoord)
                }
                progress = FlightJourneyProgressDto(
                    distanceTraveledKm = traveledKm,
                    distanceRemainingKm = 0.0,
                    totalDistanceKm = traveledKm,
                    progressFraction = 1.0,
                    distanceBasis = if (hasTrack) DistanceBasis.RECORDED_TRACK.name else DistanceBasis.SCHEDULE_ESTIMATE.name,
                    estimatedArrivalUtc = estArrival.toString(),
                    arrivalDelayMinutes = delayMinutes
                )
            }

            observedCoord != null -> {
                positionSource = if (isSynthetic) PositionSource.ESTIMATED else if (isFresh) PositionSource.LIVE_OBSERVED else PositionSource.LAST_KNOWN
                val heading = sharedTrack?.headingDegrees
                    ?: FlightJourneyEngine.bearingDegrees(observedCoord, targetCoord)
                currentPosition = FlightJourneyPositionDto(
                    latitude = observedCoord.latitude,
                    longitude = observedCoord.longitude,
                    headingDegrees = heading,
                    altitudeMeters = sharedTrack?.altitudeMeters?.takeIf { isFresh || isSynthetic },
                    groundSpeedKmh = sharedTrack?.groundSpeedKmh?.takeIf { isFresh || isSynthetic },
                    verticalSpeedMps = sharedTrack?.verticalSpeedMps?.takeIf { isFresh || isSynthetic },
                    observedAtUtc = observedAt?.toString(),
                    freshnessSeconds = freshnessSeconds
                )
                val obsProgress = FlightJourneyEngine.computeProgressFromObserved(
                    origin = originCoord,
                    destination = targetCoord,
                    observed = observedCoord,
                    flownTrack = trackDtos,
                    gaps = if (saved != null) FlightJourneyEngine.gapIndices(trackDtos) else emptySet()
                )
                phase = if (isFresh || isSynthetic) inferActivePhase(
                    now = now,
                    dep = actualDep ?: revisedDep ?: effectiveDep,
                    arr = estArrival,
                    altitudeMeters = sharedTrack?.altitudeMeters?.takeIf { isFresh || isSynthetic },
                    verticalSpeedMps = sharedTrack?.verticalSpeedMps?.takeIf { isFresh || isSynthetic },
                    delayMinutes = delayMinutes,
                    progressFraction = obsProgress.progressFraction
                ) else FlightJourneyPhase.UNKNOWN
                progress = FlightJourneyProgressDto(
                    distanceTraveledKm = obsProgress.distanceTraveledKm,
                    distanceRemainingKm = obsProgress.distanceRemainingKm,
                    totalDistanceKm = obsProgress.totalDistanceKm,
                    progressFraction = obsProgress.progressFraction,
                    distanceBasis = obsProgress.distanceBasis.name,
                    estimatedArrivalUtc = estArrival.toString(),
                    arrivalDelayMinutes = delayMinutes
                )
            }

            else -> {
                val estDep = actualDep ?: revisedDep ?: effectiveDep
                val estimate = FlightJourneyEngine.estimateFromSchedule(
                    origin = originCoord,
                    destination = targetCoord,
                    departureEpochMs = estDep.toEpochMilli(),
                    arrivalEpochMs = estArrival.toEpochMilli(),
                    nowEpochMs = now.toEpochMilli()
                )
                positionSource = PositionSource.ESTIMATED
                // Never fabricate altitude, ground speed, or vertical speed for schedule estimates.
                currentPosition = FlightJourneyPositionDto(
                    latitude = estimate.position.latitude,
                    longitude = estimate.position.longitude,
                    headingDegrees = estimate.headingDegrees
                )
                phase = if (delayMinutes != null && delayMinutes >= 15 && now.isBefore(estDep)) {
                    FlightJourneyPhase.DELAYED
                } else if (estimate.phase == FlightJourneyPhase.LANDED) {
                    // Passing the scheduled ETA is not evidence that the aircraft landed.
                    FlightJourneyPhase.UNKNOWN
                } else {
                    estimate.phase
                }
                progress = FlightJourneyProgressDto(
                    distanceTraveledKm = estimate.distanceTraveledKm,
                    distanceRemainingKm = estimate.distanceRemainingKm,
                    totalDistanceKm = estimate.totalDistanceKm,
                    progressFraction = estimate.progressFraction,
                    distanceBasis = DistanceBasis.SCHEDULE_ESTIMATE.name,
                    estimatedArrivalUtc = estArrival.toString(),
                    arrivalDelayMinutes = delayMinutes
                )
            }
        }

        val holdingDetected = !isCompleted && !isCancelled && FlightJourneyEngine.detectHoldingPattern(trackDtos)
        val pollAfterSeconds = computeClientPollSeconds(
            canTrack = canTrack && provider.automaticRefresh,
            stopped = sharedTrack?.trackingStopped == true || isCompleted || isCancelled,
            nextPollAfter = sharedTrack?.nextPollAfter,
            now = now,
            dep = actualDep ?: revisedDep ?: effectiveDep,
            arr = estArrival,
            altitudeMeters = sharedTrack?.altitudeMeters?.takeIf { isFresh }
        )

        return FlightJourneyDto(
            flightId = flight.id.toString(),
            flightNumber = candidate.flightNumber,
            status = flight.status.name,
            positionSource = positionSource.name,
            phase = phase.name,
            archiveState = state,
            providerCode = if (saved != null) "WINGBITS" else sharedTrack?.providerCode,
            origin = origin?.toDto(candidate.originIata),
            destination = scheduledDest?.toDto(candidate.destinationIata),
            actualDestination = actualDest?.toDto(actualDestIata),
            currentPosition = currentPosition,
            flownTrack = trackDtos,
            scheduledDepartureUtc = candidate.scheduledDeparture.instant.toString(),
            scheduledArrivalUtc = candidate.scheduledArrival.instant.toString(),
            actualDepartureUtc = actualDep?.toString(),
            actualArrivalUtc = actualArr?.toString(),
            revisedDepartureUtc = revisedDep?.toString(),
            revisedArrivalUtc = revisedArr?.toString(),
            progress = progress,
            holdingPatternDetected = holdingDetected,
            replayAvailable = isCompleted && !isCancelled && originCoord != null && targetCoord != null,
            isSynthetic = isSynthetic,
            pollAfterSeconds = pollAfterSeconds,
            aircraftTypeCode = candidate.aircraftTypeCode,
            aircraftRegistration = flight.actualAircraftRegistration ?: sharedTrack?.aircraftRegistration,
            evaluatedAtUtc = now.toString()
        )
    }

    private fun fetchOrUseCache(
        key: LiveFlightKey,
        flight: FlightActivity,
        origin: Airport?,
        destination: Airport?,
        dep: Instant,
        arr: Instant,
        now: Instant
    ): StoredLiveFlightTrack? {
        val lock = lockStripes[Math.floorMod(key.cacheKey().hashCode(), LOCK_STRIPES)]
        synchronized(lock) {
            // The local demo is deterministic and must never read or write shared factual tracking rows.
            val isDemoProvider = provider.providerCode == "DEMO_SYNTHETIC"
            val cached = if (isDemoProvider) null else {
                trackStore.findProviderByKey(key, provider.providerCode, includePoints = true)?.takeIf { it.isEligibleForFactualJourney(now) }
            }
            if (cached != null && (cached.trackingStopped || (cached.nextPollAfter != null && now.isBefore(cached.nextPollAfter)))) {
                metrics.counter("tripventory.flight.journey.cache_hits").increment()
                return cached
            }

            val isHistorical = flight.status == FlightStatus.COMPLETED ||
                (flight.status == FlightStatus.DIVERTED && flight.actualArrival?.instant?.let { !it.isAfter(now) } == true)
            val preDepartureTooEarly = !isHistorical && Duration.between(now, dep) > PRE_DEPARTURE_POLL_WINDOW
            if (preDepartureTooEarly) {
                metrics.counter("tripventory.flight.journey.cache_hits").increment()
                return cached
            }

            metrics.counter("tripventory.flight.journey.upstream_polls", "provider", provider.providerCode).increment()
            var failed = false
            val observation = try {
                provider.fetch(
                    LiveFlightLookupContext(
                        key = key,
                        origin = origin,
                        destination = if (isHistorical && flight.actualDestinationIata != null) {
                            flight.actualDestinationIata?.let(::lookupAirport)
                        } else destination,
                        scheduledDepartureAt = flight.candidate.scheduledDeparture.instant,
                        scheduledArrivalAt = flight.candidate.scheduledArrival.instant,
                        flightStatus = flight.status.name,
                        departureLocalDate = flight.candidate.localDepartureDate(),
                        historical = isHistorical,
                        actualDepartureAt = flight.actualDeparture?.instant?.takeUnless { it.isAfter(now) },
                        actualArrivalAt = flight.actualArrival?.instant?.takeUnless { it.isAfter(now) }
                    )
                )
            } catch (_: ServiceUnavailableException) {
                metrics.counter("tripventory.flight.journey.degraded", "reason", "provider_unavailable").increment()
                failed = true
                null
            } catch (_: Exception) {
                metrics.counter("tripventory.flight.journey.degraded", "reason", "provider_error").increment()
                failed = true
                null
            }

            if (observation == null || observation.providerCode != provider.providerCode) {
                if (isDemoProvider) return null
                // Historical feeds can lag landing. Retry only on demand within a bounded window.
                val stopNow = isHistorical && !failed && !now.isBefore(arr.plus(Duration.ofHours(48)))
                val interval = if (isHistorical) 1800 else onDemandPollInterval(POLL_BACKOFF_SECONDS)
                val nextPoll = if (stopNow) null else now.plusSeconds(interval.toLong())
                if (cached != null) return trackStore.deferPoll(cached, nextPoll, stopNow, now)
                val stub = StoredLiveFlightTrack(
                    id = UUID.randomUUID(),
                    key = key,
                    providerCode = provider.providerCode,
                    operationalStatus = null,
                    phase = if (isHistorical) FlightJourneyPhase.LANDED.name else FlightJourneyPhase.UNKNOWN.name,
                    latitude = null, longitude = null, altitudeMeters = null,
                    groundSpeedKmh = null, headingDegrees = null, verticalSpeedMps = null,
                    observedAt = null, revisedDepartureAt = null, revisedArrivalAt = null,
                    runwayDepartureAt = null, runwayArrivalAt = null,
                    actualDestinationIata = null, aircraftRegistration = null,
                    lastPolledAt = now, nextPollAfter = nextPoll, trackingStopped = stopNow
                )
                return trackStore.upsert(stub, emptyList())
            }

            val runwayDep = cached?.runwayDepartureAt?.takeUnless { it.isAfter(now) }
                ?: observation.runwayDepartureAt?.takeUnless { it.isAfter(now) }
            val runwayArr = sequenceOf(cached?.runwayArrivalAt, observation.runwayArrivalAt)
                .filterNotNull()
                .firstOrNull { !it.isAfter(now) && (runwayDep == null || !it.isBefore(runwayDep)) }
            val observedStatus = observation.operationalStatus?.uppercase()
            val shouldStop = isHistorical ||
                observedStatus in setOf("CANCELLED", "CANCELED") ||
                (observedStatus in setOf("ARRIVED", "LANDED") &&
                    now.isAfter((runwayArr ?: arr).plus(ACTIVE_TERMINAL_WINDOW)))

            val nextIntervalSec = adaptiveIntervalSeconds(
                now = now,
                dep = runwayDep ?: observation.revisedDepartureAt ?: dep,
                arr = runwayArr ?: observation.revisedArrivalAt ?: arr,
                altitudeMeters = observation.altitudeMeters
            )
            val nextPoll = if (shouldStop) null else now.plusSeconds(onDemandPollInterval(nextIntervalSec).toLong())

            val sampleAt = observation.observedAt?.takeIf { reported ->
                !reported.isAfter(now) && (cached?.observedAt?.takeUnless { it.isAfter(now) }?.let { !reported.isBefore(it) } != false) &&
                    observation.latitude != null && observation.longitude != null
            }
            val pointList = buildList {
                addAll(observation.historicalTrack.filterNot { it.recordedAt.isAfter(now) })
                if (observation.latitude != null && observation.longitude != null && sampleAt != null) {
                    add(
                        TrackPointSnapshot(
                            recordedAt = sampleAt,
                            latitude = observation.latitude,
                            longitude = observation.longitude,
                            altitudeMeters = observation.altitudeMeters,
                            groundSpeedKmh = observation.groundSpeedKmh,
                            headingDegrees = observation.headingDegrees,
                            verticalSpeedMps = observation.verticalSpeedMps
                        )
                    )
                }
            }

            val toStore = StoredLiveFlightTrack(
                id = cached?.id ?: UUID.randomUUID(),
                key = key,
                providerCode = observation.providerCode,
                operationalStatus = observedStatus,
                phase = when {
                    observedStatus == "DIVERTED" -> FlightJourneyPhase.DIVERTED.name
                    observedStatus in setOf("CANCELLED", "CANCELED") -> FlightJourneyPhase.CANCELLED.name
                    shouldStop -> FlightJourneyPhase.LANDED.name
                    now.isBefore(dep) -> FlightJourneyPhase.SCHEDULED.name
                    else -> FlightJourneyPhase.CRUISING.name
                },
                latitude = if (sampleAt != null) observation.latitude else cached?.latitude,
                longitude = if (sampleAt != null) observation.longitude else cached?.longitude,
                altitudeMeters = if (sampleAt != null) observation.altitudeMeters else cached?.altitudeMeters,
                groundSpeedKmh = if (sampleAt != null) observation.groundSpeedKmh else cached?.groundSpeedKmh,
                headingDegrees = if (sampleAt != null) observation.headingDegrees else cached?.headingDegrees,
                verticalSpeedMps = if (sampleAt != null) observation.verticalSpeedMps else cached?.verticalSpeedMps,
                observedAt = sampleAt ?: cached?.observedAt,
                revisedDepartureAt = observation.revisedDepartureAt,
                revisedArrivalAt = observation.revisedArrivalAt,
                runwayDepartureAt = runwayDep,
                runwayArrivalAt = runwayArr,
                actualDestinationIata = observation.actualDestinationIata ?: cached?.actualDestinationIata?.takeIf { runwayArr != null },
                aircraftRegistration = observation.aircraftRegistration,
                lastPolledAt = now,
                nextPollAfter = nextPoll,
                trackingStopped = shouldStop,
                providerRetainedFrom = cached?.providerRetainedFrom
            )
            return if (isDemoProvider) {
                toStore.copy(points = pointList.distinctBy { it.recordedAt }.sortedBy { it.recordedAt })
            } else {
                try {
                    trackStore.upsert(toStore, pointList)
                } catch (_: ExpiredLiveFlightTrackException) {
                    null
                }
            }
        }
    }

    internal fun adaptiveIntervalSeconds(
        now: Instant,
        dep: Instant,
        arr: Instant,
        altitudeMeters: Int?
    ): Int {
        val untilDep = Duration.between(now, dep)
        if (untilDep > ACTIVE_TERMINAL_WINDOW) return POLL_PRE_DEPARTURE_SECONDS
        val nearDeparture = untilDep.abs() <= ACTIVE_TERMINAL_WINDOW
        val nearArrival = Duration.between(now, arr).abs() <= ACTIVE_TERMINAL_WINDOW
        val lowAltitude = altitudeMeters != null && altitudeMeters < LOW_ALTITUDE_METERS
        return if (nearDeparture || nearArrival || lowAltitude) POLL_ACTIVE_TERMINAL_SECONDS else POLL_CRUISE_SECONDS
    }

    private fun onDemandPollInterval(seconds: Int): Int =
        if (provider.automaticRefresh) seconds else maxOf(seconds, 30 * 60)

    private fun StoredLiveFlightTrack.isEligibleForFactualJourney(now: Instant): Boolean =
        providerCode != "DEMO_SYNTHETIC" &&
            (providerCode != "AERODATABOX" ||
                (providerRetainedFrom ?: lastPolledAt).isAfter(now.minus(Duration.ofHours(167))))

    private fun computeClientPollSeconds(
        canTrack: Boolean,
        stopped: Boolean,
        nextPollAfter: Instant?,
        now: Instant,
        dep: Instant,
        arr: Instant,
        altitudeMeters: Int?
    ): Int? {
        if (!canTrack || stopped) return null
        if (nextPollAfter != null && nextPollAfter.isAfter(now)) {
            return Duration.between(now, nextPollAfter).seconds.toInt().coerceIn(30, POLL_PRE_DEPARTURE_SECONDS)
        }
        return adaptiveIntervalSeconds(now, dep, arr, altitudeMeters)
    }

    private fun inferActivePhase(
        now: Instant,
        dep: Instant,
        arr: Instant,
        altitudeMeters: Int?,
        verticalSpeedMps: Double?,
        delayMinutes: Int?,
        progressFraction: Double
    ): FlightJourneyPhase = when {
        now.isBefore(dep) -> if (delayMinutes != null && delayMinutes >= 15) FlightJourneyPhase.DELAYED else FlightJourneyPhase.SCHEDULED
        verticalSpeedMps != null && verticalSpeedMps > 2.5 -> FlightJourneyPhase.CLIMBING
        verticalSpeedMps != null && verticalSpeedMps < -2.5 && progressFraction > 0.8 -> FlightJourneyPhase.APPROACHING
        verticalSpeedMps != null && verticalSpeedMps < -2.5 -> FlightJourneyPhase.DESCENDING
        altitudeMeters != null && altitudeMeters < LOW_ALTITUDE_METERS && progressFraction < 0.2 -> FlightJourneyPhase.CLIMBING
        altitudeMeters != null && altitudeMeters < LOW_ALTITUDE_METERS && progressFraction > 0.8 -> FlightJourneyPhase.APPROACHING
        Duration.between(now, dep).abs() <= Duration.ofMinutes(15) && progressFraction < 0.08 -> FlightJourneyPhase.DEPARTED
        now.isAfter(arr) && progressFraction >= 0.98 -> FlightJourneyPhase.APPROACHING
        else -> FlightJourneyPhase.CRUISING
    }

    private fun computeDelayMinutes(scheduled: Instant, effective: Instant): Int? {
        val mins = Duration.between(scheduled, effective).toMinutes().toInt()
        return mins.takeIf { it != 0 }
    }

    private fun pairDistance(a: GeoCoordinate?, b: GeoCoordinate?): Double? =
        if (a != null && b != null) FlightDistanceCalculator.greatCircleKm(a, b) else null

    private fun lookupAirport(iata: String): Airport? =
        runCatching { airportCatalog.findByIataCode(iata.trim().uppercase()) }.getOrNull()

    private fun Airport.coord(): GeoCoordinate? = GeoCoordinate.fromNullable(latitude, longitude)

    private fun Airport.toDto(historicalIata: String? = null): FlightJourneyAirportDto? {
        val c = coord() ?: return null
        val code = (historicalIata ?: iataCode)?.takeIf(String::isNotBlank) ?: return null
        return FlightJourneyAirportDto(
            iataCode = code,
            name = name,
            cityName = cityName,
            latitude = c.latitude,
            longitude = c.longitude,
            timeZoneId = timeZoneId
        )
    }
}
