package io.tripventory.shared.domain

import io.tripventory.shared.api.ArchiveCountsDto
import io.tripventory.shared.api.ArchiveRoadTripDto
import io.tripventory.shared.api.ArchiveValidationIssueDto
import io.tripventory.shared.api.ArchiveValidationResultDto
import io.tripventory.shared.api.PersonalArchiveDto
import io.tripventory.shared.domain.motion.MotionTextHash
import kotlinx.serialization.json.Json
import kotlin.time.Instant

/**
 * Pure-Kotlin round-trip validator for versioned [PersonalArchiveDto] exports (TV-272).
 *
 * Verifies schema compatibility, structural invariants, domain rules (e.g. DATE_ONLY flights never
 * carry fabricated clock times, GPS track coordinates stay in valid WGS84 bounds), and referential
 * integrity between records, overrides, and provenance entries.
 */
object PersonalArchiveValidator {
    private val json = Json { ignoreUnknownKeys = false; isLenient = false }
    private val prettyJson = Json { prettyPrint = true; explicitNulls = false; encodeDefaults = true }

    fun encodeJson(archive: PersonalArchiveDto): String =
        prettyJson.encodeToString(PersonalArchiveDto.serializer(), archive)

    fun encodeManifestJson(archive: PersonalArchiveDto, files: List<String>): String =
        prettyJson.encodeToString(
            ArchiveZipManifestDto.serializer(),
            ArchiveZipManifestDto(
                format = "tripventory-personal-archive",
                schemaVersion = archive.schemaVersion,
                exportedAt = archive.exportedAt,
                counts = archive.account.counts,
                files = files
            )
        )

    @kotlinx.serialization.Serializable
    private data class ArchiveZipManifestDto(
        val format: String,
        val schemaVersion: Int,
        val exportedAt: String,
        val counts: ArchiveCountsDto,
        val files: List<String>
    )

    private val allowedActivityStatuses = setOf("PLANNED", "CONFIRMED", "COMPLETED", "CANCELLED", "SOFT_DELETED")
    private val allowedFlightStatuses = setOf("PLANNED", "COMPLETED", "CANCELLED", "DIVERTED", "UNCONFIRMED")
    private val allowedTimePrecisions = setOf("EXACT_INSTANT", "DATE_ONLY", "MONTH", "YEAR")
    private val allowedCaptureModes = setOf("HISTORICAL_CITIES", "GPS_RECORDING")
    private val allowedTravelModes = setOf(
        "CAR", "MOTORCYCLE", "CAMPER", "TRAIN", "BUS", "FERRY", "HELICOPTER", "BICYCLE", "WALKING", "HIKING", "OTHER"
    )
    private val allowedVisitPrecisions = setOf("EXACT_DAY", "DATE_RANGE", "MONTH", "YEAR", "UNKNOWN", "UNDATED")
    private val allowedStayOverrideModes = setOf("COUNT", "TRANSIT")
    private val allowedRelationTypes = setOf(
        "VISIT_DURING_TRANSPORT_STOP", "STOP_DURING_TRANSPORT", "TREKKING_DURING_TRIP", "EXPLICITLY_RELATED"
    )

