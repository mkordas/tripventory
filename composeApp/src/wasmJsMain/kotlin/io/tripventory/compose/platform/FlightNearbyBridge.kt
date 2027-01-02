package io.tripventory.compose.platform

actual fun flightNearbySupported(): Boolean = false

actual fun startFlightNearbyAdvertising(
    tokenHex: String,
    symbolKey: String,
    matchNumber: String,
    onStatus: (NearbyRadioStatus) -> Unit,
) = onStatus(NearbyRadioStatus.UNSUPPORTED)

actual fun stopFlightNearbyAdvertising() = Unit

actual fun startFlightNearbyScanning(
    onHostFound: (DiscoveredNearbyHost) -> Unit,
    onStatus: (NearbyRadioStatus) -> Unit,
) = onStatus(NearbyRadioStatus.UNSUPPORTED)

actual fun stopFlightNearbyScanning() = Unit
