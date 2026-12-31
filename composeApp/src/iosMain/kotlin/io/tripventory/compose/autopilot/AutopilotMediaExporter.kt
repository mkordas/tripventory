package io.tripventory.compose.autopilot

import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.LocalPrivacyZone
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFoundation.AVAssetWriter
import platform.AVFoundation.AVAssetWriterInput
import platform.AVFoundation.AVAssetWriterInputPixelBufferAdaptor
import platform.AVFoundation.AVFileTypeMPEG4
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVVideoCodecKey
import platform.AVFoundation.AVVideoCodecTypeH264
import platform.AVFoundation.AVVideoHeightKey
import platform.AVFoundation.AVVideoWidthKey
import platform.CoreMedia.CMTimeMake
import platform.CoreVideo.CVPixelBufferCreate
import platform.CoreVideo.CVPixelBufferGetBaseAddress
import platform.CoreVideo.CVPixelBufferGetBytesPerRow
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferRefVar
import platform.CoreVideo.CVPixelBufferRelease
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVPixelFormatType_32ARGB
import platform.CoreVideo.kCVReturnSuccess
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.posix.fopen
import platform.posix.fwrite
import platform.posix.fclose
import platform.posix.rename
import platform.AVFoundation.AVAssetWriterStatusCompleted
import platform.AVFoundation.AVAssetWriterStatusWriting
import platform.Foundation.NSURL
import platform.posix.uint8_tVar
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume

/**
 * iOS real media exporter (R09 / AP14):
 * - When `durationSeconds <= 0` or `style == "POSTER"`, renders a metadata-free PNG poster.
 * - Otherwise encodes a real H.264 `.mp4` reel via [AVAssetWriter] + [AVAssetWriterInputPixelBufferAdaptor].
 *   Reports honest failure if encoder setup fails; never labels a PNG as an MP4 video.
 */
