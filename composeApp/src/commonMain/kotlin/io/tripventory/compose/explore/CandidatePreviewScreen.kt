package io.tripventory.compose.explore

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.key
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
import io.tripventory.compose.rememberOpenTextFile
import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreDimension
import io.tripventory.compose.explore.ExplorePlaceArt as PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.art.InkState
import androidx.compose.ui.Alignment
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.serializer
import io.tripventory.shared.offline.places.PlaceSearchIndex
import io.tripventory.shared.offline.store.LocalWriteResult

/** Prefix prevents a research ID from ever being interpreted as an authoritative entity ID. */
internal fun previewMapPlaces(places: List<CandidatePreviewPlaceDto>): List<ExplorePlace> =
    places.map { place ->
        ExplorePlace(
            id = "preview:" + place.id, name = place.name, lat = place.latitude, lon = place.longitude,
            categoryCode = place.categoryCode, unescoKind = null, rarity = null, prominence = 10000,
            countryIso3 = place.countries, setCodes = emptyList(), artKey = previewArtKey(place),
            componentCount = 0, componentPoints = emptyList(), autoVisit = AutoVisitMode.OFF,
        )
    }

private fun previewArtKey(place: CandidatePreviewPlaceDto): String? =
    place.canonicalIdentity?.let { identity ->
        when {
            identity.startsWith("curated:") -> "sight-" + identity.removePrefix("curated:")
            identity.startsWith("unesco:") -> "unesco-" + identity.removePrefix("unesco:").padStart(4, '0')
            else -> null
        }
    }

/** Normalize and sort once per catalogue update, not on every keystroke. */
internal class CandidatePreviewSearch(places: List<CandidatePreviewPlaceDto>) {
    private data class Row(val place: CandidatePreviewPlaceDto, val fields: List<String>)

    private val rows = places.map { place ->
        Row(place, (listOf(place.name) + place.aliases).map { PlaceSearchIndex.fold(it) })
    }.sortedWith(compareBy({ it.fields.first() }, { it.place.id }))

    fun filter(query: String, category: String?, scoreSort: Boolean = false,
        dimension: SightScoreDimension? = null, minimumHundredths: Int? = null): List<CandidatePreviewPlaceDto> {
        val terms = buildString {
            PlaceSearchIndex.fold(query).forEach { append(if (it.isLetterOrDigit()) it else ' ') }
        }.split(' ').filter(String::isNotBlank)
        val matched = rows.asSequence().filter { row ->
            (category == null || row.place.categoryCode == category) && terms.all { term ->
                row.fields.any { term in it } || row.place.countries.any { it.equals(term, ignoreCase = true) }
            }
        }.map { it.place }.filter { place ->
            minimumHundredths == null || (place.score?.orderedValue(dimension) ?: -1) >= minimumHundredths * 100
        }.toList()
        return if (!scoreSort) matched else matched.sortedWith(
            compareByDescending<CandidatePreviewPlaceDto> { it.score?.orderedValue(dimension) ?: -1 }
                .thenBy { it.id }
        )
    }

}

private fun previewCategoryLabel(category: String, strings: UiStrings, artKey: String? = null): String = when (category) {
    "NATURAL_SITE" -> strings.text(UiTextWorld.EXPLORE_PREVIEW_NATURAL)
    "MIXED_SITE" -> strings.text(UiTextWorld.EXPLORE_PREVIEW_MIXED)
    else -> entityKindLabel("ATTRACTION", category, strings, artKey)
}

