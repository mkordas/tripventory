package io.tripventory.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.uikit.OnFocusBehavior
import androidx.compose.ui.window.ComposeUIViewController
import io.tripventory.compose.motion.MobileVectorPlaybackSmokeHost
import io.tripventory.compose.mappamundi.MappaNativeSmokeHost
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSBundle
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController {
    // Opens Application Support files (a local directory create), so the first screen already uses them.
    runBlocking { OfflineStorageProvider.prepare() }
    initializePlatformWebBaseUrl(NSBundle.mainBundle.objectForInfoDictionaryKey("TRIPVENTORY_WEB_BASE_URL")?.toString())
    // Resize the available Compose viewport for the real IME instead of
    // translating the whole scene (including the status-bar-safe shell).
    return ComposeUIViewController(configure = { onFocusBehavior = OnFocusBehavior.DoNothing }) {
        val locationRecorder = remember { IosDeviceLocationRecorder() }
        DisposableEffect(locationRecorder) { onDispose { locationRecorder.stop() } }
        CompositionLocalProvider(LocalRootHandlesImeInsets provides true) {
            Box(Modifier.fillMaxSize().imePadding()) {
                App(
                    googleAuthProvider = platformGoogleAuthProvider(),
                    locationRecorder = locationRecorder
                )
            }
        }
    }
}

/** The Swift launcher exposes this only to Debug UI tests. */
fun OsmBasemapSmokeViewController(): UIViewController = ComposeUIViewController {
    io.tripventory.compose.explore.map.OsmBasemapSmokeHost()
}

/** Debug/simulator smoke entry point for TV-541 live v1/v2 vector playback verification. */
fun MobileMotionPlaybackSmokeViewController(): UIViewController = ComposeUIViewController {
    MobileVectorPlaybackSmokeHost()
}

/** Actual product panels with synthetic data; Swift exposes them only on Debug simulator. */
fun NativeTravelFilmExportSmokeViewController(): UIViewController = ComposeUIViewController {
    io.tripventory.compose.motion.export.NativeMotionProductSmokeHost(wrapped = false)
}

fun NativeWrappedExportSmokeViewController(): UIViewController = ComposeUIViewController {
    io.tripventory.compose.motion.export.NativeMotionProductSmokeHost(wrapped = true)
}

/** Debug/simulator smoke entry point for TV-386 200% shared Mappa layout. */
fun MappaNativeSmokeViewController(): UIViewController = ComposeUIViewController {
    MappaNativeSmokeHost()
}
