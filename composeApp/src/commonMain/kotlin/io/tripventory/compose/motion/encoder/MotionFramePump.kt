package io.tripventory.compose.motion.encoder

import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlin.math.abs

/** One finite dequeue per call. A busy input cannot advance or draw the frame. */
internal interface MotionCodecStream {
    fun offer(frame: Int, ptsUs: Long, end: Boolean): Boolean
    fun drain(): MotionDrain
}

internal data class MotionDrain(val sampleUs: Long? = null, val end: Boolean = false)

/** Offline cadence is independent of wall time. No B-frame reordering or dropped/duplicated samples. */
internal class MotionFramePump(val profile: MotionOutputProfile, val frames: Int) {
    init {
        require(profile == MotionOutputProfile.NATIVE_STORY_9_16)
        require(frames in profile.minFrames..profile.maxFrames)
    }

    fun timeUs(index: Int): Long = index * 1_000_000L / profile.fps

    // Allow MP4 timebase quantisation (one 90 kHz tick and integer microsecond rounding).
    fun verifySample(index: Int, ptsUs: Long) {
        check(index in 0 until frames && ptsUs >= 0 && abs(ptsUs - timeUs(index)) <= 13)
    }

    fun run(
        stream: MotionCodecStream,
        checkActive: () -> Unit,
        elapsedMs: () -> Long,
        progress: (Int) -> Unit,
    ) {
        var sent = 0
        var written = 0
        var inputEnded = false
        var lastProgress = elapsedMs()
        while (true) {
            checkActive()
            val output = stream.drain()
            output.sampleUs?.let { pts ->
                check(written < sent)
                verifySample(written, pts)
                progress(++written)
                lastProgress = elapsedMs()
            }
            checkActive()
            if (output.end) {
                check(inputEnded && written == frames)
                return
            }
            if (!inputEnded && stream.offer(sent, timeUs(sent), sent == frames)) {
                if (sent == frames) inputEnded = true else sent++
                lastProgress = elapsedMs()
            }
            check(elapsedMs() - lastProgress < 15_000) { "Codec stalled" }
        }
    }
}

/** BT.709 studio range, opaque 8-bit RGB. Chroma uses a 2x2 box filter before subsampling. */
internal object MotionYuv420 {
    fun y(r: Int, g: Int, b: Int) = (16 + ((47 * r + 157 * g + 16 * b + 128) shr 8)).toByte()
    fun u(sumR: Int, sumG: Int, sumB: Int) =
        (128 + ((-26 * sumR - 87 * sumG + 113 * sumB + 512) shr 10)).coerceIn(16, 240).toByte()
    fun v(sumR: Int, sumG: Int, sumB: Int) =
        (128 + ((112 * sumR - 102 * sumG - 10 * sumB + 512) shr 10)).toByte()
}

/** Fail closed on unavailable measurements. Limits are guardrails for synthetic probes only. */
internal class MotionProbeBudget(pump: MotionFramePump) {
    // Twice target payload plus container overhead and a separate free-space reserve.
    val byteLimit = 2L * BIT_RATE * pump.frames / pump.profile.fps / 8 + 16 * MIB

    fun checkResources(
        severeThermal: Boolean,
        lowMemory: Boolean,
        memoryHeadroom: Long,
        pssKiB: Long,
        used: Long,
        free: Long,
    ) {
        check(!severeThermal) { "Thermal stop" }
        check(!lowMemory && memoryHeadroom > 128 * MIB && pssKiB in 1 until 512L * 1024) { "Memory stop" }
        check(used in 0..byteLimit && free >= byteLimit - used + 64 * MIB) { "Storage stop" }
    }

    companion object {
        const val BIT_RATE = 40_000_000
        private const val MIB = 1024L * 1024
    }
}
