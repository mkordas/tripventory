package io.tripventory.compose.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/**
 * Optional override for app foreground state (used by deterministic lifecycle tests).
 * When null, [rememberMotionAppInForeground] observes the host platform lifecycle.
 */
val LocalMotionAppInForeground = compositionLocalOf<Boolean?> { null }

/** True while the host app/window is in the foreground and eligible to advance live vector playback. */
@Composable
internal fun rememberMotionAppInForeground(): Boolean =
    LocalMotionAppInForeground.current ?: rememberPlatformAppInForeground()

@Composable
internal expect fun rememberPlatformAppInForeground(): Boolean
