package io.tripventory.compose

/**
 * Whether the system asks for reduced motion right now. Compose supplies `MotionDurationScale` on Android only,
 * so this covers the browser and iOS. Read it when a motion is about to start; it is not observable.
 */
internal expect fun platformPrefersReducedMotion(): Boolean
