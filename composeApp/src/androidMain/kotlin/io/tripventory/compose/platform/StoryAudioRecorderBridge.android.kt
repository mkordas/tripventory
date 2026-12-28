package io.tripventory.compose.platform

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * Android host registration for long-session Travel Story audio recording (≥ 30 min, §7).
 * Uses compressed AAC/M4A chunk files rotated every 30 s with real `MediaRecorder.maxAmplitude`.
 * Chunk files live in app-private cache and are deleted immediately after upload, discard, or logout.
 */
object AndroidStoryAudioHost {
    private var activity: ComponentActivity? = null
    private var permissionLauncher: ActivityResultLauncher<String>? = null
    private val permissions = StoryPermissionSlot()
    private var permissionGeneration: Any? = null
    private var activeSession: AndroidStoryAudioSession? = null

    fun install(host: ComponentActivity) {
        // Each registry installation has a distinct result key. A result restored
        // from a destroyed/recreated activity cannot fulfill a fresh gesture.
        val generation = Any()
        val previous = permissionGeneration
        permissionGeneration = generation
        permissionLauncher = null
        activity = host
        previous?.let(permissions::retire)
        host.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                if (permissionGeneration === generation && !host.isChangingConfigurations) {
                    activeSession?.onBackgrounded()
                }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                // Retire even on configuration recreation: the new unique key
                // deliberately does not inherit a microphone permission gesture.
                if (permissionGeneration === generation) {
                    activity = null
                    permissionLauncher = null
                    permissionGeneration = null
                    if (!host.isChangingConfigurations) activeSession?.discard()
                }
                permissions.retire(generation)
            }
        })
        permissionLauncher = host.activityResultRegistry.register(
            "story-audio-permission-${UUID.randomUUID()}", host, ActivityResultContracts.RequestPermission()
        ) { granted ->
            permissions.complete(generation, granted)
        }
    }

    internal fun capability(): StoryVoiceCapability {
        val host = activity ?: return StoryVoiceCapability.TEMPORARILY_UNAVAILABLE
        if (!host.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)) {
            return StoryVoiceCapability.PERMANENTLY_UNAVAILABLE
        }
        if (host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            return StoryVoiceCapability.PERMISSION_GRANTED
        }
        return if (host.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            StoryVoiceCapability.PERMISSION_DENIED
        } else {
            StoryVoiceCapability.PERMISSION_NOT_REQUESTED
        }
    }

    internal fun supported(): Boolean = capability().offersVoiceEntry

    internal fun requestPermission(owner: Any, callback: (Boolean) -> Unit) {
        val host = activity
        val launcher = permissionLauncher
        val generation = permissionGeneration
        if (host == null || launcher == null || generation == null) {
            callback(false)
            return
        }
        if (host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            // A fresh admitted gesture with permission already granted needs no
            // registry result. It cannot consume the old canceled slot; a new
            // permission request below still waits for that slot's own result.
            callback(true)
        } else {
            // Do not silently overwrite an existing in-flight permission request.
            if (!permissions.begin(generation, owner, callback)) {
                callback(false)
                return
            }
            try {
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            } catch (_: IllegalStateException) {
                permissions.complete(generation, false)
            }
        }
    }

    internal fun cancelPendingPermission(owner: Any) {
        permissions.cancel(owner)
    }

    internal fun currentActivity(): ComponentActivity? = activity
    internal fun registerSession(session: AndroidStoryAudioSession) {
        activeSession = session
    }

    internal fun unregisterSession(session: AndroidStoryAudioSession) {
        if (activeSession === session) activeSession = null
    }
}

actual fun platformStoryVoiceCapability(): StoryVoiceCapability = AndroidStoryAudioHost.capability()

actual fun platformStoryAudioSupported(): Boolean = AndroidStoryAudioHost.supported()

actual fun createPlatformStoryAudioSession(loginCurrent: () -> Boolean): StoryAudioSession = AndroidStoryAudioSession(StoryAudioAdmission(loginCurrent))

internal class AndroidStoryAudioSession(private val admission: StoryAudioAdmission) : StoryAudioSession {
    private val mainHandler = Handler(Looper.getMainLooper())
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

