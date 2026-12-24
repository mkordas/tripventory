package io.tripventory.compose

import platform.UIKit.UIAccessibilityIsReduceMotionEnabled

internal actual fun platformPrefersReducedMotion(): Boolean = UIAccessibilityIsReduceMotionEnabled()
