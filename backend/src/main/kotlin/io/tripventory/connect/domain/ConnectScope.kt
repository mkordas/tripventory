package io.tripventory.connect.domain

/**
 * Granular OAuth 2.1 permission scopes for Tripventory Connect.
 * Least-privilege defaults expose read-only profile/travel/discovery scopes; write scopes require explicit opt-in.
 */
enum class ConnectScope(
    val value: String,
    val category: String,
    val isWrite: Boolean,
    val defaultGranted: Boolean,
    val description: String
) {
    PROFILE_READ("profile:read", "profile", false, true, "Read opaque account identifier and display name"),
    TRAVEL_READ("travel:read", "travel_history", false, true, "Read visited/unvisited countries, timeline, statistics, achievements, collections, and Travel Wrapped"),
    FLIGHTS_READ("flights:read", "flights", false, true, "Read flight history, upcoming flights, and aviation statistics"),
    DISCOVERY_READ("discovery:read", "discovery", false, true, "Search curated destinations, experience scores, airport intelligence, and recommendations"),
    TRIPS_READ("trips:read", "trips", false, true, "Read planned trips and upcoming itineraries"),
    VISIT_REQUEST("visits:request", "travel_history", true, false, "Propose visits for separate approval in Tripventory"),
    TRIPS_WRITE("trips:write", "trips", true, false, "Create and update planned trip drafts and record confirmed visits"),
    FLIGHTS_WRITE("flights:write", "flights", true, false, "Preview and confirm flight imports"),
    OPENID("openid", "identity", false, false, "Standard OpenID Connect identifier"),
    EMAIL("email", "identity", false, false, "Verified email address for enterprise workspace domain restrictions");

    companion object {
        private val byValue = entries.associateBy { it.value }

        fun fromValue(raw: String): ConnectScope? = byValue[raw.trim()]

        fun allSupportedValues(): List<String> = entries.filter { !it.isWrite && it != OPENID && it != EMAIL }.map { it.value }

        fun defaultScopes(): List<String> = entries.filter { it.defaultGranted }.map { it.value }

        fun parseBrowserRequest(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return listOf(DISCOVERY_READ.value, TRAVEL_READ.value)
            val requested = raw.trim().split(Regex("\\s+")).distinct()
            parseReadOnlyRequest(requested.filterNot { it == VISIT_REQUEST.value }.joinToString(" "))
            if (VISIT_REQUEST.value in requested && TRAVEL_READ.value !in requested) {
                throw ConnectOAuthException("invalid_scope", "Visit requests require travel:read")
            }
            return requested
        }

        fun parseReadOnlyRequest(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return defaultScopes()
            val supported = allSupportedValues()
            val requested = raw.trim().split(Regex("\\s+")).distinct()
            if (requested.any { it !in supported }) {
                throw ConnectOAuthException("invalid_scope", "Only supported read-only Connect scopes are available")
            }
            return requested
        }

        /** Parses a whitespace-delimited scope string, dropping unknown scopes and falling back to least-privilege defaults. */
        fun parseOrDefault(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return defaultScopes()
            val parsed = raw.split(Regex("\\s+"))
                .mapNotNull { fromValue(it)?.value }
                .distinct()
            return if (parsed.isEmpty()) defaultScopes() else parsed
        }
    }
}
