package io.tripventory.story.application

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.common.ConflictException
import io.tripventory.common.UserTimelineLock
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.exchange.ExchangeHistoricalFlightWriter
import io.tripventory.exchange.resolvePortableCountrySide
import io.tripventory.imports.application.BatchFlightFact
import io.tripventory.imports.application.TravelRevealEvaluator
import io.tripventory.shared.flight.storyFlightNumber
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryCommitResponseDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.story.OrderEdge
import io.tripventory.shared.domain.story.OrderGraph
import io.tripventory.shared.domain.story.OrderValidationResult
import io.tripventory.story.signature.SignaturePlaceCatalogLoader
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateRange
import io.tripventory.visits.domain.VisitDateSemantics
import io.tripventory.visits.domain.VisitSource
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * Atomic, durable, idempotent Travel Story commit (OD-62, OD-63, §11).
 *
 * - Executes inside ONE `@Transactional` boundary under [UserTimelineLock].
 * - Enforces operation-ID idempotency via `story_commit_operation` (same payload hash returns the stored response;
 *   conflicting payload hash throws 409).
 * - Delegates the authoritative before/after World Reveal diff to the canonical [TravelRevealEvaluator]
 *   shared with `ImportRevealService` — zero shadow evaluators, zero extra TP for repeat visits.
 */
