package io.tripventory.compose.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@Composable
internal actual fun rememberPlatformAppLifecycle(): MotionForegroundState = remember { MotionForegroundState(true) }
