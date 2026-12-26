package io.tripventory.compose.motion.encoder

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.shared.domain.motion.MotionOutputProfile
import java.io.File

private const val AVC = MediaFormat.MIMETYPE_VIDEO_AVC
private const val FLEXIBLE = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
private const val WAIT_US = 5_000L

/** Device qualification only. No desktop authorization, production capability or user-selected paths. */
@RequiresApi(29)
internal class AndroidMotionEncoder(private val pump: MotionFramePump) {
    private val profile = pump.profile
    private val format = MediaFormat.createVideoFormat(AVC, profile.width, profile.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, FLEXIBLE)
        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        setInteger(MediaFormat.KEY_BIT_RATE, MotionProbeBudget.BIT_RATE)
        setInteger(MediaFormat.KEY_FRAME_RATE, profile.fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
    }

    // An advertised match is a candidate, never proof that the vendor accepts portrait input or sustains it.
    fun candidate(): String? = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull(::advertisesProfile)?.name
    } catch (_: RuntimeException) {
        null
    }

    private fun advertisesProfile(info: MediaCodecInfo): Boolean = try {
        info.isEncoder && info.isHardwareAccelerated && !info.isAlias &&
            info.supportedTypes.any { it.equals(AVC, ignoreCase = true) } && run {
                val caps = info.getCapabilitiesForType(AVC)
                FLEXIBLE in caps.colorFormats && caps.isFormatSupported(format) &&
                    caps.videoCapabilities?.areSizeAndRateSupported(
                        profile.width, profile.height, profile.fps.toDouble(),
                    ) == true
            }
    } catch (_: RuntimeException) {
        false
    }

    fun encode(
        name: String,
        scratch: File,
        byteLimit: Long,
        checkActive: () -> Unit,
        progress: (Int) -> Unit,
        drawFrame: DrawScope.(Int) -> Unit,
        inspectFrame: (Int, Bitmap) -> Unit,
    ) {
        val codec = MediaCodec.createByCodecName(name)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val muxer = MediaMuxer(scratch.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                checkActive()
                val bitmap = Bitmap.createBitmap(profile.width, profile.height, Bitmap.Config.ARGB_8888)
                try {
                    val scope = CanvasDrawScope()
                    val canvas = Canvas(bitmap.asImageBitmap())
                    val size = Size(profile.width.toFloat(), profile.height.toFloat())
                    val rows = IntArray(2 * profile.width)
                    val stream = AvcStream(codec, muxer, profile, byteLimit) { frame, image ->
                        scope.draw(Density(1f), LayoutDirection.Ltr, canvas, size) { drawFrame(frame) }
                        inspectFrame(frame, bitmap)
                        bitmap.copyToYuv(image, rows, checkActive)
                        checkActive()
                    }
                    pump.run(stream, checkActive, SystemClock::elapsedRealtime, progress)
                    muxer.stop()
                } finally {
                    bitmap.recycle()
                }
            } finally {
                muxer.release()
            }
        } finally {
            codec.release()
        }
    }
}

private class AvcStream(
    private val codec: MediaCodec,
    private val muxer: MediaMuxer,
    private val profile: MotionOutputProfile,
    private val byteLimit: Long,
    private val fill: (Int, Image) -> Unit,
) : MotionCodecStream {
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var bytes = 0L

    override fun offer(frame: Int, ptsUs: Long, end: Boolean): Boolean {
        val slot = codec.dequeueInputBuffer(WAIT_US)
        if (slot < 0) return false
        if (end) {
            codec.queueInputBuffer(slot, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        } else {
            // The input image belongs to this slot until queueInputBuffer returns it to MediaCodec.
            fill(frame, checkNotNull(codec.getInputImage(slot)))
            codec.queueInputBuffer(slot, 0, profile.width * profile.height * 3 / 2, ptsUs, 0)
        }
        return true
    }

    override fun drain(): MotionDrain {
        val slot = codec.dequeueOutputBuffer(info, WAIT_US)
        if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            check(track < 0)
            val actual = codec.outputFormat
            check(actual.getString(MediaFormat.KEY_MIME) == AVC)
            check(actual.getInteger(MediaFormat.KEY_WIDTH) == profile.width)
            check(actual.getInteger(MediaFormat.KEY_HEIGHT) == profile.height)
            track = muxer.addTrack(actual)
            muxer.start()
        }
        if (slot < 0) return MotionDrain()
        try {
            val sample = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
            if (sample) {
                check(track >= 0)
                bytes += info.size
                check(bytes <= byteLimit)
                muxer.writeSampleData(track, checkNotNull(codec.getOutputBuffer(slot)), info)
            }
            return MotionDrain(if (sample) info.presentationTimeUs else null,
                info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0)
        } finally {
            codec.releaseOutputBuffer(slot, false)
        }
    }
}

/** Honor independent row/pixel strides, including aliased interleaved chroma on vendor codecs. */
private fun Bitmap.copyToYuv(image: Image, rows: IntArray, checkActive: () -> Unit) {
    check(image.format == ImageFormat.YUV_420_888 && image.width == width && image.height == height)
    val (y, u, v) = image.planes.map { PlaneWriter(it) }
    val w = width
    for (row in 0 until height step 2) {
        if (row % 128 == 0) checkActive()
        getPixels(rows, 0, w, 0, row, w, 2)
        for (x in 0 until w step 2) {
            var red = 0
            var green = 0
            var blue = 0
            for (dy in 0..1) for (dx in 0..1) {
                val pixel = rows[dy * w + x + dx]
                val r = pixel shr 16 and 255
                val g = pixel shr 8 and 255
                val b = pixel and 255
                y.put(row + dy, x + dx, MotionYuv420.y(r, g, b))
                red += r
                green += g
                blue += b
            }
            u.put(row / 2, x / 2, MotionYuv420.u(red, green, blue))
            v.put(row / 2, x / 2, MotionYuv420.v(red, green, blue))
        }
    }
}

private class PlaneWriter(plane: Image.Plane) {
    private val bytes = plane.buffer
    private val start = bytes.position()
    private val rowStride = plane.rowStride
    private val pixelStride = plane.pixelStride

    fun put(row: Int, x: Int, value: Byte) {
        bytes.put(start + row * rowStride + x * pixelStride, value)
    }
}
