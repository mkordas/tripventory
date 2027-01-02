package io.tripventory.roadtrips.application

import io.tripventory.common.regionalFlagEmoji
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.RoadTripDistanceMethodology
import io.tripventory.shared.api.RoadRecordingStopConflict
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.domain.ActivityRelationKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.UserId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID

data class HistoricalCityStopInput(
    val geoEntityId: UUID,
    val arrivalOn: LocalDate? = null,
    val departureOn: LocalDate? = null,
    val note: String? = null,
    /** Just passing through: the stop is kept on the trip, but its country is not counted as visited. */
    val transit: Boolean = false,
    /** Stable identifier of an existing occurrence, not a city-level key. */
    val stopId: UUID? = null,
    /** Explicit city means town-only; an omitted target preserves a known existing occurrence. */
    val visitTargetId: UUID? = null
)

data class RoadTripCityStop(
    val id: UUID,
    val ordinal: Int,
    val geoEntityId: UUID,
    val cityName: String,
    val arrivalOn: LocalDate?,
    val departureOn: LocalDate?,
    val note: String?,
    val countryNames: List<String>,
    val transit: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val countryCodes: List<String> = emptyList(),
    val visitTargetId: UUID? = null,
    val entityType: String = "CITY"
)

data class RoadTripTrackPoint(
    val id: UUID,
    val clientSampleId: UUID,
    val sequenceNo: Long,
    val recordedAt: Instant,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val altitudeMeters: Double?,
    val speedMetersPerSecond: Double?,
    val headingDegrees: Double?
)

data class RoadTripDetails(
    val id: UUID,
    val activityId: UUID,
    val title: String,
    val captureMode: String,
    val travelMode: String,
    val status: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val notes: String?,
    val rowVersion: Long,
    val createdAt: Instant,
    val cityStops: List<RoadTripCityStop>,
    val trackPointCount: Long,
    val lastSequenceNo: Long?,
    val trackPoints: List<RoadTripTrackPoint> = emptyList(),
    val countriesVisited: List<String> = emptyList(),
    val distanceKm: Double? = null,
    val distanceMethodology: String = RoadTripDistanceMethodology.UNAVAILABLE,
    val distanceMeasuredLegs: Int = 0,
    val distanceMissingLegs: Int = 0,
    val startTime: LocalTime? = null,
    val endTime: LocalTime? = null,
    val timeZoneId: String? = null,
    /** True only when the user typed the name; otherwise clients show a name calculated from the stops. */
    val customTitle: Boolean = false,
    /** Flags of the countries on the trip: an emoji, or "asset:KEY" for a territory that has none. */
    val countryFlags: List<String> = emptyList(),
    /** Names of the countries this trip reached for the first time in the user's whole history (visits, flights and other trips), in route order. */
    val firstTimeCountries: List<String> = emptyList(),
    val datePrecision: String = "EXACT_DAY",
    val dateSemantics: String = "DURATION",
    val orderMode: String = "ORDERED",
    val journeyId: UUID? = null
)

/** Flag emoji for an ISO alpha-2 code, or "asset:KEY" for a territory without one (Transnistria, Kosovo...) that clients draw themselves. */
internal fun flagToken(code: String?): String? = regionalFlagEmoji(code) ?: code?.trim()?.takeIf { it.length > 2 }?.let { "asset:$it" }

data class TrackAppendResult(val accepted: Int, val alreadyStored: Int, val lastSequenceNo: Long?)

/** Route stops retain their canonical place identity. Visit credit is resolved independently. */
private val ROAD_TRIP_STOP_TYPES = setOf("CITY", "AIRPORT", "ATTRACTION")