    private var recorder: MediaRecorder? = null
    private var chunkFile: File? = null
    private var chunkIndex = 0
    private var chunkStartedElapsed = 0
    private var chunkCallback: ((StoryAudioChunk) -> Unit)? = null
    private var sessionToken = 0
    private var maxSessionSeconds = 30 * 60

    private val meterRunnable = object : Runnable {
        override fun run() {
            if (!admission.current()) { discard(); return }
            if (_state.value != StoryRecordingState.RECORDING) return
            val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
            // Real normalized amplitude from microphone input (never synthetic).
            _amplitude.value = min(1f, amp / 18_000f)
            mainHandler.postDelayed(this, 100L)
        }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            if (!admission.current()) { discard(); return }
            if (_state.value != StoryRecordingState.RECORDING) return
            val next = _elapsed.value + 1
            _elapsed.value = next
            if (next >= maxSessionSeconds) {
                val token = sessionToken
                _noticeCode.value = StoryRecorderNotice.LIMIT_REACHED
                finish {
                    if (token == sessionToken) {
                        _state.value = StoryRecordingState.STOPPED
                    }
                }
                return
            }
            if (next - chunkStartedElapsed >= CHUNK_SECONDS) {
                rotateChunk(restart = true)
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun start(onChunk: (StoryAudioChunk) -> Unit, onStarted: (Boolean) -> Unit, initialChunkIndex: Int) {
        if (!admission.current()) { onStarted(false); return }
        val token = ++sessionToken
        mainHandler.removeCallbacks(meterRunnable)
        mainHandler.removeCallbacks(clockRunnable)
        releaseActiveRecorder(deleteFile = true)
        chunkCallback = onChunk
        chunkIndex = initialChunkIndex.coerceAtLeast(0)
        _elapsed.value = 0
        chunkStartedElapsed = 0
        _error.value = null
        _notice.value = null
        _noticeCode.value = null
        AndroidStoryAudioHost.registerSession(this)
        AndroidStoryAudioHost.requestPermission(this) { granted ->
            if (!admission.completePermission(token == sessionToken) { discard(); onStarted(false) }) return@requestPermission
            if (!granted) {
                _error.value = StoryRecorderError.PERMISSION_DENIED
                onStarted(false)
                return@requestPermission
            }
            val ok = startSegment()
            if (!admission.current()) { discard(); onStarted(false); return@requestPermission }
            if (ok) {
                _state.value = StoryRecordingState.RECORDING
                mainHandler.post(meterRunnable)
                mainHandler.postDelayed(clockRunnable, 1000L)
            } else {
                _error.value = StoryRecorderError.UNAVAILABLE
            }
            onStarted(ok)
        }
    }

    override fun pause() {
        if (_state.value != StoryRecordingState.RECORDING) return
        mainHandler.removeCallbacks(meterRunnable)
        mainHandler.removeCallbacks(clockRunnable)
        _amplitude.value = 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { recorder?.pause() }.onFailure { rotateChunk(restart = false) }
        } else {
            rotateChunk(restart = false)
        }
        _state.value = StoryRecordingState.PAUSED
    }

    override fun resume() {
        if (!admission.current()) { discard(); return }
        if (_state.value != StoryRecordingState.PAUSED) return
        val resumed = if (recorder != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { recorder?.resume() }.isSuccess
        } else {
            startSegment()
        }
        if (!admission.current()) { discard(); return }
        if (resumed) {
            _state.value = StoryRecordingState.RECORDING
            mainHandler.post(meterRunnable)
            mainHandler.postDelayed(clockRunnable, 1000L)
        } else {
            _error.value = StoryRecorderError.INTERRUPTED
        }
    }

    override fun finish(onComplete: () -> Unit) {
        val token = sessionToken
        mainHandler.removeCallbacks(meterRunnable)
        mainHandler.removeCallbacks(clockRunnable)
        _amplitude.value = 0f
        rotateChunk(restart = false) {
            if (token == sessionToken) {
                _state.value = StoryRecordingState.STOPPED
                AndroidStoryAudioHost.unregisterSession(this)
            }
            onComplete()
        }
    }

    override fun discard() {
        sessionToken++
        AndroidStoryAudioHost.cancelPendingPermission(this)
        mainHandler.removeCallbacks(meterRunnable)
        mainHandler.removeCallbacks(clockRunnable)
        releaseActiveRecorder(deleteFile = true)
        chunkCallback = null
        _amplitude.value = 0f
        _elapsed.value = 0
        _state.value = StoryRecordingState.IDLE
        _error.value = null
        _notice.value = null
        _noticeCode.value = null
        AndroidStoryAudioHost.unregisterSession(this)
    }

    override fun clearForAccountSwitch() = discard()

    internal fun onBackgrounded() {
        if (_state.value == StoryRecordingState.RECORDING) {
            pause()
            _noticeCode.value = StoryRecorderNotice.PAUSED_BACKGROUND
        }
    }

    private fun releaseActiveRecorder(deleteFile: Boolean) {
        val active = recorder
        val activeFile = chunkFile
        recorder = null
        chunkFile = null
        if (active != null) {
            try {
                active.stop()
            } catch (_: RuntimeException) {
                // Short (< 1s) or already-stopped recorder throws RuntimeException on stop().
            } finally {
                runCatching { active.release() }
            }
        }
        if (deleteFile) activeFile?.delete()
    }

    private fun startSegment(): Boolean {
        if (!admission.current()) return false
        val host = AndroidStoryAudioHost.currentActivity() ?: return false
        val outFile = File(host.cacheDir, "story-chunk-${System.nanoTime()}.m4a")
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(host) else @Suppress("DEPRECATION") MediaRecorder()
        return runCatching {
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioSamplingRate(16_000)
            mr.setAudioEncodingBitRate(32_000)
            mr.setAudioChannels(1)
            mr.setOutputFile(outFile.absolutePath)
            mr.prepare()
            check(admission.current())
            mr.start()
            recorder = mr
            chunkFile = outFile
            chunkStartedElapsed = _elapsed.value
            true
        }.getOrElse {
            runCatching { mr.release() }
            outFile.delete()
            false
        }
    }

    private fun rotateChunk(restart: Boolean, onDone: (() -> Unit)? = null) {
        if (!admission.current()) { discard(); onDone?.invoke(); return }
        val token = sessionToken
        val finishedRecorder = recorder
        val finishedFile = chunkFile
        val duration = (_elapsed.value - chunkStartedElapsed).coerceAtLeast(1)
        val idx = chunkIndex++
        recorder = null
        chunkFile = null
        var stopOk = true
        if (finishedRecorder != null) {
            try {
                finishedRecorder.stop()
            } catch (_: RuntimeException) {
                // Clips shorter than ~1s can throw on stop(); drop corrupt temp bytes.
                stopOk = false
                finishedFile?.delete()
            } finally {
                runCatching { finishedRecorder.release() }
            }
        }
        if (restart) {
            if (!startSegment()) {
                mainHandler.removeCallbacks(meterRunnable)
                mainHandler.removeCallbacks(clockRunnable)
                _amplitude.value = 0f
                _error.value = StoryRecorderError.INTERRUPTED
                _state.value = StoryRecordingState.PAUSED
            }
        }
        val cb = chunkCallback
        val fileToEncode = if (stopOk && finishedFile != null && finishedFile.exists() && cb != null) finishedFile else null
        if (fileToEncode == null) {
            finishedFile?.delete()
            if (onDone != null) {
                // Preserve FIFO ordering after any prior chunk read still running on ioExecutor.
                ioExecutor.execute { mainHandler.post(onDone) }
            }
            return
        }
        ioExecutor.execute {
            val encoded = try {
                val bytes = fileToEncode.readBytes()
                if (bytes.isNotEmpty()) Base64.encodeToString(bytes, Base64.NO_WRAP) else null
            } catch (_: Exception) {
                null
            } finally {
                fileToEncode.delete()
            }
            mainHandler.post {
                if (token == sessionToken && admission.current() && encoded != null) {
                    cb?.invoke(StoryAudioChunk(idx, "audio/mp4", encoded, duration))
                }
                onDone?.invoke()
            }
        }
    }

    companion object {
        private const val CHUNK_SECONDS = 30
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "story-audio-io").apply { isDaemon = true }
        }
    }
}
