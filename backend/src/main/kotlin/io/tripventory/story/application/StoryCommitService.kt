package io.tripventory.story.application

import io.tripventory.achievements.application.AchievementInputs
import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.aviation.application.AircraftTypeService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.common.ConflictException
import io.tripventory.common.UserTimelineLock
import io.tripventory.countries.application.TouristArrivals
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.imports.application.ImportRevealRepository
import io.tripventory.imports.application.SystemSetLabel
import io.tripventory.shared.api.ImportRevealDto
import io.tripventory.shared.api.RevealCountryDto
import io.tripventory.shared.api.RevealTrophyDto
import io.tripventory.shared.api.RevealWorldSetDto
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryCommitResponseDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.TpScoreCalculator
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.story.OrderEdge
import io.tripventory.shared.domain.story.OrderGraph
import io.tripventory.shared.domain.story.OrderValidationResult
import io.tripventory.shared.flight.AircraftTypeInfo
import io.tripventory.shared.flight.FleetEntry
import io.tripventory.shared.flight.PersonalFleet
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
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
 * - Uses canonical [UserFootprintRepository], [FootprintPolicy], [ImportRevealRepository], [AchievementManifest],
 *   [AchievementMembershipSource], [AchievementEvaluator], and [TpScoreCalculator] for the authoritative
 *   before/after reveal diff — zero shadow predicates, zero extra TP for repeat visits.
 */
