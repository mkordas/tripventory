package io.tripventory.compose.wrapped

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.compose.explore.ExploreStoreSnapshot
import io.tripventory.shared.domain.wrapped.WrappedExplore
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue

internal data class WrappedAtlas(
    val input: WrappedExplore? = null,
    val notice: String? = null,
    val retry: (() -> Unit)? = null,
)

internal fun ExploreStoreSnapshot.canWrap(account: String, edition: String): Boolean =
    accountNamespace == account && serverRevision != null && catalogueEdition == edition &&
        !editionMismatch && historyLoaded && !state.isPartial && !isStale && historyRevision == serverRevision

/** A cold summary cache can omit intermediate visits and closed dreams. Never export it as a complete ledger. */
@Composable
internal fun rememberWrappedAtlas(
    catalogue: PlaceOfflineCatalogue?, store: ExploreStateStore?, account: String, locale: String,
): WrappedAtlas {
    if (catalogue == null || store == null || store.accountNamespace != account) return WrappedAtlas()
    var attempt by remember(store, catalogue, locale) { mutableStateOf(0) }
    val revision by catalogue.snapshotUpdates.collectAsState()
    var prepared by remember(store, catalogue, attempt) { mutableStateOf(false) }
    var edition by remember(store, catalogue, locale, attempt, revision) { mutableStateOf<ExploreCatalogue?>(null) }
    var finished by remember(store, catalogue, locale, attempt, revision) { mutableStateOf(false) }
    val snapshot by store.snapshot.collectAsState()
    val artStore = LocalPlaceArtStore.current
    // Only places with history can reach a sheet, so only their drawings are looked up.
    var illustrated by remember(artStore, edition, snapshot.state) { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(artStore, edition, snapshot.state) {
        illustrated = edition?.places?.filter { it.id in snapshot.state.evidencesByPlace }?.mapNotNull { it.artKey }
            ?.filter { key -> cancellableRunCatching { artStore.get(key) }.getOrNull() != null }?.toSet()
    }
    LaunchedEffect(store, catalogue, attempt) {
        cancellableRunCatching { catalogue.refresh() }
        prepared = true
    }
    LaunchedEffect(store, catalogue, locale, attempt, revision, prepared) {
        if (!prepared) return@LaunchedEffect
        edition = cancellableRunCatching {
            val validated = catalogue.exploreCatalogue(locale) ?: return@cancellableRunCatching null
            store.refresh(expectedCatalogueEdition = validated.version)
            validated
        }.getOrNull()
        finished = true
    }
    val loaded = edition
    LaunchedEffect(store, loaded, snapshot.historyRevision, attempt) {
        if (loaded != null && snapshot.historyRevision != null && loaded.version == snapshot.catalogueEdition) {
            store.ensureFullHistory()
        }
    }
    val art = illustrated
    if (loaded != null && art != null && snapshot.canWrap(account, loaded.version)) {
        return remember(loaded, snapshot.state, art) {
            WrappedAtlas(WrappedExplore(loaded.places, snapshot.state) { it != null && it in art })
        }
    }
    if (!finished || (loaded != null && art == null) || snapshot.historyLoading ||
        (loaded != null && loaded.version == snapshot.catalogueEdition && snapshot.historyRevision != null &&
            !snapshot.historyLoaded && snapshot.historyError == null)
    ) return WrappedAtlas(notice = "explore.ledger_history_loading")
    return WrappedAtlas(notice = "wrapped.atlas_unavailable", retry = { attempt++ })
}
