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

expect fun createPlatformStoryAudioSession(): StoryAudioSession
