package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.EntityRefDto

/** A rounded, softly outlined container with a small accent bar before its title; every block of the Entity Card uses it. */
@Composable
internal fun EntitySection(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(width = 4.dp, height = 18.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                trailing?.invoke()
            }
            content()
        }
    }
}

/** Round icon badge: filled with [tint] when [active], a quiet outline otherwise. */
@Composable
internal fun StatusBadge(icon: ImageVector, active: Boolean, modifier: Modifier = Modifier) {
    val accent = TripventorySemanticColors.success
    Surface(
        shape = CircleShape,
        color = if (active) accent else MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon, contentDescription = null, modifier = Modifier.size(22.dp),
                tint = if (active) TripventorySemanticColors.onSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Clickable place chips that wrap onto several lines (parents and contents). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaceChips(items: List<EntityRefDto>, tag: String, onOpen: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().testTag(tag), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { place ->
            AssistChip(
                onClick = { onOpen(place.id) },
                label = { Text(place.name) },
                leadingIcon = { Icon(entityTypeIcon(place.entityType), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
                shape = RoundedCornerShape(50),
            )
        }
    }
}

/** One Material vector per canonical entity type, so a list of mixed places reads at a glance. */
internal fun entityTypeIcon(entityType: String): ImageVector = when (entityType) {
    "CITY" -> StatIcons.LocationCity
    "ATTRACTION" -> StatIcons.Landscape
    "AIRPORT" -> StatIcons.FlightTakeoff
    "TRANSPORT_HUB" -> StatIcons.Train
    "TERRITORIAL_UNIT" -> StatIcons.Flag
    else -> StatIcons.Public
}

/** A set membership pill: localized set name plus its rank as a small accent badge. */
@Composable
internal fun SetPill(name: String, rank: Int?, progress: String? = null, onClick: (() -> Unit)? = null, description: String? = null, tag: String = "entity-set", isSelected: Boolean = false) {
    val accent = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(50),
        color = accent.copy(alpha = if (isSelected) 0.22f else 0.12f),
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, accent.copy(alpha = if (isSelected) 1f else 0.35f)),
        modifier = Modifier.testTag(tag).heightIn(min = 48.dp).let { m -> if (onClick != null) m.clickable(role = Role.Button, onClick = onClick).semantics { this.selected = isSelected } else m }
            .let { m -> if (description != null) m.semantics { contentDescription = description } else m },
    ) {
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = MaterialTheme.typography.labelLarge)
            progress?.let { Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("entity-set-progress")) }
            rank?.let {
                Surface(shape = RoundedCornerShape(50), color = accent) {
                    Text("#$it", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.surface, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }
    }
}

/** Readable set name: the localized title for known curated sets, otherwise the code with spaces instead of underscores. */
@Composable
internal fun setDisplayName(code: String): String {
    val strings = LocalUiStrings.current
    val key = when (code) {
        "WORLD_UNESCO" -> UiTextWorld.EXPLORE_SET_UNESCO_TITLE
        "TOP_1000_SIGHTS" -> UiTextEntity.SET_TOP_1000
        "WORLD_ICONS_250" -> UiTextEntity.SET_WORLD_ICONS
        "WORLD_ISLANDS" -> UiTextEntity.SET_WORLD_ISLANDS
        "WORLD_NATIONAL_PARKS" -> UiTextEntity.SET_WORLD_NATIONAL_PARKS
        "WORLD_PEAKS_VOLCANOES" -> UiTextEntity.SET_WORLD_PEAKS_VOLCANOES
        "WORLD_WATERFALLS" -> UiTextEntity.SET_WORLD_WATERFALLS
        "WORLD_CAVES" -> UiTextEntity.SET_WORLD_CAVES
        "WORLD_DESERTS" -> UiTextEntity.SET_WORLD_DESERTS
        "WORLD_RIVERS_LONGEST_100" -> UiTextEntity.SET_WORLD_RIVERS_LONGEST_100
        "WORLD_RIVERS_BEAUTIFUL" -> UiTextEntity.SET_WORLD_RIVERS_BEAUTIFUL
        "WORLD_LAKES_LARGEST_100" -> UiTextEntity.SET_WORLD_LAKES_LARGEST_100
        "WORLD_LAKES_BEAUTIFUL" -> UiTextEntity.SET_WORLD_LAKES_BEAUTIFUL
        else -> null
    }
    return key?.let(strings::text) ?: code.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
}


/** The same collectible vector vocabulary as WorldSetCard; place-specific art is supplied by TV-818. */
internal fun setEmblemCategory(code: String): CollectibleCategory = when (code) {
    "WORLD_UNESCO" -> CollectibleCategory.UNESCO
    "WORLD_ISLANDS" -> CollectibleCategory.ISLAND
    "WORLD_NATIONAL_PARKS" -> CollectibleCategory.NATIONAL_PARK
    "WORLD_PEAKS_VOLCANOES" -> CollectibleCategory.MOUNTAIN_PEAK
    "WORLD_WATERFALLS" -> CollectibleCategory.WATERFALL
    "WORLD_CAVES" -> CollectibleCategory.CAVE
    "WORLD_DESERTS" -> CollectibleCategory.DESERT
    "WORLD_RIVERS_LONGEST_100", "WORLD_RIVERS_BEAUTIFUL" -> CollectibleCategory.RIVER
    "WORLD_LAKES_LARGEST_100", "WORLD_LAKES_BEAUTIFUL" -> CollectibleCategory.LAKE
    else -> CollectibleCategory.LANDMARK
}
