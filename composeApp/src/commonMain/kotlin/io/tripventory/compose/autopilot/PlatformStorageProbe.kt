package io.tripventory.compose.autopilot

/** Real platform free-disk probe replacing hardcoded 200 MB assumptions (R07 / AP15). Returns null when unknown. */
expect object PlatformStorageProbe {
    fun availableBytes(): Long?
}
