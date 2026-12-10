package io.tripventory.compose

import androidx.compose.ui.window.ComposeUIViewController
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.runBlocking
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController {
    // Opens Application Support files (a local directory create), so the first screen already uses them.
    runBlocking { OfflineStorageProvider.prepare() }
    return ComposeUIViewController {
        App(
            googleAuthProvider = platformGoogleAuthProvider(),
            locationRecorder = IosDeviceLocationRecorder()
        )
    }
}
