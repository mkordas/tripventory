package io.tripventory.compose.explore

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceSearchIndex
import io.tripventory.shared.offline.store.LocalWriteResult

/** Prefix prevents a research ID from ever being interpreted as an authoritative entity ID. */
internal fun previewMapPlaces(places: List<CandidatePreviewPlaceDto>): List<ExplorePlace> =
    places.map { place ->
        ExplorePlace(
            id = "preview:" + place.id, name = place.name, lat = place.latitude, lon = place.longitude,
            categoryCode = place.categoryCode, unescoKind = null, rarity = null, prominence = 10000,
            countryIso3 = place.countries, setCodes = emptyList(), artKey = null,
            componentCount = 0, componentPoints = emptyList(), autoVisit = AutoVisitMode.OFF,
        )
    }

/** Normalize and sort once per catalogue update, not on every keystroke. */
internal class CandidatePreviewSearch(places: List<CandidatePreviewPlaceDto>) {
    private data class Row(val place: CandidatePreviewPlaceDto, val fields: List<String>)

    private val rows = places.map { place ->
        Row(place, (listOf(place.name) + place.aliases).map { PlaceSearchIndex.fold(it) })
    }.sortedWith(compareBy({ it.fields.first() }, { it.place.id }))

    fun filter(query: String, category: String?): List<CandidatePreviewPlaceDto> {
        val terms = buildString {
            PlaceSearchIndex.fold(query).forEach { append(if (it.isLetterOrDigit()) it else ' ') }
        }.split(' ').filter(String::isNotBlank)
        return rows.asSequence().filter { row ->
            (category == null || row.place.categoryCode == category) && terms.all { term ->
                row.fields.any { term in it } || row.place.countries.any { it.equals(term, ignoreCase = true) }
            }
        }.map { it.place }.toList()
    }

}

private fun previewCategoryLabel(category: String, strings: UiStrings): String = when (category) {
    "NATURAL_SITE" -> strings.text(UiTextWorld.EXPLORE_PREVIEW_NATURAL)
    "MIXED_SITE" -> strings.text(UiTextWorld.EXPLORE_PREVIEW_MIXED)
    else -> entityKindLabel("ATTRACTION", category, strings)
}

@Composable
internal fun CandidatePreviewScreen(api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val cacheKey = OfflineReadCache.KEY_CANDIDATE_PREVIEW
    val serializer = CandidatePreviewSnapshotDto.serializer()
    var snapshot by remember(accountNamespace) { mutableStateOf(readCache.load(cacheKey, serializer)) }
    var retry by remember(accountNamespace) { mutableStateOf(0) }
    var loading by remember(accountNamespace) { mutableStateOf(true) }
    var stale by remember(accountNamespace) { mutableStateOf(false) }
    var cacheFailed by remember(accountNamespace) { mutableStateOf(false) }
    var query by remember(accountNamespace) { mutableStateOf("") }
    var category by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var selected by remember(accountNamespace) { mutableStateOf<CandidatePreviewPlaceDto?>(null) }
    val resultListState = rememberLazyListState()

    LaunchedEffect(accountNamespace, api, retry) {
        loading = true
        val known = snapshot
        cancellableRunCatching {
            api.candidatePreview(known?.revision) ?: requireNotNull(known)
        }.onSuccess { fresh ->
            snapshot = fresh
            stale = false
            if (known?.revision != fresh.revision || cacheFailed) {
                cacheFailed = readCache.save(cacheKey, serializer, fresh) != LocalWriteResult.Stored
                if (!cacheFailed) {
                    cacheFailed = !cancellableRunCatching {
                        readCache.confirmsPersisted(cacheKey, serializer, fresh)
                    }.getOrDefault(false)
                }
            }
        }.onFailure { stale = true }
        loading = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_NOTE), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        val current = snapshot
        if (stale) {
            Text(strings.text(if (current == null) UiTextWorld.EXPLORE_PREVIEW_UNAVAILABLE else UiText.STATE_OFFLINE))
            TextButton(onClick = { retry++ }, enabled = !loading) { Text(strings.text(UiText.STATE_RETRY)) }
        }
        if (cacheFailed) Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_CACHE), style = MaterialTheme.typography.bodySmall)
        if (current == null) {
            if (loading) Text(strings.text(UiText.STATE_LOADING))
            return@Column
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it; selected = null }, singleLine = true,
            label = { Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_SEARCH)) },
            modifier = Modifier.fillMaxWidth().testTag("candidate-preview-search"),
        )
        val categories = remember(current) { current.places.map { it.categoryCode }.distinct().sorted() }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = category == null, onClick = { focus.clearFocus(); selected = null; category = null },
                label = { Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_ALL)) })
            categories.forEach { code ->
                FilterChip(selected = category == code, onClick = { focus.clearFocus(); selected = null; category = if (category == code) null else code },
                    label = { Text(previewCategoryLabel(code, strings)) })
            }
        }
        val search = remember(current) { CandidatePreviewSearch(current.places) }
        val filtered = remember(search, query, category) { search.filter(query, category) }
        val mapPlaces = remember(filtered) { previewMapPlaces(filtered) }
        val byMapId = remember(filtered) { filtered.associateBy { "preview:" + it.id } }
        Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_COUNT, filtered.size, current.places.size),
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("candidate-preview-count"))
        // Keep the map state composed through zero matches; the renderer hides the empty map itself.
        ExplorePlaceMap(
            places = mapPlaces, snapshot = null, query = query,
            title = strings.text(UiTextWorld.EXPLORE_PREVIEW_TITLE),
            onOpen = { id -> focus.clearFocus(); selected = byMapId[id] },
            focusedCountry = filtered.singleOrNull()?.countries?.joinToString(" · "),
            fitKey = when {
                category != null -> "category:${category}|query:${query.trim()}"
                query.isNotBlank() -> "query:${query.trim()}"
                else -> ""
            },
        )
        // Keep details in the same scroll and pointer surface as the result list on web and mobile.
        val selectedResult = selected?.takeIf { byMapId["preview:" + it.id] != null }
        if (selectedResult != null) {
            val detailPosition = remember { BringIntoViewRequester() }
            LaunchedEffect(selectedResult.id) { detailPosition.bringIntoView() }
            Card(Modifier.fillMaxWidth().bringIntoViewRequester(detailPosition).testTag("candidate-preview-detail")) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(selectedResult.name, style = MaterialTheme.typography.titleMedium)
                    Text(selectedResult.countries.joinToString(" · ") + " · " +
                        previewCategoryLabel(selectedResult.categoryCode, strings))
                    Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_NOTE))
                    TextButton(
                        onClick = { selected = null },
                        modifier = Modifier.testTag("candidate-preview-detail-close"),
                    ) {
                        Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_CLOSE))
                    }
                }
            }
        } else if (filtered.isEmpty()) {
            Text(strings.text(UiText.STATE_EMPTY), modifier = Modifier.testTag("candidate-preview-empty"))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(288.dp).testTag("candidate-preview-list"),
                state = resultListState,
            ) {
                items(filtered, key = { it.id }) { place ->
                    TextButton(onClick = { focus.clearFocus(); selected = place }, modifier = Modifier.fillMaxWidth().testTag("candidate-preview-item-${place.id}")) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(place.name, style = MaterialTheme.typography.bodyMedium)
                            Text(place.countries.joinToString(" · ") + " · " + previewCategoryLabel(place.categoryCode, strings),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
