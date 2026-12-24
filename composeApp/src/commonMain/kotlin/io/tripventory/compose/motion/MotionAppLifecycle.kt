package io.tripventory.compose.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

data class MotionForegroundSnapshot(val inForeground: Boolean, val pauseGeneration: Long = 0)

/** A sticky pause generation survives a background/foreground pair between composed frames.
 * Native/platform observers update this on their UI thread, not in a recomposition effect.
 */
@Stable
class MotionForegroundState(initiallyForeground: Boolean) {
    var current by mutableStateOf(MotionForegroundSnapshot(initiallyForeground))
        private set

    fun update(inForeground: Boolean) {
        val previous = current
        if (previous.inForeground == inForeground) return
        current = MotionForegroundSnapshot(inForeground, previous.pauseGeneration + if (inForeground) 0 else 1)
    }

    fun canAdvance(generation: Long): Boolean =
        current.inForeground && current.pauseGeneration == generation
}

/** Legacy Boolean override for deterministic foreground tests. */
val LocalMotionAppInForeground = compositionLocalOf<Boolean?> { null }

/** An event-bearing override tests transitions even when composition never sees the intermediate state. */
val LocalMotionForegroundState = compositionLocalOf<MotionForegroundState?> { null }

@Composable
internal fun rememberMotionAppLifecycle(): MotionForegroundState {
    LocalMotionForegroundState.current?.let { return it }
    val override = LocalMotionAppInForeground.current
    if (override != null) {
        val state = remember { MotionForegroundState(override) }
        SideEffect { state.update(override) }
        return state
    }
    return rememberPlatformAppLifecycle()
}

@Composable
internal expect fun rememberPlatformAppLifecycle(): MotionForegroundState
