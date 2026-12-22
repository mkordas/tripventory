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
import kotlin.math.min

/**
 * Android host registration for long-session Travel Story audio recording (≥ 30 min, §7).
 * Uses compressed AAC/M4A chunk files rotated every 30 s with real `MediaRecorder.maxAmplitude`.
 * Chunk files live in app-private cache and are deleted immediately after upload, discard, or logout.
 */
object AndroidStoryAudioHost {
    private var activity: ComponentActivity? = null
    private var permissionLauncher: ActivityResultLauncher<String>? = null
    private var pendingPermission: ((Boolean) -> Unit)? = null
    private var activeSession: AndroidStoryAudioSession? = null

    fun install(host: ComponentActivity) {
        activity = host
        host.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                activeSession?.onBackgrounded()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                activeSession?.discard()
                if (activity === host) {
                    activity = null
                    permissionLauncher = null
                }
            }
        })
        permissionLauncher = host.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            pendingPermission?.invoke(granted)
            pendingPermission = null
        }
    }

    internal fun supported(): Boolean =
        activity?.packageManager?.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) == true

    internal fun requestPermission(callback: (Boolean) -> Unit) {
        val host = activity
        val launcher = permissionLauncher
        if (host == null || launcher == null) {
            callback(false)
            return
        }
        if (host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            callback(true)
        } else {
            pendingPermission = callback
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    internal fun currentActivity(): ComponentActivity? = activity
    internal fun registerSession(session: AndroidStoryAudioSession?) {
        activeSession = session
    }
}

actual fun platformStoryAudioSupported(): Boolean = AndroidStoryAudioHost.supported()

actual fun createPlatformStoryAudioSession(): StoryAudioSession = AndroidStoryAudioSession()

internal class AndroidStoryAudioSession : StoryAudioSession {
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

    private var recorder: MediaRecorder? = null
    private var chunkFile: File? = null
    private var chunkIndex = 0
    private var chunkStartedElapsed = 0
    private var chunkCallback: ((StoryAudioChunk) -> Unit)? = null
    private var maxSessionSeconds = 30 * 60

    private val meterRunnable = object : Runnable {
        override fun run() {
            if (_state.value != StoryRecordingState.RECORDING) return
            val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
            // Real normalized amplitude from microphone input (never synthetic).
            _amplitude.value = min(1f, amp / 18_000f)
            mainHandler.postDelayed(this, 100L)
        }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            if (_state.value != StoryRecordingState.RECORDING) return
            val next = _elapsed.value + 1
            _elapsed.value = next
            if (next - chunkStartedElapsed >= CHUNK_SECONDS) {
                rotateChunk(restart = true)
            }
            if (next >= maxSessionSeconds) {
                finish {}
                return
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun start(onChunk: (StoryAudioChunk) -> Unit, onStarted: (Boolean) -> Unit, initialChunkIndex: Int) {
        chunkCallback = onChunk
        chunkIndex = initialChunkIndex.coerceAtLeast(0)
        _elapsed.value = 0
        chunkStartedElapsed = 0
        _error.value = null
        _notice.value = null
        AndroidStoryAudioHost.registerSession(this)
        AndroidStoryAudioHost.requestPermission { granted ->
            if (!granted) {
                _error.value = StoryRecorderError.PERMISSION_DENIED
                onStarted(false)
                return@requestPermission
            }
            val ok = startSegment()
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
        if (_state.value != StoryRecordingState.PAUSED) return
        val resumed = if (recorder != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { recorder?.resume() }.isSuccess
        } else {
            startSegment()
        }
        if (resumed) {
            _state.value = StoryRecordingState.RECORDING
            mainHandler.post(meterRunnable)
            mainHandler.postDelayed(clockRunnable, 1000L)
        } else {
            _error.value = StoryRecorderError.INTERRUPTED
        }
    }

    override fun finish(onComplete: () -> Unit) {
        mainHandler.removeCallbacks(meterRunnable)
        mainHandler.removeCallbacks(clockRunnable)
        _amplitude.value = 0f
        if (recorder != null || chunkFile != null) {
            rotateChunk(restart = false)
        }
        _state.value = StoryRecordingState.STOPPED
        AndroidStoryAudioHost.registerSession(null)
        onComplete()
    }

    override fun discard() {
        mainHandler.removeCallbacks(meterRunnable)
        mainHandler.removeCallbacks(clockRunnable)
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        chunkFile?.delete()
        chunkFile = null
        chunkCallback = null
        _amplitude.value = 0f
        _elapsed.value = 0
        _state.value = StoryRecordingState.IDLE
        _error.value = null
        AndroidStoryAudioHost.registerSession(null)
    }

    override fun clearForAccountSwitch() = discard()

    internal fun onBackgrounded() {
        if (_state.value == StoryRecordingState.RECORDING) {
            pause()
            _notice.value = "Recording paused when leaving the app; your draft is safe."
        }
    }

    private fun startSegment(): Boolean {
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

    private fun rotateChunk(restart: Boolean) {
        val finishedRecorder = recorder
        val finishedFile = chunkFile
        val duration = (_elapsed.value - chunkStartedElapsed).coerceAtLeast(1)
        val idx = chunkIndex++
        recorder = null
        chunkFile = null
        runCatching { finishedRecorder?.stop() }
        runCatching { finishedRecorder?.release() }
        if (restart) {
            if (!startSegment()) {
                _error.value = StoryRecorderError.INTERRUPTED
                _state.value = StoryRecordingState.PAUSED
            }
        }
        val cb = chunkCallback
        if (finishedFile != null && finishedFile.exists() && cb != null) {
            val bytes = runCatching { finishedFile.readBytes() }.getOrNull()
            finishedFile.delete()
            if (bytes != null && bytes.isNotEmpty()) {
                cb(StoryAudioChunk(idx, "audio/mp4", Base64.encodeToString(bytes, Base64.NO_WRAP), duration))
            }
        }
    }

    companion object {
        private const val CHUNK_SECONDS = 30
    }
}