@Service
class StoryCommitService(
    private val jdbc: JdbcTemplate,
    private val timelineLock: UserTimelineLock,
    private val visits: VisitEpisodeService,
    private val flights: ManualFlightService,
    private val footprintRepository: UserFootprintRepository,
    private val revealRepository: ImportRevealRepository,
    private val manifest: AchievementManifest,
    private val membership: AchievementMembershipSource,
    private val aircraftTypeService: AircraftTypeService,
    private val objectMapper: ObjectMapper,
    private val draftCleanup: ObjectProvider<StoryDraftCleanupPort>,
    private val baseAcceptance: ObjectProvider<StoryBaseAcceptancePort>
) {
    @Transactional
    fun commit(userId: UUID, request: StoryCommitRequestDto, languageTag: String = "en"): StoryCommitResponseDto {
        val operationId = try {
            UUID.fromString(request.operationId)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("A valid operation ID is required to save your story")
        }
        val requestHash = sha256(objectMapper.writeValueAsString(request))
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
            val cached = objectMapper.readValue(existing.second, StoryCommitResponseDto::class.java)
            return cached.copy(replayed = true)
        }

        // Snapshot authoritative BEFORE state once (O(U)).
        val preFacts = footprintRepository.loadFacts(userId)
        val preTouched = touchedIds(preFacts)
        val preNodes = if (preTouched.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, preTouched)
        val preFootprint = FootprintPolicy.evaluate(
            preFacts.flights, preFacts.stops, preFacts.visits, preNodes, preFacts.transitThresholdMinutes, preFacts.achievements
        )
        val preVisitedEntities = preFootprint.places.keys + preFootprint.cities.keys + preFootprint.territorialUnits.keys

        val createdJourneyIds = mutableListOf<String>()
        val createdVisitIds = mutableListOf<String>()
        val createdFlightIds = mutableListOf<String>()
        var repeatVisitsAdded = 0
        val seenInThisCommit = preVisitedEntities.toMutableSet()

        fun createVisit(visit: StoryVisitDraftDto, journeyId: UUID?, keyToNodeId: MutableMap<String, UUID>): String {
            val entityId = visit.geoEntityId?.let(UUID::fromString)
                ?: throw IllegalArgumentException("Please resolve or remove \"${visit.rawMention}\" before saving")
            val precision = runCatching { VisitDatePrecision.valueOf(visit.time.precision.uppercase()) }
                .getOrElse { VisitDatePrecision.UNKNOWN }
            val semantics = runCatching { VisitDateSemantics.valueOf(visit.time.semantics.uppercase()) }
                .getOrElse { VisitEpisode_defaultSemantics(precision) }
            val startsOn = visit.time.startsOn?.let(LocalDate::parse)
            val endsOn = visit.time.endsOn?.let(LocalDate::parse)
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
            if (journeyId == null && visit.entityType == "TERRITORIAL_UNIT") {
                val allowed = jdbc.query(
                    "SELECT allow_manual_country_marking FROM user_country_counting_options WHERE user_id = ?",
                    { rs, _ -> rs.getBoolean(1) }, userId
                ).firstOrNull() ?: false
                if (!allowed) {
                    throw ConflictException("Enable manual country marking in Settings before saving a country-only visit")
                }
            }
            val countrySides = visit.countrySideIds.map(UUID::fromString).takeIf { it.isNotEmpty() }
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
            if (flight.needsPassengerConfirmation && request.passengerNameMatches != true) {
                throw ConflictException("Confirm that the passenger name matches yours before saving booking flights")
            }
            val originId = flight.originAirportId?.let(UUID::fromString)
                ?: throw IllegalArgumentException("Choose an origin airport for flight")
            val destId = flight.destinationAirportId?.let(UUID::fromString)
                ?: throw IllegalArgumentException("Choose a destination airport for flight")
            val originCode = airportCode(originId) ?: throw IllegalArgumentException("Origin airport has no code")
            val destCode = airportCode(destId) ?: throw IllegalArgumentException("Destination airport has no code")
            val precision = runCatching { FlightTimePrecision.valueOf(flight.timePrecision.uppercase()) }
                .getOrElse { FlightTimePrecision.DATE_ONLY }
            val mutationId = deterministicUuid(operationId, "flight:${flight.clientKey}")
            val status = if (flight.status.equals("PLANNED", ignoreCase = true)) FlightStatus.PLANNED else FlightStatus.COMPLETED
            val (depMoment, arrMoment) = buildFlightMoments(flight, precision)
            val created = flights.create(
                userId,
                ManualFlightCommand(
                    clientMutationId = mutationId,
                    flightNumber = flight.flightNumber?.takeIf { it.isNotBlank() },
                    originIata = originCode,
                    destinationIata = destCode,
                    departure = depMoment,
                    arrival = arrMoment,
                    status = status,
                    timePrecision = precision
                )
            )
            createdFlightIds += created.id.toString()
            if (journeyId != null) {
                val memberId = UUID.randomUUID()
                jdbc.update(
                    """INSERT INTO travel_journey_member(id, journey_id, user_id, activity_id, member_kind, occurrence_key, created_by_journey)
                       VALUES (?, ?, ?, ?, 'FLIGHT', ?, TRUE)""".trimIndent(),
                    memberId, journeyId, userId, created.id, flight.clientKey
                )
                keyToNodeId[flight.clientKey] = memberId
            }
            return created.id.toString()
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
            val precision = journey.time.precision.uppercase().takeIf { it in VALID_PRECISIONS } ?: "UNKNOWN"
            val startsOn = if (precision == "UNKNOWN") null else journey.time.startsOn?.let(LocalDate::parse)
            val endsOn = if (precision == "UNKNOWN") null else journey.time.endsOn?.let(LocalDate::parse)
            val orderMode = journey.orderMode.uppercase().takeIf { it in setOf("ORDERED", "PARTIAL", "UNORDERED") } ?: "UNORDERED"
            val effectiveOriginSource = if (journey.originClearedByUser) "UNKNOWN"
            else journey.originSource.uppercase().takeIf { it in VALID_ORIGIN_SOURCES } ?: "UNKNOWN"
            val effectiveOriginId = if (effectiveOriginSource == "UNKNOWN") null else journey.originGeoEntityId?.let(UUID::fromString)
            val effectiveOriginLabel = if (effectiveOriginSource == "UNKNOWN") null else journey.originLabel?.take(200)
            val effectiveOriginReason = if (effectiveOriginSource == "UNKNOWN") null else journey.originReason?.take(240)
            val returnSource = journey.returnSource.uppercase().takeIf { it in VALID_ORIGIN_SOURCES } ?: "UNKNOWN"
            val semantics = journey.time.semantics.uppercase().takeIf { it in VALID_SEMANTICS } ?: "UNSPECIFIED"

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
                createVisit(visit, journeyId, keyToNodeId)
            }
            journey.flights.filter { it.included }.forEach { flight ->
                createFlight(flight, journeyId, keyToNodeId)
            }

            // Accepted Signature Places for this journey — server-side re-validation guarantees
            // orphaned, excluded, suppressed, duplicate, or stale-destination suggestions are NEVER written.
            acceptedByJourney[journey.clientKey].orEmpty().forEach { sug ->
                val parentVisit = includedVisitsByKey[sug.visitClientKey] ?: return@forEach
                val parentCtx = parentVisit.sightingContext?.trim()?.uppercase()
                if (parentCtx != null && parentCtx in SUPPRESSING_CONTEXTS) return@forEach
                if (parentVisit.suppressedReasons.any { it.trim().uppercase() in SUPPRESSING_CONTEXTS }) return@forEach
                val destMatches = sug.destinationGeoEntityId == parentVisit.geoEntityId ||
                    sug.destinationGeoEntityId == parentVisit.mappedFromCityId
                if (!destMatches) return@forEach
                if (sug.targetGeoEntityId == parentVisit.geoEntityId) return@forEach

                val sugEntityId = UUID.fromString(sug.targetGeoEntityId)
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
                        precision = runCatching { VisitDatePrecision.valueOf(precision) }.getOrElse { VisitDatePrecision.UNKNOWN },
                        startsOn = if (precision == "UNKNOWN") null else startsOn,
                        endsOn = if (precision == "UNKNOWN") null else endsOn,
                        source = VisitSource.TRAVEL_STORY,
                        allowRepeat = true,
                        dateSemantics = VisitDateSemantics.WINDOW,
                        timeMetaJson = serializeTimeMeta(journey.time.copy(semantics = "WINDOW", inheritedFromJourney = true)),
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
                         after_member_group, before_member_group, order_rank, notes)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
                    legId, journeyId, userId, mode.name, dir,
                    if (clearLegOrigin) null else leg.originGeoEntityId?.let(UUID::fromString),
                    if (clearLegOrigin) null else leg.originLabel?.take(200),
                    if (clearLegOrigin) false else leg.originInferred,
                    legOriginSource,
                    if (clearLegOrigin) null else leg.originReason?.take(240),
                    leg.destinationGeoEntityId?.let(UUID::fromString), leg.destinationLabel?.take(200), leg.destinationInferred, legDestSource,
                    leg.afterMemberGroup?.take(80), leg.beforeMemberGroup?.take(80), leg.orderRank, leg.notes?.take(1000)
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

        // 5. Authoritative AFTER snapshot & reveal diff (repeat visits add history, ZERO extra TP!).
        val postFacts = footprintRepository.loadFacts(userId)
        val postTouched = touchedIds(postFacts)
        val postNodes = if (postTouched.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, postTouched)
        val postFootprint = FootprintPolicy.evaluate(
            postFacts.flights, postFacts.stops, postFacts.visits, postNodes, postFacts.transitThresholdMinutes, postFacts.achievements
        )
        val reveal = buildReveal(userId, operationId, createdFlightIds.size, preFootprint, postFootprint, preFacts.transitThresholdMinutes, languageTag)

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
            userId, operationId, requestHash, objectMapper.writeValueAsString(response)
        )
        return response
    }

    private fun buildReveal(
        userId: UUID,
        operationId: UUID,
        flightsCount: Int,
        pre: FootprintResult,
        post: FootprintResult,
        thresholdMinutes: Int,
        languageTag: String
    ): ImportRevealDto {
        val newCountryIds = post.countedCountries - pre.countedCountries
        val countryMeta = if (newCountryIds.isEmpty()) emptyMap() else revealRepository.loadCountryMeta(newCountryIds, languageTag)
        val newlyUnlockedCountries = newCountryIds.mapNotNull { id ->
            val meta = countryMeta[id] ?: return@mapNotNull null
            val tier = CountryRarity.of(TouristArrivals.of(meta.isoAlpha2, meta.mapKey))?.tier
            RevealCountryDto(id, meta.name, meta.isoAlpha2, meta.isoAlpha3, meta.flagEmoji, meta.flagAssetKey, tier?.name) to tier
        }.sortedWith(compareByDescending<Pair<RevealCountryDto, RarityTier?>> { it.second?.ordinal ?: -1 }.thenBy { it.first.name })
            .map { it.first }

        val newAirportIds = post.airports.keys - pre.airports.keys
        val preVisitedIds = visitedIds(pre)
        val postVisitedIds = visitedIds(post)
        val postSets = revealRepository.loadSetProgress(postVisitedIds, null)
        val preSets = if (postSets.isEmpty()) emptyList()
        else revealRepository.loadSetProgress(preVisitedIds, postSets.map { it.collectionId })
        val preSetsById = preSets.associateBy { it.collectionId }
        val grownSets = postSets.filter { (it.collected ?: 0) > (preSetsById[it.collectionId]?.collected ?: 0) }
        val setLabels = if (grownSets.isEmpty()) emptyMap()
        else revealRepository.loadSystemSetLabels(grownSets.mapTo(linkedSetOf()) { it.collectionId })
        val populatedSets = grownSets.map { set ->
            val label = setLabels[set.collectionId] ?: SystemSetLabel(set.collectionId, set.systemCode, set.systemCode ?: set.collectionId.toString(), null)
            val before = preSetsById[set.collectionId]?.collected ?: 0
            val after = set.collected ?: 0
            RevealWorldSetDto(set.collectionId.toString(), label.systemCode, label.name, label.nameKey, before, after, after - before, set.total ?: 0)
        }.sortedWith(compareByDescending<RevealWorldSetDto> { it.delta }.thenBy { it.name })

        val aircraftCatalogue = aircraftTypeService.all().associate {
            it.icao.uppercase() to AircraftTypeInfo(it.icao.uppercase(), it.label, it.produced, it.classic)
        }
        val fleet = PersonalFleet.build(revealRepository.loadPreExistingAircraft(userId, emptySet()), aircraftCatalogue)

        val preMembership = membership.resolve(achievementInputs(pre, fleet))
        val postMembership = membership.resolve(achievementInputs(post, fleet))
        val preProgress = AchievementEvaluator.evaluate(manifest, preMembership.collected)
        val postProgress = AchievementEvaluator.evaluate(manifest, postMembership.collected)
        val preUnlocked = preProgress.associate { it.familyId to it.unlocked.toSet() }
        val familiesById = manifest.families.associateBy { it.id }
        val unlockedTrophies = postProgress.flatMap { p ->
            val before = preUnlocked[p.familyId].orEmpty()
            val family = familiesById.getValue(p.familyId)
            val thresholds = family.tiers.associate { it.tier to it.threshold }
            p.unlocked.filter { it !in before }.map { tier ->
                RevealTrophyDto(p.familyId, family.titleKey, p.setId, tier.name, thresholds.getValue(tier), p.collected, tier.trophyBonusTp)
            }
        }
        val preTp = TpScoreCalculator.score(preMembership.tpEntities, preProgress)
        val postTp = TpScoreCalculator.score(postMembership.tpEntities, postProgress)
        return ImportRevealDto(
            batchId = operationId.toString(),
            importedFlightsCount = flightsCount,
            transitThresholdMinutes = thresholdMinutes,
            newlyUnlockedCountries = newlyUnlockedCountries,
            newlyUnlockedAirportsCount = newAirportIds.size,
            populatedWorldSets = populatedSets,
            unlockedTrophies = unlockedTrophies,
            tpBefore = preTp.total,
            tpAfter = postTp.total,
            tpDelta = (postTp.total - preTp.total).coerceAtLeast(0),
            entityTpDelta = (postTp.entityTp - preTp.entityTp).coerceAtLeast(0),
            trophyTpDelta = (postTp.trophyTp - preTp.trophyTp).coerceAtLeast(0)
        )
    }

    private fun buildFlightMoments(flight: StoryFlightDraftDto, precision: FlightTimePrecision): Pair<ManualFlightMoment, ManualFlightMoment> {
        val depDateStr = requireNotNull(flight.departureDate) { "A flight date is required before saving" }
        val depDate = LocalDate.parse(depDateStr)
        return when (precision) {
            FlightTimePrecision.MONTH -> {
                val ym = YearMonth.from(depDate)
                ManualFlightMoment(ym.atDay(1).toString()) to ManualFlightMoment(ym.atEndOfMonth().toString())
            }
            FlightTimePrecision.YEAR -> {
                ManualFlightMoment(LocalDate.of(depDate.year, 1, 1).toString()) to ManualFlightMoment(LocalDate.of(depDate.year, 12, 31).toString())
            }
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

    private fun touchedIds(facts: io.tripventory.footprint.application.UserFootprintFacts): Set<String> = buildSet {
        facts.flights.forEach { add(it.departureAirportId); add(it.arrivalAirportId) }
        facts.stops.forEach { add(it.entityId); it.selectedTerritorialUnitId?.let(::add) }
        facts.visits.forEach { add(it.entityId); addAll(it.allSelectedTerritorialUnitIds) }
    }

    private fun visitedIds(footprint: FootprintResult): Set<UUID> =
        (footprint.cities.keys + footprint.territorialUnits.keys + footprint.places.keys +
            footprint.airports.filterValues { it.states.isNotEmpty() }.keys).mapTo(linkedSetOf(), UUID::fromString)

    private fun achievementInputs(footprint: FootprintResult, fleet: List<FleetEntry>) = AchievementInputs(
        countryIds = footprint.countedCountries.mapTo(linkedSetOf(), UUID::fromString),
        airportIds = footprint.airports.filterValues { it.flownTakeoffs + it.qualifyingStayLandings + it.transitLandings > 0 }
            .keys.mapTo(linkedSetOf(), UUID::fromString),
        aircraftTypeIds = fleet.mapTo(linkedSetOf()) { it.typeCode.uppercase() },
        placeIds = footprint.places.keys.mapTo(linkedSetOf(), UUID::fromString)
    )

    private fun airportCode(geoEntityId: UUID): String? = jdbc.query(
        "SELECT COALESCE(NULLIF(trim(current_iata_code), ''), source_ident) FROM airport_detail WHERE geo_entity_id = ?",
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

    private fun VisitEpisode_defaultSemantics(precision: VisitDatePrecision): VisitDateSemantics =
        io.tripventory.visits.domain.VisitEpisode.defaultSemantics(precision)

    private fun deterministicUuid(namespace: UUID, name: String): UUID =
        UUID.nameUUIDFromBytes("$namespace:$name".toByteArray(StandardCharsets.UTF_8))

    private fun sha256(input: String): String =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        private val VALID_ORIGIN_SOURCES = setOf("EXPLICIT", "NARRATIVE", "SAVED_BASE", "INFERRED_BASE", "UNKNOWN")
        private val VALID_SEMANTICS = setOf("POINT", "DURATION", "WINDOW", "UNSPECIFIED")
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
