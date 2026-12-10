package io.tripventory.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.tripventory.android.BuildConfig
import io.tripventory.compose.App
import io.tripventory.compose.platformGoogleAuthProvider
import io.tripventory.shared.offline.store.OfflineStorageProvider
import io.tripventory.shared.offline.store.PlatformBlobStorage
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    private lateinit var locationRecorder: AndroidGpsLocationRecorder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // App-private files: lifts the SharedPreferences-sized limit on the offline cache. Opening only creates a folder.
        PlatformBlobStorage.rootDirectory = filesDir
        runBlocking { OfflineStorageProvider.prepare() }
        locationRecorder = AndroidGpsLocationRecorder(this)
        val googleAuthProvider = platformGoogleAuthProvider(this, BuildConfig.GOOGLE_WEB_CLIENT_ID)
        setContent { App(googleAuthProvider = googleAuthProvider, locationRecorder = locationRecorder) }
    }
}
