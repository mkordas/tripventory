package io.tripventory.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.window.ComposeViewport
import com.russhwolf.settings.Settings
import io.tripventory.compose.achievements.LocalOfflineTrophies
import io.tripventory.compose.resources.offlineTrophies
import io.tripventory.compose.explore.BrowserExploreSearchEditor
import io.tripventory.compose.explore.LocalExploreWebSearchEditor
import io.tripventory.compose.explore.map.OsmBasemapRuntime
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.w3c.dom.HTMLElement

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => parseFloat(getComputedStyle(document.documentElement).fontSize) / 16 || 1")
private external fun preferredBrowserFontScale(): Double

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("(name) => performance.mark(name)")
private external fun markStartup(name: String)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { performance.mark('tv:first-compose-frame'); window.dispatchEvent(new Event('tripventory-startup-finished')); }")
private external fun finishStartup()

/** Web-only, runtime-injected CARTO key (TV-888); absent on every deployment that has not enabled it. */
@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => (typeof window.TRIPVENTORY_MAP_TILE_KEY === 'string' ? window.TRIPVENTORY_MAP_TILE_KEY : '')")
private external fun mapTileKey(): String

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { window.dispatchEvent(new Event('tripventory-startup-failed')); }")
private external fun failStartup()

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    markStartup("tv:wasm-main")
    OfflineMode.browserOnline(window.navigator.onLine)
    window.addEventListener("offline", { OfflineMode.browserOnline(false) })
    window.addEventListener("online", { OfflineMode.browserOnline(true) })
    OsmBasemapRuntime.configure(mapTileKey())
    val preferredLanguage = Settings().getStringOrNull("tripventory.ui.language") ?: UiLanguages.SYSTEM
    val initialLanguage = UiLanguages.fromCode(preferredLanguage, platformLanguageTag())
    MainScope().launch {
        try {
            // Independent I/O, but still gate the first composition on all three.
            // Do not create the app's cache consumers before storage is prepared.
            coroutineScope {
                launch {
                    OfflineStorageProvider.prepare(previewAccountNamespace(platformApiBaseUrl()))
                    markStartup("tv:storage-ready")
                }
                launch {
                    UiStrings.ensureLoaded(initialLanguage)
                    markStartup("tv:ui-strings-ready")
                }
                launch {
                    TerritoryNames.ensureLoaded(initialLanguage)
                    markStartup("tv:territories-ready")
                }
            }
            val container = document.getElementById("tripventory-app") as HTMLElement
            // Removing the old compose-component disposes its window via disconnectedCallback.
            // Recreate Skia resources without re-running storage setup or navigating.
            fun mount() {
                ComposeViewport(container) {
                    val drawn = remember { CompletableDeferred<Unit>() }
                    Box(
                        modifier = Modifier.drawWithContent {
                            drawContent()
                            if (!drawn.isCompleted && size.width > 0 && size.height > 0) drawn.complete(Unit)
                        },
                        propagateMinConstraints = true,
                    ) {
                        CompositionLocalProvider(
                            LocalDensity provides Density(
                                LocalDensity.current.density,
                                maxOf(LocalDensity.current.fontScale, preferredBrowserFontScale().toFloat()),
                            ),
                            LocalExploreWebSearchEditor provides BrowserExploreSearchEditor,
                            LocalOfflineTrophies provides offlineTrophies,
                        ) {
                            App(googleAuthProvider = remember { platformGoogleAuthProvider() })
                        }
                    }
                    LaunchedEffect(drawn) {
                        drawn.await()
                        withFrameNanos { }
                        finishStartup()
                    }
                }
            }
            window.addEventListener("tripventory-recreate-viewport", {
                if (container.childElementCount == 0) mount()
            })
            mount()
        } catch (failure: Throwable) {
            failStartup()
            throw failure
        }
    }
}
