package io.tripventory.compose.explore.map

internal actual fun onUnmeteredNetwork(): Boolean = false
internal actual fun offlineMapInForeground(): Boolean = false // Desktop automatic downloads are not supported.
internal actual val offlineTripsByDefault: Boolean = false

internal actual fun offlineMapRelayOriginAllowed(): Boolean = true
