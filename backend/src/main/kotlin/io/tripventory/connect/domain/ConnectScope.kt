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
    TRIPS_WRITE("trips:write", "trips", true, false, "Create and update planned trip drafts and record confirmed visits"),
    FLIGHTS_WRITE("flights:write", "flights", true, false, "Preview and confirm flight imports"),
    OPENID("openid", "identity", false, false, "Standard OpenID Connect identifier"),
    EMAIL("email", "identity", false, false, "Verified email address for enterprise workspace domain restrictions");

    companion object {
        private val byValue = entries.associateBy { it.value }

        fun fromValue(raw: String): ConnectScope? = byValue[raw.trim()]

        fun allSupportedValues(): List<String> = entries.map { it.value }

        fun defaultScopes(): List<String> = entries.filter { it.defaultGranted }.map { it.value }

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
