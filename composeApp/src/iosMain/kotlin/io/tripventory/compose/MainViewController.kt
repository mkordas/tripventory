package io.tripventory.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.ComposeUIViewController
import io.tripventory.compose.motion.MobileVectorPlaybackSmokeHost
import io.tripventory.compose.mappamundi.MappaNativeSmokeHost
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSBundle
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIViewController

fun MainViewController(): UIViewController {
    // Opens Application Support files (a local directory create), so the first screen already uses them.
    runBlocking { OfflineStorageProvider.prepare() }
    initializePlatformWebBaseUrl(NSBundle.mainBundle.objectForInfoDictionaryKey("TRIPVENTORY_WEB_BASE_URL")?.toString())
    return ComposeUIViewController {
        val locationRecorder = remember { IosDeviceLocationRecorder() }
        DisposableEffect(locationRecorder) { onDispose { locationRecorder.stop() } }
        App(
            googleAuthProvider = platformGoogleAuthProvider(),
            locationRecorder = locationRecorder
        )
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

/** Only reachable from the Debug launcher. */
fun FlightRadarSmokeViewController(): UIViewController = ComposeUIViewController {
    val native = LocalDensity.current
    val large = remember { NSUserDefaults.standardUserDefaults.boolForKey("RadarTestLargeText") }
    val density = if (large) Density(native.density, fontScale = 2f) else native
    CompositionLocalProvider(LocalDensity provides density) { FlightRadarSmokeHost() }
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
