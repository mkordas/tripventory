@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose.explore.map

/** Only some browsers tell the kind of connection; the others count as unmetered. */
@JsFun("() => { const c = navigator.connection; return navigator.onLine && !(c && (c.saveData || c.type === 'cellular')); }")
private external fun browserUnmetered(): Boolean

internal actual fun onUnmeteredNetwork(): Boolean = browserUnmetered()
internal actual val offlineTripsByDefault: Boolean = false
