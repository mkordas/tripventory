package io.tripventory.connect.application

import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.McpPromptArgument
import io.tripventory.connect.domain.McpPromptDescriptor
import io.tripventory.connect.domain.McpPromptMessage
import io.tripventory.connect.domain.McpResourceContent
import io.tripventory.connect.domain.McpResourceDescriptor
import io.tripventory.connect.domain.McpTextContent
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.dashboard.application.DashboardSummaryService
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

/** Provides Tripventory MCP resources (data + MCP Apps UI) and reusable conversation prompts. */
@Component
class McpResourceAndPromptProvider(
    private val uiLoader: ConnectUiResourceLoader,
    private val dashboardSummary: DashboardSummaryService,
    private val countryCatalog: CountryCatalogService,
    private val objectMapper: ObjectMapper
) {
    fun listResources(principal: ConnectPrincipal): List<McpResourceDescriptor> = buildList {
        if (principal.hasScope(ConnectScope.TRAVEL_READ.value)) {
            add(
                McpResourceDescriptor(
                    uri = "tripventory://profile/summary",
                    name = "Travel Footprint Summary",
                    description = "Compact summary of visited countries, flights, places, and achievements.",
                    mimeType = "application/json"
                )
            )
            add(
                McpResourceDescriptor(
                    uri = "tripventory://countries/coverage",
                    name = "Country Coverage",
                    description = "Visited, transit-only, and unvisited countries breakdown.",
                    mimeType = "application/json"
                )
            )
        }
        addAll(uiLoader.listDescriptors())
    }

    fun readResource(principal: ConnectPrincipal, uri: String): McpResourceContent? {
        if (uri.startsWith("ui://tripventory/")) {
            return uiLoader.read(uri)
        }
        if (!principal.hasScope(ConnectScope.TRAVEL_READ.value)) return null
        return when (uri) {
            "tripventory://profile/summary" -> {
                val summary = dashboardSummary.summary(principal.userId)
                McpResourceContent(
                    uri = uri,
                    mimeType = "application/json",
                    text = objectMapper.writeValueAsString(summary)
                )
            }
            "tripventory://countries/coverage" -> {
                val progress = countryCatalog.progress(principal.userId, null)
                McpResourceContent(
                    uri = uri,
                    mimeType = "application/json",
                    text = objectMapper.writeValueAsString(progress)
                )
            }
            else -> null
        }
    }

    fun listPrompts(): List<McpPromptDescriptor> = listOf(
        McpPromptDescriptor(
            name = "weekend_getaway_planner",
            description = "Recommend spectacular destinations for a long weekend based on actual travel history.",
            arguments = listOf(
                McpPromptArgument("interests", "Comma-separated interests such as photography, mountains, architecture"),
                McpPromptArgument("min_score", "Minimum Tripventory experience score (e.g. 8.5)")
            )
        ),
        McpPromptDescriptor(
            name = "aviation_aircraft_analysis",
            description = "Analyze flight history for a specific aircraft family (e.g. Boeing 747, A380).",
            arguments = listOf(
                McpPromptArgument("aircraft", "Aircraft model or family query", required = true)
            )
        ),
        McpPromptDescriptor(
            name = "annual_travel_wrapped",
            description = "Build a share-ready annual Travel Wrapped summary using authoritative Tripventory metrics.",
            arguments = listOf(
                McpPromptArgument("year", "Four-digit calendar year (defaults to current year)")
            )
        ),
        McpPromptDescriptor(
            name = "achievement_completion_hunter",
            description = "Find achievements and collections closest to completion and suggest concrete next steps."
        ),
        McpPromptDescriptor(
            name = "booking_confirmation_import",
            description = "Safely preview and import flights from a booking confirmation with duplicate detection.",
            arguments = listOf(
                McpPromptArgument("booking_text", "Pasted booking confirmation text", required = true)
            )
        )
    )

    fun getPrompt(name: String, arguments: Map<String, String>): Pair<String, List<McpPromptMessage>>? = when (name) {
        "weekend_getaway_planner" -> {
            val interests = arguments["interests"].orEmpty().ifBlank { "extraordinary experiences, photography" }
            val minScore = arguments["min_score"].orEmpty().ifBlank { "8.5" }
            "Weekend getaway recommendations" to listOf(
                McpPromptMessage(
                    "user",
                    McpTextContent(
                        text = "Use Tripventory Connect tools (`list_countries` with status=UNVISITED and `get_visit_recommendations` with minScore=$minScore and interests=[$interests]) to recommend five spectacular long-weekend destinations I have not visited yet. Clearly distinguish authoritative Tripventory scores/facts from your own estimates."
                    )
                )
            )
        }
        "aviation_aircraft_analysis" -> {
            val aircraft = arguments["aircraft"].orEmpty().ifBlank { "Boeing 747" }
            "Analyze $aircraft flight history" to listOf(
                McpPromptMessage(
                    "user",
                    McpTextContent(
                        text = "Call `search_flights` and `get_aviation_statistics` with aircraftQuery='$aircraft'. Summarize total flights, routes, airlines, distance, airports, and notable records."
                    )
                )
            )
        }
        "annual_travel_wrapped" -> {
            val year = arguments["year"].orEmpty().ifBlank { "current" }
            "Annual Travel Wrapped ($year)" to listOf(
                McpPromptMessage(
                    "user",
                    McpTextContent(
                        text = "Call `get_travel_wrapped` for year=$year and `get_travel_overview` to craft an Instagram-ready summary based strictly on authoritative Tripventory numbers. Never invent missing stats."
                    )
                )
            )
        }
        "achievement_completion_hunter" -> {
            "Closest achievements to completion" to listOf(
                McpPromptMessage(
                    "user",
                    McpTextContent(
                        text = "Call `get_achievements_and_collections` with category='ALMOST_COMPLETE' and category='AVIATION'. Rank the closest milestones and explain the exact missing entities."
                    )
                )
            )
        }
        "booking_confirmation_import" -> {
            val booking = arguments["booking_text"].orEmpty()
            "Preview flight import from booking" to listOf(
                McpPromptMessage(
                    "user",
                    McpTextContent(
                        text = "First call `preview_flight_import` with the booking text below. Present duplicates and parsed segments clearly and wait for my explicit confirmation before calling `confirm_flight_import`.\n\n$booking"
                    )
                )
            )
        }
        else -> null
    }
}