@Service
class RoadTripService(
    private val repository: RoadTripRepository,
    private val timelineLock: io.tripventory.common.UserTimelineLock,
    private val countries: io.tripventory.countries.application.CountryCatalogService,
    private val signaturePlaces: RoadTripCityEquivalentLookup? = null
) {
    @Transactional
    fun createHistorical(
        userId: UUID,
        title: String?,
        startsOn: LocalDate?,
        endsOn: LocalDate?,
        cityStops: List<HistoricalCityStopInput>,
        notes: String?,
        travelMode: TravelMode,
        languageTag: String = "en",
        startTime: LocalTime? = null,
        endTime: LocalTime? = null,
        timeZoneId: String? = null,
        creationId: UUID? = null,
        replayOfflineDraft: Boolean = false
    ): RoadTripDetails {
        RoadTripRules.validateHistorical(title, startsOn, endsOn, cityStops.map { it.geoEntityId }, notes)
        validateCityStopDates(cityStops, startsOn, endsOn)
        val cityRows = loadAndRequireStops(cityStops)
        require(cityStops.none { it.stopId != null }) { "New trip stops cannot reference existing stops" }
        val resolvedStops = resolveVisitTargets(cityStops, startsOn)
        val resolvedTitle = resolveHistoricalTitle(title, cityStops, cityRows)
        val schedule = RoadTripClock.resolve(startsOn, endsOn, startTime, endTime, timeZoneId)

        // The direct POST and a queued fallback share a device-generated key. Serialize
        // both, including undated trips. A lost POST response must not create two trips.
        val id = creationId?.let { UUID.nameUUIDFromBytes("road-trip:$userId:$it".toByteArray()) } ?: UUID.randomUUID()
        if (creationId != null || schedule?.range != null) timelineLock.lock(userId)
        if (creationId != null && repository.hasTripEntry(userId, id)) {
            if (!replayOfflineDraft) return get(userId, id, languageTag = languageTag)
            // Autosave may have added stops after the POST. Only replace the untouched original.
            return updateHistorical(userId, id, title, startsOn, endsOn, cityStops, notes, travelMode,
                languageTag, startTime, endTime, timeZoneId, expectedRowVersion = 0L)
        }
        val activityId = UUID.randomUUID()
        // Untimed historical trips also contribute country and collection presence.
        timelineLock.lock(userId)
        if (schedule?.range != null) {
            requireNoTimelineOverlap(userId, activityId, travelMode, schedule.range)
        }
        repository.insertHistoricalActivity(activityId, userId, travelMode, schedule?.range?.startEpochMillis, schedule?.range?.endEpochMillis)
        repository.insertHistoricalTrip(
            id, userId, activityId, resolvedTitle, isCustomTitle(title), travelMode,
            startsOn, endsOn, schedule?.startTime, schedule?.endTime, schedule?.zone?.id, notes
        )
        repository.insertCityStops(id, userId, resolvedStops)
        return get(userId, id, languageTag = languageTag)
    }

    @Transactional
    fun updateHistorical(
        userId: UUID,
        tripId: UUID,
        title: String?,
        startsOn: LocalDate?,
        endsOn: LocalDate?,
        cityStops: List<HistoricalCityStopInput>,
        notes: String?,
        travelMode: TravelMode,
        languageTag: String = "en",
        startTime: LocalTime? = null,
        endTime: LocalTime? = null,
        timeZoneId: String? = null,
        expectedRowVersion: Long? = null
    ): RoadTripDetails {
        RoadTripRules.validateHistorical(title, startsOn, endsOn, cityStops.map { it.geoEntityId }, notes)
        validateCityStopDates(cityStops, startsOn, endsOn)
        val cityRows = loadAndRequireStops(cityStops)
        val resolvedTitle = resolveHistoricalTitle(title, cityStops, cityRows)
        val schedule = RoadTripClock.resolve(startsOn, endsOn, startTime, endTime, timeZoneId)
        timelineLock.lock(userId)

        val (activityId, captureMode, rowVersion) = repository.lockHistoricalTrip(tripId, userId) ?: throw NotFoundException("Road trip was not found")
        require(captureMode == "HISTORICAL_CITIES") { "Only historical city trips can be updated via this endpoint" }
        if (expectedRowVersion != null && expectedRowVersion != rowVersion) {
            // The original PUT may have committed just before losing its response.
            // Acknowledge identical content without changing an already newer version.
            val current = get(userId, tripId, languageTag = languageTag)
            val reconciled = runCatching {
                RoadTripVisitTargetPolicy.preserveOccurrences(cityStops, current.cityStops)
            }.getOrNull() ?: cityStops
            if (current.title == resolvedTitle && current.customTitle == isCustomTitle(title) &&
                current.startsOn == startsOn && current.endsOn == endsOn && current.notes == notes &&
                current.travelMode == travelMode.name && current.startTime == schedule?.startTime &&
                current.endTime == schedule?.endTime && current.timeZoneId == schedule?.zone?.id &&
                current.cityStops.size == cityStops.size && current.cityStops.zip(reconciled).all { (saved, input) ->
                    (input.stopId == null || input.stopId == saved.id) && input.geoEntityId == saved.geoEntityId &&
                        input.arrivalOn == saved.arrivalOn && input.departureOn == saved.departureOn &&
                        input.note == saved.note && input.transit == saved.transit &&
                        input.visitTargetId?.takeUnless { it == input.geoEntityId } == saved.visitTargetId
                }
            ) return current
            throw ConflictException("This trip has changed. Review the latest version before saving your edits.")
        }
        val previous = repository.findCityStops(userId, tripId, "en", "en")
        val reconciled = RoadTripVisitTargetPolicy.preserveOccurrences(cityStops, previous)
        val resolvedStops = resolveVisitTargets(reconciled, startsOn)

        if (schedule?.range != null) requireNoTimelineOverlap(userId, activityId, travelMode, schedule.range)
        repository.updateHistoricalActivity(activityId, userId, travelMode, schedule?.range?.startEpochMillis, schedule?.range?.endEpochMillis)
        repository.updateHistoricalTrip(
            tripId, userId, resolvedTitle, isCustomTitle(title), travelMode,
            startsOn, endsOn, schedule?.startTime, schedule?.endTime, schedule?.zone?.id, notes
        )
        repository.deleteCityStops(tripId, userId)
        repository.insertCityStops(tripId, userId, resolvedStops)
        return get(userId, tripId, languageTag = languageTag)
    }

    /** A trip with a time range may not overlap any other dated activity; a layover between flights is free time, so it is allowed. */
    private fun requireNoTimelineOverlap(
        userId: UUID, activityId: UUID, mode: TravelMode, range: TemporalRange,
        message: String = "This road trip overlaps another activity in your timeline. Review the dates and times before saving it.",
        conflictKind: String? = null
    ) {
        val candidate = ActivityInterval(ActivityId(activityId.toString()), UserId(userId.toString()), mode.activityKind, ActivityStatus.COMPLETED, range)
        val existing = repository.findOccupiedIntervals(userId, activityId)
        val relations = repository.findActivityRelations(userId)
        if (TimelineValidator.findUnexplainedOverlaps(candidate, existing, relations).isNotEmpty()) throw ConflictException(message, conflictKind)
    }

    private fun validateCityStopDates(cityStops: List<HistoricalCityStopInput>, startsOn: LocalDate?, endsOn: LocalDate?) {
        cityStops.forEach { stop ->
            require(stop.note == null || stop.note.length <= 1000) { "A city stop note is too long" }
            require((stop.arrivalOn == null && stop.departureOn == null) || startsOn != null || endsOn != null) { "City stop dates require a trip date" }
            listOf(stop.arrivalOn to "arrival", stop.departureOn to "departure").forEach { (date, label) ->
                require(date == null || startsOn == null || !date.isBefore(startsOn)) { "City $label date must be inside the trip date range" }
                require(date == null || endsOn == null || !date.isAfter(endsOn)) { "City $label date must be inside the trip date range" }
            }
            require(stop.arrivalOn == null || stop.departureOn == null || !stop.departureOn.isBefore(stop.arrivalOn)) {
                "City departure must not be before arrival"
            }
        }
    }

    private fun resolveVisitTargets(stops: List<HistoricalCityStopInput>, startsOn: LocalDate?): List<HistoricalCityStopInput> {
        val requestedCities = stops.filter { it.visitTargetId != null && it.visitTargetId != it.geoEntityId }
            .map { it.geoEntityId }
        val reviewed = if (requestedCities.isEmpty()) emptyList() else requireNotNull(signaturePlaces) {
            "Reviewed attraction lookup is unavailable"
        }.lookupCityEquivalents(requestedCities)
        return stops.map { stop ->
            stop.copy(visitTargetId = RoadTripVisitTargetPolicy.resolve(
                stop.geoEntityId, stop.visitTargetId, stop.transit, stop.arrivalOn, stop.departureOn, startsOn, reviewed
            ))
        }
    }

    private fun loadAndRequireStops(cityStops: List<HistoricalCityStopInput>): Map<UUID, String> {
        val rows = repository.findEntityTypesAndNames(cityStops.map { it.geoEntityId })
        // Airports are allowed as stops (TV-289, a trip between airports starts or ends there); they never count as a city (see the derivation queries).
        require(cityStops.all { rows[it.geoEntityId]?.first in ROAD_TRIP_STOP_TYPES }) { "Every road trip stop must reference a canonical city, airport or attraction" }
        return rows.mapValues { it.value.second }
    }

    private fun isCustomTitle(title: String?): Boolean = !title.isNullOrBlank()

    private fun resolveHistoricalTitle(
        title: String?,
        cityStops: List<HistoricalCityStopInput>,
        cityNames: Map<UUID, String>
    ): String {
        val explicit = title?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) return explicit.take(160)
        return cityStops.mapNotNull { cityNames[it.geoEntityId] }.joinToString(" → ").ifBlank { "Trip" }.take(160)
    }

    @Transactional
    fun startRecording(userId: UUID, title: String?, notes: String?, travelMode: TravelMode, languageTag: String = "en"): RoadTripDetails {
        require(title == null || title.trim().length <= 160) { "Trip title must contain at most 160 characters" }
        require(notes == null || notes.length <= 2000) { "Trip notes are too long" }
        // Serialize start requests per user. The partial unique index is a second line of defence.
        timelineLock.lockIfExists(userId)
        val existing = repository.hasActiveRecording(userId)
        if (existing) throw ConflictException("You already have an active GPS recording. Stop it before starting another one.")
        val now = Instant.now()
        val id = UUID.randomUUID()
        val activityId = UUID.randomUUID()
        // Without a typed name the stored title is only a fallback; clients show "<mode> · <date>" for an unnamed recording.
        val typedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        repository.insertRecordingActivity(activityId, userId, travelMode)
        repository.insertRecordingTrip(id, userId, activityId, typedTitle ?: "GPS recording", typedTitle != null, travelMode, now, notes)
        return get(userId, id, languageTag = languageTag)
    }

    @Transactional
    fun appendTrackPoints(userId: UUID, tripId: UUID, points: List<TrackPointInput>): TrackAppendResult {
        RoadTripRules.validateTrackBatch(points)
        val tripStatus = repository.lockTripForAppend(tripId, userId) ?: throw NotFoundException("Road trip was not found")
        if (tripStatus.second != "GPS_RECORDING" || tripStatus.first != "RECORDING") {
            throw ConflictException("GPS samples can only be added to an active recording")
        }

        val now = Instant.now()
        // Device clocks can differ slightly from the server. Reject cached/stale samples, while
        // tolerating a small clock skew at the beginning of a recording.
        require(points.all { !it.recordedAt.isBefore(tripStatus.third.minusSeconds(120)) }) { "GPS sample time is earlier than this recording" }
        require(points.all { !it.recordedAt.isAfter(now.plusSeconds(60)) }) { "GPS sample time is too far in the future" }

        var last = repository.findLastTrackPoint(tripId)
        var accepted = 0
        var alreadyStored = 0
        points.forEach { point ->
            val existing = repository.findTrackPointByClientSample(tripId, point.clientSampleId)
            if (existing != null) {
                // PostgreSQL TIMESTAMPTZ stores microsecond precision. Compare against the same
                // normalized value that was persisted, otherwise a retry with nanoseconds differs.
                val persistedRecordedAt = point.recordedAt.truncatedTo(ChronoUnit.MICROS)
                val same = existing.sequenceNo == point.sequenceNo && existing.recordedAt == persistedRecordedAt &&
                    existing.latitude == point.latitude && existing.longitude == point.longitude && existing.accuracyMeters == point.accuracyMeters
                if (!same) throw ConflictException("A GPS sample ID was retried with different coordinates or metadata")
                alreadyStored++
            } else {
                try {
                    RoadTripRules.requireMonotonicAppend(last?.first, last?.second, point)
                } catch (error: IllegalArgumentException) {
                    throw ConflictException(error.message ?: "GPS samples are out of order")
                }
                repository.insertTrackPoint(tripId, userId, point)
                last = point.sequenceNo to point.recordedAt.truncatedTo(ChronoUnit.MICROS)
                accepted++
            }
        }
        repository.touchTrip(tripId)
        return TrackAppendResult(accepted, alreadyStored, last?.first)
    }

    @Transactional
    fun stopRecording(userId: UUID, tripId: UUID, languageTag: String = "en"): RoadTripDetails {
        // Match the same per-user lock used by flight writes before checking the shared timeline.
        timelineLock.lockIfExists(userId)
        val active = repository.lockActiveRecording(tripId, userId) ?: throw NotFoundException("Active GPS recording was not found")
        if (active.captureMode != "GPS_RECORDING") throw NotFoundException("Active GPS recording was not found")
        // A lost stop response can be retried on the same owned, non-deleted GPS trip.
        // Never shift the already committed interval, touch another recording, or restore a deleted trip.
        if (active.status == "COMPLETED") return get(userId, tripId, languageTag = languageTag)
        if (active.status != "RECORDING") throw NotFoundException("Active GPS recording was not found")
        val pointCount = repository.countTrackPoints(tripId, userId)
        if (pointCount == 0L) throw ConflictException(
            "The recording has no GPS samples. Keep recording or delete this empty session.", RoadRecordingStopConflict.EMPTY
        )
        val endedAt = Instant.now()
        val startedAt = active.startedAt
        val finalEnd = if (endedAt.isBefore(startedAt)) startedAt.plusMillis(1) else endedAt
        requireNoTimelineOverlap(
            userId, active.activityId, active.travelMode, TemporalRange(startedAt.toEpochMilli(), finalEnd.toEpochMilli()),
            "This recorded road trip overlaps another activity in your timeline. Review the conflicting activity before saving it.",
            RoadRecordingStopConflict.TIMELINE_OVERLAP
        )
        val updated = repository.completeRecording(tripId, userId, finalEnd)
        if (updated != 1) throw ConflictException("The recording is already stopped or was not found")
        repository.completeRecordingActivity(tripId, userId, startedAt, finalEnd)
        return get(userId, tripId, languageTag = languageTag)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(userId: UUID, languageTag: String = "en"): List<RoadTripDetails> {
        val ids = repository.listTripIds(userId)
        val firstTime = countries.firstTimeCountriesByTrip(userId, languageTag)
        return ids.map { withFirstTime(load(userId, it, includePoints = false, languageTag = languageTag), firstTime) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun get(userId: UUID, tripId: UUID, includePoints: Boolean = true, languageTag: String = "en", withFirstTime: Boolean = false): RoadTripDetails {
        val details = load(userId, tripId, includePoints, languageTag)
        // The first-time lookup scans the whole history, so mutations (autosave) skip it; read endpoints ask for it.
        return if (withFirstTime) withFirstTime(details, countries.firstTimeCountriesByTrip(userId, languageTag)) else details
    }

    /** Orders the first-time countries the way the route visits them; a country the stops do not name (a parent unit) follows by name. */
    private fun withFirstTime(
        details: RoadTripDetails,
        firstTime: Map<UUID, List<io.tripventory.countries.application.FirstTimeCountry>>
    ): RoadTripDetails {
        val fresh = firstTime[details.id] ?: return details
        val routeOrder = details.cityStops.filter { !it.transit }.flatMap { it.countryCodes }.distinct()
        val ordered = fresh.sortedWith(compareBy({ routeOrder.indexOf(it.isoAlpha2).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.name }))
        return details.copy(firstTimeCountries = ordered.map { it.name })
    }

    private fun load(userId: UUID, tripId: UUID, includePoints: Boolean, languageTag: String): RoadTripDetails {
        val trip = repository.findTrip(userId, tripId) ?: throw NotFoundException("Road trip was not found")

        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val stops = repository.findCityStops(userId, tripId, language.exactTag, language.baseTag)
        val trackStats = repository.findTrackStats(userId, tripId)
        val count = trackStats.first
        val visitedStops = stops.filterNot { it.transit }
        val countries = visitedStops.flatMap { it.countryNames }.distinct().sorted()
        val gpsDistanceKm = if (trip.captureMode == "GPS_RECORDING" && count >= 2) repository.findGpsDistanceKm(userId, tripId) else null
        val cityDistance = if (trip.captureMode == "HISTORICAL_CITIES" && trip.orderMode == "ORDERED") {
            calculateHistoricalDistance(userId, tripId, stops)
        } else null
        val points = if (!includePoints) emptyList() else repository.findTrackPoints(userId, tripId)
        return RoadTripDetails(
            trip.id, trip.activityId, trip.title, trip.captureMode, trip.travelMode, trip.status, trip.startsOn, trip.endsOn,
            trip.startedAt, trip.endedAt, trip.notes, trip.rowVersion, trip.createdAt, stops, count, trackStats.second, points,
            countries,
            if (trip.captureMode == "GPS_RECORDING") gpsDistanceKm else cityDistance?.totalKm,
            methodologyFor(trip.captureMode, trip.orderMode, cityDistance),
            cityDistance?.measuredLegs ?: 0,
            cityDistance?.missingLegs ?: 0,
            trip.startTime, trip.endTime, trip.timeZoneId, trip.titleIsCustom,
            visitedStops.flatMap { it.countryCodes }.distinct().sorted().mapNotNull { flagToken(it) },
            datePrecision = trip.datePrecision,
            dateSemantics = trip.dateSemantics,
            orderMode = trip.orderMode,
            journeyId = trip.journeyId
        )
    }

    private fun methodologyFor(captureMode: String, orderMode: String, cityDistance: HistoricalDistance?): String = when {
        captureMode == "GPS_RECORDING" -> RoadTripDistanceMethodology.GPS_TRACK
        orderMode != "ORDERED" -> RoadTripDistanceMethodology.UNAVAILABLE
        cityDistance == null -> RoadTripDistanceMethodology.MISSING_COORDINATES
        cityDistance.missingLegs > 0 -> RoadTripDistanceMethodology.PARTIAL_HAVERSINE
        else -> RoadTripDistanceMethodology.HAVERSINE
    }

    private fun calculateHistoricalDistance(userId: UUID, tripId: UUID, stops: List<RoadTripCityStop>): HistoricalDistance? {
        if (stops.size < 2) return null
        var totalKm = 0.0
        var estimatedLegs = 0
        var missingLegs = 0
        stops.drop(1).forEach { stop ->
            val straightLineKm = repository.findStraightLineKm(userId, tripId, stop.ordinal)
            if (straightLineKm != null) { totalKm += straightLineKm; estimatedLegs++ } else missingLegs++
        }
        if (estimatedLegs == 0) return null
        return HistoricalDistance(totalKm, estimatedLegs, missingLegs)
    }

    /** Soft-deletes only the `activity` row; trip, stop and track-point rows are preserved until full account erasure. */
    @Transactional
    fun delete(userId: UUID, tripId: UUID) {
        timelineLock.lockIfExists(userId)
        val activityId = repository.lockTripActivityId(tripId, userId) ?: throw NotFoundException("Road trip was not found")
        // Reversible soft-delete (OD-08): the trip, its stops and GPS points stay so a restore needs no reconstruction.
        // An unfinished recording would keep holding the one-active-recording-per-user unique index, so end it first.
        repository.endActiveRecording(tripId, userId)
        repository.softDeleteActivity(activityId, userId)
    }
}

private data class HistoricalDistance(val totalKm: Double, val measuredLegs: Int, val missingLegs: Int)
