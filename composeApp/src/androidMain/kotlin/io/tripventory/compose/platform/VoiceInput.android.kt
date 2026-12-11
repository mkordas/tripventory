package io.tripventory.compose

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.io.ByteArrayOutputStream

/**
 * Hosts the microphone permission launcher and the recorder. The activity calls [install] once in `onCreate`
 * (before it is started); until then the Speak button stays hidden.
 */
object AndroidVoiceInput {
    private var activity: ComponentActivity? = null
    private var permissionLauncher: ActivityResultLauncher<String>? = null
    private var pendingPermission: ((Boolean) -> Unit)? = null
    private var session: Session? = null

    fun install(host: ComponentActivity) {
        activity = host
        host.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = discard()
            override fun onDestroy(owner: LifecycleOwner) {
                discard()
                if (activity === host) { activity = null; permissionLauncher = null }
            }
        })
        permissionLauncher = host.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            pendingPermission?.invoke(granted)
            pendingPermission = null
        }
    }

    internal fun supported(): Boolean =
        activity?.packageManager?.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) == true

    internal fun start(onStarted: (Boolean) -> Unit) {
        val host = activity
        val launcher = permissionLauncher
        if (host == null || launcher == null || pendingPermission != null) { onStarted(false); return }
        discard() // a recording left over from a screen that was closed without Stop
        if (host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onStarted(beginRecording())
        } else {
            pendingPermission = { granted -> onStarted(granted && beginRecording()) }
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    /** Drops a running recording without returning it (screen closed, app backgrounded). */
    private fun discard() {
        pendingPermission = null
        val current = session ?: return
        session = null
        current.finish { }
    }

    internal fun stop(onClip: (VoiceClip?) -> Unit) {
        val current = session
        session = null
        if (current == null) { onClip(null); return }
        current.finish { wav ->
            Handler(Looper.getMainLooper()).post {
                onClip(wav?.let { VoiceClip("audio/wav", Base64.encodeToString(it, Base64.NO_WRAP)) })
            }
        }
    }

    @Suppress("MissingPermission") // checked by the caller
    private fun beginRecording(): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(WavEncoding.SAMPLE_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return false
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, WavEncoding.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2
            )
        }.getOrNull() ?: return false
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return false }
        val started = runCatching { record.startRecording() }.isSuccess && record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        if (!started) { record.release(); return false }
        session = Session(record, minBuffer).also { it.start() }
        return true
    }

    /** Reads PCM on a worker thread until stopped or the 45 s cap is hit; nothing touches disk. */
    private class Session(private val record: AudioRecord, bufferBytes: Int) {
        private val buffer = ByteArray(bufferBytes)
        private val pcm = ByteArrayOutputStream()
        @Volatile private var running = true
        private val worker = Thread {
            while (running && pcm.size() < WavEncoding.MAX_PCM_BYTES) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) pcm.write(buffer, 0, read) else if (read < 0) break
            }
            runCatching { record.stop() } // cap reached: stop capturing; the clip is collected when the user taps Stop
        }

        fun start() = worker.start()

        fun finish(done: (ByteArray?) -> Unit) {
            running = false
            Thread {
                runCatching { record.stop() }
                runCatching { worker.join(2_000) }
                record.release()
                val bytes = pcm.toByteArray()
                done(if (bytes.isEmpty()) null else WavEncoding.pcm16MonoWav(bytes.copyOf(minOf(bytes.size, WavEncoding.MAX_PCM_BYTES))))
            }.start()
        }
    }
}

actual fun platformVoiceInputSupported(): Boolean = AndroidVoiceInput.supported()

actual fun platformStartVoiceInput(onStarted: (Boolean) -> Unit) = AndroidVoiceInput.start(onStarted)

actual fun platformStopVoiceInput(onClip: (VoiceClip?) -> Unit) = AndroidVoiceInput.stop(onClip)
