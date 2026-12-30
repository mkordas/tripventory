package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** A gradient visit button with a square map button beside it; the label stays readable at any text size. */
@Composable
internal fun PlaceHeroActions(
    visitLabel: String?, onVisit: () -> Unit, mapLabel: String?, onMap: () -> Unit, extra: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val pill = RoundedCornerShape(14.dp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (visitLabel != null) {
            val fill = Brush.linearGradient(listOf(lerp(colors.primary, Color.White, 0.28f), colors.primary, lerp(colors.primary, Color(0xFF6A4FE0), 0.45f)))
            Row(
                Modifier.weight(1f, fill = false).widthIn(min = 220.dp).clip(pill).background(fill)
                    .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.Transparent)), pill)
                    .clickable(role = Role.Button, onClick = onVisit).testTag("entity-mark-visited")
                    .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                Icon(StampIcon, contentDescription = null, modifier = Modifier.size(17.dp), tint = colors.onPrimary)
                Text(visitLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.onPrimary)
            }
        }
        if (mapLabel != null) Box(
            Modifier.size(48.dp).clip(pill).background(colors.surfaceContainerHigh)
                .border(1.dp, Brush.verticalGradient(listOf(colors.primary.copy(alpha = 0.5f), colors.outlineVariant.copy(alpha = 0.3f))), pill)
                .clickable(role = Role.Button, onClick = onMap).testTag("entity-location")
                .semantics { contentDescription = mapLabel },
            contentAlignment = Alignment.Center,
        ) {
            Icon(FoldedMapIcon, contentDescription = null, modifier = Modifier.size(20.dp), tint = colors.primary)
        }
    }
    extra()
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
