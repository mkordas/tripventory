package io.tripventory.compose

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.AVFAudio.AVAudioRecorder
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.AVEncoderAudioQualityKey
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFAudio.setActive
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.base64EncodedStringWithOptions
import platform.Foundation.dataWithContentsOfURL
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** Records 16 kHz mono 16-bit PCM into a temporary WAV file with AVAudioRecorder; the file is deleted right after it is read. */
private object IosVoiceRecorder {
    private var recorder: AVAudioRecorder? = null
    private var file: NSURL? = null
    private var asking = false

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    fun start(onStarted: (Boolean) -> Unit) {
        if (asking) { onStarted(false); return }
        stop { } // a recording left over from a screen that was closed without Stop
        asking = true
        val session = AVAudioSession.sharedInstance()
        session.requestRecordPermission { granted ->
            dispatch_async(dispatch_get_main_queue()) {
                asking = false
                val ok = granted && beginRecording(session)
                if (granted && !ok) deactivate()
                onStarted(ok)
            }
        }
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    private fun beginRecording(session: AVAudioSession): Boolean = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        if (!session.setCategory(AVAudioSessionCategoryPlayAndRecord, error = error.ptr)) return@memScoped false
        if (!session.setActive(true, error = error.ptr)) return@memScoped false
        val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + "tripventory-voice-" + NSUUID().UUIDString + ".wav")
        val settings: Map<Any?, *> = mapOf(
            AVFormatIDKey to NSNumber(unsignedInt = kAudioFormatLinearPCM),
            AVSampleRateKey to NSNumber(double = WavEncoding.SAMPLE_RATE_HZ.toDouble()),
            AVNumberOfChannelsKey to NSNumber(int = 1),
            AVLinearPCMBitDepthKey to NSNumber(int = 16),
            AVLinearPCMIsFloatKey to NSNumber(bool = false),
            AVLinearPCMIsBigEndianKey to NSNumber(bool = false)
        )
        val created = AVAudioRecorder(uRL = url, settings = settings, error = error.ptr) ?: return@memScoped false
        if (!created.prepareToRecord() || !created.recordForDuration(WavEncoding.MAX_CLIP_SECONDS.toDouble())) {
            created.stop()
            return@memScoped false
        }
        recorder = created
        file = url
        true
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    private fun deactivate() = memScoped {
        AVAudioSession.sharedInstance().setActive(
            false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, error = alloc<ObjCObjectVar<NSError?>>().ptr
        )
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    fun stop(onClip: (VoiceClip?) -> Unit) {
        val active = recorder
        val url = file
        recorder = null
        file = null
        if (active == null || url == null) { onClip(null); return }
        active.stop()
        val data = NSData.dataWithContentsOfURL(url)
        url.path?.let { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
        deactivate()
        // A header-only file (44 bytes) holds no audio.
        onClip(if (data == null || data.length.toLong() <= 44L) null else VoiceClip("audio/wav", data.base64EncodedStringWithOptions(0u)))
    }
}

actual fun platformVoiceInputSupported(): Boolean = true

actual fun platformStartVoiceInput(onStarted: (Boolean) -> Unit) = IosVoiceRecorder.start(onStarted)

actual fun platformStopVoiceInput(onClip: (VoiceClip?) -> Unit) = IosVoiceRecorder.stop(onClip)
