package io.tripventory.connect.application.tools

import io.tripventory.aviation.application.FlightStatisticsService
import io.tripventory.aviation.application.FlightTimelineService
import io.tripventory.aviation.application.LostToTimeService
import io.tripventory.connect.application.McpArgs
import io.tripventory.connect.application.McpToolHandler
import io.tripventory.connect.domain.ConnectDeepLinks
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.McpCallToolResult
import io.tripventory.geography.application.AirportIntelligenceService
import io.tripventory.geography.application.AirportKnowledgeService
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.LocalDate

internal fun matchesAircraftQuery(aircraftCode: String?, rawQuery: String?): Boolean {
    if (rawQuery.isNullOrBlank()) return true
    if (aircraftCode.isNullOrBlank()) return false
    val q = rawQuery.lowercase().replace(Regex("[^a-z0-9]"), "")
    val code = aircraftCode.lowercase().replace(Regex("[^a-z0-9]"), "")
    if (code.contains(q) || q.contains(code)) return true
    val familyPatterns = listOf(
        "747" to listOf("b74", "741", "742", "743", "744", "748", "74s"),
        "777" to listOf("b77", "772", "773", "77l", "77w"),
        "787" to listOf("b78", "788", "789", "78x"),
        "737" to listOf("b73", "b38", "b39", "738", "739"),
        "380" to listOf("a38", "388"),
        "350" to listOf("a35", "359", "35k"),
        "330" to listOf("a33", "332", "333", "339"),
        "320" to listOf("a32", "a20n", "a21n")
    )
    return familyPatterns.any { (family, prefixes) ->
        val queryMatches = q.contains(family) || prefixes.any { q.contains(it) }
        val codeMatches = code.contains(family) || prefixes.any { code.contains(it) }
        queryMatches && codeMatches
    }
}

