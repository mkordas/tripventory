package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.map.EntityGeometryMap
import io.tripventory.shared.api.EditorialSightDto
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExplorePlace

internal data class EditorialSightLoad(
    val rows: List<EditorialSightDto> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val failed: Boolean = false,
)

/** Only exact physical matches may reuse a live GeoEntity. Named editorial subjects stand on their own. */
internal fun ExploreCatalogue.withEditorialSights(rows: List<EditorialSightDto>): ExploreCatalogue {
    // A persisted Places edition can outlive a retired ranking scope. Only the live editorial
    // feed supplies official scores; keep offline geometry but never use its score as fallback.
    if (rows.isEmpty() && places.none { it.publishedScore != null }) return this
    val known = places.mapTo(hashSetOf()) { it.id }
    val replacement = mutableMapOf<String, EditorialSightDto>()
    val additional = mutableListOf<ExplorePlace>()
    val subjects = hashSetOf<String>()
    for (row in rows.sortedBy { it.publishedScore.ordinal }) {
        if (!AppRoutes.isEditorialSubject(row.subjectId) || !subjects.add(row.subjectId)) continue
        val id = row.canonicalEntityId
        if (id != null && id in known && id !in replacement) {
            replacement[id] = row
        } else if (id == null || id !in replacement) {
            additional += row.toDiscoveryPlace()
        }
    }
    return withDiscoveryPlaces(places.map { place ->
        replacement[place.id]?.let { editorial ->
            place.copy(publishedScore = editorial.publishedScore, aliases = (place.aliases + editorial.place.aliases).distinct())
        } ?: if (place.publishedScore == null) place else place.copy(publishedScore = null)
    } + additional)
}

internal fun EditorialSightDto.toDiscoveryPlace(): ExplorePlace = ExplorePlace(
    id = subjectId,
    name = place.name,
    lat = place.latitude,
    lon = place.longitude,
    categoryCode = place.categoryCode,
    unescoKind = null,
    rarity = null,
    prominence = 10_000,
    countryIso3 = place.countries,
    setCodes = emptyList(),
    artKey = null,
    componentCount = 0,
    componentPoints = emptyList(),
    autoVisit = AutoVisitMode.OFF,
    publishedScore = publishedScore,
    canRecordVisit = false,
    aliases = place.aliases,
)

@Composable
internal fun EditorialSightDetail(
    subjectId: String,
    state: EditorialSightLoad,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val row = state.rows.firstOrNull { it.subjectId == subjectId }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("editorial-sight-detail"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TextButton(
            onClick = onBack,
            modifier = Modifier.heightIn(min = 48.dp).testTag("editorial-sight-back"),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                strings.text(UiTextEntity.BACK),
                modifier = Modifier.padding(start = 8.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            row != null -> {
                Text(row.place.name, style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.testTag("entity-name"))
                Text(row.place.countries.joinToString(" · "), style = MaterialTheme.typography.labelLarge)
                val point = GeoPointDto(row.place.latitude, row.place.longitude)
                EntityGeometryMap(
                    EntityGeometryDto(points = listOf(point)),
                    strings.text(UiTextEntity.MAP_DESCRIPTION, row.place.name),
                    modifier = Modifier.fillMaxWidth(),
                    placeLabel = row.place.name,
                )
                val score = row.publishedScore
                Text(strings.text(UiTextWorld.SIGHT_SCORE_TITLE), style = MaterialTheme.typography.titleMedium)
                SightScoreProfile(score.score, heading = strings.text(
                    UiTextWorld.SIGHT_SCORE_RANK,
                    strings.integer(score.rank.toLong()), strings.integer(score.rankedCount.toLong()),
                ))
            }
            state.failed -> {
                Text(strings.text(UiTextWorld.SIGHT_SCORE_LOAD_FAILED))
                TextButton(onClick = onRetry, modifier = Modifier.testTag("editorial-sight-retry")) {
                    Text(strings.text(UiText.STATE_RETRY))
                }
            }
            state.loading || !state.loaded -> LoadingState()
            else -> Text(strings.text(UiTextEntity.NOT_FOUND))
        }
    }
}
