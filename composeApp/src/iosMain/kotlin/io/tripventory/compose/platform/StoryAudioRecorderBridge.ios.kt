package io.tripventory.compose.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import platform.AVFAudio.AVAudioQualityMedium
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.AVEncoderAudioQualityKey
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.setActive
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSTimer
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.base64EncodedStringWithOptions
import platform.Foundation.dataWithContentsOfURL
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.math.pow

actual fun platformStoryAudioSupported(): Boolean = true

actual fun createPlatformStoryAudioSession(): StoryAudioSession = IosStoryAudioSession()

/**
 * iOS long-session chunked AAC recorder (≥ 30 min, §7).
 * Uses `AVAudioRecorder.meteringEnabled = true` for real microphone amplitude (`averagePowerForChannel`).
 * Temporary segment files are removed immediately after reading or on discard/account switch.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class IosStoryAudioSession : StoryAudioSession {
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

    private var recorder: AVAudioRecorder? = null
    private var file: NSURL? = null
    private var meterTimer: NSTimer? = null
    private var clockTimer: NSTimer? = null
    private var chunkIndex = 0
    private var chunkStartedElapsed = 0
    private var chunkCallback: ((StoryAudioChunk) -> Unit)? = null

    private var interruptionObserver: Any? = null

    override fun start(onChunk: (StoryAudioChunk) -> Unit, onStarted: (Boolean) -> Unit, initialChunkIndex: Int) {
        chunkCallback = onChunk
        chunkIndex = initialChunkIndex.coerceAtLeast(0)
        _elapsed.value = 0
        chunkStartedElapsed = 0
        _error.value = null
        _notice.value = null
        val session = AVAudioSession.sharedInstance()
        session.requestRecordPermission { granted ->
            dispatch_async(dispatch_get_main_queue()) {
                if (!granted) {
                    _error.value = StoryRecorderError.PERMISSION_DENIED
                    onStarted(false)
                    return@dispatch_async
                }
                installInterruptionObserver()
                val ok = startSegment(session)
                if (ok) {
                    _state.value = StoryRecordingState.RECORDING
                    startTimers()
                } else {
                    removeInterruptionObserver()
                    _error.value = StoryRecorderError.UNAVAILABLE
                }
                onStarted(ok)
            }
        }
    }

    override fun pause() {
        if (_state.value != StoryRecordingState.RECORDING) return
        stopTimers()
        recorder?.pause()
        _amplitude.value = 0f
        _state.value = StoryRecordingState.PAUSED
    }

    override fun resume() {
        if (_state.value != StoryRecordingState.PAUSED) return
        val ok = recorder?.record() ?: startSegment(AVAudioSession.sharedInstance())
        if (ok) {
            _state.value = StoryRecordingState.RECORDING
            startTimers()
        } else {
            _error.value = StoryRecorderError.INTERRUPTED
        }
    }

    override fun finish(onComplete: () -> Unit) {
        stopTimers()
        removeInterruptionObserver()
        _amplitude.value = 0f
        rotateChunk(restart = false)
        deactivate()
        _state.value = StoryRecordingState.STOPPED
        onComplete()
    }

    override fun discard() {
        stopTimers()
        removeInterruptionObserver()
        recorder?.stop()
        recorder = null
        file?.path?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
        file = null
        chunkCallback = null
        deactivate()
        _amplitude.value = 0f
        _elapsed.value = 0
        _state.value = StoryRecordingState.IDLE
        _error.value = null
    }

    override fun clearForAccountSwitch() = discard()

    private fun installInterruptionObserver() {
        removeInterruptionObserver()
        interruptionObserver = platform.Foundation.NSNotificationCenter.defaultCenter.addObserverForName(
            name = platform.AVFAudio.AVAudioSessionInterruptionNotification,
            `object` = AVAudioSession.sharedInstance(),
            queue = platform.Foundation.NSOperationQueue.mainQueue
        ) { notification ->
            val typeNumber = notification?.userInfo?.get(platform.AVFAudio.AVAudioSessionInterruptionTypeKey) as? NSNumber
            if (typeNumber?.unsignedLongLongValue == platform.AVFAudio.AVAudioSessionInterruptionTypeBegan) {
                if (_state.value == StoryRecordingState.RECORDING) {
                    pause()
                    _error.value = StoryRecorderError.INTERRUPTED
                    _notice.value = "Recording paused due to an audio interruption; your draft is safe."
                }
            }
        }
    }

    private fun removeInterruptionObserver() {
        interruptionObserver?.let {
            platform.Foundation.NSNotificationCenter.defaultCenter.removeObserver(it)
            interruptionObserver = null
        }
    }

    private fun startSegment(session: AVAudioSession): Boolean = memScoped {
        val err = alloc<ObjCObjectVar<NSError?>>()
        if (!session.setCategory(AVAudioSessionCategoryPlayAndRecord, error = err.ptr)) return@memScoped false
        if (!session.setActive(true, error = err.ptr)) return@memScoped false
        val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + "tripventory-story-" + NSUUID().UUIDString + ".m4a")
        val settings: Map<Any?, *> = mapOf(
            AVFormatIDKey to NSNumber(unsignedInt = kAudioFormatMPEG4AAC),
            AVSampleRateKey to NSNumber(double = 16_000.0),
            AVNumberOfChannelsKey to NSNumber(int = 1),
            AVEncoderAudioQualityKey to NSNumber(long = AVAudioQualityMedium)
        )
        val created = AVAudioRecorder(uRL = url, settings = settings, error = err.ptr) ?: return@memScoped false
        created.meteringEnabled = true
        if (!created.prepareToRecord() || !created.record()) {
            created.stop()
            return@memScoped false
        }
        recorder = created
        file = url
        chunkStartedElapsed = _elapsed.value
        true
    }

    private fun rotateChunk(restart: Boolean) {
        val active = recorder
        val url = file
        val duration = (_elapsed.value - chunkStartedElapsed).coerceAtLeast(1)
        val idx = chunkIndex++
        recorder = null
        file = null
        active?.stop()
        if (restart) {
            if (!startSegment(AVAudioSession.sharedInstance())) {
                _error.value = StoryRecorderError.INTERRUPTED
                _state.value = StoryRecordingState.PAUSED
            }
        }
        if (url != null) {
            val data = NSData.dataWithContentsOfURL(url)
            url.path?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
            val cb = chunkCallback
            if (data != null && data.length.toLong() > 0L && cb != null) {
                cb(StoryAudioChunk(idx, "audio/mp4", data.base64EncodedStringWithOptions(0u), duration))
            }
        }
    }

    private fun startTimers() {
        stopTimers()
        meterTimer = NSTimer.scheduledTimerWithTimeInterval(0.1, true) { _ ->
            val rec = recorder ?: return@scheduledTimerWithTimeInterval
            rec.updateMeters()
            val db = rec.averagePowerForChannel(0u).toDouble()
            // Convert real decibel power [-60, 0] dB to linear 0f..1f amplitude.
            val linear = if (db <= -60.0) 0.0 else 10.0.pow(db / 20.0)
            _amplitude.value = linear.toFloat().coerceIn(0f, 1f)
        }
        clockTimer = NSTimer.scheduledTimerWithTimeInterval(1.0, true) { _ ->
            val next = _elapsed.value + 1
            _elapsed.value = next
            if (next - chunkStartedElapsed >= 30) {
                rotateChunk(restart = true)
            }
            if (next >= 30 * 60) {
                finish {}
            }
        }
    }

    private fun stopTimers() {
        meterTimer?.invalidate()
        meterTimer = null
        clockTimer?.invalidate()
        clockTimer = null
    }

    private fun deactivate() = memScoped {
        AVAudioSession.sharedInstance().setActive(
            false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
            error = alloc<ObjCObjectVar<NSError?>>().ptr
        )
    }
}
