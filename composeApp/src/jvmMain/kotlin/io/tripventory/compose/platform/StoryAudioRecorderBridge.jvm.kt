package io.tripventory.compose.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

actual fun platformStoryVoiceCapability(): StoryVoiceCapability = StoryVoiceCapability.UNSUPPORTED

actual fun platformStoryAudioSupported(): Boolean = false

actual fun createPlatformStoryAudioSession(loginCurrent: () -> Boolean): StoryAudioSession = JvmNoOpStoryAudioSession()

internal class JvmNoOpStoryAudioSession : StoryAudioSession {
    private val _state = MutableStateFlow(StoryRecordingState.IDLE)
    override val state: StateFlow<StoryRecordingState> = _state
    private val _elapsed = MutableStateFlow(0)
    override val elapsedSeconds: StateFlow<Int> = _elapsed
    private val _amplitude = MutableStateFlow(0f)
    override val amplitude: StateFlow<Float> = _amplitude
    private val _error = MutableStateFlow<StoryRecorderError?>(null)
    override val error: StateFlow<StoryRecorderError?> = _error
    private val _notice = MutableStateFlow<String?>(null)
    override val backgroundNotice: StateFlow<String?> = _notice
    private val _noticeCode = MutableStateFlow<StoryRecorderNotice?>(null)
    override val noticeCode: StateFlow<StoryRecorderNotice?> = _noticeCode

    override fun start(onChunk: (StoryAudioChunk) -> Unit, onStarted: (Boolean) -> Unit, initialChunkIndex: Int) {
        _error.value = StoryRecorderError.UNAVAILABLE
        onStarted(false)
    }

    override fun pause() {}
    override fun resume() {}
    override fun finish(onComplete: () -> Unit) {
        _state.value = StoryRecordingState.STOPPED
        onComplete()
    }

    override fun discard() {
        _state.value = StoryRecordingState.IDLE
        _elapsed.value = 0
        _amplitude.value = 0f
        _error.value = null
        _notice.value = null
        _noticeCode.value = null
    }

    override fun clearForAccountSwitch() = discard()
}
