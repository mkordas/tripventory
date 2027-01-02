package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.countryprofile.QuickBarPill
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.EntityRefDto

/** Cities and transport hubs have no landmark art, so their map leads the card. */
internal fun usesPlaceHero(card: EntityDetailDto): Boolean =
    (card.entityType == "CITY" || card.entityType == "TRANSPORT_HUB") && card.geometry != null

internal fun placeParents(card: EntityDetailDto): List<EntityRefDto> =
    (card.sightParents + card.ancestors).distinctBy { it.id }

/** Light falling from the top edge; a rated place tints it with its rarity colour. */
@Composable
internal fun placeHeroBorder(rarity: Color?): BorderStroke {
    val top = (rarity ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.55f)
    val bottom = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    return BorderStroke(1.dp, Brush.verticalGradient(listOf(top, bottom)))
}

/** Type of place as a spaced small-caps line above its name. */
@Composable
internal fun PlaceHeroEyebrow(entityType: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(entityTypeIcon(entityType), contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            label.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp, color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** The map dissolves into the card, so the name can sit on it; compass and town line are drawn above. */
@Composable
internal fun PlaceHeroMap(map: @Composable () -> Unit) {
    val card = MaterialTheme.colorScheme.surfaceContainerLow
    Box {
        map()
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 0.82f to card.copy(alpha = 0.82f), 1f to card)))
        CompassRose(Modifier.align(Alignment.TopEnd).padding(12.dp))
        SkylineArt(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 10.dp).size(width = 150.dp, height = 38.dp))
    }
}

/** Pulls the card text up into the faded foot of the map. */
internal fun Modifier.overlapHeroMap(overlap: Dp = 46.dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val lift = overlap.roundToPx()
    layout(placeable.width, (placeable.height - lift).coerceAtLeast(0)) { placeable.place(0, -lift) }
}

/** The Country Profile's action strip: small tinted pills, emerald for a first visit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaceHeroActions(
    visitLabel: String?, visited: Boolean, onVisit: () -> Unit, mapLabel: String?, onMap: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val emerald = TripventorySemanticColors.success
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (visitLabel != null) QuickBarPill(
            icon = StampIcon, label = visitLabel,
            container = if (visited) scheme.surfaceContainerHighest else emerald.copy(alpha = 0.16f),
            content = if (visited) scheme.onSurface else TripventorySemanticColors.onSuccessContainer,
            border = if (visited) scheme.outlineVariant.copy(alpha = 0.7f) else emerald.copy(alpha = 0.45f),
            testTag = "entity-mark-visited", onClick = onVisit,
        )
        if (mapLabel != null) QuickBarPill(
            icon = FoldedMapIcon, label = mapLabel,
            container = scheme.primary.copy(alpha = 0.12f), content = scheme.onSurface,
            border = scheme.primary.copy(alpha = 0.4f),
            testTag = "entity-location", onClick = onMap,
        )
        extra()
    }
}

/** An invitation rather than a bare sentence: an empty stamp marks where the first visit will land. */
@Composable
internal fun NoVisitsState(text: String) {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        EmptyStampArt()
        Text(
            text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).testTag("entity-no-visits"),
        )
    }
}
