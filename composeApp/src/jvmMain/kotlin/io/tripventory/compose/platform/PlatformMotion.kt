package io.tripventory.compose

/** The JVM target only runs tests and tools, which have no such system setting. */
internal actual fun platformPrefersReducedMotion(): Boolean = false
