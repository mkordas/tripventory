package io.tripventory.compose.common

/** Android already reports it as an animation scale of zero. */
internal actual fun systemPrefersReducedMotion(): Boolean = false