@Composable
internal fun CandidatePreviewScreen(api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val cacheKey = OfflineReadCache.KEY_CANDIDATE_PREVIEW
    val serializer = CandidatePreviewSnapshotDto.serializer()
    val cached = remember(accountNamespace) { readCache.load(cacheKey, serializer) }
    var snapshot by remember(accountNamespace) { mutableStateOf(cached?.withoutPilotScores()) }
    var scrubCache by remember(accountNamespace) { mutableStateOf(cached !== snapshot) }
    var retry by remember(accountNamespace) { mutableStateOf(0) }
    var loading by remember(accountNamespace) { mutableStateOf(true) }
    var stale by remember(accountNamespace) { mutableStateOf(false) }
    var cacheFailed by remember(accountNamespace) { mutableStateOf(false) }
    var query by remember(accountNamespace) { mutableStateOf("") }
    var category by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var selected by remember(accountNamespace) { mutableStateOf<CandidatePreviewPlaceDto?>(null) }
    var scoreSort by remember(accountNamespace) { mutableStateOf(false) }
    var scoreDimension by remember(accountNamespace) { mutableStateOf<SightScoreDimension?>(null) }
    var minimumScore by remember(accountNamespace) { mutableStateOf<Int?>(null) }
    var comparisonId by remember(accountNamespace) { mutableStateOf<String?>(null) }
    val resultListState = rememberLazyListState()
    val pilotKey = OfflineReadCache.KEY_PRIVATE_SIGHT_SCORE_PILOT
    val pilotSerializer = String.serializer()
    var pilotAllowed by remember(accountNamespace, api) { mutableStateOf(false) }
    var pilot by remember(accountNamespace, api) { mutableStateOf<Map<String, SightScore>>(emptyMap()) }
    var approvedScores by remember(accountNamespace, api) { mutableStateOf<Map<String, SightScore>>(emptyMap()) }
    LaunchedEffect(accountNamespace, api, retry) {
        val allowed = cancellableRunCatching { api.candidatePilotAccess() }.getOrNull()
        if (allowed == true) {
            pilot = readCache.load(pilotKey, pilotSerializer)
                ?.let { runCatching { PrivateSightScorePilot.parse(it) }.getOrNull() }
                .orEmpty()
        } else {
            pilot = emptyMap()
            if (allowed == false) readCache.remove(pilotKey)
        }
        pilotAllowed = allowed == true
    }
    var scoreRetry by remember(accountNamespace, api) { mutableStateOf(0) }
    var scoreLoading by remember(accountNamespace, api) { mutableStateOf(true) }
    var scoreFailed by remember(accountNamespace, api) { mutableStateOf(false) }
    LaunchedEffect(accountNamespace, api, retry, scoreRetry) {
        scoreLoading = true
        cancellableRunCatching { api.approvedCandidateScores() }
            .onSuccess { approvedScores = it; scoreFailed = false }
            .onFailure { scoreFailed = true }
        scoreLoading = false
    }
    var pilotError by remember(accountNamespace) { mutableStateOf<String?>(null) }
    fun resetPilotSelection() {
        scoreSort = false
        scoreDimension = null
        minimumScore = null
        selected = null
        comparisonId = null
    }
    val importPilot = key(accountNamespace) {
        rememberOpenTextFile(listOf("tsv"), PrivateSightScorePilot.MAX_BYTES) { picked ->
            if (picked != null && pilotAllowed) {
                val imported = if (picked.tooLarge) null else
                    runCatching { PrivateSightScorePilot.parse(picked.content) }.getOrNull()
                if (imported == null || snapshot?.places?.none { imported.containsKey(it.id) } != false) {
                    pilotError = UiTextWorld.SIGHT_PILOT_INVALID
                } else {
                    val stored = readCache.save(pilotKey, pilotSerializer, picked.content) == LocalWriteResult.Stored
                    if (!stored) readCache.remove(pilotKey)
                    pilot = imported
                    resetPilotSelection()
                    pilotError = if (stored) null else UiTextWorld.SIGHT_PILOT_SESSION_ONLY
                }
            }
        }
    }


    LaunchedEffect(accountNamespace, api, retry) {
        loading = true
        val known = snapshot
        if (scrubCache && known != null) {
            // Drop old score-bearing bytes even if the device cannot refresh the public preview.
            readCache.remove(cacheKey)
            scrubCache = false
            cacheFailed = readCache.save(cacheKey, serializer, known) != LocalWriteResult.Stored
            if (!cacheFailed) {
                cacheFailed = !cancellableRunCatching {
                    readCache.confirmsPersisted(cacheKey, serializer, known)
                }.getOrDefault(false)
            }
        }
        cancellableRunCatching {
            api.candidatePreview(known?.revision)?.withoutPilotScores() ?: requireNotNull(known)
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
        val current = remember(snapshot, pilot, approvedScores, pilotAllowed) {
            val visibleScores = if (pilotAllowed) pilot + approvedScores else approvedScores
            snapshot?.let { PrivateSightScorePilot.apply(it, visibleScores) }
        }
        if (stale) {
            Text(strings.text(if (current == null) UiTextWorld.EXPLORE_PREVIEW_UNAVAILABLE else UiText.STATE_OFFLINE))
            TextButton(onClick = { retry++ }, enabled = !loading) { Text(strings.text(UiText.STATE_RETRY)) }
        }
        if (cacheFailed) Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_CACHE), style = MaterialTheme.typography.bodySmall)
        if (current == null) {
            if (loading) Text(strings.text(UiText.STATE_LOADING))
            return@Column
        }
        if (scoreLoading || scoreFailed) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    strings.text(
                        if (scoreLoading) UiTextWorld.SIGHT_SCORE_LOADING else UiTextWorld.SIGHT_SCORE_LOAD_FAILED
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                        .testTag(if (scoreLoading) "candidate-preview-scores-loading" else "candidate-preview-scores-failed"),
                )
                if (scoreFailed) {
                    TextButton(
                        onClick = { scoreLoading = true; scoreRetry++ },
                        enabled = !scoreLoading,
                        modifier = Modifier.testTag("candidate-preview-scores-retry"),
                    ) { Text(strings.text(UiText.STATE_RETRY)) }
                }
            }
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it; selected = null }, singleLine = true,
            label = { Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_SEARCH)) },
            modifier = Modifier.fillMaxWidth().testTag("candidate-preview-search"),
        )
        if (pilotAllowed) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = importPilot, modifier = Modifier.testTag("candidate-preview-import-pilot")) {
                Text(strings.text(UiTextWorld.SIGHT_PILOT_IMPORT))
            }
            if (pilot.isNotEmpty()) {
                TextButton(onClick = {
                    readCache.remove(pilotKey)
                    pilot = emptyMap()
                    pilotError = null
                    resetPilotSelection()
                }, modifier = Modifier.testTag("candidate-preview-clear-pilot")) {
                    Text(strings.text(UiTextWorld.SIGHT_PILOT_CLEAR))
                }
            }
        }
        pilotError?.let { Text(strings.text(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (pilot.isNotEmpty()) {
            val matched = remember(current, pilot, approvedScores) {
                current.places.count { it.id in pilot && it.id !in approvedScores }
            }
            Text(strings.text(UiTextWorld.SIGHT_PILOT_COUNT, matched), modifier = Modifier.testTag("candidate-preview-pilot-count"),
                style = MaterialTheme.typography.bodySmall)
        }
        val categories = remember(current) { current.places.map { it.categoryCode }.distinct().sorted() }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = category == null, onClick = { focus.clearFocus(); selected = null; category = null },
                label = { Text(strings.text(UiTextWorld.EXPLORE_PREVIEW_ALL)) })
            categories.forEach { code ->
                FilterChip(selected = category == code, onClick = { focus.clearFocus(); selected = null; category = if (category == code) null else code },
                    label = { Text(previewCategoryLabel(code, strings)) })
            }
        }
        val hasScores = remember(current) { current.places.any { it.score != null } }
        if (hasScores) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !scoreSort, onClick = { scoreSort = false; scoreDimension = null; minimumScore = null; selected = null },
                    label = { Text(strings.text(UiTextWorld.EXPLORE_SORT_NAME)) })
                FilterChip(selected = scoreSort && scoreDimension == null,
                    onClick = { scoreSort = true; scoreDimension = null; selected = null },
                    label = { Text(strings.text(UiTextWorld.SIGHT_SCORE_TITLE)) }, modifier = Modifier.testTag("candidate-preview-score-sort"))
                SightScoreDimension.entries.forEach { dimension ->
                    FilterChip(selected = scoreSort && scoreDimension == dimension,
                        onClick = { scoreSort = true; scoreDimension = dimension; selected = null },
                        label = { Text(strings.text(dimension.labelKey())) })
                }
            }
            if (scoreSort) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = minimumScore == null, onClick = { minimumScore = null; selected = null },
                        label = { Text(strings.text(UiTextWorld.SIGHT_SCORE_ANY)) })
                    listOf(800, 900, 950, 980).forEach { threshold ->
                        FilterChip(selected = minimumScore == threshold,
                            onClick = { minimumScore = threshold; selected = null },
                            label = { Text(strings.decimal(threshold / 100.0, if (threshold % 10 == 0) 1 else 2) + "+") },
                            modifier = Modifier.testTag("candidate-preview-score-min-$threshold"))
                    }
                }
            }
        }
        if (comparisonId != null && selected == null) {
            val first = current.places.firstOrNull { it.id == comparisonId }
            if (first != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.text(UiTextWorld.SIGHT_SCORE_COMPARE) + ": " + first.name, Modifier.weight(1f))
                    TextButton(onClick = { comparisonId = null }) { Text(strings.text(UiTextWorld.SIGHT_SCORE_COMPARE_CLEAR)) }
                }
            }
        }
        val search = remember(current) { CandidatePreviewSearch(current.places) }
        val filtered = remember(search, query, category, scoreSort, scoreDimension, minimumScore) {
            search.filter(query, category, scoreSort, scoreDimension, minimumScore)
        }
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
                category != null || minimumScore != null -> "category:${category}|query:${query.trim()}|score:${minimumScore}|${scoreDimension}"
                query.isNotBlank() -> "query:${query.trim()}"
                else -> ""
            },
        )
        // Keep details in the same scroll and pointer surface as the result list on web and mobile.
        val selectedResult = selected?.let { byMapId["preview:" + it.id] }
        if (selectedResult != null) {
            val detailPosition = remember { BringIntoViewRequester() }
            LaunchedEffect(selectedResult.id) { detailPosition.bringIntoView() }
            Card(Modifier.fillMaxWidth().bringIntoViewRequester(detailPosition).testTag("candidate-preview-detail")) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PlaceArt(previewArtKey(selectedResult), CollectibleCategory.fromPlaceCode(selectedResult.categoryCode)
                            ?: CollectibleCategory.LANDMARK, InkState.GHOST, 84.dp)
                        Text(selectedResult.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    }
                    Text(selectedResult.countries.joinToString(" · ") + " · " +
                        previewCategoryLabel(selectedResult.categoryCode, strings, previewArtKey(selectedResult)))
                    val score = selectedResult.score
                    if (score != null) {
                        SightScoreProfile(score)
                        val other = current.places.firstOrNull { it.id == comparisonId && it.id != selectedResult.id }
                        val otherScore = other?.score
                        if (other != null && otherScore != null) {
                            SightScoreComparison(other.name, otherScore, selectedResult.name, score)
                            TextButton(onClick = { comparisonId = null }) { Text(strings.text(UiTextWorld.SIGHT_SCORE_COMPARE_CLEAR)) }
                        } else {
                            TextButton(onClick = { comparisonId = selectedResult.id; selected = null },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("candidate-preview-compare-select")) {
                                Text(strings.text(UiTextWorld.SIGHT_SCORE_COMPARE_SELECT))
                            }
                        }
                    } else if (hasScores) {
                        Text(strings.text(UiTextWorld.SIGHT_SCORE_UNRATED), style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(
                        onClick = { selected = null },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("candidate-preview-detail-close"),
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
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PlaceArt(previewArtKey(place), CollectibleCategory.fromPlaceCode(place.categoryCode)
                                    ?: CollectibleCategory.LANDMARK, InkState.GHOST, 36.dp)
                                Text(place.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                place.score?.let { SightScoreBadge(it, if (scoreSort) scoreDimension else null) }
                            }
                            Text(place.countries.joinToString(" · ") + " · " + previewCategoryLabel(place.categoryCode, strings, previewArtKey(place)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
