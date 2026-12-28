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
import platform.AVFAudio.AVAudioSessionRecordPermissionDenied
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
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
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue
import kotlin.math.pow

actual fun platformStoryVoiceCapability(): StoryVoiceCapability = when (AVAudioSession.sharedInstance().recordPermission()) {
    AVAudioSessionRecordPermissionGranted -> StoryVoiceCapability.PERMISSION_GRANTED
    AVAudioSessionRecordPermissionDenied -> StoryVoiceCapability.PERMISSION_DENIED
    else -> StoryVoiceCapability.PERMISSION_NOT_REQUESTED
}

actual fun platformStoryAudioSupported(): Boolean = platformStoryVoiceCapability().offersVoiceEntry

actual fun createPlatformStoryAudioSession(loginCurrent: () -> Boolean): StoryAudioSession = IosStoryAudioSession(StoryAudioAdmission(loginCurrent))

/**
 * iOS long-session chunked AAC recorder (≥ 30 min, §7).
 * Uses `AVAudioRecorder.meteringEnabled = true` for real microphone amplitude (`averagePowerForChannel`).
 * Temporary segment files are removed immediately after reading or on discard/account switch.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class IosStoryAudioSession(private val admission: StoryAudioAdmission) : StoryAudioSession {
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

    private var recorder: AVAudioRecorder? = null
    private var file: NSURL? = null
    private var meterTimer: NSTimer? = null
    private var clockTimer: NSTimer? = null
    private var chunkIndex = 0
    private var chunkStartedElapsed = 0
    private var chunkCallback: ((StoryAudioChunk) -> Unit)? = null
    private var sessionToken = 0
    private var pendingIoCount = 0
    private var finishWaiter: (() -> Unit)? = null

    private var interruptionObserver: Any? = null

    override fun start(onChunk: (StoryAudioChunk) -> Unit, onStarted: (Boolean) -> Unit, initialChunkIndex: Int) {
        if (!admission.current()) { onStarted(false); return }
        val token = ++sessionToken
        stopTimers()
        removeInterruptionObserver()
        recorder?.stop()
        recorder = null
        file?.path?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
        file = null
        pendingIoCount = 0
        finishWaiter = null
        chunkCallback = onChunk
        chunkIndex = initialChunkIndex.coerceAtLeast(0)
        _elapsed.value = 0
        chunkStartedElapsed = 0
        _error.value = null
        _notice.value = null
        _noticeCode.value = null
        val session = AVAudioSession.sharedInstance()
        session.requestRecordPermission { granted ->
            dispatch_async(dispatch_get_main_queue()) {
                if (!admission.completePermission(token == sessionToken) { discard(); onStarted(false) }) return@dispatch_async
                if (!granted) {
                    _error.value = StoryRecorderError.PERMISSION_DENIED
                    onStarted(false)
                    return@dispatch_async
                }
                installInterruptionObserver(token)
                val ok = startSegment(session)
                if (!admission.current()) { discard(); onStarted(false); return@dispatch_async }
                if (ok) {
                    _state.value = StoryRecordingState.RECORDING
                    startTimers(token)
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
        if (!admission.current()) { discard(); return }
        if (_state.value != StoryRecordingState.PAUSED) return
        val session = AVAudioSession.sharedInstance()
        val activeOk = memScoped {
            session.setActive(true, error = alloc<ObjCObjectVar<NSError?>>().ptr)
        }
        if (activeOk) activeOwner = this@IosStoryAudioSession
        val ok = activeOk && admission.current() && (recorder?.record() ?: startSegment(session))
        if (!admission.current()) { discard(); return }
        if (ok) {
            _state.value = StoryRecordingState.RECORDING
            startTimers(sessionToken)
        } else {
            _error.value = StoryRecorderError.INTERRUPTED
        }
    }

    override fun finish(onComplete: () -> Unit) {
        val token = sessionToken
        stopTimers()
        removeInterruptionObserver()
        _amplitude.value = 0f
        rotateChunk(restart = false) {
            if (token == sessionToken) {
                deactivate()
                _state.value = StoryRecordingState.STOPPED
            }
            onComplete()
        }
    }

    override fun discard() {
        sessionToken++
        stopTimers()
        removeInterruptionObserver()
        recorder?.stop()
        recorder = null
        file?.path?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
        file = null
        chunkCallback = null
        pendingIoCount = 0
        finishWaiter = null
        deactivate()
        _amplitude.value = 0f
        _elapsed.value = 0
        _state.value = StoryRecordingState.IDLE
        _error.value = null
        _notice.value = null
        _noticeCode.value = null
    }

    override fun clearForAccountSwitch() = discard()

    private fun installInterruptionObserver(token: Int) {
        removeInterruptionObserver()
        interruptionObserver = platform.Foundation.NSNotificationCenter.defaultCenter.addObserverForName(
            name = platform.AVFAudio.AVAudioSessionInterruptionNotification,
            `object` = AVAudioSession.sharedInstance(),
            queue = platform.Foundation.NSOperationQueue.mainQueue
        ) { notification ->
            if (token != sessionToken) return@addObserverForName
            val typeNumber = notification?.userInfo?.get(platform.AVFAudio.AVAudioSessionInterruptionTypeKey) as? NSNumber
            if (typeNumber?.unsignedLongLongValue == platform.AVFAudio.AVAudioSessionInterruptionTypeBegan) {
                if (_state.value == StoryRecordingState.RECORDING) {
                    pause()
                    _error.value = StoryRecorderError.INTERRUPTED
                    _noticeCode.value = StoryRecorderNotice.PAUSED_BACKGROUND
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
        if (!admission.current()) return@memScoped false
        val err = alloc<ObjCObjectVar<NSError?>>()
        if (!session.setCategory(AVAudioSessionCategoryPlayAndRecord, error = err.ptr)) return@memScoped false
        if (!admission.current() || !session.setActive(true, error = err.ptr)) return@memScoped false
        activeOwner = this@IosStoryAudioSession
        val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + "tripventory-story-" + NSUUID().UUIDString + ".m4a")
        val settings: Map<Any?, *> = mapOf(
            AVFormatIDKey to NSNumber(unsignedInt = kAudioFormatMPEG4AAC),
            AVSampleRateKey to NSNumber(double = 16_000.0),
            AVNumberOfChannelsKey to NSNumber(int = 1),
            AVEncoderAudioQualityKey to NSNumber(long = AVAudioQualityMedium)
        )
        val created = AVAudioRecorder(uRL = url, settings = settings, error = err.ptr) ?: return@memScoped false
        created.meteringEnabled = true
        if (!admission.current() || !created.prepareToRecord() || !admission.current() || !created.record()) {
            created.stop()
            url.path?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
            return@memScoped false
        }
        recorder = created
        file = url
        chunkStartedElapsed = _elapsed.value
        true
    }

    private fun rotateChunk(restart: Boolean, onDone: (() -> Unit)? = null) {
        if (!admission.current()) { discard(); onDone?.invoke(); return }
        val token = sessionToken
        val active = recorder
        val url = file
        val duration = (_elapsed.value - chunkStartedElapsed).coerceAtLeast(1)
        val idx = chunkIndex++
        recorder = null
        file = null
        active?.stop()
        if (restart) {
            if (!startSegment(AVAudioSession.sharedInstance())) {
                stopTimers()
                _amplitude.value = 0f
                _error.value = StoryRecorderError.INTERRUPTED
                _state.value = StoryRecordingState.PAUSED
            }
        }
        val cb = chunkCallback
        if (url != null && cb != null) {
            pendingIoCount += 1
            dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
                val data = NSData.dataWithContentsOfURL(url)
                url.path?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
                val base64 = if (data != null && data.length.toLong() > 0L) {
                    data.base64EncodedStringWithOptions(0u)
                } else null
                dispatch_async(dispatch_get_main_queue()) {
                    if (token == sessionToken) {
                        if (admission.current() && base64 != null) {
                            cb(StoryAudioChunk(idx, "audio/mp4", base64, duration))
                        }
                        pendingIoCount = (pendingIoCount - 1).coerceAtLeast(0)
                        if (pendingIoCount == 0) {
                            val waiter = finishWaiter
                            finishWaiter = null
                            waiter?.invoke()
                        }
                    }
                }
            }
        } else {
            url?.path?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
        }
        if (onDone != null) {
            if (pendingIoCount == 0) {
                onDone()
            } else {
                val previous = finishWaiter
                finishWaiter = {
                    previous?.invoke()
                    onDone()
                }
            }
        }
    }

    private fun startTimers(token: Int) {
        stopTimers()
        meterTimer = NSTimer.scheduledTimerWithTimeInterval(0.1, true) { _ ->
            if (token != sessionToken) { stopTimers(); return@scheduledTimerWithTimeInterval }
            if (!admission.current()) { discard(); return@scheduledTimerWithTimeInterval }
            val rec = recorder ?: return@scheduledTimerWithTimeInterval
            rec.updateMeters()
            val db = rec.averagePowerForChannel(0u).toDouble()
            // Convert real decibel power [-60, 0] dB to linear 0f..1f amplitude.
            val linear = if (db <= -60.0) 0.0 else 10.0.pow(db / 20.0)
            _amplitude.value = linear.toFloat().coerceIn(0f, 1f)
        }
        clockTimer = NSTimer.scheduledTimerWithTimeInterval(1.0, true) { _ ->
            if (token != sessionToken) { stopTimers(); return@scheduledTimerWithTimeInterval }
            if (!admission.current()) { discard(); return@scheduledTimerWithTimeInterval }
            val next = _elapsed.value + 1
            _elapsed.value = next
            if (next >= 30 * 60) {
                _noticeCode.value = StoryRecorderNotice.LIMIT_REACHED
                finish {
                    if (token == sessionToken) {
                        _state.value = StoryRecordingState.STOPPED
                    }
                }
                return@scheduledTimerWithTimeInterval
            }
            if (next - chunkStartedElapsed >= 30) {
                rotateChunk(restart = true)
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
        if (activeOwner !== this@IosStoryAudioSession) return@memScoped
        activeOwner = null
        AVAudioSession.sharedInstance().setActive(
            false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
            error = alloc<ObjCObjectVar<NSError?>>().ptr
        )
    }

    companion object {
        private var activeOwner: IosStoryAudioSession? = null
    }
}
