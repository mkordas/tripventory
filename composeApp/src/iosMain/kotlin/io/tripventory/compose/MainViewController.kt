package io.tripventory.compose

import androidx.compose.ui.window.ComposeUIViewController

fun MainViewController() = ComposeUIViewController {
    App(
        googleAuthProvider = platformGoogleAuthProvider(),
        locationRecorder = IosDeviceLocationRecorder()
    )
}
