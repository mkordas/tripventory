package io.tripventory.compose.explore

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
internal fun UnescoKindIcon(kind: UnescoKind, modifier: Modifier) {
    val tint = kind.tint()
    if (kind != UnescoKind.MIXED) {
        CollectibleEmblem(kind.emblem(), tint, modifier)
        return
    }
    // A mountain silhouette and a classical temple: both heritage values, one property.
    Canvas(modifier) {
        val x = size.width / 24f
        val y = size.height / 24f
        fun silhouette(vararg points: Pair<Float, Float>) {
            val path = Path().apply {
                moveTo(points.first().first * x, points.first().second * y)
                points.drop(1).forEach { (px, py) -> lineTo(px * x, py * y) }
                close()
            }
            drawPath(path, tint)
        }
        silhouette(1f to 17f, 9f to 3f, 17f to 17f)
        silhouette(12f to 12f, 18f to 8f, 24f to 12f)
        silhouette(13f to 13f, 15f to 13f, 15f to 20f, 13f to 20f)
        silhouette(17f to 13f, 19f to 13f, 19f to 20f, 17f to 20f)
        silhouette(21f to 13f, 23f to 13f, 23f to 20f, 21f to 20f)
        silhouette(11f to 21f, 24f to 21f, 24f to 23f, 11f to 23f)
    }
}

@Composable
internal fun UnescoKindLabel(kind: UnescoKind, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        UnescoKindIcon(kind, Modifier.size(16.dp))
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
    emptyMeansAll: Boolean = false,
    compact: Boolean = false
) {
    val strings = LocalUiStrings.current
    val all = UnescoKind.entries.toSet()
    ExplorePillRow(modifier) {
        val allSelected = selected == all || (emptyMeansAll && selected.isEmpty())
        Row(verticalAlignment = Alignment.CenterVertically) {
            ExplorePill(
                selected = allSelected,
                onClick = { onSelection(if (emptyMeansAll) emptySet() else all) },
                label = "${strings.text(if (compact) UiTextWorld.EXPLORE_CAT_ALL else UiTextWorld.UNESCO_ALL)} · $allTotal",
                modifier = Modifier.testTag("unesco-kind-all")
            )
            if (compact && !emptyMeansAll && selected.isNotEmpty()) {
                IconButton(onClick = { onSelection(emptySet()) },
                    modifier = Modifier.size(48.dp).testTag("unesco-kind-clear")) {
                    Icon(Icons.Filled.Clear, contentDescription = strings.text(UiTextWorld.UNESCO_CLEAR),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (!compact && !emptyMeansAll && selected.isNotEmpty()) TextButton(onClick = { onSelection(emptySet()) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("unesco-kind-clear")) {
            Text(strings.text(UiTextWorld.UNESCO_CLEAR))
        }
        UnescoKind.entries.forEach { kind ->
            ExplorePill(
                selected = selected == setOf(kind),
                onClick = { onSelection(setOf(kind)) },
                label = "${strings.text(kind.labelKey())} · ${counts[kind] ?: 0}",
                leading = { UnescoKindIcon(kind, Modifier.size(15.dp)) },
                modifier = Modifier.testTag("unesco-kind-${kind.name.lowercase()}")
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
    if (labels.isNotEmpty()) Text(labels.distinct().joinToString(" · "), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun UnescoBadge(kind: UnescoKind, placeId: String, named: Boolean = false) {
    val label = "UNESCO · ${LocalUiStrings.current.text(kind.labelKey())}"
    var expanded by remember(placeId, kind) { mutableStateOf(false) }
    Box {
        val tint = kind.tint()
        // A ringed seal reads as an official listing; a bare emblem looks like another category icon.
        Row(
            Modifier.testTag("explore-unesco-kind-$placeId")
                .semantics { contentDescription = label }
                .clip(CircleShape)
                .clickable(role = Role.Button) { expanded = true }
                .background(tint.copy(alpha = .16f))
                .border(1.dp, tint.copy(alpha = .6f), CircleShape)
                .padding(start = 4.dp, end = if (named) 7.dp else 4.dp, top = 3.dp, bottom = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UnescoKindIcon(kind, Modifier.size(14.dp))
            if (named) Text("UNESCO", Modifier.clearAndSetSemantics { }, color = tint, maxLines = 1,
                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
        }
        if (expanded) {
            Popup(
                alignment = Alignment.BottomStart,
                offset = IntOffset(0, with(LocalDensity.current) { (-24).dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shadowElevation = 6.dp,
                    modifier = Modifier.clickable { expanded = false },
                ) {
                    UnescoKindLabel(kind, Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                }
            }
        }
    }
}
