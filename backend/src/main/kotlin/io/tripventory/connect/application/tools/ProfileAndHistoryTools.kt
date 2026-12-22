package io.tripventory.connect.application.tools

import io.tripventory.achievements.application.AchievementService
import io.tripventory.collections.application.CollectionService
import io.tripventory.connect.application.McpArgs
import io.tripventory.connect.application.McpToolHandler
import io.tripventory.connect.domain.ConnectDeepLinks
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.McpCallToolResult
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryReasonsService
import io.tripventory.dashboard.application.DashboardSummaryService
import io.tripventory.dashboard.application.OverviewStatsService
import io.tripventory.dashboard.application.RarestFindsService
import io.tripventory.identity.application.UserProfileService
import io.tripventory.motion.application.MotionExportFactsService
import io.tripventory.timeline.application.LogbookService
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.LocalDate

@Component
class GetProfileTool(
    private val profiles: UserProfileService,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "get_profile"
    override val title = "Get Tripventory Profile"
    override val description = "Return the opaque stable profile identifier and optional display name represented by the current OAuth credentials."
    override val requiredScopes = setOf(ConnectScope.PROFILE_READ.value)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to emptyMap<String, Any>(),
        "additionalProperties" to false
    )
    override val outputSchema = mapOf(
        "\$schema" to "https://json-schema.org/draft/2020-12/schema",
        "type" to "object",
        "properties" to mapOf(
            "id" to mapOf("type" to "string", "minLength" to 1),
            "name" to mapOf("type" to "string"),
            "nickname" to mapOf("type" to "string")
        ),
        "required" to listOf("id"),
        "additionalProperties" to false
    )
    override val extraMeta = mapOf("openai/profile" to true)

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val profile = profiles.get(principal.userId)
        val payload = buildMap<String, Any> {
            put("id", "prf_${principal.userId}")
            profile.firstName?.takeIf { it.isNotBlank() }?.let {
                put("name", it)
                put("nickname", "$it — Tripventory")
            }
        }
        return McpCallToolResult.success(objectMapper.writeValueAsString(payload), payload)
    }
}

@Component
class GetTravelOverviewTool(
    private val dashboardSummary: DashboardSummaryService,
    private val overviewStats: OverviewStatsService,
    private val rarestFinds: RarestFindsService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "get_travel_overview"
    override val title = "Get Travel Overview & Statistics"
    override val description = "Get authoritative Tripventory travel statistics (countries, flights, distance, time in air, places, rarest finds). Pass compareYears (e.g. [2024, 2025, 2026]) to compare multiple years."
    override val requiredScopes = setOf(ConnectScope.TRAVEL_READ.value)
    override val uiResourceUri = "ui://tripventory/travel-overview"
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "year" to mapOf("type" to "integer", "description" to "Optional four-digit year for single-year stats."),
            "compareYears" to mapOf("type" to "array", "items" to mapOf("type" to "integer"), "description" to "Up to 5 years to compare side by side."),
            "timeZone" to mapOf("type" to "string", "description" to "Optional IANA timezone (default UTC)."),
            "locale" to mapOf("type" to "string", "description" to "Optional locale code (en, pl, de, es, fr, it, pt).")
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val year = McpArgs.int(arguments, "year", min = 1900, max = 2200)
        val timeZone = McpArgs.string(arguments, "timeZone", maxLen = 64) ?: "UTC"
        val locale = McpArgs.string(arguments, "locale", maxLen = 16) ?: "en"
        @Suppress("UNCHECKED_CAST")
        val compareYears = (arguments["compareYears"] as? List<*>)
            ?.mapNotNull { (it as? Number)?.toInt() }
            ?.filter { it in 1900..2200 }
            ?.distinct()
            ?.take(5)
            .orEmpty()

        val summary = dashboardSummary.summary(principal.userId, timeZone, year)
        val stats = overviewStats.stats(principal.userId, timeZone, year, locale)
        val rarest = rarestFinds.read(principal.userId, locale)
        val comparisons = compareYears.map { y ->
            val ys = overviewStats.stats(principal.userId, timeZone, y, locale)
            mapOf(
                "year" to y,
                "visitedCountries" to ys.visitedCountries,
                "flights" to ys.flights,
                "distanceKm" to ys.distanceKm,
                "minutesInAir" to ys.minutesInAir,
                "airports" to ys.airports,
                "airlines" to ys.airlines
            )
        }
        val payload = buildMap<String, Any?> {
            put("dataAuthority", "AUTHORITATIVE_TRIPVENTORY")
            put("deepLink", ConnectDeepLinks.overview(properties.normalizedWebBase()))
            put("period", year?.toString() ?: "ALL_TIME")
            put("summary", mapOf(
                "visitedCountries" to summary.visitedCountries,
                "totalCountries" to stats.totalCountries,
                "worldPercent" to stats.worldPercent,
                "visitedPlaces" to summary.visitedPlaces,
                "totalFlights" to summary.totalFlights,
                "completedFlights" to summary.completedFlights,
                "plannedFlights" to summary.plannedFlights,
                "airDistanceAllTimeKm" to summary.airDistanceAllTimeKm,
                "totalRoadTrips" to summary.totalRoadTrips
            ))
            put("periodStats", mapOf(
                "visitedCountries" to stats.visitedCountries,
                "flights" to stats.flights,
                "distanceKm" to stats.distanceKm,
                "airports" to stats.airports,
                "airlines" to stats.airlines,
                "minutesInAir" to stats.minutesInAir,
                "topAirport" to stats.topAirport,
                "topRoute" to stats.topRoute,
                "topAirline" to stats.topAirline,
                "longestFlight" to stats.longestFlight
            ))
            put("rarestFinds", rarest)
            if (comparisons.isNotEmpty()) put("yearComparisons", comparisons)
            put("availableYears", stats.availableYears)
        }
        val text = "Visited ${summary.visitedCountries}/${stats.totalCountries} countries (${stats.worldPercent}%), ${summary.completedFlights} completed flights (${summary.airDistanceAllTimeKm.toInt()} km), ${summary.visitedPlaces} visited places."
        return McpCallToolResult.success("$text\n${objectMapper.writeValueAsString(payload)}", payload)
    }
}

