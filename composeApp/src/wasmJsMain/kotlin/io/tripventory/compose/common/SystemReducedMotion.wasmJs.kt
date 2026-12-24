package io.tripventory.compose.common

internal actual fun systemPrefersReducedMotion(): Boolean = matchesReducedMotion()

private fun matchesReducedMotion(): Boolean = js("window.matchMedia('(prefers-reduced-motion: reduce)').matches")
