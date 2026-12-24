package io.tripventory.compose

import android.animation.ValueAnimator
import android.os.Build

internal actual fun platformPrefersReducedMotion(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()
