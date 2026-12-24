package io.tripventory.compose.common

/**
 * The system's own "reduce motion" switch. Compose reports it through its motion scale only on Android, so a camera that
 * moves by itself must also ask here.
 */
internal expect fun systemPrefersReducedMotion(): Boolean
