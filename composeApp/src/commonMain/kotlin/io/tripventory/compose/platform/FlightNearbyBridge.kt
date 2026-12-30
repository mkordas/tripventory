package io.tripventory.compose.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared interoperable BLE service UUID for foreground Nearby discovery.
 * Broadcasts ONLY an opaque rotating 16-byte token (zero name, route, account ID, or flight info).
 */
object FlightNearbyProtocol {
    const val SERVICE_UUID = "7F3C9A10-4D2B-4E8A-9C15-6B8E2F4A1D09"
    const val TOKEN_CHARACTERISTIC_UUID = "7F3C9A11-4D2B-4E8A-9C15-6B8E2F4A1D09"
    const val MAX_WINDOW_SECONDS = 60
}

enum class NearbyRadioStatus {
    IDLE,
    ACTIVE,
    UNSUPPORTED,
    BLUETOOTH_OFF,
    PERMISSION_DENIED,
    FAILED,
}

data class DiscoveredNearbyHost(
    val tokenHex: String,
    val discoveredAtEpochMillis: Long,
)

expect fun flightNearbySupported(): Boolean
expect fun startFlightNearbyAdvertising(tokenHex: String, onStatus: (NearbyRadioStatus) -> Unit)
expect fun stopFlightNearbyAdvertising()
expect fun startFlightNearbyScanning(
    onHostFound: (DiscoveredNearbyHost) -> Unit,
    onStatus: (NearbyRadioStatus) -> Unit,
)
expect fun stopFlightNearbyScanning()

/** Shared incoming `/f/{token}` Universal Link / Android App Link queue. */
object FlightDeepLinkBridge {
    private val _pendingToken = MutableStateFlow<String?>(null)
    val pendingToken: StateFlow<String?> = _pendingToken.asStateFlow()

    private val safeToken = Regex("^[A-Za-z0-9_-]{16,160}$")

    fun handleIncomingUrl(url: String?) {
        if (url.isNullOrBlank()) return
        val afterF = url.substringAfter("/f/", "").substringBefore('?').substringBefore('#').trim('/')
        if (afterF.startsWith("tvf_") && safeToken.matches(afterF)) {
            _pendingToken.value = afterF
        }
    }

    fun consumePendingToken(): String? {
        val current = _pendingToken.value
        _pendingToken.value = null
        return current
    }
}
