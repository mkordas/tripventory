package io.tripventory.story.application

import io.tripventory.backend.abuse.AiParseQuotaService
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.identity.application.UserProfileService
import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedStoryVisit
import io.tripventory.intelligence.application.ExtractedTimeCue
import io.tripventory.intelligence.application.StoryExtractor
import io.tripventory.intelligence.application.TravelTextExtractionException
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.shared.api.AirportOptionDto
import io.tripventory.shared.api.InferredBaseDto
import io.tripventory.shared.api.SignaturePlaceSuggestionDto
import io.tripventory.shared.api.StoryAssumptionDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryFollowUpQuestionDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryOrderEdgeDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.StoryRecomputeRequestDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.StorySuppressedMentionDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.domain.NameMatchPolicy
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.story.BaseInferencePolicy
import io.tripventory.shared.domain.story.BirthContext
import io.tripventory.shared.domain.story.Hemisphere
import io.tripventory.shared.domain.story.InferredBaseResult
import io.tripventory.shared.domain.story.SavedTravelBase
import io.tripventory.shared.domain.story.Season
import io.tripventory.shared.domain.story.StoryDateResolver
import io.tripventory.shared.domain.story.StoryTimeSpec
import io.tripventory.shared.domain.story.TimePrecision
import io.tripventory.shared.domain.story.TimeSemantics
import io.tripventory.shared.domain.story.TripStartObservation
import kotlinx.datetime.LocalDate as KxLocalDate
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID

/** Optional port implemented by TravelContextService (Slice 3). */
interface StoryTravelContextPort {
    fun loadBirthContext(userId: UUID): BirthContext
    fun loadSavedBases(userId: UUID): List<SavedTravelBase>
    fun loadTripStartObservations(userId: UUID): List<TripStartObservation>
    fun inferBases(userId: UUID, storyObservations: List<TripStartObservation>): List<InferredBaseResult>
}

/** Optional port implemented by SignaturePlaceEngine (Slice 5). */
interface StorySignaturePlacesPort {
    fun enrichVisitsWithCityEquivalents(
        visits: List<StoryVisitDraftDto>,
        suppressedContexts: Set<String>,
        tripYear: Int?,
        justTheTownKeys: Set<String>
    ): List<StoryVisitDraftDto>

    fun suggestForJourneys(
        journeys: List<StoryJourneyDraftDto>,
        visitedInHistory: Set<UUID>,
        rejectedKeys: Set<String>,
        suppressedEntities: Set<String>
    ): List<SignaturePlaceSuggestionDto>
}

/**
 * Orchestrates narrative Travel Story reconstruction and deterministic recompute (TV-1170, §8–§10).
 *
 * - Never writes to core travel tables; everything returned is Tier C review state.
 * - Never sends raw birth dates, full history, or catalogue to the LLM.
 * - Resolves age cues and bases deterministically so answering a follow-up question in Review
 *   never requires re-recording or re-calling the AI.
 */