@Service
class StoryCommitService(
    private val jdbc: JdbcTemplate,
    private val timelineLock: UserTimelineLock,
    private val visits: VisitEpisodeService,
    private val flights: ManualFlightService,
    private val portableFlights: ExchangeHistoricalFlightWriter,
    private val flightRepository: FlightActivityRepository,
    private val footprintRepository: UserFootprintRepository,
    private val revealEvaluator: TravelRevealEvaluator,
    private val objectMapper: ObjectMapper,
    private val draftCleanup: ObjectProvider<StoryDraftCleanupPort>,
    private val baseAcceptance: ObjectProvider<StoryBaseAcceptancePort>,
    private val signatureCatalog: ObjectProvider<SignaturePlaceCatalogLoader>,
    private val signaturePlaces: ObjectProvider<StorySignaturePlacesPort>,
    private val timelineUndo: TimelineUndoStore,
) {
    @Transactional
    fun commit(userId: UUID, request: StoryCommitRequestDto, languageTag: String = "en", timelineV1: Boolean = false): StoryCommitResponseDto {
        val operationId = try {
            UUID.fromString(request.operationId)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("A valid operation ID is required to save your story")
        }
        val serialized = objectMapper.writeValueAsString(request)
        val requestHash = sha256(if (timelineV1) "timeline-v1:$serialized" else serialized)
        timelineLock.lock(userId)

        // Check idempotency receipt under the user timeline lock.
        val existing = jdbc.query(
            "SELECT request_hash, result_payload::text FROM story_commit_operation WHERE user_id = ? AND operation_id = ?",
            { rs, _ -> rs.getString(1) to rs.getString(2) },
            userId, operationId
        ).firstOrNull()
        if (existing != null) {
            if (existing.first != requestHash) {
                throw ConflictException("This save operation ID was already used for different story selections")
            }
            if (timelineV1) return timelineUndo.replay(existing.second)
            val cached = objectMapper.readValue(existing.second, StoryCommitResponseDto::class.java)
            return cached.copy(replayed = true)
        }

        if (timelineV1) timelineUndo.validateSelection(userId, request)

        // Snapshot authoritative BEFORE state once (O(U)).
        val preFacts = footprintRepository.loadFacts(userId)
        val preTouched = TravelRevealEvaluator.touchedIds(preFacts)
        val preNodes = if (preTouched.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, preTouched)
        val preFootprint = FootprintPolicy.evaluate(
            preFacts.flights, preFacts.stops, preFacts.visits, preNodes, preFacts.transitThresholdMinutes, preFacts.achievements
        )
        val preVisitedEntities = preFootprint.places.keys + preFootprint.cities.keys + preFootprint.territorialUnits.keys

        val createdJourneyIds = mutableListOf<String>()
        val createdVisitIds = mutableListOf<String>()
        val createdFlightIds = mutableListOf<String>()
        val addedFlightIds = mutableSetOf<String>()
        var repeatVisitsAdded = 0
        val seenInThisCommit = preVisitedEntities.toMutableSet()

        fun createVisit(visit: StoryVisitDraftDto, journeyId: UUID?, keyToNodeId: MutableMap<String, UUID>,
                        tripYear: Int? = null): String {
            require(!visit.needsResolution) { "Please resolve or remove this place before saving" }
            val entityId = visit.geoEntityId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?: throw IllegalArgumentException("Please resolve or remove \"${visit.rawMention}\" before saving")
            val authoritativeType = jdbc.query(
                """SELECT entity_type FROM geo_entity WHERE id = ? AND canonical_entity_id IS NULL
                     AND lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')""".trimIndent(),
                { rs, _ -> rs.getString(1) }, entityId
            ).singleOrNull()
            require(authoritativeType != null && (visit.entityType == null || authoritativeType == visit.entityType) &&
                authoritativeType in setOf("CITY", "ATTRACTION", "TERRITORIAL_UNIT")) {
                "This place is no longer a matching canonical entity. Review or remove it before saving."
            }
            val precision = VisitDatePrecision.valueOf(visit.time.precision.uppercase())
            val semantics = VisitDateSemantics.valueOf(visit.time.semantics.uppercase())
            val startsOn = visit.time.startsOn?.let(LocalDate::parse)
            val endsOn = visit.time.endsOn?.let(LocalDate::parse)
            VisitDateRange.normalize(precision, startsOn, endsOn)
            if (visit.mappedFromCityId != null &&
                signaturePlaces.getIfAvailable()?.isReviewedCityEquivalent(visit, tripYear) != true) {
                throw ConflictException("This reviewed city and attraction relationship is no longer valid for the selected visit. Review your story before saving.")
            }
            val timeMeta = serializeTimeMeta(visit.time)
            val provDetail = objectMapper.writeValueAsString(
                mapOf(
                    "rawMention" to visit.rawMention.take(80),
                    "occurrenceIndex" to visit.occurrenceIndex,
                    "mappedFromCityId" to visit.mappedFromCityId,
                    "mappedFromCityName" to visit.mappedFromCityName?.take(80),
                    "justTheTown" to visit.justTheTown,
                    "repeatCountHint" to visit.repeatCountHint,
                    "provenanceNote" to visit.provenanceNote?.take(180)
                ).filterValues { it != null }
            )
            if (journeyId == null && authoritativeType == "TERRITORIAL_UNIT") {
                val allowed = jdbc.query(
                    "SELECT allow_manual_country_marking FROM user_country_counting_options WHERE user_id = ?",
                    { rs, _ -> rs.getBoolean(1) }, userId
                ).firstOrNull() ?: false
                if (!allowed) {
                    throw ConflictException("Enable manual country marking in Settings before saving a country-only visit")
                }
            }
            val countrySides = visit.countrySideIds.map(UUID::fromString).takeIf { it.isNotEmpty() }
            if (visit.countrySideCodes.isNotEmpty()) {
                require(visit.countrySideCodes.size <= 8 && visit.countrySideCodes.distinct().size == visit.countrySideCodes.size)
                val resolvedSides = visit.countrySideCodes.map { code -> resolvePortableCountrySide(jdbc,code) }
                require(countrySides?.toSet() == resolvedSides.toSet()) { "The reviewed country side identity changed" }
            }
            val created = visits.create(
                userId,
                CreateVisitCommand(
                    geoEntityId = entityId,
                    precision = precision,
                    startsOn = if (precision == VisitDatePrecision.UNKNOWN) null else startsOn,
                    endsOn = if (precision == VisitDatePrecision.UNKNOWN) null else endsOn,
                    notes = visit.notes,
                    source = VisitSource.TRAVEL_STORY,
                    countryGeoEntityIds = countrySides,
                    allowRepeat = true,
                    dateSemantics = semantics,
                    timeMetaJson = timeMeta,
                    provenanceKind = if (visit.mappedFromCityId != null) "CITY_EQUIVALENT" else "TRAVEL_STORY",
                    provenanceDetailJson = provDetail,
                    journeyId = journeyId,
                    orderRank = visit.orderRank
                )
            )
            val entityIdStr = entityId.toString()
            if (!seenInThisCommit.add(entityIdStr)) {
                repeatVisitsAdded++
            }
            createdVisitIds += created.id.toString()
            if (journeyId != null) {
                val memberId = UUID.randomUUID()
                jdbc.update(
                    """INSERT INTO travel_journey_member(id, journey_id, user_id, activity_id, member_kind, occurrence_key, group_label, order_rank, created_by_journey)
                       VALUES (?, ?, ?, ?, 'VISIT', ?, ?, ?, TRUE)""".trimIndent(),
                    memberId, journeyId, userId, created.activityId, visit.clientKey, visit.groupLabel, visit.orderRank
                )
                keyToNodeId[visit.clientKey] = memberId
            }
            return created.id.toString()
        }

        fun createFlight(flight: StoryFlightDraftDto, journeyId: UUID?, keyToNodeId: MutableMap<String, UUID>): String {
            val verdictRequiresConfirmation = flight.passengerNameVerdict != null &&
                !flight.passengerNameVerdict.equals("MATCH", ignoreCase = true)
            if ((flight.portableFlight != null || flight.needsPassengerConfirmation || verdictRequiresConfirmation) && request.passengerNameMatches != true) {
                throw ConflictException("Confirm that the passenger name matches yours before saving booking flights")
            }
            val originId = flight.originAirportId?.let(UUID::fromString)
                ?: throw IllegalArgumentException("Choose an origin airport for flight")
            val destId = flight.destinationAirportId?.let(UUID::fromString)
                ?: throw IllegalArgumentException("Choose a destination airport for flight")
            val mutationId = deterministicUuid(operationId, "flight:${flight.clientKey}")
            val createdId = if (flight.portableFlight != null) {
                portableFlights.create(userId, mutationId, flight)
            } else {
                val originCode = airportCode(originId) ?: throw IllegalArgumentException("Origin airport has no code")
                val destCode = airportCode(destId) ?: throw IllegalArgumentException("Destination airport has no code")
                val precision = FlightTimePrecision.entries.firstOrNull { it.name.equals(flight.timePrecision, ignoreCase = true) }
                    ?: throw IllegalArgumentException("Choose a supported flight date precision before saving")
                val status = when {
                    flight.status.equals("PLANNED", ignoreCase = true) -> FlightStatus.PLANNED
                    flight.status.equals("COMPLETED", ignoreCase = true) -> FlightStatus.COMPLETED
                    else -> throw IllegalArgumentException("Choose whether the flight is planned or completed before saving")
                }
                val coarseSpan = buildCoarseFlightSpan(flight, precision)
                val (depMoment, arrMoment) = if (coarseSpan == null) buildFlightMoments(flight, precision) else null to null
                flights.create(
                    userId,
                    ManualFlightCommand(
                        clientMutationId = mutationId,
                        flightNumber = storyFlightNumber(flight.flightNumber),
                        originIata = originCode,
                        destinationIata = destCode,
                        departure = depMoment,
                        arrival = arrMoment,
                        status = status,
                        timePrecision = precision,
                        departureSpanStart = coarseSpan?.first?.toString(),
                        departureSpanEnd = coarseSpan?.second?.toString(),
                    )
                ).id
            }
            // The chosen canonical airport must survive historical code resolution.
            // A reused IATA code must not silently save a different airport.
            require(flightRepository.scheduledAirportIds(userId, createdId) == (originId to destId)) {
                "The saved flight airports do not match the reviewed airports for this date. Please choose them again."
            }
            createdFlightIds += createdId.toString()
            addedFlightIds += createdId.toString()
            if (journeyId != null) {
                val memberId = UUID.randomUUID()
                jdbc.update(
                    """INSERT INTO travel_journey_member(id, journey_id, user_id, activity_id, member_kind, occurrence_key, created_by_journey)
                       VALUES (?, ?, ?, ?, 'FLIGHT', ?, TRUE)""".trimIndent(),
                    memberId, journeyId, userId, createdId, flight.clientKey
                )
                keyToNodeId[flight.clientKey] = memberId
            }
            return createdId.toString()
        }

        val acceptedByJourney = request.acceptedSuggestions
            .filter { it.selected && !it.rejected }
            .groupBy { it.journeyClientKey }

        // 1. Journeys + their included visits, flights, accepted signature suggestions, legs, and order edges.
        request.journeys.filter { it.included }.forEach { journey ->
            val journeyId = UUID.randomUUID()
            val journeyActivityId = UUID.randomUUID()
            val keyToNodeId = mutableMapOf<String, UUID>()

            jdbc.update(
                "INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'UNKNOWN_TRANSPORT', 'COMPLETED')",
                journeyActivityId, userId
            )
            val precision = VisitDatePrecision.valueOf(journey.time.precision.uppercase()).name
            VisitDateRange.normalize(VisitDatePrecision.valueOf(precision),
                journey.time.startsOn?.let(LocalDate::parse), journey.time.endsOn?.let(LocalDate::parse))
            journey.legs.forEach { leg -> leg.canonicalTime() }
            val startsOn = if (precision == "UNKNOWN") null else journey.time.startsOn?.let(LocalDate::parse)
            val endsOn = if (precision == "UNKNOWN") null else journey.time.endsOn?.let(LocalDate::parse)
            val orderMode = journey.orderMode.uppercase().takeIf { it in setOf("ORDERED", "PARTIAL", "UNORDERED") } ?: "UNORDERED"
            val effectiveOriginSource = if (journey.originClearedByUser) "UNKNOWN"
            else journey.originSource.uppercase().takeIf { it in VALID_ORIGIN_SOURCES } ?: "UNKNOWN"
            val effectiveOriginId = if (effectiveOriginSource == "UNKNOWN") null else journey.originGeoEntityId?.let(UUID::fromString)
            val effectiveOriginLabel = if (effectiveOriginSource == "UNKNOWN") null else journey.originLabel?.take(200)
            val effectiveOriginReason = if (effectiveOriginSource == "UNKNOWN") null else journey.originReason?.take(240)
            val returnSource = journey.returnSource.uppercase().takeIf { it in VALID_ORIGIN_SOURCES } ?: "UNKNOWN"
            val semantics = VisitDateSemantics.valueOf(journey.time.semantics.uppercase()).name

            jdbc.update(
                """INSERT INTO travel_journey(
                     id, user_id, activity_id, title, title_is_custom, date_precision, date_semantics,
                     starts_on, ends_on, time_meta, order_mode,
                     origin_geo_entity_id, origin_raw_label, origin_source, origin_reason,
                     return_geo_entity_id, return_raw_label, return_source,
                     notes, source)
                   VALUES (?, ?, ?, ?, FALSE, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'TRAVEL_STORY')""".trimIndent(),
                journeyId, userId, journeyActivityId, journey.title.trim().ifBlank { "Journey" }.take(160),
                precision, semantics, startsOn, endsOn, serializeTimeMeta(journey.time), orderMode,
                effectiveOriginId, effectiveOriginLabel, effectiveOriginSource, effectiveOriginReason,
                journey.returnGeoEntityId?.let(UUID::fromString), journey.returnLabel?.take(200), returnSource,
                journey.notes?.take(4000)
            )
            createdJourneyIds += journeyId.toString()

            val includedVisitsByKey = journey.visits.filter { it.included }.associateBy { it.clientKey }
            includedVisitsByKey.values.forEach { visit ->
                createVisit(visit, journeyId, keyToNodeId, startsOn?.year)
            }
            journey.flights.filter { it.included }.forEach { flight ->
                createFlight(flight, journeyId, keyToNodeId)
            }

            // Accepted Signature Places for this journey — server-side re-validation guarantees
            // orphaned, excluded, suppressed, duplicate, unlinked, or stale-destination suggestions are NEVER written.
            acceptedByJourney[journey.clientKey].orEmpty().forEach { sug ->
                val parentVisit = includedVisitsByKey[sug.visitClientKey] ?: return@forEach
                if (parentVisit.justTheTown) return@forEach
                val parentCtx = parentVisit.sightingContext?.trim()?.uppercase()
                if (parentCtx != null && parentCtx in SUPPRESSING_CONTEXTS) return@forEach
                if (parentVisit.suppressedReasons.any { it.trim().uppercase() in SUPPRESSING_CONTEXTS }) return@forEach
                val destMatches = sug.destinationGeoEntityId == parentVisit.geoEntityId ||
                    sug.destinationGeoEntityId == parentVisit.mappedFromCityId
                if (!destMatches) return@forEach
                if (sug.targetGeoEntityId == parentVisit.geoEntityId) return@forEach

                val sugEntityId = runCatching { UUID.fromString(sug.targetGeoEntityId) }.getOrNull() ?: return@forEach
                val destEntityId = runCatching { UUID.fromString(sug.destinationGeoEntityId) }.getOrNull() ?: return@forEach
                if (!isValidSuggestionTarget(sugEntityId, destEntityId)) return@forEach

                // Inherit the parent visit's temporal context first; fall back to journey window only if parent is UNKNOWN.
                val effectiveTime = if (parentVisit.time.precision != "UNKNOWN") parentVisit.time
                else journey.time.copy(semantics = "WINDOW", inheritedFromJourney = true)
                val sugPrecision = effectiveTime.precision.uppercase().takeIf { it in VALID_PRECISIONS } ?: "UNKNOWN"
                val sugStartsOn = if (sugPrecision == "UNKNOWN") null else effectiveTime.startsOn?.let(LocalDate::parse)
                val sugEndsOn = if (sugPrecision == "UNKNOWN") null else effectiveTime.endsOn?.let(LocalDate::parse)
                val sugSemantics = runCatching { VisitDateSemantics.valueOf(effectiveTime.semantics.uppercase()) }
                    .getOrElse { VisitDateSemantics.WINDOW }

                val provDetail = objectMapper.writeValueAsString(
                    mapOf(
                        "signatureSuggestionKey" to sug.suggestionKey,
                        "associationClass" to sug.associationClass,
                        "rationale" to sug.rationale.take(240),
                        "fromDestinationId" to sug.destinationGeoEntityId,
                        "fromDestinationName" to sug.destinationName.take(80)
                    )
                )
                val created = visits.create(
                    userId,
                    CreateVisitCommand(
                        geoEntityId = sugEntityId,
                        precision = runCatching { VisitDatePrecision.valueOf(sugPrecision) }.getOrElse { VisitDatePrecision.UNKNOWN },
                        startsOn = sugStartsOn,
                        endsOn = sugEndsOn,
                        source = VisitSource.TRAVEL_STORY,
                        allowRepeat = true,
                        dateSemantics = sugSemantics,
                        timeMetaJson = serializeTimeMeta(effectiveTime),
                        provenanceKind = "SIGNATURE_PLACE",
                        provenanceDetailJson = provDetail,
                        journeyId = journeyId
                    )
                )
                if (!seenInThisCommit.add(sugEntityId.toString())) repeatVisitsAdded++
                createdVisitIds += created.id.toString()
                val memberId = UUID.randomUUID()
                jdbc.update(
                    """INSERT INTO travel_journey_member(id, journey_id, user_id, activity_id, member_kind, occurrence_key, created_by_journey)
                       VALUES (?, ?, ?, ?, 'VISIT', ?, TRUE)""".trimIndent(),
                    memberId, journeyId, userId, created.activityId, sug.suggestionKey
                )
                keyToNodeId[sug.suggestionKey] = memberId
            }

            // Multi-mode legs (mode may honestly be UNKNOWN); honor cleared journey origin.
            journey.legs.forEach { leg ->
                val legId = UUID.randomUUID()
                val mode = TravelMode.fromStoryApi(leg.travelMode)
                val dir = leg.direction.uppercase().takeIf { it in setOf("OUTBOUND", "RETURN", "INTERNAL", "UNSPECIFIED") } ?: "UNSPECIFIED"
                val clearLegOrigin = effectiveOriginSource == "UNKNOWN" && dir == "OUTBOUND" &&
                    (leg.originInferred || leg.originSource in setOf("INFERRED_BASE", "SAVED_BASE"))
                val legOriginSource = if (clearLegOrigin) "UNKNOWN"
                else leg.originSource.uppercase().takeIf { it in VALID_ORIGIN_SOURCES } ?: "UNKNOWN"
                val legDestSource = leg.destinationSource.uppercase().takeIf { it in VALID_ORIGIN_SOURCES } ?: "UNKNOWN"
                jdbc.update(
                    """INSERT INTO travel_journey_leg(
                         id, journey_id, user_id, travel_mode, direction,
                         origin_geo_entity_id, origin_raw_label, origin_inferred, origin_source, origin_reason,
                         destination_geo_entity_id, destination_raw_label, destination_inferred, destination_source,
                         after_member_group, before_member_group, order_rank, notes, time_meta)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)""".trimIndent(),
                    legId, journeyId, userId, mode.name, dir,
                    if (clearLegOrigin) null else leg.originGeoEntityId?.let(UUID::fromString),
                    if (clearLegOrigin) null else leg.originLabel?.take(200),
                    if (clearLegOrigin) false else leg.originInferred,
                    legOriginSource,
                    if (clearLegOrigin) null else leg.originReason?.take(240),
                    leg.destinationGeoEntityId?.let(UUID::fromString), leg.destinationLabel?.take(200), leg.destinationInferred, legDestSource,
                    leg.afterMemberGroup?.take(80), leg.beforeMemberGroup?.take(80), leg.orderRank, leg.notes?.take(1000), leg.canonicalTime()?.let { objectMapper.writeValueAsString(it) }
                )
                keyToNodeId[leg.clientKey] = legId
            }

            // Partial ordering edges validated for cycles.
            if (journey.orderEdges.isNotEmpty()) {
                val mappedEdges = journey.orderEdges.mapNotNull { e ->
                    val before = keyToNodeId[e.beforeKey]
                    val after = keyToNodeId[e.afterKey]
                    if (before != null && after != null && before != after) OrderEdge(before.toString(), after.toString()) else null
                }
                val validation = OrderGraph.validate(keyToNodeId.values.map(UUID::toString), mappedEdges)
                if (validation is OrderValidationResult.CycleDetected) {
                    throw IllegalArgumentException("Journey \"${journey.title}\" has contradictory ordering links")
                }
                mappedEdges.forEach { edge ->
                    jdbc.update(
                        """INSERT INTO travel_journey_order_edge(id, journey_id, user_id, before_node_id, after_node_id)
                           VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""".trimIndent(),
                        UUID.randomUUID(), journeyId, userId, UUID.fromString(edge.beforeId), UUID.fromString(edge.afterId)
                    )
                }
            }
        }

        // 2. Standalone visits and flights.
        val dummyNodes = mutableMapOf<String, UUID>()
        request.standaloneVisits.filter { it.included }.forEach { createVisit(it, null, dummyNodes) }
        request.standaloneFlights.filter { it.included }.forEach { createFlight(it, null, dummyNodes) }

        // 3. Optional user-accepted inferred base saved to Travel Context (never auto-saved without explicit opt-in).
        request.saveInferredBase?.let { base ->
            baseAcceptance.getIfAvailable()?.acceptInferredBase(
                userId, UUID.fromString(base.geoEntityId), base.periodStartYear, base.periodEndYear
            )
        }

        // 4. Delete temporary story draft on confirm (OD-61).
        request.draftId?.let { runCatching { UUID.fromString(it) }.getOrNull() }?.let { draftId ->
            draftCleanup.getIfAvailable()?.deleteForUser(userId, draftId)
        }

        // 5. Authoritative AFTER snapshot & canonical reveal diff (repeat visits add history, ZERO extra TP!).
        val postFacts = footprintRepository.loadFacts(userId)
        val postTouched = TravelRevealEvaluator.touchedIds(postFacts)
        val postNodes = if (postTouched.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, postTouched)
        val postFootprint = FootprintPolicy.evaluate(
            postFacts.flights, postFacts.stops, postFacts.visits, postNodes, postFacts.transitThresholdMinutes, postFacts.achievements
        )
        val addedBatchFlights = postFacts.flights
            .filter { it.id in addedFlightIds }
            .map { BatchFlightFact(segment = it) }
        val preAircraft = revealEvaluator.loadPreExistingAircraft(userId, addedFlightIds)
        val reveal = revealEvaluator.evaluate(
            userId = userId,
            operationId = operationId,
            preFootprint = preFootprint,
            postFootprint = postFootprint,
            preAircraft = preAircraft,
            addedFlights = addedBatchFlights,
            transitThresholdMinutes = preFacts.transitThresholdMinutes,
            languageTag = languageTag
        )

        val response = StoryCommitResponseDto(
            operationId = operationId.toString(),
            createdJourneyIds = createdJourneyIds,
            createdVisitIds = createdVisitIds,
            createdFlightIds = createdFlightIds,
            replayed = false,
            reveal = reveal,
            totalVisitsAdded = createdVisitIds.size,
            repeatVisitsAdded = repeatVisitsAdded,
            flightsAdded = createdFlightIds.size,
            journeysAdded = createdJourneyIds.size
        )
        jdbc.update(
            """INSERT INTO story_commit_operation(user_id, operation_id, request_hash, result_payload)
               VALUES (?, ?, ?, ?::jsonb)""".trimIndent(),
            userId, operationId, requestHash, if (timelineV1) timelineUndo.encode(userId, response) else objectMapper.writeValueAsString(response)
        )
        return response
    }

    /** Server-side verification that an accepted suggestion is a non-conflated active attraction backed by a boundary link or reviewed rule. */
    private fun isValidSuggestionTarget(targetEntityId: UUID, destinationEntityId: UUID): Boolean {
        val target = jdbc.query(
            """SELECT pd.unesco_ref,
                      (SELECT e.external_id FROM geo_entity_external_id e
                        WHERE e.geo_entity_id = g.id AND e.source_code = 'TRIPVENTORY_CURATED_SIGHT'
                        ORDER BY e.external_id LIMIT 1) AS curated_slug
                 FROM geo_entity g
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = g.id
                WHERE g.id = ? AND g.entity_type = 'ATTRACTION' AND g.lifecycle_status = 'ACTIVE'""".trimIndent(),
            { rs, _ -> rs.getString("unesco_ref") to rs.getString("curated_slug") },
            targetEntityId
        ).firstOrNull() ?: return false
        val (targetUnescoRef, targetCuratedSlug) = target
        if (targetUnescoRef != null && targetUnescoRef in SignaturePlaceCatalogLoader.EXCLUDED_CONFLATED_UNESCO_REFS) {
            return false
        }
        val withinBoundary = jdbc.queryForObject(
            """SELECT count(*) FROM geo_entity_relationship
                WHERE child_geo_entity_id = ? AND parent_geo_entity_id = ?
                  AND relationship_type = 'WITHIN_CITY_BOUNDARY'""".trimIndent(),
            Int::class.java, targetEntityId, destinationEntityId
        ) ?: 0
        if (withinBoundary > 0) return true

        val rules = signatureCatalog.getIfAvailable()?.signatureRules ?: return false
        val dest = jdbc.query(
            """SELECT g.canonical_name, t.geo_entity_id AS country_id, upper(t.iso_3166_1_alpha3) AS iso3
                 FROM geo_entity g
                 JOIN geo_entity_relationship r ON r.child_geo_entity_id = g.id
                 JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                WHERE g.id = ? AND g.lifecycle_status = 'ACTIVE' AND t.iso_3166_1_alpha3 IS NOT NULL
                ORDER BY r.parent_geo_entity_id LIMIT 1""".trimIndent(),
            { rs, _ -> Triple(rs.getString("canonical_name"), rs.getObject("country_id", UUID::class.java), rs.getString("iso3")) },
            destinationEntityId
        ).firstOrNull() ?: return false
        val (destName, destCountryId, destIso3) = dest
        val sameCountry = (jdbc.queryForObject(
            """SELECT count(*) FROM geo_entity_relationship
                WHERE child_geo_entity_id = ? AND parent_geo_entity_id = ?""".trimIndent(),
            Int::class.java, targetEntityId, destCountryId
        ) ?: 0) > 0
        if (!sameCountry) return false
        return rules.any { rule ->
            rule.reviewStatus == "REVIEWED" &&
                rule.associationClass != "NONE" &&
                rule.cityCountryIso3 == destIso3 &&
                rule.cityName.equals(destName, ignoreCase = true) &&
                ((targetUnescoRef != null && rule.attractionUnescoRef == targetUnescoRef) ||
                    (targetCuratedSlug != null && rule.curatedSlug == targetCuratedSlug))
        }
    }

    /** Draft year/month fields describe a closed period, not an observed calendar day. */
    private fun buildCoarseFlightSpan(flight: StoryFlightDraftDto, precision: FlightTimePrecision): Pair<LocalDate, LocalDate>? {
        if (precision != FlightTimePrecision.MONTH && precision != FlightTimePrecision.YEAR) return null
        val date = if (precision == FlightTimePrecision.YEAR && flight.departureDate == null) {
            LocalDate.of(requireNotNull(flight.knownYear), 1, 1)
        } else LocalDate.parse(requireNotNull(flight.departureDate) { "A flight date is required before saving" })
        return if (precision == FlightTimePrecision.MONTH) {
            val month = YearMonth.from(date)
            month.atDay(1) to month.atEndOfMonth()
        } else {
            LocalDate.of(date.year, 1, 1) to LocalDate.of(date.year, 12, 31)
        }
    }

    private fun buildFlightMoments(flight: StoryFlightDraftDto, precision: FlightTimePrecision): Pair<ManualFlightMoment, ManualFlightMoment> {
        val depDateStr = requireNotNull(flight.departureDate) { "A flight date is required before saving" }
        val depDate = LocalDate.parse(depDateStr)
        return when (precision) {
            FlightTimePrecision.MONTH, FlightTimePrecision.YEAR -> error("Coarse flight moments must be absent")
            FlightTimePrecision.DATE_ONLY -> {
                val arrDate = flight.arrivalDate?.let(LocalDate::parse) ?: depDate
                ManualFlightMoment(depDate.toString()) to ManualFlightMoment(arrDate.toString())
            }
            FlightTimePrecision.EXACT_INSTANT -> {
                val arrDate = flight.arrivalDate?.let(LocalDate::parse) ?: depDate
                val depTime = requireNotNull(flight.departureTime) { "Departure time is required for a timed flight" }
                val arrTime = requireNotNull(flight.arrivalTime) { "Arrival time is required for a timed flight" }
                ManualFlightMoment("${depDate}T$depTime") to ManualFlightMoment("${arrDate}T$arrTime")
            }
        }
    }

    private fun airportCode(geoEntityId: UUID): String? = jdbc.query(
        // The resolver interprets a three-character code as historical IATA. Prefer the
        // selected airport's stable ICAO/OurAirports identifier wherever possible.
        """SELECT CASE WHEN length(trim(source_ident)) <> 3 AND length(trim(source_ident)) >= 2
                       THEN trim(source_ident)
                       ELSE COALESCE(NULLIF(trim(current_iata_code), ''), source_ident) END
             FROM airport_detail WHERE geo_entity_id = ?""".trimIndent(),
        { rs, _ -> rs.getString(1) }, geoEntityId
    ).firstOrNull()

    private fun serializeTimeMeta(time: StoryTimeDto): String? {
        val map = mapOf(
            "season" to time.season,
            "hemisphere" to time.hemisphere,
            "decade" to time.decade,
            "ageYears" to time.ageYears,
            "openEndDirection" to time.openEndDirection,
            "rawExpression" to time.rawExpression?.take(60),
            "resolutionNote" to time.resolutionNote?.take(120),
            "approximate" to time.approximate.takeIf { it },
            "inheritedFromJourney" to time.inheritedFromJourney.takeIf { it }
        ).filterValues { it != null }
        return if (map.isEmpty()) null else objectMapper.writeValueAsString(map)
    }

    private fun deterministicUuid(namespace: UUID, name: String): UUID =
        UUID.nameUUIDFromBytes("$namespace:$name".toByteArray(StandardCharsets.UTF_8))

    private fun sha256(input: String): String =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        private val VALID_ORIGIN_SOURCES = setOf("EXPLICIT", "NARRATIVE", "SAVED_BASE", "INFERRED_BASE", "UNKNOWN")
        private val VALID_PRECISIONS = setOf(
            "EXACT_DAY", "DATE_RANGE", "MONTH", "MONTH_RANGE", "YEAR", "YEAR_RANGE",
            "SEASON", "DECADE", "APPROXIMATE", "OPEN_ENDED", "UNKNOWN"
        )
        private val SUPPRESSING_CONTEXTS = setOf(
            "TRANSIT", "TRANSIT_ONLY", "DROVE_THROUGH", "BUSINESS_NO_SIGHTSEEING",
            "BUSINESS_ONLY", "EXTERIOR_ONLY", "FROM_AFAR", "NEGATED", "CLOSED"
        )
    }
}
