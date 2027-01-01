package io.tripventory.connect.application.tools

import io.tripventory.aviation.application.FlightTimelineService
import io.tripventory.collections.application.CollectionService
import io.tripventory.connect.application.McpArgs
import io.tripventory.connect.application.McpToolHandler
import io.tripventory.connect.domain.ConnectDeepLinks
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.McpCallToolResult
import io.tripventory.experience.application.ExperienceGuideReader
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.explore.application.EditorialCandidateScores
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.roadtrips.application.RoadTripService
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

@Component
class SearchPlacesTool(
    private val placeSnapshot: PlaceSnapshotService,
    private val candidateScores: EditorialCandidateScores,
    private val footprint: UserFootprintService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "search_places"
    override val title = "Search Destinations, Cities & Curated Attractions"
    override val description = "Use before planning sightseeing. Resolve a city by query and countryIso3, then pass its CITY geoEntityId as cityId alone to inspect linked attractions. Use visitedOnly for prior visits or unvisitedOnly for new ideas. Page via offset. Missing links or results do not prove a place is new."
    override val requiredScopes = setOf(ConnectScope.DISCOVERY_READ.value)
    override val uiResourceUri = "ui://tripventory/recommendations"
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "query" to mapOf("type" to "string"),
            "countryIso3" to mapOf("type" to "string"),
            "minScore" to mapOf("type" to "number", "minimum" to 0, "maximum" to 10),
            "unescoOnly" to mapOf("type" to "boolean"),
            "cityId" to mapOf("type" to "string", "format" to "uuid", "description" to "Return attractions linked to this city only."),
            "visitedOnly" to mapOf("type" to "boolean"),
            "unvisitedOnly" to mapOf("type" to "boolean"),
            "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 50),
            "offset" to mapOf("type" to "integer", "minimum" to 0)
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val query = McpArgs.string(arguments, "query", maxLen = 100)?.lowercase()
        val countryIso3 = McpArgs.string(arguments, "countryIso3", maxLen = 8)?.uppercase()
        val minScore = McpArgs.double(arguments, "minScore", min = 0.0, max = 10.0)
        val unescoOnly = McpArgs.boolean(arguments, "unescoOnly", default = false)
        val unvisitedOnly = McpArgs.boolean(arguments, "unvisitedOnly", default = false)
        val limit = McpArgs.limit(arguments)
        val offset = McpArgs.offset(arguments)

        val places = placeSnapshot.snapshot().places
        val cityId = McpArgs.string(arguments, "cityId", maxLen = 36)?.let { UUID.fromString(it) }
        val visits = PlaceVisitFilter(
            visitedOnly = McpArgs.boolean(arguments, "visitedOnly"),
            unvisitedOnly = unvisitedOnly,
            canRead = principal.hasScope(ConnectScope.TRAVEL_READ.value)
        ) { footprint.visitedEntityIds(principal.userId) }

        val candidates = places.filter { p ->
            val qOk = query == null || p.name.lowercase().contains(query) || p.countryName?.lowercase()?.contains(query) == true
            val cOk = countryIso3 == null || p.countryIso3.equals(countryIso3, ignoreCase = true)
            val uOk = !unescoOnly || p.explore?.unescoKind != null
            val vOk = visits.matches(p.geoEntityId, p.withinCityBoundaryParentId, cityId)
            qOk && cOk && uOk && vOk
        }

        val scoreMap = candidateScores.forCanonicalEntities(candidates.map { it.geoEntityId })
        val scored = candidates.mapNotNull { p ->
            val pub = scoreMap[p.geoEntityId]
            val displayScore = pub?.score?.displayedTenths()?.div(10.0)
            if (minScore != null && (displayScore == null || displayScore < minScore)) return@mapNotNull null
            Triple(p, displayScore, pub)
        }.sortedWith(
            compareByDescending<Triple<io.tripventory.geography.application.PlaceSnapshotRecord, Double?, io.tripventory.shared.api.PublishedSightScore?>> { it.second ?: -1.0 }
                .thenByDescending { it.first.explore?.prominence ?: 0 }
                .thenBy { it.first.name }
        )

        val page = scored.drop(offset).take(limit).map { (p, score, pub) ->
            buildMap<String, Any?> {
                put("geoEntityId", p.geoEntityId.toString())
                put("name", p.name)
                put("entityType", p.entityType)
                put("countryName", p.countryName)
                put("countryIso3", p.countryIso3)
                put("categoryCode", p.categoryCode)
                put("rarityTier", p.rarityTier?.name)
                put("unescoKind", p.explore?.unescoKind)
                put("worldSetCodes", p.worldSetCodes)
                visits.status(p.geoEntityId)?.let { put("visited", it) }
                if (score != null) {
                    put("experienceScore", score)
                    put("scoreRank", pub?.rank)
                }
                put("deepLink", ConnectDeepLinks.place(properties.normalizedWebBase(), p.geoEntityId))
            }
        }
        val payload = mapOf(
            "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
            "visitHistoryAvailable" to principal.hasScope(ConnectScope.TRAVEL_READ.value),
            "totalMatches" to scored.size,
            "returnedCount" to page.size,
            "offset" to offset,
            "places" to page
        )
        return McpCallToolResult.success(
            "Found ${scored.size} matching places (showing ${page.size}).\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

@Component
class GetPlaceDetailsTool(
    private val placeSnapshot: PlaceSnapshotService,
    private val experienceGuides: ExperienceGuideReader,
    private val candidateScores: EditorialCandidateScores,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper,
    private val clock: Clock = Clock.systemUTC()
) : McpToolHandler {
    override val name = "get_place_details"
    override val title = "Get Place Details & Experience Guide"
    override val description = "Get authoritative Tripventory details for one place: experience score, best seasons, avoid months, best time of day, verified conditions, local tips, viewpoints, and deep link."
    override val requiredScopes = setOf(ConnectScope.DISCOVERY_READ.value)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "geoEntityId" to mapOf("type" to "string", "description" to "Canonical Tripventory GeoEntity UUID."),
            "locale" to mapOf("type" to "string")
        ),
        "required" to listOf("geoEntityId"),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val rawId = McpArgs.requireString(arguments, "geoEntityId", maxLen = 64)
        val entityId = try {
            UUID.fromString(rawId)
        } catch (_: IllegalArgumentException) {
            return McpCallToolResult.error("invalid_entity_id", "geoEntityId must be a valid UUID")
        }
        val locale = McpArgs.string(arguments, "locale", maxLen = 16) ?: "en"
        val place = placeSnapshot.snapshot().places.firstOrNull { it.geoEntityId == entityId }
            ?: return McpCallToolResult.error("not_found", "Place not found in Tripventory catalogue: $entityId")
        val guide = experienceGuides.guide(entityId, LanguagePreferences.fromAcceptLanguage(locale), LocalDate.now(clock))
        val score = candidateScores.forCanonicalEntities(listOf(entityId))[entityId]
        val payload = mapOf(
            "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
            "geoEntityId" to place.geoEntityId.toString(),
            "name" to place.name,
            "entityType" to place.entityType,
            "countryName" to place.countryName,
            "countryIso3" to place.countryIso3,
            "categoryCode" to place.categoryCode,
            "rarityTier" to place.rarityTier?.name,
            "unescoKind" to place.explore?.unescoKind,
            "worldSetCodes" to place.worldSetCodes,
            "latitude" to place.latitude,
            "longitude" to place.longitude,
            "score" to score?.let {
                mapOf(
                    "overall" to (it.score.displayedTenths() / 10.0),
                    "rank" to it.rank,
                    "wow" to it.score.wow,
                    "uniqueness" to it.score.uniqueness,
                    "significance" to it.score.significance,
                    "atmosphere" to it.score.atmosphere,
                    "experience" to it.score.experience,
                    "rationale" to it.score.explanationFor(locale)?.forSurface(
                        supportsAttribution = false, authoredSourceText = it.score.publicExplanations["en"]?.text,
                    )?.text,
                    "reviewedOn" to it.reviewedOn
                )
            },
            "experienceGuide" to guide,
            "deepLink" to ConnectDeepLinks.place(properties.normalizedWebBase(), entityId)
        )
        return McpCallToolResult.success(
            "Details for ${place.name} (${place.countryName ?: "Unknown"}).\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

@Component
class GetVisitRecommendationsTool(
    private val placeSnapshot: PlaceSnapshotService,
    private val candidateScores: EditorialCandidateScores,
    private val experienceGuides: ExperienceGuideReader,
    private val footprint: UserFootprintService,
    private val collections: CollectionService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper,
    private val clock: Clock = Clock.systemUTC()
) : McpToolHandler {
    override val name = "get_visit_recommendations"
    override val title = "Get Personalized Visit Recommendations"
    override val description = "Recommend unvisited high-value places using authoritative Tripventory experience scores, experience guides, and almost-complete collection opportunities."
    override val requiredScopes = setOf(ConnectScope.DISCOVERY_READ.value, ConnectScope.TRAVEL_READ.value)
    override val uiResourceUri = "ui://tripventory/recommendations"
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "minScore" to mapOf("type" to "number", "minimum" to 0, "maximum" to 10),
            "interests" to mapOf("type" to "array", "items" to mapOf("type" to "string"), "description" to "Optional keywords e.g. ['photography', 'mountains', 'unesco']."),
            "countryIso3" to mapOf("type" to "string"),
            "locale" to mapOf("type" to "string"),
            "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 25)
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val minScore = McpArgs.double(arguments, "minScore", min = 0.0, max = 10.0) ?: 0.0
        val interests = McpArgs.stringList(arguments, "interests", maxItems = 10).map { it.lowercase() }
        val countryIso3 = McpArgs.string(arguments, "countryIso3", maxLen = 8)?.uppercase()
        val locale = McpArgs.string(arguments, "locale", maxLen = 16) ?: "en"
        val limit = McpArgs.limit(arguments, default = 8, max = 25)

        require(principal.hasScope(ConnectScope.TRAVEL_READ.value)) { "Recommendations require travel:read" }
        val visited = footprint.visitedEntityIds(principal.userId)
        val almostCompleteIds = if (principal.hasScope(ConnectScope.TRAVEL_READ.value)) {
            runCatching { collections.lastMembers(principal.userId, locale).mapTo(mutableSetOf()) { it.geoEntityId } }.getOrDefault(emptySet())
        } else emptySet()

        val places = placeSnapshot.snapshot().places.filter { p ->
            !visited.contains(p.geoEntityId) &&
                (countryIso3 == null || p.countryIso3.equals(countryIso3, ignoreCase = true)) &&
                p.entityType == "ATTRACTION"
        }
        val placeIds = places.map { it.geoEntityId }
        val scoreMap = candidateScores.forCanonicalEntities(placeIds)
        val guides = runCatching {
            experienceGuides.guides(placeIds, LanguagePreferences.fromAcceptLanguage(locale), LocalDate.now(clock))
        }.getOrDefault(emptyMap())

        val ranked = places.mapNotNull { p ->
            val pub = scoreMap[p.geoEntityId]
            val scoreVal = pub?.score?.displayedTenths()?.div(10.0)
            if (scoreVal != null && scoreVal < minScore) return@mapNotNull null
            if (minScore > 0.0 && scoreVal == null) return@mapNotNull null
            val guide = guides[p.geoEntityId]
            val searchable = buildString {
                append(p.name).append(' ')
                append(p.categoryCode.orEmpty()).append(' ')
                append(p.explore?.unescoKind.orEmpty()).append(' ')
                append(guide?.signatureExperience.orEmpty()).append(' ')
                append(guide?.proTip.orEmpty()).append(' ')
                append(guide?.bestViewpoint.orEmpty()).append(' ')
                append(pub?.score?.rationale.orEmpty())
            }.lowercase()
            val interestHits = if (interests.isEmpty()) 0 else interests.count { kw ->
                searchable.contains(kw) || (kw == "photography" && !guide?.bestViewpoint.isNullOrBlank())
            }
            if (interests.isNotEmpty() && interestHits == 0 && (scoreVal ?: 0.0) < 8.5) return@mapNotNull null
            val finishesSet = almostCompleteIds.contains(p.geoEntityId)
            val rankScore = (scoreVal ?: 5.0) + (interestHits * 1.2) + (if (finishesSet) 2.0 else 0.0)
            Triple(p, rankScore, Triple(scoreVal, guide, finishesSet))
        }.sortedByDescending { it.second }.take(limit)

        val items = ranked.map { (p, _, extra) ->
            val (scoreVal, guide, finishesSet) = extra
            mapOf(
                "geoEntityId" to p.geoEntityId.toString(),
                "name" to p.name,
                "countryName" to p.countryName,
                "countryIso3" to p.countryIso3,
                "categoryCode" to p.categoryCode,
                "rarityTier" to p.rarityTier?.name,
                "experienceScore" to scoreVal,
                "finishesAlmostCompleteSet" to finishesSet,
                "bestMonths" to guide?.bestMonths,
                "avoidMonths" to guide?.avoidMonths,
                "bestTimeOfDay" to guide?.bestTimeOfDay,
                "proTip" to guide?.proTip,
                "bestViewpoint" to guide?.bestViewpoint,
                "signatureExperience" to guide?.signatureExperience,
                "deepLink" to ConnectDeepLinks.place(properties.normalizedWebBase(), p.geoEntityId)
            )
        }
        val payload = mapOf(
            "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
            "note" to "Scores and available experience guidance come from Tripventory; missing guidance is unknown. Verify logistics and prices before traveling.",
            "recommendations" to items
        )
        return McpCallToolResult.success(
            "Returned ${items.size} personalized unvisited recommendations.\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

@Component
class ListTripsTool(
    private val roadTrips: RoadTripService,
    private val flightTimeline: FlightTimelineService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "list_trips"
    override val title = "List Planned & Recorded Trips"
    override val description = "List the user's road trips and upcoming PLANNED flights."
    override val requiredScopes = setOf(ConnectScope.TRIPS_READ.value)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "locale" to mapOf("type" to "string"),
            "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 50)
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val locale = McpArgs.string(arguments, "locale", maxLen = 16) ?: "en"
        val limit = McpArgs.limit(arguments)
        val trips = roadTrips.list(principal.userId, locale).take(limit).map { t ->
            mapOf(
                "id" to t.id.toString(),
                "title" to t.title,
                "status" to t.status,
                "travelMode" to t.travelMode,
                "startsOn" to t.startsOn?.toString(),
                "endsOn" to t.endsOn?.toString(),
                "notes" to t.notes,
                "countriesVisited" to t.countriesVisited,
                "stops" to t.cityStops.map { s ->
                    mapOf("geoEntityId" to s.geoEntityId.toString(), "cityName" to s.cityName, "arrivalOn" to s.arrivalOn?.toString(), "departureOn" to s.departureOn?.toString())
                },
                "deepLink" to ConnectDeepLinks.trip(properties.normalizedWebBase(), t.id)
            )
        }
        val upcomingFlights = if (principal.hasScope(ConnectScope.FLIGHTS_READ.value)) {
            flightTimeline.timeline(principal.userId, page = 0, size = 20, status = "PLANNED").items.map { f ->
                mapOf(
                    "id" to f.id.toString(),
                    "flightNumber" to f.flightNumber,
                    "originIata" to f.originIata,
                    "destinationIata" to f.destinationIata,
                    "scheduledDeparture" to f.scheduledDeparture.localDateTime.toString(),
                    "deepLink" to ConnectDeepLinks.flight(properties.normalizedWebBase(), f.id)
                )
            }
        } else emptyList()

        val payload = mapOf(
            "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
            "trips" to trips,
            "upcomingPlannedFlights" to upcomingFlights,
            "deepLink" to ConnectDeepLinks.trips(properties.normalizedWebBase())
        )
        return McpCallToolResult.success(
            "Returned ${trips.size} trip(s) and ${upcomingFlights.size} upcoming planned flight(s).\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

internal class PlaceVisitFilter(
    private val visitedOnly: Boolean,
    private val unvisitedOnly: Boolean,
    canRead: Boolean,
    load: () -> Set<UUID>
) {
    init {
        require(!(visitedOnly && unvisitedOnly)) { "Choose only one visit filter" }
        require(canRead || !(visitedOnly || unvisitedOnly)) { "Visit filters require travel:read" }
    }

    private val ids = if (canRead) load() else null

    fun status(id: UUID): Boolean? = ids?.contains(id)

    fun matches(id: UUID, parentCity: UUID?, cityId: UUID?): Boolean = when {
        cityId != null && parentCity != cityId -> false
        visitedOnly -> status(id) == true
        unvisitedOnly -> status(id) == false
        else -> true
    }
}
