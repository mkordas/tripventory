package io.tripventory.android

import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.tripventory.compose.motion.MotionForegroundState
import io.tripventory.compose.motion.encoder.AndroidMotionQualification
import io.tripventory.compose.motion.encoder.AndroidMotionMeasurements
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

    // Use the blank Activity supplied by ui-test-manifest. Never load a signed-in Wrapped screen.
    private fun ActivityScenario<ComponentActivity>.observeForeground(): MotionForegroundState {
        val foreground = MotionForegroundState(false)
        onActivity { activity ->
            activity.lifecycle.addObserver(LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> foreground.update(true)
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> foreground.update(false)
                    else -> Unit
                }
            })
        }
        check(foreground.current.inForeground)
        return foreground
    }

    private fun ActivityScenario<ComponentActivity>.stopAndResume(foreground: MotionForegroundState) {
        val before = foreground.current.pauseGeneration
        moveToState(Lifecycle.State.CREATED)
        assertFalse(foreground.current.inForeground)
        moveToState(Lifecycle.State.RESUMED)
        assertTrue(foreground.current.inForeground)
        assertFalse(foreground.canAdvance(before))
    }

    @Test
    fun activityPauseIsStickyEvenWithoutAnEncoder() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.stopAndResume(scenario.observeForeground())
        }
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
        val result = ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.runProbe(context, frames)
        }
        instrumentation.sendStatus(0, Bundle().apply { putString("motionProbe", result.toString()) })
    }

    @RequiresApi(29)
    private fun ActivityScenario<ComponentActivity>.runProbe(context: Context, frames: Int): AndroidMotionMeasurements {
        val scratch = File(context.cacheDir, "motion-avc-synthetic-probe.mp4")
        val foreground = observeForeground()
        for (pause in listOf(false, true)) {
            var stopped = false
            try {
                AndroidMotionQualification.probe(context, frames, foreground, { stopped }) { written ->
                    assertEquals(1, written)
                    if (pause) {
                        stopAndResume(foreground)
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
        val result = AndroidMotionQualification.probe(context, frames, foreground, { false }) {
            assertEquals(++progress, it)
        }
        assertEquals(frames, progress)
        assertEquals(frames, result.frames)
        assertTrue(result.bytes > 0)
        assertTrue(result.peakSampledPssKiB > 0)
        assertTrue(result.maxChannelError <= 24)
        assertFalse(scratch.exists())
        return result
    }
}
