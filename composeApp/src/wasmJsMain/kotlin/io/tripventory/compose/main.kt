package io.tripventory.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import com.russhwolf.settings.Settings
import io.tripventory.compose.explore.BrowserExploreSearchEditor
import io.tripventory.compose.explore.LocalExploreWebSearchEditor
import io.tripventory.compose.explore.map.OsmBasemapRuntime
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.browser.document
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.w3c.dom.HTMLElement

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("(name) => performance.mark(name)")
private external fun markStartup(name: String)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { performance.mark('tv:first-compose-frame'); document.getElementById('tripventory-startup')?.remove(); window.dispatchEvent(new Event('tripventory-startup-finished')); }")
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
            ComposeViewport(document.getElementById("tripventory-app") as HTMLElement) {
                CompositionLocalProvider(LocalExploreWebSearchEditor provides BrowserExploreSearchEditor) {
                    App(googleAuthProvider = platformGoogleAuthProvider())
                }
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    withFrameNanos { }
                    finishStartup()
                }
            }
        } catch (failure: Throwable) {
            failStartup()
            throw failure
        }
    }
}
