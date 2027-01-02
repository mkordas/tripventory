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
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.atlas_flags
import io.tripventory.compose.resources.offlineTrophies
import io.tripventory.compose.explore.LocalPlaceFlagFont
import org.jetbrains.compose.resources.preloadFont
import io.tripventory.compose.explore.BrowserExploreSearchEditor
import io.tripventory.compose.explore.LocalExploreWebSearchEditor
import io.tripventory.compose.explore.map.OsmBasemapRuntime
import io.tripventory.compose.explore.map.LocalSyntheticEarthFixture
import io.tripventory.compose.explore.map.LocalSyntheticRegionSource
import io.tripventory.compose.explore.map.OfflineTileSource
import io.tripventory.compose.explore.map.TileFetchResult
import io.tripventory.compose.explore.map.SyntheticPack
import io.tripventory.compose.explore.map.syntheticRegionSource
import io.tripventory.compose.explore.map.SyntheticEarthFixture
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.LocalMapPinchRegion
import io.tripventory.compose.map.browserMapPinchRegion
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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

// Evidence-only local texture injection. The runtime cannot name a provider, URL, key, or registry selection.
@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { const f=window.TRIPVENTORY_SYNTHETIC_EARTH; return (['localhost','127.0.0.1','[::1]'].includes(location.hostname) && f?.marker === 'TV-1229-SYNTHETIC' && typeof f.jpeg === 'string' && f.jpeg.length <= 174764) ? f.jpeg : ''; }")
private external fun syntheticEarthJpeg(): String

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => window.TRIPVENTORY_SYNTHETIC_EARTH?.expired === true")
private external fun syntheticEarthExpired(): Boolean

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => window.TRIPVENTORY_SYNTHETIC_EARTH?.mode === 'failed'")
private external fun syntheticEarthFailed(): Boolean

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => window.TRIPVENTORY_SYNTHETIC_EARTH?.mode === 'partial'")
private external fun syntheticEarthPartial(): Boolean

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => window.TRIPVENTORY_SYNTHETIC_EARTH?.mode === 'misaligned'")
private external fun syntheticEarthMisaligned(): Boolean

// Evidence-only maps for saved countries, on the same loopback terms: generated pixels, no provider, no URL.
@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { const f=window.TRIPVENTORY_SYNTHETIC_REGIONS; return (['localhost','127.0.0.1','[::1]'].includes(location.hostname) && f?.marker === 'TV-834-SYNTHETIC' && typeof f.image === 'string' && f.image.length <= 87382) ? f.image : ''; }")
private external fun syntheticRegionImage(): String

/** 'ok' while the loopback test grants requests, then its selected synthetic outcome. */
@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { const f=window.TRIPVENTORY_SYNTHETIC_REGIONS; if (f.remaining > 0) { f.remaining--; return 'ok'; } return f.then === 'hold' ? 'hold' : f.then === 'relay-paused' ? 'relay-paused' : 'fail'; }")
private external fun takeSyntheticRegionTile(): String

@OptIn(ExperimentalEncodingApi::class)
private fun localRegionEvidenceSource(): OfflineTileSource? {
    val image = syntheticRegionImage().takeIf { it.isNotEmpty() }
        ?.let { runCatching { Base64.decode(it) }.getOrNull() } ?: return null
    val packs = listOf(
        SyntheticPack("GHA", west = -6.0, south = 2.0, east = 4.0, north = 13.0, cities = listOf("Accra", "Kumasi", "Tamale", "Tema")) { image },
        SyntheticPack("DEU", west = 5.9, south = 47.3, east = 15.0, north = 55.0, maxZoom = 6, cities = listOf("Berlin", "Hamburg")) { image },
        SyntheticPack("SGP", west = 103.6, south = 1.2, east = 104.0, north = 1.5, maxZoom = 9) { image },
        SyntheticPack("PRT", west = -9.5, south = 37.0, east = -6.2, north = 42.1, maxZoom = 6) { image },
        SyntheticPack("JPN", west = 129.0, south = 31.0, east = 145.8, north = 45.5, maxZoom = 6) { image },
        SyntheticPack("NOR", west = 4.6, south = 58.0, east = 31.0, north = 71.2, maxZoom = 5) { image },
    )
    return syntheticRegionSource(Clock.System.now(), packs, batchBytes = 4 * image.size) { _, _, bytes ->
        var turn = takeSyntheticRegionTile()
        while (turn == "hold") {
            delay(100L)
            turn = takeSyntheticRegionTile()
        }
        when (turn) {
            "ok" -> TileFetchResult.Ok(bytes)
            // Generated pixels only; this exercises the manager/UI outcome, not the real HTTP relay.
            "relay-paused" -> TileFetchResult.RelayPaused
            else -> TileFetchResult.Transient
        }
    }
}

@OptIn(ExperimentalEncodingApi::class)
private fun localEarthEvidenceFixture(): SyntheticEarthFixture? {
    val encoded = syntheticEarthJpeg().takeIf { it.isNotEmpty() } ?: return null
    val decoded = runCatching { Base64.decode(encoded) }.getOrNull()?.takeIf { it.isNotEmpty() && it.size <= 128 * 1024 }
        ?: return null
    val expiry = Clock.System.now() + 5.minutes
    return SyntheticEarthFixture(
        decoded,
        { if (syntheticEarthExpired()) expiry else Clock.System.now() },
        expiry,
        failTiles = syntheticEarthFailed(),
        partialTiles = syntheticEarthPartial(),
        registrationOffsetMeters = if (syntheticEarthMisaligned()) 42.0 else 0.0,
    )
}

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => { window.dispatchEvent(new Event('tripventory-startup-failed')); }")
private external fun failStartup()

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    markStartup("tv:wasm-main")
    if (startConnectConsent()) {
        finishStartup()
        return
    }
    OfflineMode.browserOnline(window.navigator.onLine)
    window.addEventListener("offline", { OfflineMode.browserOnline(false) })
    window.addEventListener("online", { OfflineMode.browserOnline(true) })
    val earthEvidence = localEarthEvidenceFixture()
    val regionEvidence = localRegionEvidenceSource()
    OsmBasemapRuntime.configure(if (earthEvidence == null && regionEvidence == null) mapTileKey() else "")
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
                            LocalPlaceFlagFont provides { preloadFont(Res.font.atlas_flags).value },
                            LocalMapPinchRegion provides { browserMapPinchRegion(it) },
                            LocalOfflineTrophies provides offlineTrophies,
                            LocalSyntheticEarthFixture provides earthEvidence,
                            LocalSyntheticRegionSource provides regionEvidence,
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
