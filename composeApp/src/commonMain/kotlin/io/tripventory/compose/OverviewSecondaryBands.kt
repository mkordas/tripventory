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
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import io.tripventory.shared.api.AirportSnapshotEntryDto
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
import io.tripventory.shared.offline.airports.AirportSetProgress
import io.tripventory.shared.offline.airports.AirportWorldSet
import io.tripventory.shared.domain.RarityTier

private fun OverviewSection.icon(): ImageVector = when (this) {
    OverviewSection.ACTIVE_WORLD_SETS -> StatIcons.Public
    OverviewSection.RARITY_VAULT_PREVIEW -> TripventoryIcons.Trophy
    OverviewSection.MONTHLY_CHART -> StatIcons.CalendarMonth
    OverviewSection.MARGIN_NOTE -> StatIcons.Timeline
}

private fun AirportWorldSet.overviewTitleKey(): String = when (this) {
    AirportWorldSet.MEGA_HUBS -> UiTextWorld.OVERVIEW_AIRPORT_HUBS
    AirportWorldSet.EXTREME_APPROACHES_STOL -> UiTextWorld.OVERVIEW_AIRPORT_EXTREME
    AirportWorldSet.POLAR_RUNWAYS -> UiTextWorld.OVERVIEW_AIRPORT_POLAR
    AirportWorldSet.VAULTED_LEGENDS -> UiTextWorld.OVERVIEW_AIRPORT_HISTORIC
    AirportWorldSet.CROWN_JEWELS -> UiTextWorld.OVERVIEW_AIRPORT_CROWN_JEWELS
}

