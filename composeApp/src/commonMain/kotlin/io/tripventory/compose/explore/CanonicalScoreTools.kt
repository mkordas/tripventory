package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.PersonalSightWeights
import io.tripventory.shared.api.SightScoreDimension
import io.tripventory.shared.api.SightRanking
import io.tripventory.shared.api.TravelScoreProfile
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.ExplorePlace
import kotlin.math.roundToInt

/** The existing Rare+ uncollected lens, ranked by the exact published score. */
internal fun rankedHiddenGems(
    places: List<ExplorePlace>,
    visitedIds: Set<String>,
    stateKnown: Boolean,
): List<ExplorePlace> {
    if (!stateKnown) return emptyList()
    return places.asSequence()
        .filter { (it.rarity ?: RarityTier.COMMON) >= RarityTier.RARE && it.id !in visitedIds }
        .mapNotNull { place -> place.publishedScore?.score?.totalTenThousandths?.let { place to it } }
        .sortedWith(compareByDescending<Pair<ExplorePlace, Int>> { it.second }.thenBy { it.first.id })
        .take(3)
        .map { it.first }
        .toList()
}

/** Private, deterministic discovery over canonical, reviewed facts; never operates on research candidates. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CanonicalScoreTools(
    uiState: ExploreUiState,
    accountNamespace: String,
    onMinimum: (Int?) -> Unit,
    onTop: (Int?) -> Unit,
    onShortcut: (ExploreScoreShortcut) -> Unit,
    onOpen: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val places = uiState.catalogue?.places.orEmpty()
    val scored = remember(uiState.catalogue) { places.filter { it.publishedScore != null } }
    val minimum = uiState.query.filter.minimumScoreHundredths
    var expanded by remember(accountNamespace) { mutableStateOf(false) }
    var importance by remember(accountNamespace) { mutableStateOf(PersonalSightWeights.defaults) }
    var comparison by remember(accountNamespace) { mutableStateOf<List<String>>(emptyList()) }
    val search = androidx.compose.runtime.key(accountNamespace) { rememberTextFieldState() }
    val weights = remember(importance) { PersonalSightWeights.normalize(importance) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().testTag("canonical-score-tools")) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = minimum == null, onClick = { onMinimum(null) },
                label = { Text(strings.text(UiTextWorld.SIGHT_SCORE_ANY)) })
            listOf(800, 900, 950, 980).forEach { threshold ->
                FilterChip(selected = minimum == threshold, onClick = { onMinimum(threshold) },
                    label = { Text(strings.decimal(threshold / 100.0, 1) + "+") },
                    modifier = Modifier.testTag("canonical-score-min-$threshold"))
            }
            if (uiState.stateKnown) {
                TextButton(onClick = { onShortcut(ExploreScoreShortcut.UNVISITED) },
                    modifier = Modifier.testTag("canonical-score-unvisited")) {
                    Text(strings.text(UiTextWorld.SIGHT_SCORE_UNVISITED))
                }
                TextButton(onClick = { onShortcut(ExploreScoreShortcut.BEST_VISITED) },
                    modifier = Modifier.testTag("canonical-score-best-visited")) {
                    Text(strings.text(UiTextWorld.SIGHT_SCORE_BEST_VISITED))
                }
            }
        }
        val top = uiState.query.filter.topScoreCount
        val officialCount = scored.count { it.publishedScore?.officialRank == true }
        val availableSizes = SightRanking.supportedSizes.filter { it <= officialCount || it == top }
        if (availableSizes.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                availableSizes.forEach { count ->
                    FilterChip(selected = top == count, onClick = { onTop(if (top == count) null else count) },
                        label = { Text(strings.text(UiTextWorld.SIGHT_SCORE_TOP, strings.integer(count.toLong()))) },
                        modifier = Modifier.testTag("canonical-score-top-$count"))
                }
            }
        }
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("canonical-score-more")) {
            Text(strings.text(UiTextWorld.SIGHT_SCORE_EXPLORE_MORE))
        }
    }
    if (!expanded) return

    // Keep the text editor in Explore's layout and focus tree. A second popup
    // layout root breaks pointer/focus coordinate conversion on Compose Web.
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("canonical-score-panel"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    strings.text(UiTextWorld.SIGHT_SCORE_EXPLORE_MORE),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                )
                TextButton(onClick = { expanded = false }, modifier = Modifier.testTag("canonical-score-done")) {
                    Text(strings.text(UiTextWorld.SIGHT_SCORE_DONE))
                }
            }
            val pair = comparison.mapNotNull { id -> scored.firstOrNull { it.id == id } }
            if (pair.size < 2) {
                Text(strings.text(UiTextWorld.SIGHT_SCORE_COMPARE), style = MaterialTheme.typography.titleMedium)
            }
            val comparisonQuery = search.text.toString()
            val comparisonLabel = strings.text(UiTextWorld.EXPLORE_MAP_SEARCH_LABEL)
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                    if (comparisonQuery.isEmpty()) {
                        Text(comparisonLabel, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    BasicTextField(
                        state = search,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                            .semantics { contentDescription = comparisonLabel }
                            .testTag("canonical-score-compare-search"),
                    )
                }
            }
            if (pair.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pair.forEach { place ->
                        FilterChip(
                            selected = true,
                            onClick = { comparison = comparison - place.id },
                            label = { Text(place.name) },
                            modifier = Modifier.testTag("canonical-score-compare-picked-${place.id}"),
                        )
                    }
                }
            }
            if (comparisonQuery.isNotBlank()) {
                TextButton(
                    onClick = { search.edit { replace(0, length, "") } },
                    modifier = Modifier.testTag("canonical-score-compare-search-clear"),
                ) { Text(strings.text(UiTextWorld.EXPLORE_FILTER_RESET_SEARCH)) }
            }
            if (comparisonQuery.isNotBlank() || pair.isEmpty()) {
                scored.asSequence()
                    .filter { it.id !in comparison && (it.name.contains(comparisonQuery, ignoreCase = true) ||
                        it.aliases.any { alias -> alias.contains(comparisonQuery, ignoreCase = true) }) }
                    .take(6).forEach { place ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                comparison = (comparison + place.id).takeLast(2)
                                search.edit { replace(0, length, "") }
                            },
                            label = { Text(place.name) },
                            modifier = Modifier.testTag("canonical-score-compare-choice-${place.id}"),
                        )
                    }
            }
            if (pair.size == 2) {
                SightScoreComparison(pair[0].name, requireNotNull(pair[0].publishedScore).score,
                    pair[1].name, requireNotNull(pair[1].publishedScore).score)
            }
            if (comparison.isNotEmpty()) TextButton(onClick = { comparison = emptyList() }) {
                Text(strings.text(UiTextWorld.SIGHT_SCORE_COMPARE_CLEAR))
            }

            val visited = remember(uiState.catalogue, uiState.stateSnapshot, uiState.stateKnown) {
                if (!uiState.stateKnown) emptyList() else places.filter {
                    uiState.stateSnapshot.state.inkStateOf(it.id) in setOf(InkState.INKED, InkState.GO_AGAIN)
                }
            }
            val dna = remember(visited) {
                TravelScoreProfile.from(visited.mapNotNull { p -> p.publishedScore?.score?.let { p.id to it } }.toMap())
            }
            if (uiState.stateKnown && dna.count > 0) {
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(strings.text(UiTextWorld.SIGHT_SCORE_DNA), style = MaterialTheme.typography.titleMedium)
                        Text(strings.text(UiTextWorld.SIGHT_SCORE_COVERAGE,
                            strings.integer(dna.count.toLong()), strings.integer(visited.size.toLong())),
                            style = MaterialTheme.typography.bodySmall)
                        dna.strongest?.let { Text(strings.text(it.labelKey()), style = MaterialTheme.typography.titleLarge) }
                        SightScoreDimension.entries.forEach { dimension ->
                            Row(Modifier.fillMaxWidth()) {
                                Text(strings.text(dimension.labelKey()), Modifier.weight(1f))
                                Text(strings.decimal(dna.displayedTenths(dimension) / 10.0, 1))
                            }
                        }
                    }
                }
            }

            val hiddenGems = remember(scored, visited, uiState.stateKnown) {
                rankedHiddenGems(scored, visited.mapTo(hashSetOf()) { it.id }, uiState.stateKnown)
            }
            if (hiddenGems.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().testTag("canonical-score-hidden-gems")) {
                    Text(strings.text(UiTextWorld.SIGHT_SCORE_HIDDEN_GEMS), style = MaterialTheme.typography.titleMedium)
                    Text(strings.text(UiTextWorld.SIGHT_SCORE_HIDDEN_GEMS_NOTE), style = MaterialTheme.typography.bodySmall)
                    hiddenGems.forEach { place ->
                        TextButton(onClick = { expanded = false; onOpen(place.id) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .testTag("canonical-score-hidden-gem-${place.id}")) {
                            Text(place.name, Modifier.weight(1f))
                            Text(requireNotNull(place.publishedScore).score.display(strings))
                        }
                    }
                }
            }

            Text(strings.text(UiTextWorld.SIGHT_SCORE_PERSONAL), style = MaterialTheme.typography.titleMedium)
            Text(strings.text(UiTextWorld.SIGHT_SCORE_PERSONAL_NOTE), style = MaterialTheme.typography.bodySmall)
            SightScoreDimension.entries.forEach { dimension ->
                val label = strings.text(dimension.labelKey())
                val percentage = "${strings.integer(weights[dimension.ordinal].toLong())}%"
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(label, Modifier.weight(1f))
                        Text(percentage)
                    }
                    Slider(
                        value = importance[dimension.ordinal].toFloat(),
                        onValueChange = { value -> importance = importance.toMutableList().apply { set(dimension.ordinal, value.roundToInt()) } },
                        valueRange = 0f..100f,
                        modifier = Modifier.fillMaxWidth().testTag("score-weight-" + dimension.name.lowercase())
                            .semantics {
                                contentDescription = label
                                stateDescription = percentage
                            },
                    )
                }
            }
            TextButton(onClick = { importance = PersonalSightWeights.defaults }) { Text(strings.text(UiTextWorld.SIGHT_SCORE_RESET)) }
            val personalized = remember(scored, weights, uiState.stateKnown, visited) {
                val visitedIds = visited.mapTo(hashSetOf()) { it.id }
                scored.asSequence().filter { !uiState.stateKnown || it.id !in visitedIds }
                    .map { p -> p to requireNotNull(p.publishedScore).score.personalTotalTenThousandths(weights) }
                    .sortedWith(compareByDescending<Pair<io.tripventory.shared.explore.ExplorePlace, Int>> { it.second }.thenBy { it.first.id })
                    .take(3).toList()
            }
            personalized.forEach { (place, score) ->
                TextButton(onClick = { expanded = false; onOpen(place.id) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(place.name, Modifier.weight(1f))
                    Text(strings.decimal(((score + 500) / 1000) / 10.0, 1))
                }
            }

        }
    }
}
