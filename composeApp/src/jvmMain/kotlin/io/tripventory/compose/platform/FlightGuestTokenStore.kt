package io.tripventory.compose.platform

actual object FlightGuestTokenStore {
    private val memory = linkedMapOf<String, String>()
    actual fun isStorageAvailable(): Boolean = true
    actual fun get(shareToken: String): String? = memory[shareToken]
    actual fun put(shareToken: String, guestToken: String) {
        if (guestToken.isNotBlank()) memory[shareToken] = guestToken
    }
    actual fun remove(shareToken: String) {
        memory.remove(shareToken)
    }
}
