package io.tripventory.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.tripventory.android.BuildConfig
import io.tripventory.compose.App
import io.tripventory.compose.motion.export.AndroidMotionHost
import io.tripventory.compose.initializePlatformWebBaseUrl
import io.tripventory.compose.AndroidVoiceInput
import io.tripventory.compose.platform.AndroidFlightShareHost
import io.tripventory.compose.explore.map.setAndroidOfflineMapsForeground
import io.tripventory.compose.platform.AndroidStoryAudioHost
import io.tripventory.compose.platform.FlightDeepLinkBridge
import io.tripventory.compose.platformGoogleAuthProvider

class MainActivity : ComponentActivity() {
    private lateinit var locationRecorder: AndroidGpsLocationRecorder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidTravelMode.install(this) // also opens the offline store
        AndroidVoiceInput.install(this)
        installPulseReminders(this)
        installFlightAlerts(this)
        AndroidStoryAudioHost.install(this)
        AndroidMotionHost.install(this)
        AndroidFlightShareHost.install(this)
        FlightDeepLinkBridge.handleIncomingUrl(intent?.dataString)
        locationRecorder = AndroidGpsLocationRecorder(this)
        val googleAuthProvider = platformGoogleAuthProvider(this, BuildConfig.GOOGLE_WEB_CLIENT_ID)
        initializePlatformWebBaseUrl(BuildConfig.TRIPVENTORY_WEB_BASE_URL.takeIf { it.isNotBlank() })
        setContent { App(googleAuthProvider = googleAuthProvider, locationRecorder = locationRecorder) }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        FlightDeepLinkBridge.handleIncomingUrl(intent.dataString)
    }

    override fun onStart() {
        super.onStart()
        AndroidMotionHost.setForeground(true)
        io.tripventory.compose.platform.FlightNearbyLifecycleBridge.onForegrounded()
        AndroidTravelMode.onActivityStart(this)
    }

    override fun onResume() {
        super.onResume()
        setAndroidOfflineMapsForeground(true)
    }

    override fun onPause() {
        setAndroidOfflineMapsForeground(false)
        super.onPause()
    }

    override fun onStop() {
        AndroidMotionHost.setForeground(false)
        AndroidFlightShareHost.onActivityStop()
        AndroidTravelMode.onActivityStop()
        super.onStop()
    }

    @Deprecated("Deprecated by Android")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        AndroidTravelMode.onPermissionsResult(requestCode)
    }
}
