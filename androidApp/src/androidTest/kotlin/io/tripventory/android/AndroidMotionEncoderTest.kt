package io.tripventory.android

import android.os.Build
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.tripventory.compose.motion.MotionForegroundState
import io.tripventory.compose.motion.encoder.AndroidMotionQualification
import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidMotionEncoderTest {
    @Test
    fun evenAdvertisedHardwareRemainsPreviewOnly() {
        assertTrue(AndroidMotionQualification.previewOnly())
    }

    /** Physical device only, explicitly requested. A missing candidate on the requested device fails. */
    @Test
    fun qualifySyntheticStory() {
        val seconds = InstrumentationRegistry.getArguments().getString("motionProbeSeconds")
        assumeTrue("Requires opt-in device qualification", seconds != null)
        check(Build.VERSION.SDK_INT >= 29)
        val frames = checkNotNull(seconds).toInt() * 60
        require(frames in listOf(600, 1800, 3600))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val scratch = File(context.cacheDir, "motion-avc-synthetic-probe.mp4")
        for (pause in listOf(false, true)) {
            val foreground = MotionForegroundState(true)
            var stopped = false
            try {
                AndroidMotionQualification.probe(context, frames, foreground, { stopped }) { written ->
                    assertEquals(1, written)
                    if (pause) {
                        foreground.update(false)
                        foreground.update(true)
                    } else {
                        stopped = true
                    }
                }
                fail("Expected interruption")
            } catch (_: CancellationException) {
                assertTrue(stopped || foreground.current.pauseGeneration == 1L)
            }
            assertFalse(scratch.exists())
        }
        var progress = 0
        val result = AndroidMotionQualification.probe(context, frames, MotionForegroundState(true), { false }) {
            assertEquals(++progress, it)
        }
        assertEquals(frames, progress)
        assertEquals(frames, result.frames)
        assertTrue(result.bytes > 0)
        assertTrue(result.peakSampledPssKiB > 0)
        assertTrue(result.maxChannelError <= 24)
        assertFalse(scratch.exists())
        instrumentation.sendStatus(0, Bundle().apply { putString("motionProbe", result.toString()) })
    }
}
