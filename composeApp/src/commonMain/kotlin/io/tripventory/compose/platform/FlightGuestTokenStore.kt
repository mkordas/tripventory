package io.tripventory.compose.platform

/**
 * Per-share-token local persistence for opaque unverified guest credentials (`tvg_...`).
 * Scoped to one specific share token; NEVER logged, NEVER placed in URLs, QR, or telemetry.
 */
expect object FlightGuestTokenStore {
    fun isStorageAvailable(): Boolean
    fun get(shareToken: String): String?
    fun put(shareToken: String, guestToken: String)
    fun remove(shareToken: String)
}