@Component
class ListCountriesTool(
    private val countryCatalog: CountryCatalogService,
    private val countryReasons: CountryReasonsService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "list_countries"
    override val title = "List Visited or Unvisited Countries"
    override val description = "List countries and territories filtered by status (VISITED, UNVISITED, TRANSIT_ONLY, ALL), including `because` provenance for visited entries."
    override val requiredScopes = setOf(ConnectScope.TRAVEL_READ.value)
    override val uiResourceUri = "ui://tripventory/travel-overview"
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "status" to mapOf("type" to "string", "enum" to listOf("ALL", "VISITED", "UNVISITED", "TRANSIT_ONLY")),
            "query" to mapOf("type" to "string", "description" to "Optional substring filter on country name or ISO code."),
            "locale" to mapOf("type" to "string"),
            "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 250),
            "offset" to mapOf("type" to "integer", "minimum" to 0)
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val status = (McpArgs.string(arguments, "status", maxLen = 20) ?: "ALL").uppercase()
        val query = McpArgs.string(arguments, "query", maxLen = 80)?.lowercase()
        val locale = McpArgs.string(arguments, "locale", maxLen = 16) ?: "en"
        val limit = McpArgs.int(arguments, "limit", default = 50, min = 1, max = 250) ?: 50
        val offset = McpArgs.offset(arguments)

        if (status == "TRANSIT_ONLY") {
            val contacts = countryCatalog.airportContacts(principal.userId, locale, offset / limit, limit)
            val payload = mapOf(
                "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
                "statusFilter" to status,
                "totalCount" to contacts.totalCount,
                "items" to contacts.items
            )
            return McpCallToolResult.success("Found ${contacts.totalCount} transit-only countries.", payload)
        }

        val progress = countryCatalog.progress(principal.userId, locale)
        val reasonsByCountry = if (status == "VISITED" || status == "ALL") {
            countryReasons.reasons(principal.userId, locale).associateBy { it.countryId }
        } else {
            emptyMap()
        }
        val filtered = progress.countries.filter { item ->
            val matchesStatus = when (status) {
                "VISITED" -> item.visited
                "UNVISITED" -> !item.visited
                else -> true
            }
            val matchesQuery = query == null ||
                item.name.lowercase().contains(query) ||
                item.isoAlpha2?.lowercase() == query ||
                item.isoAlpha3?.lowercase() == query
            matchesStatus && matchesQuery
        }.sortedBy { it.name }

        val page = filtered.drop(offset).take(limit).map { c ->
            val reason = reasonsByCountry[c.geoEntityId]
            val because = if (reason != null) buildList {
                if (reason.flights.isNotEmpty()) add("${reason.flights.size} qualifying flight landing(s)")
                if (reason.trips.isNotEmpty()) add("${reason.trips.size} road trip(s)")
                if (reason.visits.isNotEmpty()) add("${reason.visits.size} visit(s)")
                if (reason.otherSources) add("explicit user mark")
            } else emptyList()
            buildMap<String, Any?> {
                put("geoEntityId", c.geoEntityId.toString())
                put("name", c.name)
                put("iso2", c.isoAlpha2)
                put("iso3", c.isoAlpha3)
                put("flagEmoji", c.flagEmoji)
                put("visited", c.visited)
                put("lastVisitedOn", c.lastVisitedOn)
                put("annualVisitors", c.annualVisitors)
                put("safetyLevel", c.safetyLevel)
                if (because.isNotEmpty()) put("because", because)
                c.isoAlpha2?.let { put("deepLink", ConnectDeepLinks.country(properties.normalizedWebBase(), it)) }
            }
        }
        val payload = mapOf(
            "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
            "statusFilter" to status,
            "visitedCount" to progress.visitedCount,
            "totalCountries" to progress.countries.size,
            "matchingCount" to filtered.size,
            "returnedCount" to page.size,
            "offset" to offset,
            "countries" to page
        )
        return McpCallToolResult.success(
            "Returned ${page.size} of ${filtered.size} matching countries (filter=$status; total visited=${progress.visitedCount}/${progress.countries.size}).\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

@Component
class SearchTravelHistoryTool(
    private val logbook: LogbookService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "search_travel_history"
    override val title = "Search Travel Timeline & History"
    override val description = "Search the user's chronological Tripventory travel logbook (flights, trips, and visits)."
    override val requiredScopes = setOf(ConnectScope.TRAVEL_READ.value)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "query" to mapOf("type" to "string"),
            "year" to mapOf("type" to "integer"),
            "kind" to mapOf("type" to "string", "enum" to listOf("ALL", "FLIGHT", "TRIP", "VISIT")),
            "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 50),
            "cursor" to mapOf("type" to "string")
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val query = McpArgs.string(arguments, "query", maxLen = 120)?.lowercase()
        val year = McpArgs.int(arguments, "year", min = 1900, max = 2200)
        val kind = (McpArgs.string(arguments, "kind", maxLen = 16) ?: "ALL").uppercase()
        val limit = McpArgs.limit(arguments)
        val cursor = McpArgs.string(arguments, "cursor", maxLen = 256)

        val page = logbook.page(principal.userId, limit = limit, cursor = cursor, year = year)
        val entries = page.entries.filter { entry ->
            val kindOk = kind == "ALL" || entry.kind.name == kind
            val queryOk = query == null ||
                entry.title.lowercase().contains(query) ||
                entry.subtitle?.lowercase()?.contains(query) == true
            kindOk && queryOk
        }.map { entry ->
            mapOf(
                "activityId" to entry.activityId.toString(),
                "kind" to entry.kind.name,
                "occurredOn" to entry.occurredOn?.toString(),
                "endsOn" to entry.endsOn?.toString(),
                "title" to entry.title,
                "subtitle" to entry.subtitle,
                "geoEntityId" to entry.geoEntityId?.toString(),
                "deepLink" to ConnectDeepLinks.trips(properties.normalizedWebBase())
            )
        }
        val payload = mapOf(
            "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
            "returnedCount" to entries.size,
            "nextCursor" to page.nextCursor,
            "entries" to entries,
            "eras" to page.eras
        )
        return McpCallToolResult.success(
            "Returned ${entries.size} timeline entries.\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

@Component
class GetAchievementsAndCollectionsTool(
    private val achievements: AchievementService,
    private val collections: CollectionService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "get_achievements_and_collections"
    override val title = "Get Achievements, TP & Collections"
    override val description = "Inspect achievement progress, Tripventory Points (TP), collections, and almost-complete sets closest to finishing."
    override val requiredScopes = setOf(ConnectScope.TRAVEL_READ.value)
    override val uiResourceUri = "ui://tripventory/achievements-wrapped"
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "category" to mapOf("type" to "string", "enum" to listOf("ALL", "AVIATION", "ATTRACTIONS", "COLLECTIONS", "ALMOST_COMPLETE")),
            "locale" to mapOf("type" to "string")
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val category = (McpArgs.string(arguments, "category", maxLen = 24) ?: "ALL").uppercase()
        val locale = McpArgs.string(arguments, "locale", maxLen = 16) ?: "en"
        val view = achievements.achievements(principal.userId)
        val families = view.families.filter { fam ->
            when (category) {
                "AVIATION" -> fam.familyId.contains("flight", ignoreCase = true) ||
                    fam.familyId.contains("airport", ignoreCase = true) ||
                    fam.familyId.contains("air", ignoreCase = true)
                "ATTRACTIONS" -> fam.familyId.contains("unesco", ignoreCase = true) ||
                    fam.familyId.contains("wonder", ignoreCase = true) ||
                    fam.familyId.contains("attraction", ignoreCase = true) ||
                    fam.familyId.contains("sight", ignoreCase = true)
                else -> true
            }
        }.map { f ->
            mapOf(
                "familyId" to f.familyId,
                "titleKey" to f.titleKey,
                "setId" to f.setId,
                "resolved" to f.resolved,
                "collected" to f.collected,
                "total" to f.total,
                "highestTier" to f.highest?.name,
                "nextTier" to f.next?.name
            )
        }
        val almostComplete = if (category == "ALL" || category == "ALMOST_COMPLETE" || category == "COLLECTIONS") {
            collections.lastMembers(principal.userId, locale).map { row ->
                mapOf(
                    "geoEntityId" to row.geoEntityId.toString(),
                    "name" to row.name,
                    "entityType" to row.entityType,
                    "completesSetCount" to row.setCount,
                    "sets" to row.sets,
                    "deepLink" to ConnectDeepLinks.place(properties.normalizedWebBase(), row.geoEntityId)
                )
            }
        } else emptyList()
        val userCollections = if (category == "ALL" || category == "COLLECTIONS") {
            collections.list(principal.userId).map { c ->
                mapOf(
                    "id" to c.id.toString(),
                    "name" to c.name,
                    "kind" to c.kind,
                    "visitedCount" to c.visitedCount,
                    "memberCount" to c.memberCount
                )
            }
        } else emptyList()

        val payload = mapOf(
            "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
            "deepLink" to ConnectDeepLinks.achievements(properties.normalizedWebBase()),
            "totalTp" to view.totalTp,
            "explorerRank" to view.explorerRank,
            "families" to families,
            "almostCompleteMembers" to almostComplete,
            "collections" to userCollections
        )
        return McpCallToolResult.success(
            "Returned ${families.size} achievement families and ${almostComplete.size} almost-complete set opportunities.\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

@Component
class GetTravelWrappedTool(
    private val overviewStats: OverviewStatsService,
    private val motionFacts: MotionExportFactsService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper,
    private val clock: Clock = Clock.systemUTC()
) : McpToolHandler {
    override val name = "get_travel_wrapped"
    override val title = "Get Annual Travel Wrapped Summary"
    override val description = "Build a share-ready annual or lifetime Travel Wrapped summary backed strictly by authoritative Tripventory facts."
    override val requiredScopes = setOf(ConnectScope.TRAVEL_READ.value)
    override val uiResourceUri = "ui://tripventory/achievements-wrapped"
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "year" to mapOf("type" to "integer", "description" to "Calendar year (omit for current year, or set lifetime=true)."),
            "lifetime" to mapOf("type" to "boolean"),
            "locale" to mapOf("type" to "string"),
            "timeZone" to mapOf("type" to "string")
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val lifetime = McpArgs.boolean(arguments, "lifetime", default = false)
        val requestedYear = if (lifetime) null else (McpArgs.int(arguments, "year", min = 1900, max = 2200) ?: LocalDate.now(clock).year)
        val rawLocale = (McpArgs.string(arguments, "locale", maxLen = 16) ?: "en").lowercase()
        val locale = if (rawLocale in setOf("en", "pl", "de", "es", "fr", "it", "pt")) rawLocale else "en"
        val timeZone = McpArgs.string(arguments, "timeZone", maxLen = 64) ?: "UTC"

        val stats = overviewStats.stats(principal.userId, timeZone, requestedYear, locale)
        val factsSnapshot = runCatching { motionFacts.preview(principal.userId, requestedYear, locale) }.getOrNull()

        val payload = buildMap<String, Any?> {
            put("dataAuthority", "AUTHORITATIVE_TRIPVENTORY")
            put("scope", requestedYear?.toString() ?: "LIFETIME")
            put("deepLink", ConnectDeepLinks.wrapped(properties.normalizedWebBase(), requestedYear))
            put("stats", mapOf(
                "visitedCountries" to stats.visitedCountries,
                "totalCountries" to stats.totalCountries,
                "worldPercent" to stats.worldPercent,
                "flights" to stats.flights,
                "distanceKm" to stats.distanceKm,
                "minutesInAir" to stats.minutesInAir,
                "airports" to stats.airports,
                "airlines" to stats.airlines,
                "longestFlight" to stats.longestFlight,
                "shortestFlight" to stats.shortestFlight,
                "topAirport" to stats.topAirport,
                "topRoute" to stats.topRoute,
                "topAirline" to stats.topAirline,
                "monthly" to stats.monthly
            ))
            factsSnapshot?.let { put("verifiedFactCount", it.snapshot.facts.size) }
        }
        val label = requestedYear?.toString() ?: "Lifetime"
        return McpCallToolResult.success(
            "$label Travel Wrapped: ${stats.visitedCountries} countries, ${stats.flights} flights, ${stats.distanceKm.toInt()} km, ${stats.airports} airports.\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}
