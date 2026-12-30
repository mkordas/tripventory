package io.tripventory.compose.platform

import android.content.Context

private const val PREFS_NAME = "tripventory_fly_guest_tokens"
private const val KEY_PREFIX = "tv_guest_"

actual object FlightGuestTokenStore {
    private fun prefs() = AndroidFlightShareHost.currentActivity()
        ?.applicationContext
        ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    actual fun isStorageAvailable(): Boolean = prefs() != null

    actual fun get(shareToken: String): String? =
        runCatching { prefs()?.getString(KEY_PREFIX + shareToken, null) }.getOrNull()?.takeIf { it.isNotBlank() }

    actual fun put(shareToken: String, guestToken: String) {
        if (guestToken.isBlank()) return
        runCatching { prefs()?.edit()?.putString(KEY_PREFIX + shareToken, guestToken)?.apply() }
    }

    actual fun remove(shareToken: String) {
        runCatching { prefs()?.edit()?.remove(KEY_PREFIX + shareToken)?.apply() }
    }
}
