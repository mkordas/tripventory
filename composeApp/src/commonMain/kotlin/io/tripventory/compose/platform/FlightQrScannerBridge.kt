package io.tripventory.compose.platform

/** Result of an explicit in-app QR scan request. */
sealed interface QrScanOutcome {
    data class Scanned(val value: String) : QrScanOutcome
    data object Cancelled : QrScanOutcome
    data object PermissionDenied : QrScanOutcome
    data object Unavailable : QrScanOutcome
}

/**
 * Dedicated bridge for optional camera QR scanning (requests camera permission only on tap)
 * and temporary screen brightness boost while showing a QR code (restored on exit/backgrounding).
 */
expect fun flightQrCameraSupported(): Boolean
expect fun launchFlightQrScanner(onResult: (QrScanOutcome) -> Unit)
expect fun setFlightQrBrightnessBoost(enabled: Boolean)
