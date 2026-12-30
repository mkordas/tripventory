@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose.platform

private const val PREFIX = "tv_guest_"

private fun lsAvailable(): Boolean = js(
    """(() => {
        try {
            const p = '__tv_guest_probe__';
            window.localStorage.setItem(p, '1');
            window.localStorage.removeItem(p);
            return true;
        } catch (_) {
            return false;
        }
    })()"""
)

private fun lsGet(key: String): String? = js(
    """(() => { try { return window.localStorage.getItem(key); } catch (_) { return null; } })()"""
)

private fun lsSet(key: String, value: String): Unit = js(
    """(() => { try { window.localStorage.setItem(key, value); } catch (_) {} })()"""
)

private fun lsRemove(key: String): Unit = js(
    """(() => { try { window.localStorage.removeItem(key); } catch (_) {} })()"""
)

actual object FlightGuestTokenStore {
    actual fun isStorageAvailable(): Boolean = lsAvailable()
    actual fun get(shareToken: String): String? = lsGet(PREFIX + shareToken)?.takeIf { it.isNotBlank() }
    actual fun put(shareToken: String, guestToken: String) {
        if (guestToken.isNotBlank()) lsSet(PREFIX + shareToken, guestToken)
    }
    actual fun remove(shareToken: String) {
        lsRemove(PREFIX + shareToken)
    }
}
