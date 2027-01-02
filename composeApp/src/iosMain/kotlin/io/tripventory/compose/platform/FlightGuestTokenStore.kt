package io.tripventory.compose.platform

import platform.Foundation.NSUserDefaults

private const val KEY_PREFIX = "tv_guest_"

actual object FlightGuestTokenStore {
    actual fun isStorageAvailable(): Boolean = true

    actual fun get(shareToken: String): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(KEY_PREFIX + shareToken)?.takeIf { it.isNotBlank() }

    actual fun put(shareToken: String, guestToken: String) {
        if (guestToken.isBlank()) return
        NSUserDefaults.standardUserDefaults.setObject(guestToken, forKey = KEY_PREFIX + shareToken)
    }

    actual fun remove(shareToken: String) {
        NSUserDefaults.standardUserDefaults.removeObjectForKey(KEY_PREFIX + shareToken)
    }
}
