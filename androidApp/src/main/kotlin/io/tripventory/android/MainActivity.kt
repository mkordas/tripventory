package io.tripventory.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.tripventory.android.BuildConfig
import io.tripventory.compose.App
import io.tripventory.compose.initializePlatformWebBaseUrl
import io.tripventory.compose.AndroidVoiceInput
import io.tripventory.compose.platform.AndroidStoryAudioHost
import io.tripventory.compose.platform.initAndroidOfflineStorage
import io.tripventory.compose.platformGoogleAuthProvider

class MainActivity : ComponentActivity() {
    private lateinit var locationRecorder: AndroidGpsLocationRecorder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initAndroidOfflineStorage(filesDir)
        AndroidVoiceInput.install(this)
        AndroidStoryAudioHost.install(this)
        locationRecorder = AndroidGpsLocationRecorder(this)
        val googleAuthProvider = platformGoogleAuthProvider(this, BuildConfig.GOOGLE_WEB_CLIENT_ID)
        initializePlatformWebBaseUrl(BuildConfig.TRIPVENTORY_WEB_BASE_URL.takeIf { it.isNotBlank() })
        setContent { App(googleAuthProvider = googleAuthProvider, locationRecorder = locationRecorder) }
    }
}
