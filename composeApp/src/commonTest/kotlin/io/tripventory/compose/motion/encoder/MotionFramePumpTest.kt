package io.tripventory.compose.motion.encoder

import io.tripventory.compose.motion.MotionForegroundState
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException

class MotionFramePumpTest {
    private val profile = MotionOutputProfile.NATIVE_STORY_9_16
    private val pump = MotionFramePump(profile, 600)

    @Test
    fun exactProfileAndRationalCadenceOnly() {
        for (invalid in listOf(profile.copy(silent = false), profile.copy(fps = 30), profile.copy(width = 1080),
            MotionOutputProfile.NATIVE_PORTRAIT_4_5)) {
            assertFailsWith<IllegalArgumentException> { MotionFramePump(invalid, 600) }
        }
        for (size in listOf(599, 3601)) {
            assertFailsWith<IllegalArgumentException> { MotionFramePump(profile, size) }
        }
        assertEquals(16_666L, pump.timeUs(1))
        assertEquals(33_333L, pump.timeUs(2))
        assertEquals(59_983_333L, MotionFramePump(profile, 3600).timeUs(3599))
        pump.verifySample(1, 16_679)
        for (bad in listOf(-1L, 0L, 16_680L, 33_333L)) {
            assertFailsWith<IllegalStateException> { pump.verifySample(1, bad) }
        }
    }

    private class Backpressured : MotionCodecStream {
        var inputs = 0
        var blocked = true
        var eos = false
        var pending: Long? = null
        override fun offer(frame: Int, ptsUs: Long, end: Boolean): Boolean {
            assertFalse(eos)
            assertEquals(inputs, frame)
            assertEquals(frame * 1_000_000L / 60, ptsUs)
            blocked = !blocked
            if (!blocked || pending != null) return false
            eos = end
            if (!end) {
                inputs++
                pending = ptsUs
            }
            return true
        }
        override fun drain() = MotionDrain(pending, eos).also { pending = null }
    }

    @Test
    fun drainsUnderBackpressureAndReportsWrittenFramesOnly() {
        val codec = Backpressured()
        var written = 0
        pump.run(codec, {}, { 0 }) { assertEquals(++written, it) }
        assertTrue(codec.eos)
        assertEquals(600, written)
        assertEquals(written, codec.inputs)
    }

    @Test
    fun pauseResumeDuringProgressIsStickyAndNoNextFrameIsRead() {
        val foreground = MotionForegroundState(true)
        val codec = Backpressured()
        assertFailsWith<CancellationException> {
            pump.run(codec, { if (!foreground.canAdvance(0)) throw CancellationException("paused") }, { 0 }) {
                foreground.update(false)
                foreground.update(true)
            }
        }
        assertEquals(1, codec.inputs)
        assertFalse(codec.eos)
    }

    @Test
    fun stalledPrematureAndTruncatedStreamsFailClosed() {
        for (early in listOf(true, false, null)) {
            var clock = 0L
            var ended = false
            val codec = object : MotionCodecStream {
                override fun offer(frame: Int, ptsUs: Long, end: Boolean): Boolean {
                    ended = end
                    return early == false
                }
                override fun drain() = MotionDrain(end = early == true || ended)
            }
            assertFailsWith<IllegalStateException> { pump.run(codec, {}, { clock += 1000; clock }, {}) }
        }
    }

    @Test
    fun limitedRangeBlackWhiteRedAndNeutralChroma() {
        assertEquals(16, MotionYuv420.y(0, 0, 0).toInt())
        assertEquals(235, MotionYuv420.y(255, 255, 255).toInt() and 255)
        assertEquals(63, MotionYuv420.y(255, 0, 0).toInt())
        assertEquals(102, MotionYuv420.u(1020, 0, 0).toInt())
        assertEquals(240, MotionYuv420.v(1020, 0, 0).toInt() and 255)
        assertEquals(128, MotionYuv420.u(510, 510, 510).toInt() and 255)
        assertEquals(128, MotionYuv420.v(510, 510, 510).toInt() and 255)
    }

    @Test
    fun rejectsInsufficientDiskMemoryAndThermalLimitsBeforeMoreInput() {
        val budget = MotionProbeBudget(pump)
        val mib = 1024L * 1024
        assertEquals(100_000_000 + 16 * mib, budget.byteLimit)
        fun checkProbe(
            hot: Boolean = false, low: Boolean = false, headroom: Long = 129 * mib,
            pss: Long = 512 * 1024 - 1L, used: Long = budget.byteLimit, free: Long = 64 * mib,
        ) = budget.checkResources(hot, low, headroom, pss, used, free)
        checkProbe()
        checkProbe(used = 0, free = budget.byteLimit + 64 * mib)
        assertFailsWith<IllegalStateException> { checkProbe(hot = true) }
        assertFailsWith<IllegalStateException> { checkProbe(low = true) }
        assertFailsWith<IllegalStateException> { checkProbe(headroom = 128 * mib) }
        assertFailsWith<IllegalStateException> { checkProbe(pss = 0) }
        assertFailsWith<IllegalStateException> { checkProbe(pss = 512L * 1024) }
        assertFailsWith<IllegalStateException> { checkProbe(used = budget.byteLimit + 1) }
        assertFailsWith<IllegalStateException> { checkProbe(free = 64 * mib - 1) }
        assertFailsWith<IllegalStateException> { checkProbe(used = 0) }
    }
}
