package io.tripventory.compose.autopilot

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.LocalPrivacyZone
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android real media exporter (R09 / AP14):
 * - When `durationSeconds <= 0` or `style == "POSTER"`, encodes a metadata-free PNG poster.
 * - Otherwise encodes a real H.264 `.mp4` reel via [MediaCodec] + [MediaMuxer] (NV12/YUV420 planar frames),
 *   supporting cancellation and verifying a non-empty output container before returning success.
 */
actual object AutopilotMediaExporter {
    private val cancelled = AtomicBoolean(false)

    actual suspend fun export(
        title: String,
        segments: List<AutopilotSegment>,
        samples: List<AutopilotSample>,
        discoveries: List<ConfirmedDiscoveryFact>,
        aspectRatio: String,
        durationSeconds: Int,
        style: String,
        privacyZones: List<LocalPrivacyZone>
    ): String {
        cancelled.set(false)
        val (rawW, rawH) = AutopilotFrameRenderer.dimensionsFor(aspectRatio)
        val w = rawW and -2 // H.264 requires even dimensions
        val h = rawH and -2
        val dir = File(System.getProperty("java.io.tmpdir") ?: ".", "tripventory-exports").apply { mkdirs() }
        val safeRatio = aspectRatio.replace(':', 'x')

        if (durationSeconds <= 0 || style.equals("POSTER", ignoreCase = true)) {
            val px = AutopilotFrameRenderer.renderFrame(w, h, 1f, title, segments, samples, discoveries, style, privacyZones)
            if (cancelled.get()) throw CancellationException("Export cancelled")
            val png = AutopilotPngEncoder.encodeArgb(w, h, px)
            val outFile = File(dir, "tripventory-$safeRatio-poster.png")
            outFile.writeBytes(png)
            check(outFile.exists() && outFile.length() > 0L) { "PNG output file missing" }
            return "Exported PNG poster (${w}x${h}, ${png.size / 1024} KB): ${outFile.absolutePath}"
        }

        val fps = 15
        val clampedDuration = durationSeconds.coerceIn(1, 60)
        val totalFrames = clampedDuration * fps
        val tmpFile = File(dir, "tripventory-$safeRatio-${clampedDuration}s.tmp.mp4")
        val finalFile = File(dir, "tripventory-$safeRatio-${clampedDuration}s.mp4")
        tmpFile.delete()

        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
                setInteger(MediaFormat.KEY_BIT_RATE, 1_500_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val localMuxer = MediaMuxer(tmpFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = localMuxer
            val bufferInfo = MediaCodec.BufferInfo()
            val yuv = ByteArray(w * h * 3 / 2)

            for (frameIdx in 0 until totalFrames) {
                if (cancelled.get()) throw CancellationException("Export cancelled")
                val fraction = if (totalFrames <= 1) 1f else frameIdx.toFloat() / (totalFrames - 1).toFloat()
                val argb = AutopilotFrameRenderer.renderFrame(w, h, fraction, title, segments, samples, discoveries, style, privacyZones)
                argbToNv12(argb, w, h, yuv)

                val deadline = android.os.SystemClock.elapsedRealtime() + 15_000L
                var submitted = false
                do {
                    if (cancelled.get()) throw CancellationException("Export cancelled")
                    check(android.os.SystemClock.elapsedRealtime() < deadline) { "Video encoder stalled" }
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val input = checkNotNull(codec.getInputBuffer(inIdx))
                        input.clear()
                        input.put(yuv)
                        val flags = if (frameIdx == totalFrames - 1) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                        codec.queueInputBuffer(inIdx, 0, yuv.size, frameIdx * 1_000_000L / fps, flags)
                        submitted = true
                    }
                    // Release backpressure and retry this same frame before advancing.
                    drainEncoder(codec, localMuxer, bufferInfo, endOfStream = submitted && frameIdx == totalFrames - 1,
                        onTrack = { fmt ->
                            if (!muxerStarted) {
                                trackIndex = localMuxer.addTrack(fmt)
                                localMuxer.start()
                                muxerStarted = true
                            }
                        },
                        getTrack = { trackIndex },
                        isStarted = { muxerStarted }
                    )
                } while (!submitted)
            }

            if (muxerStarted) { muxer.stop(); muxerStarted = false }
            muxer.release(); muxer = null
            codec.stop(); codec.release(); codec = null

            check(tmpFile.exists() && tmpFile.length() > 0L) { "Encoded MP4 file is empty" }
            finalFile.delete()
            check(tmpFile.renameTo(finalFile)) { "Failed to finalize MP4 file" }
            return "Exported H.264 MP4 (${w}x${h}, ${clampedDuration}s, ${finalFile.length() / 1024} KB): ${finalFile.absolutePath}"
        } catch (ce: CancellationException) {
            tmpFile.delete()
            throw ce
        } catch (t: Throwable) {
            tmpFile.delete()
            throw IllegalStateException("Android MP4 encoding failed: ${t.message ?: t::class.simpleName}", t)
        } finally {
            runCatching { if (muxerStarted) muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    private fun drainEncoder(
        codec: MediaCodec,
        muxer: MediaMuxer,
        bufferInfo: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        onTrack: (MediaFormat) -> Unit,
        getTrack: () -> Int,
        isStarted: () -> Boolean
    ) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 15_000L
        while (true) {
            if (cancelled.get()) throw CancellationException("Export cancelled")
            check(android.os.SystemClock.elapsedRealtime() < deadline) { "Video output stalled" }
            val outIdx = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) break
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> onTrack(codec.outputFormat)
                outIdx >= 0 -> {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0 && isStarted() && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(getTrack(), outBuf, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
    }

    private fun argbToNv12(argb: IntArray, w: Int, h: Int, out: ByteArray) {
        val frameSize = w * h
        var yIdx = 0
        var uvIdx = frameSize
        for (j in 0 until h) {
            for (i in 0 until w) {
                val c = argb[j * w + i]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                out[yIdx++] = y.coerceIn(0, 255).toByte()
                if ((j and 1) == 0 && (i and 1) == 0) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    out[uvIdx++] = u.coerceIn(0, 255).toByte()
                    out[uvIdx++] = v.coerceIn(0, 255).toByte()
                }
            }
        }
    }

    actual fun cancel() {
        cancelled.set(true)
    }
}