    fun validateJson(rawJson: String): ArchiveValidationResultDto {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return ArchiveValidationResultDto(
                valid = false,
                errors = listOf(ArchiveValidationIssueDto("EMPTY_INPUT", "$", "Archive JSON is empty."))
            )
        }
        val parsed = try {
            json.decodeFromString(PersonalArchiveDto.serializer(), trimmed)
        } catch (_: Exception) {
            return ArchiveValidationResultDto(
                valid = false,
                errors = listOf(
                    ArchiveValidationIssueDto(
                        code = "INVALID_JSON",
                        path = "$",
                        // Decoder messages may quote a private payload even with escaped JSON keys.
                        message = "Could not parse archive JSON."
                    )
                )
            )
        }
        return validate(parsed)
    }

    fun validate(archive: PersonalArchiveDto): ArchiveValidationResultDto {
        val errors = mutableListOf<ArchiveValidationIssueDto>()
        val warnings = mutableListOf<ArchiveValidationIssueDto>()

        if (archive.schemaVersion != PersonalArchiveDto.CURRENT_SCHEMA_VERSION) {
            errors += ArchiveValidationIssueDto(
                code = "UNSUPPORTED_SCHEMA_VERSION",
                path = "$.schemaVersion",
                message = "Unsupported archive schemaVersion=${archive.schemaVersion}; expected ${PersonalArchiveDto.CURRENT_SCHEMA_VERSION}."
            )
        }
        if (archive.exportedAt.isBlank()) {
            errors += ArchiveValidationIssueDto("MISSING_EXPORTED_AT", "$.exportedAt", "exportedAt must not be blank.")
        }
        if (archive.account.userId.isBlank()) {
            errors += ArchiveValidationIssueDto("MISSING_USER_ID", "$.account.userId", "account.userId must not be blank.")
        }

        val knownActivityIds = mutableSetOf<String>()
        val flightActivityIds = mutableSetOf<String>()

        validateFlights(archive, knownActivityIds, flightActivityIds, errors)
        val totalTrackPoints = validateTrips(archive, knownActivityIds, errors)
        validateVisits(archive, knownActivityIds, errors, warnings)
        validateCollections(archive, errors)
        validateWantEpisodes(archive, errors, warnings)
        validateMotionProjects(archive, errors)
        validateAirportBriefing(archive, errors)
        val memoryIds = mutableSetOf<String>()
        val asOf = runCatching { Instant.parse(archive.exportedAt) }.getOrNull()
        archive.privateMemories.forEachIndexed { index, entry ->
            if (!memoryIds.add(entry.id) || asOf == null || !PrivateMemoryPolicy.validEntry(entry, asOf)) {
                errors += ArchiveValidationIssueDto(
                    "INVALID_PRIVATE_MEMORY", "$.privateMemories[$index]", "Invalid or duplicate private memory."
                )
            }
        }
        validateOverrides(archive, flightActivityIds, errors, warnings)
        validateProvenance(archive, knownActivityIds, flightActivityIds, errors, warnings)

        val actualCounts = ArchiveCountsDto(
            flights = archive.flights.size,
            trips = archive.trips.size,
            trackPoints = totalTrackPoints,
            visits = archive.visits.size,
            collections = archive.collections.size,
            flightStayOverrides = archive.overrides.flightStayOverrides.size,
            countryCategoryPreferences = archive.overrides.countryCategoryPreferences.size,
            flightAuditEntries = archive.provenance.flightAuditEntries.size,
            activityRelations = archive.provenance.activityRelations.size,
            importBatches = archive.provenance.importBatches.size,
            attractionAchievements = archive.attractionAchievements.size,
            wantEpisodes = archive.wantEpisodes.size,
            motionProjects = archive.motionProjects.size,
            privateMemories = archive.privateMemories.size,
            loungeAccess = archive.airportBriefing?.loungeAccess?.size ?: 0,
            loungeVisits = archive.airportBriefing?.loungeVisits?.size ?: 0,
            baggageReports = archive.airportBriefing?.baggageReports?.size ?: 0,
            wifiReports = archive.airportBriefing?.wifiReports?.size ?: 0
        )

        if (archive.account.counts != actualCounts) {
            warnings += ArchiveValidationIssueDto(
                code = "COUNTS_MISMATCH",
                path = "$.account.counts",
                message = "Declared summary counts do not match the actual number of records in the archive."
            )
        }

        return ArchiveValidationResultDto(
            valid = errors.isEmpty(),
            schemaVersion = archive.schemaVersion,
            summary = actualCounts,
            errors = errors,
            warnings = warnings
        )
    }

    private fun validateAirportBriefing(archive: PersonalArchiveDto, errors: MutableList<ArchiveValidationIssueDto>) {
        val briefing = archive.airportBriefing ?: return
        fun issue(path: String, message: String) {
            errors += ArchiveValidationIssueDto("INVALID_AIRPORT_BRIEFING", "$.airportBriefing.$path", message)
        }
        fun time(value: String?) = value?.let { runCatching { Instant.parse(it) }.getOrNull() }
        fun period(from: String, to: String): Boolean {
            val a = time(from) ?: return false
            val b = time(to) ?: return false
            return b >= a
        }
        val byId = mutableMapOf<String, io.tripventory.shared.api.ArchiveLoungeAccessDto>()
        briefing.loungeAccess.forEachIndexed { index, row ->
            val card = row.access
            val id = card.id
            if (id.isNullOrBlank() || byId.put(id, row) != null || card.alias.isBlank() || (card.version ?: 0) <= 0 ||
                card.visitsUsed < 0 || (card.visitsLimit ?: 0) < -1 || !period(row.createdAt, row.updatedAt) ||
                card.archived != (row.archivedAt != null) || row.archivedAt?.let { time(it) == null || !period(row.createdAt,it) } == true ||
                (row.replacesArchivedId == null) != (row.replacesArchivedVersion == null)) {
                issue("loungeAccess[$index]", "Invalid or duplicate lounge card.")
            }
        }
        val predecessors = mutableSetOf<String>()
        val graph = mutableMapOf<String,String>()
        briefing.loungeAccess.forEachIndexed { index, row ->
            val priorId = row.replacesArchivedId ?: return@forEachIndexed
            val currentId = row.access.id ?: return@forEachIndexed
            val prior = byId[priorId]
            val archivedAt = prior?.archivedAt
            if (currentId == priorId || !predecessors.add(priorId) || archivedAt == null ||
                (row.replacesArchivedVersion ?: 0) <= 0 || (row.replacesArchivedVersion ?: Int.MAX_VALUE) > (prior?.access?.version ?: 0) ||
                !period(archivedAt, row.createdAt)) {
                issue("loungeAccess[$index].replacesArchivedId", "Invalid archived card reference.")
            }
            graph[currentId] = priorId
        }
        // Each chain can have only one predecessor and one successor. Track visited nodes once, avoiding quadratic scans.
        val seen = mutableSetOf<String>()
        graph.keys.forEach { start ->
            val chain = mutableSetOf<String>()
            var current: String? = start
            while (current != null && current !in seen) {
                if (!chain.add(current)) {
                    issue("loungeAccess", "Cyclic card replacement history.")
                    break
                }
                current = graph[current]
            }
            seen.addAll(chain)
        }
        if (byId.any { (id,row) -> row.access.replaced != (id in predecessors) })
            issue("loungeAccess", "Card replacement status is inconsistent.")
        val visitIds = mutableSetOf<String>()
        briefing.loungeVisits.forEachIndexed { index, row ->
            val visit = row.visit
            val id = visit.id
            if (id.isNullOrBlank() || !visitIds.add(id) ||
                visit.accessId !in byId || visit.airportId.isNullOrBlank() || visit.airportIata.isBlank() || visit.branchId.isBlank() ||
                visit.guestsCount < 0 || time(visit.visitedAt) == null || time(row.createdAt) == null ||
                visit.undone != (row.undoneAt != null) || row.undoneAt?.let { !period(row.createdAt,it) } == true) {
                issue("loungeVisits[$index]", "Invalid lounge visit or unavailable card reference.")
            }
        }
        briefing.alertPreferences?.let { row ->
            if (time(row.updatedAt) == null || row.preferences.leadMinutesBeforeDeparture !in 30..1440 ||
                row.preferences.gateReminderBufferMinutes !in 0..120) issue("alertPreferences","Invalid flight alert preferences.")
        }
        val baggageIds = mutableSetOf<String>()
        briefing.baggageReports.forEachIndexed { index,row ->
            if (row.id.isBlank() || !baggageIds.add(row.id) || row.airportId.isBlank() || row.report.airportIata.isBlank() ||
                row.report.operatingAirline.isBlank() || row.report.flightSegmentKey.isBlank() ||
                runCatching { kotlinx.datetime.LocalDate.parse(row.report.localDepartureDate) }.isFailure ||
                row.version <= 0 || row.moderationStatus.isBlank() || !period(row.createdAt,row.updatedAt) ||
                (row.linkedFlightId == null) != (row.linkedFlightVersion == null) || row.linkedFlightId?.isBlank() == true || (row.linkedFlightVersion ?: 0)<0 || (row.withdrawnByUser && !row.retracted)) {
                issue("baggageReports[$index]","Invalid or duplicate baggage report.")
            }
        }
        val wifiIds = mutableSetOf<String>()
        briefing.wifiReports.forEachIndexed { index,row ->
            if (row.id.isBlank() || !wifiIds.add(row.id) || row.airportId.isBlank() || row.report.airportIata.isBlank() ||
                row.report.networkId.isBlank() || time(row.report.measuredAt) == null || row.version <= 0 ||
                row.moderationStatus.isBlank() || !period(row.createdAt,row.updatedAt) || (row.withdrawnByUser && !row.retracted)) {
                issue("wifiReports[$index]","Invalid or duplicate Wi-Fi report.")
            }
        }
    }

    private fun validateFlights(
        archive: PersonalArchiveDto,
        knownActivityIds: MutableSet<String>,
        flightActivityIds: MutableSet<String>,
        errors: MutableList<ArchiveValidationIssueDto>
    ) {
        archive.flights.forEachIndexed { idx, flight ->
            val path = "$.flights[$idx]"
            if (flight.activityId.isBlank()) {
                errors += ArchiveValidationIssueDto("MISSING_ID", "$path.activityId", "Flight activityId must not be blank.")
            } else {
                if (!flightActivityIds.add(flight.activityId)) {
                    errors += ArchiveValidationIssueDto("DUPLICATE_ID", "$path.activityId", "Duplicate flight activityId '${flight.activityId}'.")
                }
                knownActivityIds.add(flight.activityId)
            }
            if (flight.activityStatus !in allowedActivityStatuses) {
                errors += ArchiveValidationIssueDto("INVALID_STATUS", "$path.activityStatus", "Unsupported activityStatus '${flight.activityStatus}'.")
            }
            if (flight.flightStatus !in allowedFlightStatuses) {
                errors += ArchiveValidationIssueDto("INVALID_FLIGHT_STATUS", "$path.flightStatus", "Unsupported flightStatus '${flight.flightStatus}'.")
            }
            if (flight.originAirportId.isBlank() || flight.destinationAirportId.isBlank()) {
                errors += ArchiveValidationIssueDto("MISSING_AIRPORT", path, "Flight origin and destination airport IDs are required.")
            } else if (flight.originAirportId == flight.destinationAirportId) {
                errors += ArchiveValidationIssueDto("SAME_ORIGIN_DESTINATION", path, "Flight origin and destination airports must differ.")
            }
            if (flight.timePrecision !in allowedTimePrecisions) {
                errors += ArchiveValidationIssueDto("INVALID_TIME_PRECISION", "$path.timePrecision", "Unsupported timePrecision '${flight.timePrecision}'.")
            } else if (flight.timePrecision == "EXACT_INSTANT") {
                if (flight.scheduledDepartureAt.isNullOrBlank() || flight.scheduledArrivalAt.isNullOrBlank()) {
                    errors += ArchiveValidationIssueDto("MISSING_SCHEDULE_INSTANT", path, "EXACT_INSTANT flight requires scheduledDepartureAt and scheduledArrivalAt.")
                } else if (flight.scheduledDepartureAt >= flight.scheduledArrivalAt) {
                    errors += ArchiveValidationIssueDto("INVALID_SCHEDULE_ORDER", path, "scheduledDepartureAt must precede scheduledArrivalAt.")
                }
            } else if (flight.timePrecision == "DATE_ONLY") {
                if (flight.scheduledDepartureDate.isNullOrBlank() || flight.scheduledArrivalDate.isNullOrBlank()) {
                    errors += ArchiveValidationIssueDto("MISSING_FLIGHT_DATE", path, "DATE_ONLY flight requires scheduledDepartureDate and scheduledArrivalDate.")
                } else if (flight.scheduledDepartureDate > flight.scheduledArrivalDate) {
                    errors += ArchiveValidationIssueDto("INVALID_DATE_ORDER", path, "scheduledDepartureDate must not be after scheduledArrivalDate.")
                }
                if (flight.scheduledDepartureAt != null || flight.scheduledArrivalAt != null) {
                    errors += ArchiveValidationIssueDto("FABRICATED_CLOCK_TIME", path, "DATE_ONLY flight must not carry clock timestamps.")
                }
            } else if (flight.timePrecision == "MONTH" || flight.timePrecision == "YEAR") {
                if (flight.departureSpanStart.isNullOrBlank() || flight.departureSpanEnd.isNullOrBlank()) {
                    errors += ArchiveValidationIssueDto("MISSING_FLIGHT_SPAN", path, "${flight.timePrecision} flight requires departureSpanStart and departureSpanEnd.")
                } else if (flight.departureSpanStart > flight.departureSpanEnd) {
                    errors += ArchiveValidationIssueDto("INVALID_SPAN_ORDER", path, "departureSpanStart must not be after departureSpanEnd.")
                }
                if (flight.scheduledDepartureDate != null || flight.scheduledArrivalDate != null || flight.scheduledDepartureAt != null || flight.scheduledArrivalAt != null) {
                    errors += ArchiveValidationIssueDto("FABRICATED_CLOCK_TIME", path, "${flight.timePrecision} flight must not carry exact dates or clock timestamps.")
                }
            }
        }
    }

    private fun validateTrips(
        archive: PersonalArchiveDto,
        knownActivityIds: MutableSet<String>,
        errors: MutableList<ArchiveValidationIssueDto>
    ): Int {
        val seenTripIds = mutableSetOf<String>()
        var trackPointsCount = 0
        archive.trips.forEachIndexed { idx, trip ->
            val path = "$.trips[$idx]"
            if (trip.tripId.isBlank() || !seenTripIds.add(trip.tripId)) {
                errors += ArchiveValidationIssueDto("INVALID_TRIP_ID", "$path.tripId", "Trip ID is blank or duplicated.")
            }
            if (trip.activityId.isBlank() || !knownActivityIds.add(trip.activityId)) {
                errors += ArchiveValidationIssueDto("INVALID_ACTIVITY_ID", "$path.activityId", "Trip activityId is blank or duplicated.")
            }
            if (trip.activityStatus !in allowedActivityStatuses) {
                errors += ArchiveValidationIssueDto("INVALID_STATUS", "$path.activityStatus", "Unsupported activityStatus '${trip.activityStatus}'.")
            }
            if (trip.captureMode !in allowedCaptureModes) {
                errors += ArchiveValidationIssueDto("INVALID_CAPTURE_MODE", "$path.captureMode", "Unsupported captureMode '${trip.captureMode}'.")
            }
            if (trip.travelMode !in allowedTravelModes) {
                errors += ArchiveValidationIssueDto("INVALID_TRAVEL_MODE", "$path.travelMode", "Unsupported travelMode '${trip.travelMode}'.")
            }
            trip.stops.forEachIndexed { stopIdx, stop ->
                if (stop.ordinal < 0) {
                    errors += ArchiveValidationIssueDto("INVALID_STOP_ORDINAL", "$path.stops[$stopIdx].ordinal", "Stop ordinal must be >= 0.")
                }
                if (stop.cityGeoEntityId.isBlank()) {
                    errors += ArchiveValidationIssueDto("MISSING_CITY_ID", "$path.stops[$stopIdx].cityGeoEntityId", "Stop cityGeoEntityId must not be blank.")
                }
            }
            trip.trackPoints.forEachIndexed { ptIdx, pt ->
                trackPointsCount++
                val ptPath = "$path.trackPoints[$ptIdx]"
                if (pt.sequenceNo < 0) {
                    errors += ArchiveValidationIssueDto("INVALID_SEQUENCE", "$ptPath.sequenceNo", "Track point sequenceNo must be >= 0.")
                }
                if (pt.latitude !in -90.0..90.0 || pt.longitude !in -180.0..180.0) {
                    errors += ArchiveValidationIssueDto("INVALID_COORDINATES", ptPath, "Track point coordinates out of WGS84 range.")
                }
                if (pt.accuracyMeters !in 0.0..10000.0) {
                    errors += ArchiveValidationIssueDto("INVALID_ACCURACY", "$ptPath.accuracyMeters", "Track point accuracyMeters must be in 0..10000.")
                }
            }
        }
        return trackPointsCount
    }

    private fun validateVisits(
        archive: PersonalArchiveDto,
        knownActivityIds: MutableSet<String>,
        errors: MutableList<ArchiveValidationIssueDto>,
        warnings: MutableList<ArchiveValidationIssueDto>
    ) {
        val seenVisitIds = mutableSetOf<String>()
        archive.visits.forEachIndexed { idx, visit ->
            val path = "$.visits[$idx]"
            if (visit.visitId.isBlank() || !seenVisitIds.add(visit.visitId)) {
                errors += ArchiveValidationIssueDto("INVALID_VISIT_ID", "$path.visitId", "Visit ID is blank or duplicated.")
            }
            if (visit.activityId.isBlank() || !knownActivityIds.add(visit.activityId)) {
                errors += ArchiveValidationIssueDto("INVALID_ACTIVITY_ID", "$path.activityId", "Visit activityId is blank or duplicated.")
            }
            if (visit.geoEntityId.isBlank()) {
                errors += ArchiveValidationIssueDto("MISSING_GEO_ENTITY", "$path.geoEntityId", "Visit geoEntityId must not be blank.")
            }
            if (visit.datePrecision !in allowedVisitPrecisions) {
                errors += ArchiveValidationIssueDto("INVALID_DATE_PRECISION", "$path.datePrecision", "Unsupported visit datePrecision '${visit.datePrecision}'.")
            }
            if (visit.startsOn != null && visit.endsOn != null && visit.startsOn > visit.endsOn) {
                errors += ArchiveValidationIssueDto("INVALID_DATE_ORDER", path, "Visit startsOn must not be after endsOn.")
            }
            if (visit.source == "DERIVED_PROPAGATION" && visit.notes.isNullOrBlank()) {
                warnings += ArchiveValidationIssueDto("LEGACY_DERIVED_VISIT", path, "Legacy DERIVED_PROPAGATION visit without user notes will be ignored on import.")
            }
        }
    }

    private fun validateWantEpisodes(
        archive: PersonalArchiveDto,
        errors: MutableList<ArchiveValidationIssueDto>,
        warnings: MutableList<ArchiveValidationIssueDto>,
    ) {
        val episodeIds = mutableSetOf<String>()
        val openPlaces = mutableSetOf<String>()
        val evidenceIds = archive.visits.map { it.visitId }.toSet() + archive.trips.flatMap { trip -> trip.stops.map { it.stopId } }
        archive.wantEpisodes.forEachIndexed { index, episode ->
            val path = "$.wantEpisodes[$index]"
            val wanted = runCatching { Instant.parse(episode.wantedAt) }.getOrNull()
            val closed = episode.closedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
            if (episode.episodeId.isBlank() || !episodeIds.add(episode.episodeId) ||
                episode.geoEntityId.isBlank() || episode.rowVersion < 0 ||
                wanted == null || (episode.closedAt != null && (closed == null || closed < wanted)) ||
                (episode.closedAt == null && (episode.closedTimeUncertain || !openPlaces.add(episode.geoEntityId)))
            ) {
                errors += ArchiveValidationIssueDto("INVALID_WANT_EPISODE", path, "Want episode identity, version or period is invalid.")
            }
            if (episode.linkedEvidenceId != null && episode.linkedEvidenceId !in evidenceIds) {
                warnings += ArchiveValidationIssueDto("MISSING_WANT_EVIDENCE", "$path.linkedEvidenceId", "The linked visit or stop is unavailable.")
            }
        }
    }

    /** The texts must be exactly what was hashed, and revisions must be complete: 1, 2, 3 and so on. */
    private fun validateMotionProjects(archive: PersonalArchiveDto, errors: MutableList<ArchiveValidationIssueDto>) {
        val projectIds = mutableSetOf<String>()
        archive.motionProjects.forEachIndexed { index, project ->
            val path = "$.motionProjects[$index]"
            if (project.projectId.isBlank() || !projectIds.add(project.projectId)) {
                errors += ArchiveValidationIssueDto("INVALID_MOTION_PROJECT", "$path.projectId", "Motion project ID is blank or duplicated.")
            }
            if (project.revisions.isEmpty() || project.revisions.map { it.revision } != (1..project.revisions.size).toList()) {
                errors += ArchiveValidationIssueDto("INVALID_MOTION_REVISION", "$path.revisions", "Motion revisions must start at 1 without gaps.")
            }
            project.revisions.forEachIndexed { i, revision ->
                if (!MotionTextHash.matches(revision.script, revision.scriptHash) || !MotionTextHash.matches(revision.facts, revision.factsHash)) {
                    errors += ArchiveValidationIssueDto("MOTION_HASH_MISMATCH", "$path.revisions[$i]", "Motion script or facts do not match their hash.")
                }
            }
        }
    }

    private fun validateCollections(
        archive: PersonalArchiveDto,
        errors: MutableList<ArchiveValidationIssueDto>
    ) {
        val seenIds = mutableSetOf<String>()
        archive.collections.forEachIndexed { idx, col ->
            val path = "$.collections[$idx]"
            if (col.collectionId.isBlank() || !seenIds.add(col.collectionId)) {
                errors += ArchiveValidationIssueDto("INVALID_COLLECTION_ID", "$path.collectionId", "Collection ID is blank or duplicated.")
            }
            if (col.name.isBlank()) {
                errors += ArchiveValidationIssueDto("MISSING_COLLECTION_NAME", "$path.name", "Collection name must not be blank.")
            }
        }
    }

    private fun validateOverrides(
        archive: PersonalArchiveDto,
        flightActivityIds: Set<String>,
        errors: MutableList<ArchiveValidationIssueDto>,
        warnings: MutableList<ArchiveValidationIssueDto>
    ) {
        archive.overrides.flightStayOverrides.forEachIndexed { idx, ov ->
            val path = "$.overrides.flightStayOverrides[$idx]"
            if (ov.mode !in allowedStayOverrideModes) {
                errors += ArchiveValidationIssueDto("INVALID_OVERRIDE_MODE", "$path.mode", "Unsupported flight stay override mode '${ov.mode}'.")
            }
            if (ov.activityId !in flightActivityIds) {
                warnings += ArchiveValidationIssueDto("ORPHAN_OVERRIDE", "$path.activityId", "Override references flight '${ov.activityId}' not present in flights list.")
            }
        }
        archive.overrides.countryCountingOptions?.let { opts ->
            if (opts.transitThresholdMinutes !in 30..1440) {
                errors += ArchiveValidationIssueDto(
                    code = "INVALID_TRANSIT_THRESHOLD",
                    path = "$.overrides.countryCountingOptions.transitThresholdMinutes",
                    message = "transitThresholdMinutes must be between 30 and 1440."
                )
            }
        }
    }

    private fun validateProvenance(
        archive: PersonalArchiveDto,
        knownActivityIds: Set<String>,
        flightActivityIds: Set<String>,
        errors: MutableList<ArchiveValidationIssueDto>,
        warnings: MutableList<ArchiveValidationIssueDto>
    ) {
        archive.provenance.activityRelations.forEachIndexed { idx, rel ->
            val path = "$.provenance.activityRelations[$idx]"
            if (rel.activityId == rel.relatedActivityId) {
                errors += ArchiveValidationIssueDto("SELF_RELATION", path, "Activity relation cannot link an activity to itself.")
            }
            if (rel.relationType !in allowedRelationTypes) {
                errors += ArchiveValidationIssueDto("INVALID_RELATION_TYPE", "$path.relationType", "Unsupported relationType '${rel.relationType}'.")
            }
            if (rel.activityId !in knownActivityIds || rel.relatedActivityId !in knownActivityIds) {
                warnings += ArchiveValidationIssueDto("DANGLING_RELATION", path, "Activity relation references an activity not present in this archive.")
            }
        }
        archive.provenance.flightAuditEntries.forEachIndexed { idx, audit ->
            if (audit.activityId !in flightActivityIds) {
                warnings += ArchiveValidationIssueDto(
                    code = "ORPHAN_AUDIT",
                    path = "$.provenance.flightAuditEntries[$idx].activityId",
                    message = "Audit entry references flight '${audit.activityId}' not present in flights list."
                )
            }
        }
    }
}

/** Formats a road trip's recorded GPS track points as a standards-compliant GPX 1.1 document. */
object PersonalArchiveGpx {
    fun toGpxXml(trip: ArchiveRoadTripDto): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"Tripventory\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        append("  <metadata><name>${escapeXml(trip.title)}</name></metadata>\n")
        append("  <trk>\n")
        append("    <name>${escapeXml(trip.title)}</name>\n")
        append("    <trkseg>\n")
        trip.trackPoints.sortedBy { it.sequenceNo }.forEach { pt ->
            append("      <trkpt lat=\"${pt.latitude}\" lon=\"${pt.longitude}\">")
            if (pt.altitudeMeters != null) append("<ele>${pt.altitudeMeters}</ele>")
            append("<time>${escapeXml(pt.recordedAt)}</time>")
            append("</trkpt>\n")
        }
        append("    </trkseg>\n")
        append("  </trk>\n")
        append("</gpx>\n")
    }

    private fun escapeXml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
