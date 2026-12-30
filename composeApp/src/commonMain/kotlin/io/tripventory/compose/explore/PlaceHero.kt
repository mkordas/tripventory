package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import io.tripventory.compose.StatIcons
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(entityTypeIcon(entityType), contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            label.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
            letterSpacing = 1.8.sp, color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** An invitation rather than a bare sentence: the calendar marks where visits will appear. */
@Composable
internal fun NoVisitsState(text: String) {
    Row(
        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    StatIcons.CalendarMonth, contentDescription = null, modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).testTag("entity-no-visits"),
        )
    }
}
