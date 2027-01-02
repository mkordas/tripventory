package io.tripventory.compose.motion.export

import android.content.Context
import android.media.*
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.motion.artifacts.JvmMotionArtifactStore
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.coroutines.*
import java.io.File
import kotlin.math.abs

/** TV-553 records exact device, build, codec and profile evidence before inclusion. */
object AndroidMotionHost {
    private var app: Context? = null
    @Volatile internal var foreground = false
        private set
    fun install(context: Context) { app = context.applicationContext }
    fun setForeground(active: Boolean) { foreground = active }

    private val released = emptySet<Triple<String, String, String>>()

    internal fun bridge(): PlatformMotionExportBridge {
        val ctx = app
        val platform = MotionExportPlatformTarget.ANDROID
        if (ctx == null || Build.VERSION.SDK_INT < 29) {
            return PlatformMotionExportBridge(platform, UnsupportedLocalMotionEncoder(
                platform, MotionExportUnavailableReason.PLATFORM_VECTOR_ONLY), deviceId = "android-device")
        }
        val root = File(ctx.noBackupFilesDir, "motion")
        if (released.none { it.first == Build.FINGERPRINT }) {
            // A withdrawn release must still process logout, expiry and pending purges.
            return PlatformMotionExportBridge(platform, UnsupportedLocalMotionEncoder(
                platform, MotionExportUnavailableReason.PLATFORM_VECTOR_ONLY),
                artifactStoreFactory = { JvmMotionArtifactStore.open(root.toPath()) },
                deviceId = "android-device", artifactLifecycleSupported = root.isDirectory)
        }
        val codecs = androidMotionCodecs().filter { (p, name) -> Triple(Build.FINGERPRINT, name, p.id) in released }
        return PlatformMotionExportBridge(platform, AndroidMotionEncoder(ctx, codecs),
            artifactStoreFactory = { JvmMotionArtifactStore.open(root.toPath()) },
            deviceId = "android-device", artifactLifecycleSupported = true, videoDelivery = AndroidVideoDelivery(ctx))
    }
}

private const val AVC = MediaFormat.MIMETYPE_VIDEO_AVC
private const val SURFACE = MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
private const val FLEXIBLE = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible

private fun avcFormat(p: MotionOutputProfile, color: Int) = MediaFormat.createVideoFormat(AVC, p.width, p.height).apply {
    setInteger(MediaFormat.KEY_COLOR_FORMAT, color)
    setInteger(MediaFormat.KEY_FRAME_RATE, p.fps)
    // The Timeline profile has its own evidence and bitrate; do not change other film/legacy outputs.
    val timeline = p.fps in listOf(30, 60) && p == MotionOutputProfile.timelineFilm(p.fps)
    setInteger(MediaFormat.KEY_BIT_RATE, if (timeline) io.tripventory.compose.timelinefilm.FILM_BITRATE
        else if (p.fps == 30) 8_000_000 else 48_000_000)
    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
    setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
    setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
    if (Build.VERSION.SDK_INT >= 29) setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
}

internal fun androidMotionCodecs(profiles: Collection<MotionOutputProfile> = MotionOutputProfile.allNative) =
    androidMotionCodecs(FLEXIBLE, profiles) + androidMotionCodecs(SURFACE, profiles)

private fun androidMotionCodecs(color: Int, profiles: Collection<MotionOutputProfile>): Map<MotionOutputProfile, String> {
    if (Build.VERSION.SDK_INT < 29) return emptyMap()
    val codecs = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }.getOrNull() ?: return emptyMap()
    return buildMap {
        for (p in profiles) {
            val codec = codecs.firstOrNull { info ->
                info.isEncoder && info.isHardwareAccelerated && runCatching {
                    val caps = info.getCapabilitiesForType(AVC)
                    color in caps.colorFormats && caps.isFormatSupported(avcFormat(p, color)) &&
                        caps.videoCapabilities?.areSizeAndRateSupported(p.width, p.height, p.fps.toDouble()) == true
                }.getOrDefault(false)
            }
            if (codec != null) put(p, codec.name)
        }
    }
}