@Service
class StoryReconstructionService(
    private val extractor: ObjectProvider<StoryExtractor>,
    private val resolver: JdbcPlaceCandidateResolver,
    private val airports: HistoricalAirportResolver,
    private val proposalCatalogue: JdbcStagedProposalRepository,
    private val profiles: UserProfileService,
    private val aiParseQuota: AiParseQuotaService,
    private val jdbc: JdbcTemplate,
    private val travelContext: ObjectProvider<StoryTravelContextPort>,
    private val signaturePlaces: ObjectProvider<StorySignaturePlacesPort>,
    private val draftValidation: ObjectProvider<StoryDraftValidationPort>
) {
    fun isAvailable(): Boolean {
        val parser = extractor.getIfAvailable() ?: return false
        return parser.isAvailable() && !aiParseQuota.globalLimitReached()
    }

    fun parse(userId: UUID, request: StoryParseRequestDto): StoryReconstructionDto {
        require(request.optedIn) { "Parsing your travel story needs your explicit opt-in" }
        require(request.text.isNotBlank()) { "Write or record a travel story first" }
        require(request.text.length <= MAX_TEXT) { "Travel story is too long; keep it under $MAX_TEXT characters" }
        // Prevent direct POST /api/v1/stories/parse from bypassing incomplete/failed audio chunk checks.
        val partialDraftWarnings = request.draftId
            ?.let { raw -> runCatching { UUID.fromString(raw) }.getOrNull() }
            ?.let { dId -> draftValidation.getIfAvailable()?.assertReadyForParse(userId, dId, request.allowPartialDraft) }
            .orEmpty()
        val parser = extractor.getIfAvailable()
            ?: throw ServiceUnavailableException("The travel story parser is not enabled right now")
        if (!parser.isAvailable()) {
            throw ServiceUnavailableException("The travel story parser is unavailable right now")
        }
        aiParseQuota.reserve(userId)

        val today = LocalDate.now(ZoneOffset.UTC)
        val segments = StoryTextSegmenter.segment(request.text)
        val extracted = try {
            StoryTextSegmenter.merge(segments.map { seg -> extractWithTruncationSplit(parser, seg, request.booking, today.toString(), depth = 0) })
        } catch (error: TravelTextExtractionException) {
            throw ServiceUnavailableException(error.message ?: "The travel story parser is unavailable right now")
        }

        val ctxPort = travelContext.getIfAvailable()
        val birthContext = ctxPort?.loadBirthContext(userId)
        val savedBases = ctxPort?.loadSavedBases(userId).orEmpty()
        val profileFirstName = if (request.booking) profiles.get(userId).firstName else null
        val suppressed = mutableListOf<StorySuppressedMentionDto>()
        extracted.suppressed.forEach { suppressed += StorySuppressedMentionDto(it.rawMention, it.reason) }
        val unresolved = extracted.unresolvedMentions.toMutableList()
        val seenInStory = mutableSetOf<String>()
        val narrativeBases = extracted.contextCues
            .filter { it.kind == "LIVED_IN" || it.kind == "DEPARTED_FROM_HOME" }
            .mapNotNull { cue ->
                val place = cue.placeName?.let { resolver.resolveTerritoryOrCity(it, cue.country) } ?: return@mapNotNull null
                SavedTravelBase(
                    geoEntityId = place.geoEntityId,
                    label = place.displayName,
                    entityType = place.entityType,
                    countryCode = place.countryCode,
                    flagEmoji = place.flagEmoji,
                    isCurrent = false,
                    startYear = cue.periodStartYear ?: cue.year,
                    endYear = cue.periodEndYear ?: cue.year
                )
            }

        val effectiveSavedBases = savedBases + narrativeBases
        val occurrenceCounters = mutableMapOf<String, Int>()
        val sigPort = signaturePlaces.getIfAvailable()
        val rawJourneys = extracted.journeys.mapIndexed { jIdx, ej ->
            val jKey = "journey-${jIdx + 1}"
            val resolvedTime = resolveTime(ej.time, birthContext, request.hemisphereHint)
            val tripYear = resolvedTime.startsOn?.take(4)?.toIntOrNull()
            val originPlace = ej.originPlace?.let { resolver.resolveTerritoryOrCity(it, ej.originCountry) }
            val returnPlace = ej.returnPlace?.let { resolver.resolveTerritoryOrCity(it, ej.returnCountry) }

            val visits = ej.visits.mapIndexedNotNull { vIdx, ev ->
                if (ev.visitIntent in NON_COMPLETED_INTENTS) {
                    suppressed += StorySuppressedMentionDto(ev.rawMention, ev.visitIntent)
                    return@mapIndexedNotNull null
                }
                buildVisitDraft(
                    ev, "$jKey-v-${vIdx + 1}", birthContext, request.hemisphereHint,
                    occurrenceCounters, seenInStory, unresolved, resolvedTime
                )
            }.let { list ->
                // Negative evidence is now strictly per visit (visit.sightingContext / suppressedReasons).
                sigPort?.enrichVisitsWithCityEquivalents(list, emptySet(), tripYear, emptySet()) ?: list
            }

            val flights = ej.flights.mapIndexedNotNull { fIdx, ef ->
                buildFlightDraft(ef, "$jKey-f-${fIdx + 1}", request.booking, profileFirstName, unresolved)
            }

            val legs = ej.legs.mapIndexed { lIdx, el ->
                val legOrigin = el.originPlace?.let { resolver.resolveTerritoryOrCity(it, el.originCountry) }
                val legDest = el.destinationPlace?.let { resolver.resolveTerritoryOrCity(it, el.destinationCountry) }
                val isReturn = el.direction.equals("RETURN", ignoreCase = true)
                val originGuess = isReturn && legOrigin == null && visits.isNotEmpty()
                StoryLegDraftDto(
                    clientKey = "$jKey-l-${lIdx + 1}",
                    travelMode = TravelMode.fromStoryApi(el.travelMode).name,
                    direction = el.direction,
                    originGeoEntityId = legOrigin?.geoEntityId,
                    originLabel = legOrigin?.displayName ?: el.originPlace,
                    originInferred = originGuess,
                    originSource = if (legOrigin != null) el.originSource else "UNKNOWN",
                    originReason = if (originGuess) "Optional guess — return city not stated" else null,
                    destinationGeoEntityId = legDest?.geoEntityId,
                    destinationLabel = legDest?.displayName ?: el.destinationPlace,
                    destinationSource = if (legDest != null) el.destinationSource else "UNKNOWN",
                    afterMemberGroup = el.afterMemberGroup,
                    beforeMemberGroup = el.beforeMemberGroup,
                    orderRank = el.orderRank,
                    notes = el.notes,
                    originEditableGuess = originGuess
                )
            }

            val orderEdges = buildList {
                legs.forEach { leg ->
                    val group = leg.afterMemberGroup
                    if (!group.isNullOrBlank()) {
                        visits.filter { it.groupLabel == group }.forEach { v ->
                            add(StoryOrderEdgeDto(v.clientKey, leg.clientKey))
                        }
                    }
                }
            }

            val uncertainties = buildList {
                if (resolvedTime.needsBirthYear) add("Age-based period needs your birth year to calculate exact years.")
                if (ej.orderMode == "UNORDERED" && visits.size > 1) add("Exact order of visits is unknown.")
                if (ej.orderMode == "PARTIAL") add("Only part of the route order is known.")
                if (legs.any { it.travelMode == "UNKNOWN" }) add("Transport mode is unknown.")
                if (ej.hasAdditionalUnlistedStops) add("Your story mentions there may have been other stops.")
            }

            StoryJourneyDraftDto(
                clientKey = jKey,
                title = ej.title?.takeIf { it.isNotBlank() } ?: defaultTitle(visits, resolvedTime),
                time = resolvedTime,
                orderMode = ej.orderMode,
                originGeoEntityId = originPlace?.geoEntityId,
                originLabel = originPlace?.displayName ?: ej.originPlace,
                originSource = if (originPlace != null) ej.originSource.takeIf { it in setOf("EXPLICIT", "NARRATIVE") } ?: "EXPLICIT" else "UNKNOWN",
                returnGeoEntityId = returnPlace?.geoEntityId,
                returnLabel = returnPlace?.displayName ?: ej.returnPlace,
                returnSource = if (returnPlace != null) ej.returnSource.takeIf { it in setOf("EXPLICIT", "NARRATIVE") } ?: "EXPLICIT" else "UNKNOWN",
                visits = visits,
                legs = legs,
                flights = flights,
                orderEdges = orderEdges,
                uncertainties = uncertainties,
                notes = ej.notes,
                hasAdditionalUnlistedStops = ej.hasAdditionalUnlistedStops,
                originLatitude = originPlace?.latitude,
                originLongitude = originPlace?.longitude,
                returnLatitude = returnPlace?.latitude,
                returnLongitude = returnPlace?.longitude
            )
        }

        val standaloneVisits = extracted.standaloneVisits.mapIndexedNotNull { idx, ev ->
            if (ev.visitIntent in NON_COMPLETED_INTENTS) {
                suppressed += StorySuppressedMentionDto(ev.rawMention, ev.visitIntent)
                return@mapIndexedNotNull null
            }
            buildVisitDraft(ev, "sv-${idx + 1}", birthContext, request.hemisphereHint, occurrenceCounters, seenInStory, unresolved, null)
        }
        val standaloneFlights = extracted.standaloneFlights.mapIndexedNotNull { idx, ef ->
            buildFlightDraft(ef, "sf-${idx + 1}", request.booking, profileFirstName, unresolved)
        }

        // Deterministic base inference over explicit/narrative starts from story + saved history.
        val storyObservations = buildObservations(rawJourneys)
        val inferredBases = ctxPort?.inferBases(userId, storyObservations)
            ?: BaseInferencePolicy.inferBases(storyObservations)

        val existingVisited = loadExistingVisitedEntities(userId, rawJourneys, standaloneVisits)
        val (appliedJourneys, assumptions) = applyOrigins(rawJourneys, effectiveSavedBases, inferredBases)
        val hydratedJourneys = hydrateEndpointCoordinates(appliedJourneys)
        val annotatedJourneys = markExistingHistory(hydratedJourneys, existingVisited)
        val suggestions = sigPort?.suggestForJourneys(
            annotatedJourneys,
            existingVisited,
            rejectedKeys = emptySet(),
            suppressedEntities = suppressed.map { it.rawMention.lowercase() }.toSet()
        ).orEmpty()

        val questions = buildFollowUpQuestions(annotatedJourneys, emptySet())
        val allVisits = annotatedJourneys.flatMap { it.visits } + standaloneVisits
        val resolvedIds = allVisits.mapNotNull { it.geoEntityId }.toSet()
        val newDestinations = (resolvedIds - existingVisited.map { it.toString() }.toSet()).size

        return StoryReconstructionDto(
            draftId = request.draftId,
            journeys = annotatedJourneys,
            standaloneVisits = standaloneVisits,
            standaloneFlights = standaloneFlights,
            suggestions = suggestions,
            followUpQuestions = questions,
            assumptions = assumptions,
            suppressedMentions = suppressed,
            unresolvedMentions = (unresolved + partialDraftWarnings).distinct(),
            newDestinationsCount = newDestinations,
            totalVisitOccurrences = allVisits.size,
            totalFlightsCount = annotatedJourneys.sumOf { it.flights.size } + standaloneFlights.size,
            preselectedSuggestionsCount = suggestions.count { it.preselected && it.selected && !it.rejected },
            alreadyInHistoryCount = allVisits.count { it.alreadyInHistory },
            inferredBaseSuggestion = inferredBases.firstOrNull()?.toDto(),
            aiAvailable = true,
            truncated = extracted.truncated
        )
    }

    /**
     * Deterministic recompute (NO LLM call!): re-applies birth year/date, base overrides, skipped questions,
     * rejected suggestions, and "Just the town" toggles immediately in review.
     */
    fun recompute(userId: UUID, request: StoryRecomputeRequestDto): StoryReconstructionDto {
        val ctxPort = travelContext.getIfAvailable()
        val birthContext = when {
            request.birthDate != null -> BirthContext(birthDate = KxLocalDate.parse(request.birthDate!!))
            request.birthYear != null -> BirthContext(birthYear = request.birthYear)
            else -> ctxPort?.loadBirthContext(userId)
        }
        val savedBases = buildList {
            request.overrideBaseGeoEntityId?.let { rawId ->
                val id = UUID.fromString(rawId)
                val base = jdbc.query(
                    """SELECT canonical_name, entity_type FROM geo_entity
                        WHERE id = ? AND lifecycle_status = 'ACTIVE' AND canonical_entity_id IS NULL
                          AND entity_type IN ('CITY', 'TERRITORIAL_UNIT')""".trimIndent(),
                    { rs, _ -> SavedTravelBase(id.toString(), rs.getString("canonical_name"), rs.getString("entity_type"), isCurrent = true) },
                    id
                ).singleOrNull()
                requireNotNull(base) { "Choose an active city or country for your travel base" }
                add(base)
            }
            require(request.overrideBaseGeoEntityId != null || request.overrideBaseLabel == null) {
                "A travel base must have a canonical place identity"
            }
            addAll(ctxPort?.loadSavedBases(userId).orEmpty())
        }
        val rejected = request.rejectedSuggestionKeys.toSet()
        val skipped = request.skippedQuestionKeys.toSet()
        val townKeys = request.justTheTownKeys.toSet()
        val clearedOrigins = request.clearedOriginJourneyKeys.toSet()
        val sigPort = signaturePlaces.getIfAvailable()

        val reTimed = request.journeys.map { journey ->
            val updatedTime = reResolveAge(journey.time, birthContext)
            val tripYear = updatedTime.startsOn?.take(4)?.toIntOrNull()
            val originCleared = journey.originClearedByUser || journey.clientKey in clearedOrigins
            val ageResolvedVisits = journey.visits.map { v ->
                val ageTimed = reResolveAge(v.time, birthContext)
                val windowed = inheritJourneyWindow(ageTimed, updatedTime)
                val timed = v.copy(time = windowed)
                if (timed.clientKey in townKeys && timed.mappedFromCityId != null) {
                    timed.copy(
                        geoEntityId = timed.mappedFromCityId,
                        displayName = timed.mappedFromCityName ?: timed.rawMention,
                        entityType = "CITY",
                        mappedFromCityId = null,
                        mappedFromCityName = null,
                        justTheTown = true
                    )
                } else {
                    timed
                }
            }
            val updatedVisits = if (sigPort != null) {
                sigPort.enrichVisitsWithCityEquivalents(ageResolvedVisits, emptySet(), tripYear, townKeys)
            } else {
                ageResolvedVisits
            }
            val updatedLegs = if (originCleared) {
                journey.legs.map { leg ->
                    if (leg.direction == "OUTBOUND" && (leg.originInferred || leg.originSource in setOf("INFERRED_BASE", "SAVED_BASE"))) {
                        leg.copy(
                            originGeoEntityId = null,
                            originLabel = null,
                            originInferred = false,
                            originSource = "UNKNOWN",
                            originReason = null
                        )
                    } else leg
                }
            } else journey.legs
            val clearedUncertainties = journey.uncertainties.filterNot { it.contains("birth year", ignoreCase = true) } +
                if (updatedTime.needsBirthYear) listOf("Age-based period needs your birth year to calculate exact years.") else emptyList()
            journey.copy(
                time = updatedTime,
                visits = updatedVisits,
                legs = updatedLegs,
                originGeoEntityId = if (originCleared) null else journey.originGeoEntityId,
                originLabel = if (originCleared) null else journey.originLabel,
                originSource = if (originCleared) "UNKNOWN" else journey.originSource,
                originReason = if (originCleared) null else journey.originReason,
                originLatitude = if (originCleared) null else journey.originLatitude,
                originLongitude = if (originCleared) null else journey.originLongitude,
                originClearedByUser = originCleared,
                uncertainties = clearedUncertainties
            )
        }

        val storyObs = buildObservations(reTimed)
        val inferredBases = ctxPort?.inferBases(userId, storyObs) ?: BaseInferencePolicy.inferBases(storyObs)
        val (appliedJourneys, assumptions) = applyOrigins(reTimed, savedBases, inferredBases, request.overrideBaseGeoEntityId)
        val hydratedJourneys = hydrateEndpointCoordinates(appliedJourneys)
        val reTimedStandalone = request.standaloneVisits.map { v -> v.copy(time = reResolveAge(v.time, birthContext)) }
        val existingVisited = loadExistingVisitedEntities(userId, hydratedJourneys, reTimedStandalone)
        val annotatedJourneys = markExistingHistory(hydratedJourneys, existingVisited)

        // Authoritatively recompute Signature Places suggestions against updated journeys/visits/places.
        val previousByKey = request.suggestions.associateBy { it.suggestionKey }
        val suppressedEntities = request.suppressedMentions.map { it.rawMention.lowercase() }.toSet()
        val suggestions = if (sigPort != null) {
            val fresh = sigPort.suggestForJourneys(
                annotatedJourneys,
                existingVisited,
                rejectedKeys = rejected,
                suppressedEntities = suppressedEntities
            )
            fresh.map { s ->
                val prior = previousByKey[s.suggestionKey]
                when {
                    s.suggestionKey in rejected || prior?.rejected == true -> s.copy(selected = false, rejected = true)
                    prior != null -> s.copy(selected = prior.selected, rejected = false)
                    else -> s
                }
            }
        } else {
            val activeVisits = annotatedJourneys.filter { it.included }.flatMap { j ->
                j.visits.filter { it.included }.map { j.clientKey to it }
            }.associateBy { "${it.first}:${it.second.clientKey}" }
            request.suggestions.mapNotNull { s ->
                val parent = activeVisits["${s.journeyClientKey}:${s.visitClientKey}"]?.second ?: return@mapNotNull null
                val matchesDest = s.destinationGeoEntityId == parent.geoEntityId || s.destinationGeoEntityId == parent.mappedFromCityId
                if (!matchesDest) return@mapNotNull null
                if (s.suggestionKey in rejected) s.copy(selected = false, rejected = true) else s
            }
        }

        val questions = buildFollowUpQuestions(annotatedJourneys, skipped)
        val allVisits = annotatedJourneys.flatMap { it.visits } + reTimedStandalone
        return StoryReconstructionDto(
            draftId = request.draftId,
            journeys = annotatedJourneys,
            standaloneVisits = reTimedStandalone,
            standaloneFlights = request.standaloneFlights,
            suggestions = suggestions,
            followUpQuestions = questions,
            assumptions = assumptions,
            suppressedMentions = request.suppressedMentions,
            unresolvedMentions = request.unresolvedMentions,
            newDestinationsCount = allVisits.filter { it.included && !it.alreadyInHistory }.mapNotNull { it.geoEntityId }.distinct().size,
            totalVisitOccurrences = allVisits.count { it.included },
            totalFlightsCount = annotatedJourneys.sumOf { j -> j.flights.count { it.included } } + request.standaloneFlights.count { it.included },
            preselectedSuggestionsCount = suggestions.count { it.selected && !it.rejected },
            alreadyInHistoryCount = allVisits.count { it.alreadyInHistory },
            inferredBaseSuggestion = inferredBases.firstOrNull()?.toDto(),
            aiAvailable = isAvailable()
        )
    }

    private fun buildVisitDraft(
        ev: ExtractedStoryVisit,
        clientKey: String,
        birthContext: BirthContext?,
        hemisphereHint: String?,
        occurrenceCounters: MutableMap<String, Int>,
        seenInStory: MutableSet<String>,
        unresolved: MutableList<String>,
        journeyTime: StoryTimeDto?
    ): StoryVisitDraftDto {
        val resolution = resolver.resolve(ev.rawMention, ev.canonicalNameHint, ev.country)
        val match = resolution.bestMatch
        if (match == null) unresolved += ev.rawMention
        val dedupeKey = match?.geoEntityId ?: ev.rawMention.lowercase()
        val occIndex = occurrenceCounters.merge(dedupeKey, 1, Int::plus)!! - 1
        val isRepeat = !seenInStory.add(dedupeKey)
        val ownTime = resolveTime(ev.time, birthContext, hemisphereHint)
        val time = if (journeyTime != null) inheritJourneyWindow(ownTime, journeyTime) else ownTime
        val provNote = when {
            resolution.needsUserPicker && match != null -> "Matched \"${ev.rawMention}\" — confirm or pick another place"
            match != null && !match.canonicalName.equals(ev.rawMention, ignoreCase = true) -> "From \"${ev.rawMention}\""
            else -> null
        }
        return StoryVisitDraftDto(
            clientKey = clientKey,
            rawMention = ev.rawMention,
            occurrenceIndex = occIndex,
            geoEntityId = match?.geoEntityId,
            displayName = match?.displayName ?: ev.canonicalNameHint ?: ev.rawMention,
            entityType = match?.entityType,
            countryName = match?.countryName ?: ev.country,
            countryCode = match?.countryCode,
            flagEmoji = match?.flagEmoji,
            isVisibleCity = match?.isVisibleCity ?: false,
            time = time,
            candidates = resolution.candidates,
            needsResolution = match == null || resolution.needsUserPicker,
            isRepeatInStory = isRepeat,
            groupLabel = ev.groupLabel,
            orderRank = ev.orderRank,
            provenanceNote = provNote,
            repeatCountHint = ev.repeatCountHint,
            latitude = match?.latitude,
            longitude = match?.longitude,
            notes = ev.notes,
            sightingContext = ev.sightingContext,
            suppressedReasons = if (ev.sightingContext != null) listOf(ev.sightingContext) else emptyList(),
            artSlug = match?.artSlug
        )
    }

    /**
     * Inherits a journey's occurrence WINDOW (never DURATION!) onto undated visits inside the journey.
     * Visiting Siena during a July–September Italy trip means "sometime within Jul–Sep", NOT a 3-month stay.
     */
    private fun inheritJourneyWindow(visitTime: StoryTimeDto, journeyTime: StoryTimeDto): StoryTimeDto {
        val eligible = visitTime.precision == "UNKNOWN" || visitTime.inheritedFromJourney
        if (!eligible) return visitTime
        if (journeyTime.precision == "UNKNOWN") {
            return if (journeyTime.needsBirthYear) {
                visitTime.copy(needsBirthYear = true, rawExpression = journeyTime.rawExpression, inheritedFromJourney = true)
            } else visitTime
        }
        if (journeyTime.startsOn == null || journeyTime.endsOn == null) return visitTime
        return journeyTime.copy(
            semantics = "WINDOW",
            resolutionNote = "Sometime during journey window",
            inheritedFromJourney = true
        )
    }

    private fun buildFlightDraft(
        ef: ExtractedFlight,
        clientKey: String,
        booking: Boolean,
        profileFirstName: String?,
        unresolved: MutableList<String>
    ): StoryFlightDraftDto? {
        val rawDate = ef.departureDate?.trim()?.takeIf { it.isNotEmpty() }
        val yearUnknown = rawDate != null && MONTH_DAY.matches(rawDate)
        val dayUnknown = rawDate != null && MONTH_ONLY.matches(rawDate)
        val knownYear = rawDate?.takeIf { YEAR_ONLY.matches(it) }?.toInt()
        val dateUnknown = !yearUnknown && !dayUnknown && knownYear == null && (rawDate == null || !FULL_DATE.matches(rawDate))
        val lookupDate = when {
            knownYear != null -> LocalDate.of(knownYear, 1, 1)
            dayUnknown -> YearMonth.parse(rawDate).atDay(1)
            rawDate != null && FULL_DATE.matches(rawDate) -> LocalDate.parse(rawDate)
            else -> LocalDate.now(ZoneOffset.UTC)
        }
        val origin = resolveAirport(ef.originIata, ef.originPlace, lookupDate)
        val dest = resolveAirport(ef.destinationIata, ef.destinationPlace, lookupDate)
        if (origin == null || dest == null) {
            unresolved += "${ef.originPlace ?: ef.originIata ?: "?"} → ${ef.destinationPlace ?: ef.destinationIata ?: "?"}"
            return null
        }
        val timed = !ef.departureTime.isNullOrBlank() && !ef.arrivalTime.isNullOrBlank() && !yearUnknown && !dayUnknown && !dateUnknown && knownYear == null
        val precision = when {
            timed -> "EXACT_INSTANT"
            knownYear != null -> "YEAR"
            dayUnknown -> "MONTH"
            else -> "DATE_ONLY"
        }
        val hasKnownDate = !dateUnknown && !yearUnknown
        val verdict = if (booking) NameMatchPolicy.verdict(profileFirstName, ef.passengerNames).name else null
        return StoryFlightDraftDto(
            clientKey = clientKey,
            originAirportId = origin.first.toString(),
            destinationAirportId = dest.first.toString(),
            originIata = origin.second,
            destinationIata = dest.second,
            originLabel = origin.second,
            destinationLabel = dest.second,
            departureDate = when {
                rawDate != null && FULL_DATE.matches(rawDate) -> rawDate
                hasKnownDate -> lookupDate.toString()
                else -> null
            },
            arrivalDate = ef.arrivalDate?.takeIf { FULL_DATE.matches(it) },
            departureTime = ef.departureTime,
            arrivalTime = ef.arrivalTime,
            flightNumber = ef.flightNumber?.uppercase()?.replace(" ", ""),
            timePrecision = precision,
            status = if (hasKnownDate && lookupDate.isAfter(LocalDate.now(ZoneOffset.UTC))) "PLANNED" else "COMPLETED",
            yearUnknown = yearUnknown,
            dayUnknown = dayUnknown,
            dateUnknown = dateUnknown,
            knownYear = knownYear,
            originOptions = proposalCatalogue.airportOptionsOfSameCity(origin.first).map { AirportOptionDto(it.id.toString(), it.code, it.name) },
            destinationOptions = proposalCatalogue.airportOptionsOfSameCity(dest.first).map { AirportOptionDto(it.id.toString(), it.code, it.name) },
            needsPassengerConfirmation = booking && verdict != "MATCH",
            passengerNameVerdict = verdict
        )
    }

    private fun resolveAirport(code: String?, place: String?, date: LocalDate): Pair<UUID, String>? {
        if (!code.isNullOrBlank()) {
            runCatching { airports.resolve(code, date, "Airport") }.getOrNull()?.let {
                return it.airport.geoEntityId to it.iata
            }
        }
        val best = place?.let { proposalCatalogue.airportsForPlace(it).firstOrNull() } ?: return null
        return best.id to best.code
    }

    private fun resolveTime(cue: ExtractedTimeCue?, birth: BirthContext?, hemisphereHint: String?): StoryTimeDto {
        if (cue == null) return StoryTimeDto()
        if (cue.isChildhood) {
            return StoryDateResolver.resolveChildhood(birth, cue.rawExpression).toDto()
        }
        if (cue.ageYears != null) {
            val res = when {
                cue.isBirthday -> StoryDateResolver.resolveBirthday(cue.ageYears, birth, cue.rawExpression)
                cue.openEndDirection in setOf("BEFORE", "AFTER") -> StoryDateResolver.resolveRelativeAgeBound(cue.ageYears, cue.openEndDirection!!, birth, cue.rawExpression)
                else -> StoryDateResolver.resolveAge(cue.ageYears, birth, cue.rawExpression)
            }
            return res.toDto()
        }
        if (cue.season != null && cue.relativeToAnchorYear != null) {
            val s = runCatching { Season.valueOf(cue.season) }.getOrNull()
            val h = runCatching { Hemisphere.valueOf(cue.hemisphere ?: hemisphereHint ?: "NORTHERN") }.getOrDefault(Hemisphere.NORTHERN)
            if (s != null) return StoryDateResolver.resolveNextSeason(cue.relativeToAnchorYear, s, h, cue.rawExpression).toDto(false)
        }
        val raw = cue.rawDate?.trim()
        if (raw != null && raw.contains("..")) {
            val (a, b) = raw.split("..", limit = 2).map(String::trim)
            if (MONTH_ONLY.matches(a) && MONTH_ONLY.matches(b)) {
                val (ay, am) = a.split("-").map(String::toInt)
                val (by, bm) = b.split("-").map(String::toInt)
                val sem = runCatching { TimeSemantics.valueOf(cue.semantics) }.getOrDefault(TimeSemantics.WINDOW)
                return StoryTimeSpec.monthRange(ay, am, by, bm, sem).toDto(false)
            }
            if (YEAR_ONLY.matches(a) && YEAR_ONLY.matches(b)) {
                return StoryTimeSpec.yearRange(a.toInt(), b.toInt(), cue.rawExpression).toDto(false)
            }
        }
        if (raw != null && FULL_DATE.matches(raw)) {
            return StoryTimeDto(precision = "EXACT_DAY", semantics = "POINT", startsOn = raw, endsOn = raw, rawExpression = cue.rawExpression)
        }
        if (raw != null && MONTH_ONLY.matches(raw)) {
            val (y, m) = raw.split("-").map(String::toInt)
            return StoryTimeSpec.month(y, m).toDto(false)
        }
        if (raw != null && YEAR_ONLY.matches(raw)) {
            val y = raw.toInt()
            if (cue.season != null) {
                val s = runCatching { Season.valueOf(cue.season) }.getOrNull()
                val h = runCatching { Hemisphere.valueOf(cue.hemisphere ?: hemisphereHint ?: "NORTHERN") }.getOrDefault(Hemisphere.NORTHERN)
                if (s != null) return StoryDateResolver.resolveSeason(y, s, h, cue.rawExpression).toDto(false)
            }
            return StoryTimeSpec.year(y).toDto(false)
        }
        if (cue.decade != null) {
            return StoryTimeSpec.decade(cue.decade, cue.rawExpression).toDto(false)
        }
        return StoryTimeDto(precision = "UNKNOWN", semantics = "UNSPECIFIED", rawExpression = cue.rawExpression, approximate = cue.approximate)
    }

    private fun reResolveAge(time: StoryTimeDto, birth: BirthContext?): StoryTimeDto {
        if (birth == null || !birth.isKnown) return time
        val age = time.ageYears
        if (age == null) {
            val raw = time.rawExpression?.lowercase().orEmpty()
            val isChildhood = time.needsBirthYear && (raw.contains("child") || raw.contains("dziec") || raw.contains("kind"))
            return if (isChildhood) StoryDateResolver.resolveChildhood(birth, time.rawExpression).toDto() else time
        }
        val res = when {
            time.openEndDirection in setOf("BEFORE", "AFTER") ->
                StoryDateResolver.resolveRelativeAgeBound(age, time.openEndDirection!!, birth, time.rawExpression)
            time.rawExpression?.contains("birthday", ignoreCase = true) == true ->
                StoryDateResolver.resolveBirthday(age, birth, time.rawExpression)
            else -> StoryDateResolver.resolveAge(age, birth, time.rawExpression)
        }
        return res.toDto()
    }

    private fun buildObservations(journeys: List<StoryJourneyDraftDto>): List<TripStartObservation> =
        journeys.mapNotNull { j ->
            val id = j.originGeoEntityId ?: return@mapNotNull null
            if (j.originSource != "EXPLICIT" && j.originSource != "NARRATIVE") return@mapNotNull null
            TripStartObservation(
                journeyId = j.clientKey,
                geoEntityId = id,
                label = j.originLabel ?: "",
                entityType = "TERRITORIAL_UNIT",
                countryGeoEntityId = id,
                countryLabel = j.originLabel,
                year = j.time.startsOn?.take(4)?.toIntOrNull(),
                originSource = j.originSource
            )
        }

    private fun applyOrigins(
        journeys: List<StoryJourneyDraftDto>,
        savedBases: List<SavedTravelBase>,
        inferredBases: List<InferredBaseResult>,
        reviewBaseId: String? = null,
    ): Pair<List<StoryJourneyDraftDto>, List<StoryAssumptionDto>> {
        val assumptions = mutableListOf<StoryAssumptionDto>()
        val updated = journeys.map { j ->
            if (j.originClearedByUser) return@map j
            val tripYear = j.time.startsOn?.take(4)?.toIntOrNull()
            val resolved = BaseInferencePolicy.resolveOrigin(
                explicitGeoId = if (j.originSource == "EXPLICIT") j.originGeoEntityId else null,
                explicitLabel = if (j.originSource == "EXPLICIT") j.originLabel else null,
                narrativeGeoId = if (j.originSource == "NARRATIVE") j.originGeoEntityId else null,
                narrativeLabel = if (j.originSource == "NARRATIVE") j.originLabel else null,
                tripYear = tripYear,
                savedBases = savedBases,
                inferredBases = inferredBases
            )
            if (resolved.inferred && resolved.geoEntityId != null) {
                val reason = if (resolved.source.name == "SAVED_BASE" && resolved.geoEntityId == reviewBaseId) {
                    "Chosen for this story"
                } else resolved.reason
                assumptions += StoryAssumptionDto(
                    assumptionKey = "origin:${j.clientKey}",
                    journeyClientKey = j.clientKey,
                    kind = resolved.source.name,
                    label = "Left from ${resolved.label}",
                    reason = reason ?: "Assumed from your travel base",
                    geoEntityId = resolved.geoEntityId,
                    geoEntityName = resolved.label,
                    canSaveToContext = resolved.source.name == "INFERRED_BASE"
                )
                val updatedLegs = j.legs.map { leg ->
                    if (leg.direction == "OUTBOUND" && leg.originGeoEntityId == null) {
                        leg.copy(
                            originGeoEntityId = resolved.geoEntityId,
                            originLabel = resolved.label,
                            originInferred = true,
                            originSource = resolved.source.name,
                            originReason = reason
                        )
                    } else leg
                }
                j.copy(
                    originGeoEntityId = resolved.geoEntityId,
                    originLabel = resolved.label,
                    originSource = resolved.source.name,
                    originReason = reason,
                    legs = updatedLegs
                )
            } else j
        }
        return updated to assumptions
    }

    private fun loadExistingVisitedEntities(
        userId: UUID,
        journeys: List<StoryJourneyDraftDto>,
        standaloneVisits: List<StoryVisitDraftDto>
    ): Set<UUID> {
        val ids = (journeys.flatMap { it.visits } + standaloneVisits)
            .mapNotNull { it.geoEntityId?.let(UUID::fromString) }
            .distinct()
        if (ids.isEmpty()) return emptySet()
        return jdbc.query(
            """SELECT DISTINCT v.geo_entity_id FROM visit_episode v
                 JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
                WHERE v.user_id = ? AND v.geo_entity_id = ANY(?::uuid[])
                  AND v.source <> 'DERIVED_PROPAGATION' AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, userId, ids.toTypedArray()
        ).toSet()
    }

    private fun markExistingHistory(journeys: List<StoryJourneyDraftDto>, existing: Set<UUID>): List<StoryJourneyDraftDto> {
        val existingStrings = existing.map { it.toString() }.toSet()
        return journeys.map { j ->
            j.copy(visits = j.visits.map { v -> v.copy(alreadyInHistory = v.geoEntityId != null && v.geoEntityId in existingStrings) })
        }
    }

    private fun buildFollowUpQuestions(journeys: List<StoryJourneyDraftDto>, skipped: Set<String>): List<StoryFollowUpQuestionDto> =
        buildList {
            val ageJourneys = journeys.filter { it.time.needsBirthYear || it.visits.any { v -> v.time.needsBirthYear } }
            if (ageJourneys.isNotEmpty() && "ask-birth-year" !in skipped) {
                val titles = ageJourneys.joinToString(", ") { it.title }
                add(
                    StoryFollowUpQuestionDto(
                        questionKey = "ask-birth-year",
                        kind = "BIRTH_YEAR",
                        prompt = "Which year were you born?",
                        reason = "It dates $titles.",
                        affectedJourneyKeys = ageJourneys.map { it.clientKey },
                        skippable = true
                    )
                )
            }
            val missingOrigin = journeys.filter { !it.originClearedByUser && it.originGeoEntityId == null && it.originSource == "UNKNOWN" }
            val storyAlreadyHasBase = journeys.any {
                (it.originGeoEntityId != null && it.originSource != "UNKNOWN") ||
                    (it.returnGeoEntityId != null && it.returnSource != "UNKNOWN")
            }
            if (missingOrigin.isNotEmpty() && !storyAlreadyHasBase && "ask-travel-base" !in skipped) {
                add(
                    StoryFollowUpQuestionDto(
                        questionKey = "ask-travel-base",
                        kind = "TRAVEL_BASE",
                        prompt = "Where did you usually travel from?",
                        reason = "Optional — fills missing trip origins as editable assumptions.",
                        affectedJourneyKeys = missingOrigin.map { it.clientKey },
                        skippable = true
                    )
                )
            }
        }

    private fun defaultTitle(visits: List<StoryVisitDraftDto>, time: StoryTimeDto): String {
        val place = visits.firstOrNull()?.countryName ?: visits.firstOrNull()?.displayName ?: "Journey"
        val year = time.startsOn?.take(4)
        return if (year != null) "$place $year" else place
    }

    private fun io.tripventory.shared.domain.story.ResolvedDateResult.toDto() = spec.toDto(needsBirthYear)

    private fun StoryTimeSpec.toDto(needsBirthYear: Boolean) = StoryTimeDto(
        precision = precision.name,
        semantics = semantics.name,
        startsOn = startsOn?.toString(),
        endsOn = endsOn?.toString(),
        season = meta?.season?.name,
        hemisphere = meta?.hemisphere?.name,
        decade = meta?.decade,
        ageYears = meta?.ageYears,
        openEndDirection = meta?.openEndDirection,
        rawExpression = meta?.rawExpression,
        resolutionNote = meta?.resolutionNote,
        approximate = meta?.approximate ?: false,
        needsBirthYear = needsBirthYear
    )

    private fun InferredBaseResult.toDto() = InferredBaseDto(
        geoEntityId = geoEntityId,
        label = label,
        entityType = entityType,
        countryCode = countryCode,
        flagEmoji = flagEmoji,
        periodStartYear = periodStartYear,
        periodEndYear = periodEndYear,
        tripCount = tripCount,
        reason = reason
    )

    private fun extractWithTruncationSplit(
        parser: StoryExtractor,
        text: String,
        booking: Boolean,
        todayIso: String,
        depth: Int
    ): io.tripventory.intelligence.application.ExtractedStory {
        val result = parser.extractStory(text, booking, todayIso)
        if (!result.truncated || depth >= 2 || text.length < 1_000) return result
        val halfLimit = (text.length / 2).coerceAtLeast(500)
        val halves = StoryTextSegmenter.segment(text, maxChars = halfLimit, overlapChars = 250)
        if (halves.size <= 1) return result
        return StoryTextSegmenter.merge(halves.map { extractWithTruncationSplit(parser, it, booking, todayIso, depth + 1) })
    }

    private fun hydrateEndpointCoordinates(journeys: List<StoryJourneyDraftDto>): List<StoryJourneyDraftDto> {
        val missingIds = buildSet {
            journeys.forEach { j ->
                if (j.originGeoEntityId != null && (j.originLatitude == null || j.originLongitude == null)) {
                    runCatching { UUID.fromString(j.originGeoEntityId) }.getOrNull()?.let(::add)
                }
                if (j.returnGeoEntityId != null && (j.returnLatitude == null || j.returnLongitude == null)) {
                    runCatching { UUID.fromString(j.returnGeoEntityId) }.getOrNull()?.let(::add)
                }
            }
        }
        if (missingIds.isEmpty()) return journeys
        val coordsById = jdbc.query(
            """SELECT g.geo_entity_id,
                      ST_Y(ST_PointOnSurface(g.geom)) AS lat,
                      ST_X(ST_PointOnSurface(g.geom)) AS lon
                 FROM geo_entity_geometry g
                WHERE g.geo_entity_id = ANY(?::uuid[]) AND g.geometry_role = 'PRIMARY'""".trimIndent(),
            { rs, _ ->
                rs.getObject(1, UUID::class.java).toString() to (rs.getDouble("lat") to rs.getDouble("lon"))
            },
            missingIds.toTypedArray()
        ).toMap()
        return journeys.map { j ->
            val o = j.originGeoEntityId?.let { coordsById[it] }
            val r = j.returnGeoEntityId?.let { coordsById[it] }
            j.copy(
                originLatitude = j.originLatitude ?: o?.first,
                originLongitude = j.originLongitude ?: o?.second,
                returnLatitude = j.returnLatitude ?: r?.first,
                returnLongitude = j.returnLongitude ?: r?.second
            )
        }
    }

    companion object {
        const val MAX_TEXT = 100_000
        private val NON_COMPLETED_INTENTS = setOf("TRANSIT_ONLY", "NEGATED", "PLANNED", "CANCELLED", "HYPOTHETICAL")
        private val MONTH_DAY = Regex("\\d{2}-\\d{2}")
        private val MONTH_ONLY = Regex("\\d{4}-\\d{2}")
        private val YEAR_ONLY = Regex("\\d{4}")
        private val FULL_DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
    }
}