@Component
class SearchFlightsTool(
    private val timeline: FlightTimelineService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "search_flights"
    override val title = "Search Flight History & Upcoming Flights"
    override val description = "Search recorded flights by aircraft type (e.g. 'Boeing 747' or 'B744'), airline, airport IATA code, status (COMPLETED, PLANNED, ALL), or year."
    override val requiredScopes = setOf(ConnectScope.FLIGHTS_READ.value)
    override val uiResourceUri = "ui://tripventory/flight-log"
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "aircraftQuery" to mapOf("type" to "string", "description" to "Aircraft family or ICAO code (e.g. 'Boeing 747', 'A380')."),
            "airline" to mapOf("type" to "string", "description" to "Two-letter carrier code (e.g. LH, LO)."),
            "airportIata" to mapOf("type" to "string", "description" to "Three-letter IATA code (origin or destination)."),
            "status" to mapOf("type" to "string", "enum" to listOf("ALL", "COMPLETED", "PLANNED", "CANCELLED", "DIVERTED")),
            "year" to mapOf("type" to "integer"),
            "limit" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 50),
            "offset" to mapOf("type" to "integer", "minimum" to 0)
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val aircraftQuery = McpArgs.string(arguments, "aircraftQuery", maxLen = 64)
        val airline = McpArgs.string(arguments, "airline", maxLen = 16)?.uppercase()
        val airportIata = McpArgs.string(arguments, "airportIata", maxLen = 8)?.uppercase()
        val rawStatus = McpArgs.string(arguments, "status", maxLen = 20)?.uppercase()
        val status = if (rawStatus == null || rawStatus == "ALL") null else rawStatus
        val year = McpArgs.int(arguments, "year", min = 1900, max = 2200)
        val limit = McpArgs.limit(arguments)
        val offset = McpArgs.offset(arguments)

        val collected = mutableListOf<io.tripventory.aviation.application.FlightTimelineRecord>()
        var pageIdx = 0
        var scanned = 0
        val maxScanPages = 10
        while (pageIdx < maxScanPages) {
            val page = timeline.timeline(
                userId = principal.userId,
                page = pageIdx,
                size = 100,
                year = year,
                airline = airline,
                airport = airportIata,
                status = status
            )
            scanned += page.items.size
            collected += page.items.filter { matchesAircraftQuery(it.aircraftTypeCode, aircraftQuery) }
            if (!page.hasNext || (aircraftQuery == null && collected.size >= offset + limit)) break
            pageIdx++
        }

        val items = collected.drop(offset).take(limit).map { f ->
            mapOf(
                "id" to f.id.toString(),
                "flightNumber" to f.flightNumber,
                "status" to f.status.name,
                "originIata" to f.originIata,
                "destinationIata" to (f.actualDestinationIata ?: f.destinationIata),
                "scheduledDeparture" to f.scheduledDeparture.localDateTime.toString(),
                "scheduledArrival" to f.scheduledArrival.localDateTime.toString(),
                "airline" to (f.operatingCarrierCode ?: f.marketingCarrierCode),
                "aircraftTypeCode" to f.aircraftTypeCode,
                "aircraftRegistration" to f.actualAircraftRegistration,
                "deepLink" to ConnectDeepLinks.flight(properties.normalizedWebBase(), f.id)
            )
        }
        val payload = mapOf(
            "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
            "aircraftQuery" to aircraftQuery,
            "totalMatches" to collected.size,
            "returnedCount" to items.size,
            "scannedRecords" to scanned,
            "flights" to items,
            "deepLink" to ConnectDeepLinks.flights(properties.normalizedWebBase())
        )
        return McpCallToolResult.success(
            "Found ${collected.size} matching flight(s) (showing ${items.size}).\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

@Component
class GetAviationStatisticsTool(
    private val flightStatistics: FlightStatisticsService,
    private val timeline: FlightTimelineService,
    private val lostToTime: LostToTimeService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper
) : McpToolHandler {
    override val name = "get_aviation_statistics"
    override val title = "Get Aviation Statistics & Aircraft Breakdown"
    override val description = "Get authoritative flight totals, distance, airlines, airports, Lost-to-Time aviation records, and optional filtered breakdown by aircraft family."
    override val requiredScopes = setOf(ConnectScope.FLIGHTS_READ.value)
    override val uiResourceUri = "ui://tripventory/flight-log"
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "year" to mapOf("type" to "integer"),
            "aircraftQuery" to mapOf("type" to "string"),
            "timeZone" to mapOf("type" to "string")
        ),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val year = McpArgs.int(arguments, "year", min = 1900, max = 2200)
        val aircraftQuery = McpArgs.string(arguments, "aircraftQuery", maxLen = 64)
        val timeZone = McpArgs.string(arguments, "timeZone", maxLen = 64) ?: "UTC"

        val stats = flightStatistics.summarize(principal.userId, timeZone, year)
        val lost = runCatching { lostToTime.shelf(principal.userId) }.getOrNull()

        val aircraftBreakdown = if (!aircraftQuery.isNullOrBlank()) {
            val matches = mutableListOf<io.tripventory.aviation.application.FlightTimelineRecord>()
            var pageIdx = 0
            while (pageIdx < 10) {
                val page = timeline.timeline(principal.userId, page = pageIdx, size = 100, year = year)
                matches += page.items.filter { matchesAircraftQuery(it.aircraftTypeCode, aircraftQuery) }
                if (!page.hasNext) break
                pageIdx++
            }
            mapOf(
                "query" to aircraftQuery,
                "flightCount" to matches.size,
                "variants" to matches.groupingBy { it.aircraftTypeCode ?: "UNKNOWN" }.eachCount(),
                "airlines" to matches.groupingBy { it.operatingCarrierCode ?: it.marketingCarrierCode ?: "UNKNOWN" }.eachCount(),
                "routes" to matches.groupingBy { "${it.originIata}-${it.actualDestinationIata ?: it.destinationIata}" }.eachCount(),
                "airports" to matches.flatMap { listOf(it.originIata, it.actualDestinationIata ?: it.destinationIata) }.distinct().sorted()
            )
        } else null

        val payload = buildMap<String, Any?> {
            put("dataAuthority", "AUTHORITATIVE_TRIPVENTORY")
            put("deepLink", ConnectDeepLinks.flights(properties.normalizedWebBase()))
            put("referenceYear", stats.referenceYear)
            put("allTime", stats.allTime)
            put("currentYear", stats.currentYear)
            if (aircraftBreakdown != null) put("aircraftBreakdown", aircraftBreakdown)
            if (lost != null) put("lostToTimeCount", lost.items.size + lost.remaining)
        }
        return McpCallToolResult.success(
            "Aviation stats: ${stats.allTime.completedFlightCount} completed flights, ${stats.allTime.flownDistanceKm.toInt()} km all-time.\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}

@Component
class GetAirportProfileTool(
    private val airportIntelligence: AirportIntelligenceService,
    private val airportKnowledge: AirportKnowledgeService,
    private val properties: ConnectProperties,
    private val objectMapper: ObjectMapper,
    private val clock: Clock = Clock.systemUTC()
) : McpToolHandler {
    override val name = "get_airport_profile"
    override val title = "Get Airport Intelligence Profile"
    override val description = "Get verified Tripventory intelligence for an airport by IATA or ICAO code (rarity, passenger statistics, weather, curated facts, and deep link)."
    override val requiredScopes = setOf(ConnectScope.DISCOVERY_READ.value)
    override val inputSchema = mapOf(
        "type" to "object",
        "properties" to mapOf(
            "code" to mapOf("type" to "string", "description" to "IATA (e.g. WAW, HND) or ICAO airport code."),
            "locale" to mapOf("type" to "string")
        ),
        "required" to listOf("code"),
        "additionalProperties" to false
    )

    override fun execute(principal: ConnectPrincipal, arguments: Map<String, Any?>): McpCallToolResult {
        val code = McpArgs.requireString(arguments, "code", maxLen = 12).uppercase()
        val locale = McpArgs.string(arguments, "locale", maxLen = 16) ?: "en"
        val profile = airportIntelligence.profile(code, locale)
        val knowledge = profile.airport.iataCode?.takeIf { profile.airport.lifecycleStatus == "ACTIVE" }?.let { iata ->
            runCatching { airportKnowledge.knowledge(iata, LocalDate.now(clock), locale) }.getOrNull()
                ?.takeIf { it.airportId == profile.airport.geoEntityId.toString() }
        }
        val iata = profile.airport.iataCode ?: code
        val payload = mapOf(
            "dataAuthority" to "AUTHORITATIVE_TRIPVENTORY",
            "airport" to profile.airport,
            "passengerStatistics" to profile.passengerStatistics,
            "enplanements" to profile.enplanements,
            "weather" to profile.weather,
            "knowledgeFacts" to (knowledge?.facts ?: emptyList()),
            "deepLink" to ConnectDeepLinks.airport(properties.normalizedWebBase(), iata)
        )
        return McpCallToolResult.success(
            "Airport profile for $iata (${profile.airport.name}).\n${objectMapper.writeValueAsString(payload)}",
            payload
        )
    }
}
