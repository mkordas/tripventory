package io.tripventory.compose.platform

import kotlinx.coroutines.flow.StateFlow

/** Errors surfaced cleanly to the recording screen without losing any recorded transcript. */
enum class StoryRecorderError {
    PERMISSION_DENIED,
    UNSUPPORTED_CODEC,
    INTERRUPTED,
    BACKGROUND_LIMIT,
    STORAGE_LIMIT,
    UNAVAILABLE
}

/** Typed localizable notices surfaced by platform audio sessions without hardcoded prose. */
enum class StoryRecorderNotice {
    PAUSED_BACKGROUND,
    LIMIT_REACHED
}

enum class StoryRecordingState {
    IDLE,
    RECORDING,
    PAUSED,
    STOPPED
}

data class StoryAudioChunk(
    val chunkIndex: Int,
    val mimeType: String,
    val base64Data: String,
    val durationSeconds: Int,
    val overlapMs: Int = 0
)

/**
 * Cross-platform long-session audio recorder bridge (≥ 30 min logical session, §7).
 *
 * - Drives waveform bars from **real microphone amplitude** (`amplitude` 0f..1f), never fake animations.
 * - Emits bounded compressed chunks (`onChunk`) so memory stays small over 30+ minutes.
 * - Supports pause, resume, append, finish, discard, and cleanup on logout / account switch.
 */
interface StoryAudioSession {
    val state: StateFlow<StoryRecordingState>
    val elapsedSeconds: StateFlow<Int>
    /** Real-time normalized microphone amplitude in 0f..1f. */
    val amplitude: StateFlow<Float>
    val error: StateFlow<StoryRecorderError?>
    /** Deprecated raw notice string kept for source compatibility; bridges emit [noticeCode] instead. */
    val backgroundNotice: StateFlow<String?>
    val noticeCode: StateFlow<StoryRecorderNotice?>

    fun start(
        onChunk: (StoryAudioChunk) -> Unit,
        onStarted: (Boolean) -> Unit,
        initialChunkIndex: Int = 0
    )
    fun pause()
    fun resume()
    fun finish(onComplete: () -> Unit)
    fun discard()
    fun clearForAccountSwitch()
}

/**
 * Non-prompting voice recording capability state so entry UI never requests microphone
 * permission on initial render and cleanly distinguishes unsupported browsers/hardware
 * from permission or transient availability states.
 */
enum class StoryVoiceCapability {
    PERMISSION_NOT_REQUESTED,
    PERMISSION_GRANTED,
    PERMISSION_DENIED,
    PERMANENTLY_UNAVAILABLE,
    UNSUPPORTED,
    TEMPORARILY_UNAVAILABLE;

    val offersVoiceEntry: Boolean
        get() = this != UNSUPPORTED && this != PERMANENTLY_UNAVAILABLE
}

expect fun platformStoryVoiceCapability(): StoryVoiceCapability

expect fun platformStoryAudioSupported(): Boolean

/** Live permission admission, evaluated on the owning UI thread at each acquisition/start. */
internal class StoryAudioAdmission(private val loginCurrent: () -> Boolean) {
    fun current(): Boolean = loginCurrent()
    fun completePermission(tokenCurrent: Boolean, onRetired: () -> Unit): Boolean {
        if (!tokenCurrent) return false
        if (current()) return true
        onRetired()
        return false
    }
}

/** UI-thread permission slot: cancel leaves a tombstone until its own result.
 * An installed registry generation is retired only when replaced or destroyed. */
internal class StoryPermissionSlot {
    private class Pending(val generation: Any, val owner: Any, var callback: ((Boolean) -> Unit)?)
    private var pending: Pending? = null

    fun begin(generation: Any, owner: Any, callback: (Boolean) -> Unit): Boolean {
        if (pending != null) return false
        pending = Pending(generation, owner, callback)
        return true
    }

    fun cancel(owner: Any) {
        pending?.takeIf { it.owner === owner }?.callback = null
    }

    fun complete(generation: Any, granted: Boolean) {
        val current = pending?.takeIf { it.generation === generation } ?: return
        pending = null
        current.callback?.invoke(granted)
    }

    fun retire(generation: Any) = complete(generation, false)
}

expect fun createPlatformStoryAudioSession(loginCurrent: () -> Boolean = { true }): StoryAudioSession
