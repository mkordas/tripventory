package io.tripventory.compose.motion.export

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Explicit opt-in. Exercises the installed codec, never personal data or an external destination. */
@SdkSuppress(minSdkVersion = 29)
class AndroidMotionDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun installedCodecContinuesInBackgroundAndCleansUpOnExplicitCancel() = runBlocking {
        val codecs = androidMotionCodecs()
        assumeTrue("No eligible 4K60 hardware codec, preview only", codecs.isNotEmpty())
        val encoder = AndroidMotionEncoder(context, codecs)
        val scratch = File(context.cacheDir, "motion-encoding")
        try {
            for ((p, codec) in codecs) {
                val job = MotionPhoneFixture.request(p)
                val video = File.createTempFile("device-test-", ".mp4", context.cacheDir)
                try {
                    AndroidMotionHost.setForeground(true)
                    var poster = false
                    var peak = 0L
                    val start = SystemClock.elapsedRealtime()
                    video.outputStream().use { out ->
                        val result = encoder.encode(job, { if (it.encodedFrames == 15) AndroidMotionHost.setForeground(false)
                            peak = maxOf(peak, Debug.getPss()) },
                            { out.write(it) }, { poster = it.decodeToString(1, 4) == "PNG" })
                        assertEquals(MotionLocalEncodeOutcome.Succeeded(job.jobRevision), result)
                    }
                    assertTrue(poster)
                    Log.i("MotionTest", "$codec ${p.id} ms=${SystemClock.elapsedRealtime() - start} bytes=${video.length()} peakPssKiB=$peak")
                    MotionPhoneFixture.checkFrames(context, job, video)
                    try {
                        encoder.encode(job, { if (it.encodedFrames == 15) throw CancellationException("explicit cancel") },
                            { fail("published cancelled video") }, { fail("published cancelled cover") })
                        fail("Explicit cancellation ignored")
                    } catch (_: CancellationException) {
                        assertTrue(scratch.listFiles()?.isEmpty() == true)
                    }
                } finally { video.delete() }
            }
        } finally { AndroidMotionHost.setForeground(false) }
    }

}
