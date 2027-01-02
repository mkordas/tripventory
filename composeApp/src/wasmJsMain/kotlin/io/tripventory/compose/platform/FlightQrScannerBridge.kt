package io.tripventory.compose.platform

actual fun flightQrCameraSupported(): Boolean = false
actual fun launchFlightQrScanner(onResult: (QrScanOutcome) -> Unit) = onResult(QrScanOutcome.Unavailable)
actual fun setFlightQrBrightnessBoost(enabled: Boolean) = Unit
