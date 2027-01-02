@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose.explore.map

/** Only explicitly reported Wi-Fi/Ethernet with no data-saver is eligible. Unknown never auto-downloads. */
@JsFun("() => { const c = navigator.connection; return navigator.onLine && !!c && c.saveData === false && (c.type === 'wifi' || c.type === 'ethernet'); }")
private external fun browserUnmetered(): Boolean

internal actual fun onUnmeteredNetwork(): Boolean = browserUnmetered()
@JsFun("() => typeof document !== 'undefined' && document.visibilityState === 'visible'")
private external fun visibleDocument(): Boolean

internal actual fun offlineMapInForeground(): Boolean = visibleDocument()

internal actual val offlineTripsByDefault: Boolean = false

// Ignore preview API overrides, query strings and local synthetic configuration.
// The existing LocalSyntheticRegionSource is a separate explicit test route.
@JsFun("() => typeof location !== 'undefined' && location.origin === 'https://tripventory.app'")
private external fun relayAtProductionOrigin(): Boolean

internal actual fun offlineMapRelayOriginAllowed(): Boolean = relayAtProductionOrigin()
