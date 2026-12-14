package io.tripventory.compose.explore

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.shared.explore.UnescoKind

internal fun unescoKind(raw: String?): UnescoKind? = UnescoKind.entries.firstOrNull { it.name == raw }

internal fun UnescoKind.labelKey(): String = when (this) {
    UnescoKind.CULTURAL -> UiTextWorld.UNESCO_CULTURAL
    UnescoKind.NATURAL -> UiTextWorld.UNESCO_NATURAL
    UnescoKind.MIXED -> UiTextWorld.UNESCO_MIXED
}

internal fun UnescoKind.emblem(): CollectibleCategory = when (this) {
    UnescoKind.CULTURAL -> CollectibleCategory.MONUMENT
    UnescoKind.NATURAL -> CollectibleCategory.NATIONAL_PARK
    UnescoKind.MIXED -> CollectibleCategory.LANDSCAPE
}

@Composable
internal fun UnescoKind.tint(): Color {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.4f
    return when (this) {
        UnescoKind.CULTURAL -> if (dark) Color(0xFFE2B965) else Color(0xFF855B17)
        UnescoKind.NATURAL -> if (dark) Color(0xFF82D4A3) else Color(0xFF246D46)
        UnescoKind.MIXED -> if (dark) Color(0xFFC9AEFA) else Color(0xFF6944A1)
    }
}

@Composable
internal fun UnescoKindLabel(kind: UnescoKind, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        CollectibleEmblem(category = kind.emblem(), tint = kind.tint(), modifier = Modifier.size(16.dp))
        Text("UNESCO · ${strings.text(kind.labelKey())}", style = MaterialTheme.typography.labelMedium, color = kind.tint())
    }
}

/** Shared by the collection browser and Living Atlas filter toolbar; counts are provided by the caller's current scope. */
@Composable
internal fun UnescoKindFilterBar(
    counts: Map<UnescoKind, Int>,
    selected: Set<UnescoKind>,
    onSelection: (Set<UnescoKind>) -> Unit,
    modifier: Modifier = Modifier,
    allTotal: Int = counts.values.sum(),
    emptyMeansAll: Boolean = false
) {
    val strings = LocalUiStrings.current
    val all = UnescoKind.entries.toSet()
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val allSelected = selected == all || (emptyMeansAll && selected.isEmpty())
        FilterChip(
            selected = allSelected,
            onClick = { onSelection(if (allSelected || emptyMeansAll) emptySet() else all) },
            label = { Text("${strings.text(UiTextWorld.UNESCO_ALL)} · $allTotal") },
            modifier = Modifier.heightIn(min = 48.dp).testTag("unesco-kind-all")
        )
        UnescoKind.entries.forEach { kind ->
            FilterChip(
                selected = selected == setOf(kind),
                onClick = { onSelection(if (selected == setOf(kind)) emptySet() else setOf(kind)) },
                label = { Text("${strings.text(kind.labelKey())} · ${counts[kind] ?: 0}") },
                leadingIcon = { CollectibleEmblem(kind.emblem(), kind.tint(), Modifier.size(16.dp)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("unesco-kind-${kind.name.lowercase()}")
            )
        }
    }
}

/** Preserve the attraction taxonomy and cross-listed collections next to the official UNESCO label. */
@Composable
internal fun UnescoAttractionMetadata(categoryCode: String?, worldSetCodes: List<String>) {
    val strings = LocalUiStrings.current
    val category = categoryCode?.takeIf { it in setOf("LANDMARK", "PARK", "ISLAND", "PEAK", "VOLCANO", "WATERFALL", "CAVE", "GLACIER", "DESERT", "CANYON", "CAPE") }
    val labels = mutableListOf<String>()
    category?.let { labels += strings.text(UiTextEntity.CATEGORY_PREFIX + it.lowercase()) }
    for (code in worldSetCodes.filterNot { it == "WORLD_UNESCO" || it == "UNESCO_SITES" }.distinct()) {
        labels += setDisplayName(code)
    }
    if (labels.isNotEmpty()) Text(labels.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