internal class AndroidMotionEncoder(
    private val context: Context, private val codecs: Map<MotionOutputProfile, String>,
) : NativeMotionEncoder(
    MotionLocalEncoderCapability(MotionExportPlatformTarget.ANDROID, codecs.isNotEmpty(), true,
        codecs.isNotEmpty(), codecs.keys.toList()),
    File(context.cacheDir, "motion-encoding"),
) {
    var usedSurface = false
        private set

    override fun measurer() = TextMeasurer(createFontFamilyResolver(context), Density(1f), LayoutDirection.Ltr)

    public override suspend fun encodeFile(
        profile: MotionOutputProfile, count: Int, target: File, render: suspend (Int) -> ImageBitmap,
    ) {
        check(Build.VERSION.SDK_INT >= 29)
        java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
            withContext(worker) {
                val codecName = codecs.getValue(profile)
                var submitted = false
                val fallback = androidMotionCodecs(FLEXIBLE, codecs.keys)[profile]
                if (androidMotionCodecs(SURFACE, codecs.keys)[profile] == codecName) {
                    try {
                        encodeStream(profile, count, target, codecName, SURFACE) { n ->
                            submitted = true
                            render(n)
                        }
                        usedSurface = true
                        return@withContext
                    } catch (e: Exception) {
                        if (submitted || e is CancellationException || fallback != codecName) throw e
                    }
                }
                check(fallback == codecName)
                encodeStream(profile, count, target, codecName, FLEXIBLE, render)
            }
        }
        verifyAndroidVideo(target, profile, count)
    }

    private suspend fun encodeStream(
        profile: MotionOutputProfile, count: Int, target: File, codecName: String, color: Int,
        render: suspend (Int) -> ImageBitmap,
    ) {
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val codec = MediaCodec.createByCodecName(codecName)
        var surface: AvcSurface? = null
        try {
            codec.configure(avcFormat(profile, color), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            if (color == SURFACE) {
                surface = AvcSurface(codec.createInputSurface())
                surface.prepare(profile.width, profile.height)
            }
            codec.start()
            val muxer = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val info = MediaCodec.BufferInfo()
                val converter = MotionYuv420(profile.width)
                var submitted = 0
                var written = 0
                var track = -1
                var eof = false
                var lastProgress = SystemClock.elapsedRealtime()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    check(power.currentThermalStatus < PowerManager.THERMAL_STATUS_SEVERE)
                    check(SystemClock.elapsedRealtime() - lastProgress < 15_000)
                    val output = codec.dequeueOutputBuffer(info, if (eof) 10_000L else 0L)
                    if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        check(track == -1)
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    } else if (output >= 0) {
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                check(track >= 0 && written < count && abs(info.presentationTimeUs - motionPtsUs(written, profile.fps)) <= 1)
                                check(target.length() + info.size <= MAX_VIDEO_BYTES)
                                muxer.writeSampleData(track, checkNotNull(codec.getOutputBuffer(output)), info)
                                written++
                                lastProgress = SystemClock.elapsedRealtime()
                            }
                        } finally {
                            codec.releaseOutputBuffer(output, false)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        continue
                    }
                    if (eof) continue
                    if (surface != null) {
                        if (submitted == count) {
                            codec.signalEndOfInputStream()
                            eof = true
                        } else {
                            surface.submit(render(submitted).asAndroidBitmap(), submitted, profile.fps)
                            submitted++
                        }
                        lastProgress = SystemClock.elapsedRealtime()
                        continue
                    }
                    val input = codec.dequeueInputBuffer(10_000L)
                    if (input < 0) continue
                    if (submitted == count) {
                        codec.queueInputBuffer(input, 0, 0, motionPtsUs(count, profile.fps), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        eof = true
                    } else {
                        val bitmap = render(submitted).asAndroidBitmap()
                        checkNotNull(codec.getInputImage(input)).use { image ->
                            check(image.width == profile.width && image.height == profile.height)
                            val (y, u, v) = image.planes.map { MotionPlane(it.buffer, it.rowStride, it.pixelStride) }
                            for (row in 0 until profile.height step 2) {
                                if (row % 64 == 0) currentCoroutineContext().ensureActive()
                                bitmap.getPixels(converter.rows, 0, profile.width, 0, row, profile.width, 2)
                                converter.writePair(row, y, u, v)
                            }
                        }
                        codec.queueInputBuffer(input, 0, profile.width * profile.height * 3 / 2, motionPtsUs(submitted, profile.fps), 0)
                        submitted++
                    }
                    lastProgress = SystemClock.elapsedRealtime()
                }
                check(eof && written == count)
                muxer.stop()
            } finally { muxer.release() }
        } finally {
            try { surface?.close() } finally { codec.release() }
        }
    }
}

private suspend fun verifyAndroidVideo(target: File, profile: MotionOutputProfile, count: Int) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(target.path)
        check(extractor.trackCount == 1)
        val format = extractor.getTrackFormat(0)
        check(format.getString(MediaFormat.KEY_MIME) == AVC)
        check(format.getInteger(MediaFormat.KEY_WIDTH) == profile.width && format.getInteger(MediaFormat.KEY_HEIGHT) == profile.height)
        extractor.selectTrack(0)
        repeat(count) { n ->
            currentCoroutineContext().ensureActive()
            check(extractor.sampleTrackIndex == 0 && abs(extractor.sampleTime - motionPtsUs(n, profile.fps)) <= 12)
            check(extractor.advance() == (n < count - 1))
        }
    } finally { extractor.release() }
}
