package io.tripventory.compose.autopilot

/** Web browsers do not expose synchronous exact quota inside Wasm without async navigator.storage; report honest unknown. */
actual object PlatformStorageProbe {
    actual fun availableBytes(): Long? = null
}
