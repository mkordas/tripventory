package io.tripventory.compose.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import io.tripventory.compose.art.InMemoryPlaceArtByteSource
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.art.PlaceArtStore
import io.tripventory.compose.art.Postmark
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.art.PlaceArtPack
import io.tripventory.shared.art.PlaceArtSvgSubset
import io.tripventory.shared.domain.RarityTier
import kotlinx.coroutines.CancellationException

/** Explore's editorial illustrations are separate from the owner-approved production art pack. */
internal enum class ExploreArtSupplement(val canonicalKey: String, val ref: String) {
    PETRA("sight-petra", "326"), MACHU_PICCHU("sight-machu-picchu", "274");

    val aliases: List<String> = listOf(canonicalKey, "unesco-$ref", "unesco-${ref.padStart(4, '0')}")
    val path: String = "files/explore/$canonicalKey.svg"

    companion object {
        fun forKey(key: String?): ExploreArtSupplement? = entries.firstOrNull { key != null && key in it.aliases }
    }
}

internal suspend fun readExploreSupplement(supplement: ExploreArtSupplement): PlaceArtDrawing? = try {
    val bytes = readBundledResourceBytes(supplement.path)
    PlaceArtSvgSubset.parse(supplement.canonicalKey, bytes.decodeToString())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

internal data class ResolvedExploreArtwork(val drawing: PlaceArtDrawing, val lookupKey: String, val supplemental: Boolean)

/** Prefer actual canonical art, including any newly published alias, before using an Explore-only illustration. */
internal suspend fun resolveExploreArtwork(
    store: PlaceArtStore,
    artKey: String?,
    readSupplement: suspend (ExploreArtSupplement) -> PlaceArtDrawing? = ::readExploreSupplement,
): ResolvedExploreArtwork? {
    val requested = artKey?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    store.get(requested)?.let { return ResolvedExploreArtwork(it, requested, false) }
    val supplement = ExploreArtSupplement.forKey(requested) ?: return null
    for (alias in supplement.aliases) {
        if (alias != requested) store.get(alias)?.let { return ResolvedExploreArtwork(it, alias, false) }
    }
    return readSupplement(supplement)?.let { ResolvedExploreArtwork(it, supplement.canonicalKey, true) }
}

private fun resolveExploreArtworkSyncOrNull(store: PlaceArtStore, artKey: String?, supplement: ExploreArtSupplement): ResolvedExploreArtwork? {
    val requested = artKey?.trim() ?: return null
    for (alias in listOf(requested) + supplement.aliases.filter { it != requested }) {
        store.getSyncOrNull(alias)?.let { return ResolvedExploreArtwork(it, alias, false) }
    }
    return runCatching { readBundledResourceBytesSyncOrNull(supplement.path)?.let {
        ResolvedExploreArtwork(PlaceArtSvgSubset.parse(supplement.canonicalKey, it.decodeToString()), supplement.canonicalKey, true)
    } }.getOrNull()
}

/** Cards use the unmodified canonical renderer. Only the two explicit Explore fallbacks receive an isolated store. */
@Composable
internal fun ExplorePlaceArt(
    artKey: String?,
    category: CollectibleCategory?,
    state: InkState,
    size: Dp,
    rarity: RarityTier? = null,
    postmark: Postmark? = null,
    progress: Float = 1f,
    modifier: Modifier = Modifier,
    darkTheme: Boolean = true,
    reducedMotion: Boolean = false,
    contentDescription: String? = null,
    readyTestTag: String? = null,
    plateBackground: Boolean = true,
    onArtReady: ((Boolean) -> Unit)? = null,
    missingArt: (@Composable () -> Unit)? = null,
    showMissingArt: Boolean = true,
) {
    val store = LocalPlaceArtStore.current
    val supplement = ExploreArtSupplement.forKey(artKey?.trim())
    var resolved by remember(store, artKey) { mutableStateOf(supplement?.let { resolveExploreArtworkSyncOrNull(store, artKey, it) }) }
    if (supplement != null) {
        LaunchedEffect(store, artKey) {
            // Web has no synchronous resource API; custom sources can also be asynchronous.
            if (resolved == null || resolved?.supplemental == true) resolved = resolveExploreArtwork(store, artKey) ?: resolved
        }
    }
    // Use the ordinary pack compiler and renderer, not a second visual implementation for cards.
    val supplementStore = remember(resolved) {
        resolved?.takeIf { it.supplemental }?.let {
            PlaceArtStore(InMemoryPlaceArtByteSource(PlaceArtPack.write(listOf(it.drawing))), maxCachedDrawings = 1, maxCachedChunks = 1)
        }
    }
    CompositionLocalProvider(LocalPlaceArtStore provides (supplementStore ?: store)) {
        PlaceArt(resolved?.lookupKey ?: artKey, category, state, size, rarity, postmark, progress, modifier,
            darkTheme, reducedMotion, contentDescription, readyTestTag, plateBackground, onArtReady, missingArt, showMissingArt)
    }
}
