package io.tripventory.compose.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared interoperable BLE GATT service and characteristic UUIDs for foreground Nearby discovery.
 *
 * Transport contract (identical on Android and iOS, no pairing required):
 * - Legacy advertising packet contains ONLY [SERVICE_UUID] (no device name, TX power, route, or PII).
 * - Connecting central reads [TOKEN_CHARACTERISTIC_UUID] returning the exact 20-byte
 *   `FlightNearbyWireCodec` frame (fits within minimum 23-byte ATT_MTU without negotiation).
 * - Immediately disconnects after validating the 20-byte frame.
 */
object FlightNearbyProtocol {
    const val SERVICE_UUID = "7F3C9A10-4D2B-4E8A-9C15-6B8E2F4A1D09"
    const val TOKEN_CHARACTERISTIC_UUID = "7F3C9A11-4D2B-4E8A-9C15-6B8E2F4A1D09"
    const val MAX_WINDOW_SECONDS = 60
    const val PER_DEVICE_READ_TIMEOUT_MS = 4_000L
    const val MAX_CONCURRENT_GATT_READS = 2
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
    val symbolKey: String,
    val matchNumber: String,
    val discoveredAtEpochMillis: Long,
)

expect fun flightNearbySupported(): Boolean

expect fun startFlightNearbyAdvertising(
    tokenHex: String,
    symbolKey: String,
    matchNumber: String,
    onStatus: (NearbyRadioStatus) -> Unit,
)

expect fun stopFlightNearbyAdvertising()

expect fun startFlightNearbyScanning(
    onHostFound: (DiscoveredNearbyHost) -> Unit,
    onStatus: (NearbyRadioStatus) -> Unit,
)

expect fun stopFlightNearbyScanning()

/** Notifies active Compose sessions when the OS moves the app to background or foreground. */
object FlightNearbyLifecycleBridge {
    private val _backgroundSignal = MutableStateFlow(0L)
    val backgroundSignal: StateFlow<Long> = _backgroundSignal.asStateFlow()

    private val _foregroundSignal = MutableStateFlow(0L)
    val foregroundSignal: StateFlow<Long> = _foregroundSignal.asStateFlow()

    fun onBackgrounded() {
        _backgroundSignal.value = _backgroundSignal.value + 1L
    }

    fun onForegrounded() {
        _foregroundSignal.value = _foregroundSignal.value + 1L
    }
}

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