internal fun AirportWorldSet.overviewAccent(): Color = when (this) {
    AirportWorldSet.MEGA_HUBS -> TripventorySemanticColors.hub
    AirportWorldSet.EXTREME_APPROACHES_STOL -> TripventorySemanticColors.challengingApproach
    AirportWorldSet.POLAR_RUNWAYS -> TripventorySemanticColors.polar
    AirportWorldSet.VAULTED_LEGENDS -> TripventorySemanticColors.achievement
    AirportWorldSet.CROWN_JEWELS -> RarityTier.EPIC.accent()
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
    historyIncomplete: Boolean = false,
    prefs: OverviewSectionPrefs = OverviewSectionPrefs(),
    onToggle: ((OverviewSection) -> Unit)? = null,
    crownPartialCatalogue: AirportSetProgress? = null,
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
            if (historyIncomplete) {
                BandCallout(strings.text(UiTextWorld.OVERVIEW_AIRPORT_HISTORY_INCOMPLETE))
            }
            val crownNotice = (crownPartialCatalogue ?: sets.firstOrNull { it.set == AirportWorldSet.CROWN_JEWELS })
                ?.let { crownCatalogueNotice(it, strings) }
            crownNotice?.let {
                val hasActiveCrown = sets.any { set -> set.set == AirportWorldSet.CROWN_JEWELS }
                BandCallout(if (hasActiveCrown) it else "${strings.text(UiTextAviation.SET_CROWN_JEWELS)}: $it")
            }
            if (sets.isEmpty()) {
                // A catalogue gap leaves the absence of Crown visits unknown; do
                // not turn it into the settled-empty state or force a zero card.
                if (!historyIncomplete && crownNotice == null) BandCallout(strings.text(emptyCopyKey))
            } else {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val capacity = (maxWidth / (244.dp * LocalDensity.current.fontScale)).toInt().coerceAtLeast(1)
                    val columns = if (sets.size == 4 && capacity == 3) 2 else capacity
                    var selected by remember(sets) { mutableStateOf<AirportWorldSet?>(null) }
                    sets.firstOrNull { it.set == selected }?.let { highlight ->
                        AirportHighlightDetails(highlight) { selected = null }

                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        sets.chunked(columns).forEach { row ->
                            if (row.size == 1) {
                                AirportHighlight(row.single(), Modifier.fillMaxWidth()) { selected = row.single().set }
                            } else Row(
                                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                row.forEach { set ->
                                    AirportHighlight(set, Modifier.weight(1f).fillMaxHeight()) { selected = set.set }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun AirportWorldSet.overviewDescriptionKey(): String? = when (this) {
    AirportWorldSet.MEGA_HUBS -> UiTextWorld.OVERVIEW_AIRPORT_HUBS_DESCRIPTION
    AirportWorldSet.EXTREME_APPROACHES_STOL -> UiTextWorld.OVERVIEW_AIRPORT_EXTREME_DESCRIPTION
    AirportWorldSet.POLAR_RUNWAYS -> UiTextWorld.OVERVIEW_AIRPORT_POLAR_DESCRIPTION
    AirportWorldSet.VAULTED_LEGENDS -> UiTextWorld.OVERVIEW_AIRPORT_HISTORIC_DESCRIPTION
    AirportWorldSet.CROWN_JEWELS -> null
}

internal fun AirportWorldSet.highlightIcon() = when (this) {
    AirportWorldSet.MEGA_HUBS -> StatIcons.Public
    AirportWorldSet.EXTREME_APPROACHES_STOL -> StatIcons.Flame
    AirportWorldSet.POLAR_RUNWAYS -> StatIcons.Snowflake
    AirportWorldSet.VAULTED_LEGENDS -> StatIcons.EmojiEvents
    AirportWorldSet.CROWN_JEWELS -> StatIcons.EmojiEvents
}

@Composable
private fun AirportHighlight(set: AirportSetProgress, modifier: Modifier, onClick: () -> Unit) {
    val accent = set.set.overviewAccent()
    val preview = set.visited.take(3).joinToString(" · ") { it.iataCode }
    val suffix = if (set.done > 3) " +${set.done - 3}" else ""
    val city = set.visited.singleOrNull()?.cityName?.takeIf { it.isNotBlank() }
    val stacked = LocalDensity.current.fontScale > 1.3f
    val card = modifier.clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.16f), Color.Transparent)))
            .testTag("overview-world-set-${set.set.name.lowercase()}")
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = if (stacked && set.crownCoverage != null) 10.dp else 16.dp)
    val labels: @Composable (Modifier) -> Unit = { labelModifier ->
        Column(labelModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(LocalUiStrings.current.text(set.set.overviewTitleKey()), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold)
            Text(if (city == null) preview + suffix else "$preview · $city",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (stacked) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            if (set.crownCoverage != null && !stacked) {
                Text(airportSetProgressText(set, LocalUiStrings.current), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (stacked && set.crownCoverage != null) {
        // At large font scale the truthful progress label needs the entire card width.
        // Remove the decorative icon/chevron row, not any of the user-facing facts.
        Column(card, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(LocalUiStrings.current.text(set.set.overviewTitleKey()),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(airportSetProgressText(set, LocalUiStrings.current),
                modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold, color = accent)
            Text(if (city == null) preview + suffix else "$preview · $city",
                modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else if (stacked) {
        Column(card, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(set.set.highlightIcon(), null, tint = accent, modifier = Modifier.size(24.dp))
                Text(set.done.toString(), modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = accent)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = accent)
            }
            labels(Modifier.fillMaxWidth())
        }
    } else Row(
        card,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(min = 40.dp)) {
            Icon(set.set.highlightIcon(), null, tint = accent, modifier = Modifier.size(20.dp))
            Text(set.done.toString(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = accent)
        }
        labels(Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = accent, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun AirportHighlightDetails(set: AirportSetProgress, onClose: () -> Unit) {
    val strings = LocalUiStrings.current
    val accent = set.set.overviewAccent()
    var selected by remember(set) { mutableStateOf<AirportSnapshotEntryDto?>(null) }
    // Replace the category modal, rather than mounting a second focus root and duplicate close tag.
    val selectedAirport = selected
    if (selectedAirport != null) {
        AirportChipDialog(selectedAirport.iataCode, mapOf(selectedAirport.iataCode to selectedAirport), strings) { selected = null }
        return
    }
    ChipCardShell(set.set.highlightIcon(), strings.text(set.set.overviewTitleKey()),
        "overview-airport-highlight", strings.text(UiTextDiscovery.CARD_CLOSE), onClose, iconTint = accent) {
        set.set.overviewDescriptionKey()?.let { description ->
            Text(strings.text(description), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        io.tripventory.compose.aviation.LocalJournal.current?.let { journal ->
            androidx.compose.material3.TextButton(onClick = { onClose(); journal.open("airports") }) {
                Text(strings.text(io.tripventory.compose.aviation.UiTextAviationCollection.EXPLORE_AVIATION_OPEN))
            }
        }
        Column {
            set.visited.forEach { airport ->
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .testTag("overview-airport-${airport.geoEntityId}")
                        .clickable(role = Role.Button) { selected = airport }
                        .heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(airport.iataCode, color = accent, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Column(Modifier.weight(1f)) {
                        Text(airport.name, style = MaterialTheme.typography.bodyMedium)
                        val place = listOfNotNull(airport.cityName, airport.countryName).distinct().joinToString(" · ")
                        if (place.isNotBlank()) Text(place, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (set.crownCoverage != null) {
            Text(airportSetProgressText(set, strings),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
            crownCatalogueNotice(set, strings)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center)
            }
            if (!set.historyKnown) Text(strings.text(UiTextWorld.OVERVIEW_AIRPORT_HISTORY_INCOMPLETE),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
        } else Text(strings.text(UiTextWorld.OVERVIEW_AIRPORT_CATALOGUE_COUNT, set.total),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center)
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
