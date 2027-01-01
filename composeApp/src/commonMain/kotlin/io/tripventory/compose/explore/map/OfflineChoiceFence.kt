package io.tripventory.compose.explore.map

/** Independent synchronous intent fence. A marker is opaque, not an account or destination. */
internal interface OfflineChoiceFence {
    fun read(): String?
    fun write(token: String): Boolean
}

/** The platform marker survives process termination independently of the async map blob store. */
internal expect val platformOfflineChoiceFence: OfflineChoiceFence
