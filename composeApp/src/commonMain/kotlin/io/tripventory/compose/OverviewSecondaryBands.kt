package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Icon
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.AirportSetProgress
import io.tripventory.shared.offline.airports.AirportWorldSet

private fun OverviewSection.icon(): ImageVector = when (this) {
    OverviewSection.ACTIVE_WORLD_SETS -> StatIcons.Public
    OverviewSection.RARITY_VAULT_PREVIEW -> TripventoryIcons.Trophy
    OverviewSection.MONTHLY_CHART -> StatIcons.CalendarMonth
    OverviewSection.MARGIN_NOTE -> StatIcons.Timeline
}

private fun AirportWorldSet.overviewTitleKey(): String = when (this) {
    AirportWorldSet.MEGA_HUBS -> UiTextAviation.SET_MEGA_HUBS
    AirportWorldSet.EXTREME_APPROACHES_STOL -> UiTextAviation.SET_EXTREME
    AirportWorldSet.POLAR_RUNWAYS -> UiTextAviation.SET_POLAR
    AirportWorldSet.VAULTED_LEGENDS -> UiTextAviation.SET_VAULTED
}

private fun AirportWorldSet.overviewAccent(): Color = when (this) {
    AirportWorldSet.MEGA_HUBS -> RarityTier.RARE.accent()
    AirportWorldSet.EXTREME_APPROACHES_STOL -> RarityTier.EPIC.accent()
    AirportWorldSet.POLAR_RUNWAYS -> RarityTier.LEGENDARY.accent()
    AirportWorldSet.VAULTED_LEGENDS -> RarityTier.MYTHIC.accent()
}

/** Secondary sections stay configurable even when the collections band is hidden. */
@Composable
private fun OverviewSectionMenu(prefs: OverviewSectionPrefs, onToggle: (OverviewSection) -> Unit) {
    val strings = LocalUiStrings.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp).testTag("overview-section-switches")) {
            Icon(Icons.Filled.MoreVert, contentDescription = strings.text(UiTextWorld.OVERVIEW_SECTIONS_LABEL),
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(modifier = Modifier.widthIn(min = 224.dp), expanded = expanded, onDismissRequest = { expanded = false }) {
            OverviewSection.entries.forEach { section ->
                val selected = prefs.isVisible(section)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(section.toggleTestTag)
                        .toggleable(value = selected, role = Role.Checkbox, onValueChange = {
                            expanded = false
                            onToggle(section)
                        }).padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(section.icon(), contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(strings.text(section.labelKey), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Checkbox(checked = selected, onCheckedChange = null)
                }
            }
        }
    }
}

@Composable
internal fun RestoreAirportCollections(prefs: OverviewSectionPrefs, onToggle: (OverviewSection) -> Unit) {
    val section = OverviewSection.ACTIVE_WORLD_SETS
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.TextButton(
            onClick = { onToggle(section) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("overview-restore-world-sets"),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(LocalUiStrings.current.text(section.labelKey), style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(start = 6.dp))
        }
        OverviewSectionMenu(prefs, onToggle)
    }
}

internal fun overviewWorldSetsEmptyKey(projectionReady: Boolean, refreshPending: Boolean, available: Boolean): String =
    when {
        !projectionReady -> UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY
        available -> UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED
        refreshPending -> UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY
        else -> UiTextAviation.MF_NO_CATALOGUE
    }

/** Secondary Overview band showing progress across curated Airport World Sets. */
@Composable
internal fun OverviewActiveWorldSetsBand(
    sets: List<AirportSetProgress>,
    emptyCopyKey: String,
    modifier: Modifier = Modifier,
    prefs: OverviewSectionPrefs = OverviewSectionPrefs(),
    onToggle: ((OverviewSection) -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val accent = MaterialTheme.colorScheme.secondary

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag(OverviewSection.ACTIVE_WORLD_SETS.bandTestTag)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BandHeader(
                icon = StatIcons.Public,
                iconTint = accent,
                title = strings.text(UiTextWorld.OVERVIEW_SECTION_WORLD_SETS),
                prefs = prefs,
                onToggle = onToggle,
            )
            if (sets.isEmpty()) {
                BandCallout(strings.text(emptyCopyKey))
            } else {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 520.dp) 2 else 1
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        sets.chunked(columns).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                row.forEach { set ->
                                    WorldSetMiniCard(set, Modifier.weight(1f).fillMaxHeight())
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldSetMiniCard(set: AirportSetProgress, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val accent = if (set.done == 0) MaterialTheme.colorScheme.onSurfaceVariant else set.set.overviewAccent()
    val ratio = if (set.total <= 0) 0f else (set.done.toFloat() / set.total.toFloat()).coerceIn(0f, 1f)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.testTag("overview-world-set-${set.set.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.text(set.set.overviewTitleKey()),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = strings.text(UiTextAviation.SETS_PROGRESS, set.done, set.total),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            val track = RoundedCornerShape(50)
            Box(
                Modifier.fillMaxWidth().height(5.dp).clip(track)
                    .background(MaterialTheme.colorScheme.outlineVariant).progressSemantics(ratio)
            ) {
                if (ratio > 0f) Box(Modifier.fillMaxWidth(ratio).fillMaxHeight().background(accent, track))
            }
            if (set.visited.isNotEmpty()) {
                val preview = set.visited.take(6).joinToString(" · ") { it.iataCode }
                val suffix = if (set.visited.size > 6) " +${set.visited.size - 6}" else ""
                Text(
                    text = preview + suffix,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BandHeader(
    icon: ImageVector, iconTint: Color, title: String,
    prefs: OverviewSectionPrefs, onToggle: ((OverviewSection) -> Unit)?,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape).background(iconTint.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
            fontWeight = FontWeight.SemiBold
        )
        if (onToggle != null) {
            Row {
                IconButton(
                    onClick = { onToggle(OverviewSection.ACTIVE_WORLD_SETS) },
                    modifier = Modifier.size(48.dp).testTag("overview-hide-world-sets"),
                ) {
                    Icon(TripventoryIcons.Remove, contentDescription = LocalUiStrings.current.text(UiTextWorld.EXPLORE_LEDGER_SHOW_LESS),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
                OverviewSectionMenu(prefs, onToggle)
            }
        }
    }
}

@Composable
private fun BandCallout(message: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        )
    }
}
