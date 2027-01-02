package io.tripventory.android

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.io.PlatformTestStorageRegistry
import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.RoadTripPanel
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.platform.initAndroidOfflineStorage
import io.tripventory.shared.api.HistoricalRoadTripRequestDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.SessionCacheStorage
import java.lang.reflect.Proxy
import java.util.UUID
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real production Compose panel on an Android emulator with an explicitly synthetic trip, provider and backend.
 * Separately AndroidNativeGpsContinuityTest exercises the actual native service and OS provider;
 * the backend regression covers saving. These PNGs do not imply a physical drive or live backend.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class AndroidGpsRecordingUiEvidenceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun portraitActiveInterruptedAndResumed() = exercise("portrait", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)

    @Test
    fun landscapeActiveInterruptedAndResumed() = exercise("landscape", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)

    private fun exercise(label: String, requested: Int, orientation: Int) {
        assumeTrue("Explicit synthetic GPS opt-in only", InstrumentationRegistry.getArguments().getString("tripventoryGpsSyntheticEvidence") == "true")
        assertTrue("Disposable emulator required", Build.HARDWARE in setOf("ranchu", "goldfish"))
        rule.runOnUiThread { rule.activity.requestedOrientation = requested }
        rule.waitUntil(timeoutMillis = 15_000) { rule.activity.resources.configuration.orientation == orientation }
        rule.runOnUiThread { initAndroidOfflineStorage(rule.activity.filesDir) }
        val trip = RoadTripDto(
            id = "synthetic-gps", activityId = "synthetic-activity", title = "Synthetic test route",
            captureMode = "GPS_RECORDING", status = "RECORDING", rowVersion = 1L,
            createdAt = "2026-01-01T10:00:00Z", trackPointCount = 3L, lastSequenceNo = 2L,
        )
        val api = object : RoadTripApi {
            override suspend fun list() = listOf(trip)
            override suspend fun get(tripId: String) = trip
            override suspend fun searchCities(query: String) = emptyList<io.tripventory.shared.api.PlaceDto>()
            override suspend fun createHistorical(request: HistoricalRoadTripRequestDto): Nothing = error("Unexpected write")
            override suspend fun updateHistorical(tripId: String, request: HistoricalRoadTripRequestDto): Nothing = error("Unexpected write")
            override suspend fun startRecording(request: StartRoadTripRecordingRequestDto): Nothing = error("Must resume the existing recording")
            override suspend fun appendPoints(tripId: String, points: List<RoadTripTrackPointRequestDto>): Nothing = error("Fixture intentionally keeps samples queued")
            override suspend fun stopRecording(tripId: String): Nothing = error("Fixture does not commit a backend trip")
            override suspend fun uniqueContribution(tripId: String): Nothing = error("Unexpected read")
            override suspend fun delete(tripId: String): Unit = error("Unexpected delete")
            override suspend fun exportGpx(tripId: String): Nothing = error("Unexpected export")
            override suspend fun previewGpx(gpx: String): Nothing = error("Unexpected import")
        }
        // No real TravelDataApi requests are permitted in this isolated evidence fixture.
        val travelApi = Proxy.newProxyInstance(TravelDataApi::class.java.classLoader,
            arrayOf(TravelDataApi::class.java)) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args?.singleOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "SyntheticNoNetworkTravelApi"
                else -> error("Unexpected travel API: ${method.name}")
            }
        } as TravelDataApi
        val recorder = SyntheticRecorder()
        val account = "native-gps-evidence-${UUID.randomUUID()}"
        val outbox = OfflineOutbox(SessionCacheStorage(), account)
        val strings = UiStrings(UiLanguages.fromTag("en"))
        rule.setContent {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        RoadTripPanel(api, travelApi, recorder, outbox, accountNamespace = account, flushOfflineQueue = {})
                    }
                }
            }
        }
        rule.onNodeWithTag("road-trip-resume-record-button").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithTag("road-trip-resume-record-button").assertDoesNotExist()
        rule.runOnIdle { recorder.emit(4) }
        rule.onNodeWithTag("road-trip-record-card").performScrollTo()
        rule.onNodeWithText("Recording is active. Saved samples: 4").assertIsDisplayed()
        rule.onNodeWithTag("road-trip-stop-record-button").assertIsDisplayed()
        capture("active-$label")
        rule.onNodeWithTag("road-trip-points-synthetic-gps", useUnmergedTree = true).performScrollTo().assertIsDisplayed().assertTextEquals("GPS points saved: 4")
        rule.onNodeWithTag("road-trip-recording-pill", useUnmergedTree = true).assertIsDisplayed()
        capture("active-list-$label")

        rule.runOnIdle { recorder.interrupt() }
        rule.onNodeWithTag("road-trip-recording-pill", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("road-trip-record-card").performScrollTo()
        rule.onNodeWithTag("road-trip-resume-record-button").assertIsDisplayed()
        rule.onNode(hasText("GPS points saved: 4") and hasAnyAncestor(hasTestTag("road-trip-record-card")), useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("GPS is disabled. Enable location services to continue recording.").assertIsDisplayed()
        capture("interrupted-$label")
        rule.onNodeWithTag("road-trip-resume-record-button").performClick()
        rule.onNodeWithTag("road-trip-resume-record-button").assertDoesNotExist()
        rule.runOnIdle { recorder.emit(5) }
        rule.onNodeWithTag("road-trip-record-card").performScrollTo()
        rule.onNodeWithText("Recording is active. Saved samples: 5").assertIsDisplayed()
        rule.onNodeWithTag("road-trip-points-synthetic-gps", useUnmergedTree = true).performScrollTo().assertIsDisplayed().assertTextEquals("GPS points saved: 5")
        rule.onNodeWithTag("road-trip-recording-pill", useUnmergedTree = true).assertIsDisplayed()
        capture("resumed-list-$label")
        // Only the disposable synthetic namespace is removed.
        rule.runOnIdle { OfflineReadCache(namespace = account).clearAll() }
    }

    private fun capture(view: String) {
        rule.waitForIdle()
        val bitmap = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        try {
            PlatformTestStorageRegistry.getInstance().openOutputFile("tripventory-gps-synthetic-$view.png").use {
                assertTrue("Native full-screen PNG must be written", bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
    }

    private class SyntheticRecorder : DeviceLocationRecorder {
        private var samples: ((DeviceLocationSample) -> Unit)? = null
        private var errors: ((DeviceLocationError) -> Unit)? = null
        override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
            samples = onSample
            errors = onError
        }
        override fun stop() { samples = null; errors = null }
        fun emit(index: Int) = checkNotNull(samples)(DeviceLocationSample(
            clientSampleId = UUID.randomUUID().toString(), recordedAt = "2026-01-01T10:00:0${index}Z",
            latitude = 0.125 + index * 0.01, longitude = 0.125, accuracyMeters = 4.0, isMock = true,
        ))
        fun interrupt() = checkNotNull(errors)(DeviceLocationError.GPS_DISABLED)
    }
}
