package io.tripventory.android

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationSample
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Explicit opt-in for a disposable emulator: real native GPS listener and
 * foreground service, synthetic OS-provider fixes, actual application navigation.
 * This intentionally does not claim that a real backend trip was created/saved.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class AndroidNativeGpsContinuityTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    @Suppress("DEPRECATION")
    fun syntheticProviderDeliversThreePointsAcrossRouteAndExplicitResume() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Explicit synthetic GPS opt-in only", args.getString("tripventoryGpsSyntheticEvidence") == "true")
        assertTrue("Synthetic GPS must run only on a disposable emulator", Build.HARDWARE in setOf("ranchu", "goldfish"))
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val samples = LinkedBlockingQueue<DeviceLocationSample>()
        val errors = LinkedBlockingQueue<DeviceLocationError>()
        val recorder = AndroidGpsLocationRecorder(rule.activity)
        val provider = LocationManager.GPS_PROVIDER
        var installed = false
        // Instrumentation runs under the target UID. This is the single
        // disposable app's mock-location capability, never a production grant.
        fun shell(command: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                .use { it.readBytes() }
        }
        fun foregroundRunning(): Boolean =
            activityManager.getRunningServices(Int.MAX_VALUE).any {
                it.service.className == RoadTripLocationService::class.java.name && it.foreground
            }
        fun startNative() {
            rule.runOnIdle { recorder.start("en", { samples.offer(it) }, { errors.offer(it) }) }
            rule.waitUntil(timeoutMillis = 15_000) { foregroundRunning() }
            rule.waitForIdle()
            assertTrue(AndroidLocationBus.sessions.hasCurrent())
        }
        fun stopNative() {
            rule.runOnIdle { recorder.stop() }
            rule.waitUntil(timeoutMillis = 15_000) { !foregroundRunning() }
            assertFalse(AndroidLocationBus.sessions.hasCurrent())
        }
        var previousFix = 0L
        fun issueFix(index: Int) {
            // The real service deliberately requests a 5s/10m cadence. Emit
            // distinct synthetic fixes at a valid cadence, not repeated retries.
            val remaining = previousFix + 5_200L - SystemClock.elapsedRealtime()
            if (previousFix != 0L && remaining > 0) SystemClock.sleep(remaining)
            previousFix = SystemClock.elapsedRealtime()
            manager.setTestProviderLocation(provider, Location(provider).apply {
                latitude = 0.125 + index * 0.01
                longitude = 0.125 + index * 0.01
                accuracy = 4f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            })
        }
        fun expectFix(index: Int): DeviceLocationSample {
            val sample = samples.poll(15, TimeUnit.SECONDS)
            assertNotNull("No real native callback for synthetic OS fix $index", sample)
            return checkNotNull(sample).also {
                assertTrue("The provider fix must remain identified as synthetic", it.isMock)
                assertEquals(0.125 + index * 0.01, it.latitude, 0.000001)
                assertEquals(0.125 + index * 0.01, it.longitude, 0.000001)
            }
        }

        assertFalse("Synthetic harness must not replace an existing recording", AndroidLocationBus.sessions.hasCurrent())
        assertFalse("Synthetic harness must not replace a running location service", foregroundRunning())
        try {
            automation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_COARSE_LOCATION)
            automation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
            shell("cmd appops set ${context.packageName} android:mock_location allow")
            manager.addTestProvider(provider, false, false, false, false,
                true, true, true, Criteria.POWER_HIGH, Criteria.ACCURACY_FINE)
            installed = true
            manager.setTestProviderEnabled(provider, true)
            assertTrue(manager.isProviderEnabled(provider))
            rule.onNodeWithTag("navigation-road_trips").performClick()
            rule.onNodeWithTag("navigation-road_trips").assertIsSelected()
            startNative()
            issueFix(1)
            val first = expectFix(1)

            rule.onNodeWithTag("navigation-flights").performClick()
            rule.onNodeWithTag("navigation-flights").assertIsSelected()
            assertTrue("Leaving the route must not destroy the foreground service", foregroundRunning())
            issueFix(2)
            val second = expectFix(2)

            // Actual OS provider interruption, not an injected bus error.
            manager.setTestProviderEnabled(provider, false)
            assertEquals(DeviceLocationError.GPS_DISABLED, errors.poll(15, TimeUnit.SECONDS))
            stopNative()
            manager.setTestProviderEnabled(provider, true)
            assertTrue(manager.isProviderEnabled(provider))
            // Explicit Resume: no automatic re-arming on provider enable.
            assertFalse(foregroundRunning())
            assertFalse(AndroidLocationBus.sessions.hasCurrent())
            startNative()
            issueFix(3)
            val third = expectFix(3)
            assertEquals(3, setOf(first.clientSampleId, second.clientSampleId, third.clientSampleId).size)
            assertTrue(first.recordedAt < second.recordedAt && second.recordedAt < third.recordedAt)

            stopNative()
            issueFix(4)
            assertNull("Stop must not deliver another synthetic provider callback", samples.poll(6, TimeUnit.SECONDS))
            assertNull("No unexpected native GPS error", errors.poll())
        } finally {
            rule.runOnIdle { recorder.stop() }
            if (installed) {
                try { manager.removeTestProvider(provider) }
                finally { shell("cmd appops set ${context.packageName} android:mock_location default") }
            } else {
                shell("cmd appops set ${context.packageName} android:mock_location default")
            }
        }
    }
}
