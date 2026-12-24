package io.tripventory.compose.common

import platform.UIKit.UIAccessibilityIsReduceMotionEnabled

internal actual fun systemPrefersReducedMotion(): Boolean = UIAccessibilityIsReduceMotionEnabled()