actual object AutopilotMediaExporter {
    @Volatile private var cancelled = false

    @OptIn(ExperimentalForeignApi::class)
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
        cancelled = false
        val (rawW, rawH) = AutopilotFrameRenderer.dimensionsFor(aspectRatio)
        val w = rawW and -2
        val h = rawH and -2
        val safeRatio = aspectRatio.replace(':', 'x')

        if (durationSeconds <= 0 || style.equals("POSTER", ignoreCase = true)) {
            val px = AutopilotFrameRenderer.renderFrame(w, h, 1f, title, segments, samples, discoveries, style, privacyZones)
            if (cancelled) throw CancellationException("Export cancelled")
            val png = AutopilotPngEncoder.encodeArgb(w, h, px)
            check(png.isNotEmpty())
            val path = "${NSTemporaryDirectory()}tripventory-$safeRatio-poster.png"
            val temp = "$path.tmp"
            try {
                val file = checkNotNull(fopen(temp, "wb"))
                val written = try {
                    png.usePinned { fwrite(it.addressOf(0), 1uL, png.size.toULong(), file) }
                } finally {
                    check(fclose(file) == 0)
                }
                check(written == png.size.toULong() && rename(temp, path) == 0)
            } finally {
                NSFileManager.defaultManager.removeItemAtPath(temp, null)
            }
            return "Exported PNG poster · tripventory-$safeRatio-poster.png (${w}x${h}, ${png.size / 1024} KB)"
        }

        val fps = 15
        val clampedDuration = durationSeconds.coerceIn(1, 60)
        val totalFrames = clampedDuration * fps
        val outPath = "${NSTemporaryDirectory()}tripventory-$safeRatio-${clampedDuration}s.mp4"
        val fm = NSFileManager.defaultManager
        if (fm.fileExistsAtPath(outPath)) fm.removeItemAtPath(outPath, null)
        val outUrl = NSURL.fileURLWithPath(outPath)

        val writer = AVAssetWriter(uRL = outUrl, fileType = AVFileTypeMPEG4, error = null)
        val settings: Map<Any?, *> = mapOf(
            AVVideoCodecKey to AVVideoCodecTypeH264,
            AVVideoWidthKey to NSNumber(int = w),
            AVVideoHeightKey to NSNumber(int = h)
        )
        val input = AVAssetWriterInput(mediaType = AVMediaTypeVideo, outputSettings = settings)
        input.expectsMediaDataInRealTime = false
        val adaptor = AVAssetWriterInputPixelBufferAdaptor(
            assetWriterInput = input,
            sourcePixelBufferAttributes = null
        )
        check(writer.canAddInput(input)) { "AVAssetWriter cannot add H.264 video input" }
        writer.addInput(input)
        check(writer.startWriting()) { "AVAssetWriter failed to start writing" }
        writer.startSessionAtSourceTime(CMTimeMake(value = 0L, timescale = fps))

        for (frameIdx in 0 until totalFrames) {
            if (cancelled) {
                writer.cancelWriting()
                fm.removeItemAtPath(outPath, null)
                throw CancellationException("Export cancelled")
            }
            val waiting = kotlin.time.TimeSource.Monotonic.markNow()
            while (!input.readyForMoreMediaData) {
                if (cancelled || waiting.elapsedNow().inWholeSeconds >= 15 || writer.status != AVAssetWriterStatusWriting) {
                    writer.cancelWriting()
                    fm.removeItemAtPath(outPath, null)
                    if (cancelled) throw CancellationException("Export cancelled")
                    error("Video writer stalled")
                }
                kotlinx.coroutines.delay(5)
            }
            val fraction = if (totalFrames <= 1) 1f else frameIdx.toFloat() / (totalFrames - 1).toFloat()
            val argb = AutopilotFrameRenderer.renderFrame(w, h, fraction, title, segments, samples, discoveries, style, privacyZones)
            val appended = memScoped {
                val pbVar = alloc<CVPixelBufferRefVar>()
                val status = CVPixelBufferCreate(
                    allocator = null,
                    width = w.toULong(),
                    height = h.toULong(),
                    pixelFormatType = kCVPixelFormatType_32ARGB,
                    pixelBufferAttributes = null,
                    pixelBufferOut = pbVar.ptr
                )
                if (status != kCVReturnSuccess || pbVar.value == null) return@memScoped false
                val pb = pbVar.value!!
                CVPixelBufferLockBaseAddress(pb, 0uL)
                val base: CPointer<uint8_tVar>? = CVPixelBufferGetBaseAddress(pb)?.reinterpret()
                val stride = CVPixelBufferGetBytesPerRow(pb).toInt()
                if (base != null) {
                    for (y in 0 until h) {
                        val rowOff = y * stride
                        val pxOff = y * w
                        for (x in 0 until w) {
                            val c = argb[pxOff + x]
                            val p = rowOff + x * 4
                            base[p] = ((c ushr 24) and 0xFF).toUByte()
                            base[p + 1] = ((c ushr 16) and 0xFF).toUByte()
                            base[p + 2] = ((c ushr 8) and 0xFF).toUByte()
                            base[p + 3] = (c and 0xFF).toUByte()
                        }
                    }
                }
                CVPixelBufferUnlockBaseAddress(pb, 0uL)
                val ok = adaptor.appendPixelBuffer(pb, withPresentationTime = CMTimeMake(value = frameIdx.toLong(), timescale = fps))
                CVPixelBufferRelease(pb)
                ok
            }
            check(appended) { "Failed appending frame $frameIdx to AVAssetWriter" }
        }

        input.markAsFinished()
        suspendCancellableCoroutine<Unit> { cont ->
            writer.finishWritingWithCompletionHandler {
                if (cont.isActive) cont.resume(Unit)
            }
        }
        check(writer.status == AVAssetWriterStatusCompleted && fm.fileExistsAtPath(outPath) &&
            (fm.attributesOfItemAtPath(outPath, null)?.get(platform.Foundation.NSFileSize) as? NSNumber)?.longLongValue?.let { it > 0L } == true) { "Encoded iOS MP4 output is missing or empty" }
        return "Exported H.264 MP4 · tripventory-$safeRatio-${clampedDuration}s.mp4 (${w}x${h}, ${clampedDuration}s)"
    }

    actual fun cancel() {
        cancelled = true
    }
}
