package io.tripventory.compose.aviation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.accent
import io.tripventory.shared.flight.AircraftCatalogEntry
import io.tripventory.shared.flight.AircraftCollectionScope
import io.tripventory.shared.flight.AviationAlbumKind
import io.tripventory.shared.flight.AviationAlbumProgress
import io.tripventory.shared.flight.CollectedAircraftRecord

internal enum class AircraftOwnershipFilter(val labelKey: String) {
    COLLECTED(UiTextAviationCollection.FILTER_COLLECTED),
    MISSING(UiTextAviationCollection.FILTER_MISSING),
    ALL(UiTextAviationCollection.FILTER_ALL),
}

internal enum class AircraftSortOrder(val labelKey: String) {
    RAREST(UiTextAviationCollection.SORT_RAREST),
    MOST_FLOWN(UiTextAviationCollection.SORT_MOST_FLOWN),
    RECENT(UiTextAviationCollection.SORT_RECENT),
    MAKER(UiTextAviationCollection.SORT_MAKER),
}

private data class AircraftGridItem(
    val icao: String,
    val label: String,
    val manufacturer: String,
    val family: String,
    val entry: AircraftCatalogEntry?,
    val record: CollectedAircraftRecord?,
) {
    val collected: Boolean get() = (record?.flights ?: 0) > 0
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AircraftCollectionSection(
    state: AviationCollectionState,
    onOpenAircraft: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var ownership by remember { mutableStateOf(AircraftOwnershipFilter.COLLECTED) }
    var selectedScope by remember { mutableStateOf<AircraftCollectionScope?>(null) }
    var sortOrder by remember { mutableStateOf(AircraftSortOrder.RAREST) }
    var selectedMaker by remember { mutableStateOf<String?>(null) }
    var filtersExpanded by remember { mutableStateOf(false) }

    // Default to All when user hasn't collected any aircraft yet so they can explore what exists.
    val effectiveOwnership = remember(ownership, state.aircraftRecords.size) {
        if (ownership == AircraftOwnershipFilter.COLLECTED && state.aircraftRecords.isEmpty() && state.catalogueAvailable) {
            AircraftOwnershipFilter.ALL
        } else ownership
    }

    val manufacturers = remember(state.catalogEntries) {
        state.catalogEntries.mapNotNull { it.manufacturer.takeIf(String::isNotBlank) }.distinct().sorted()
    }

    val items = remember(state, effectiveOwnership, selectedScope, sortOrder, selectedMaker) {
        val base: List<AircraftGridItem> = when (effectiveOwnership) {
            AircraftOwnershipFilter.COLLECTED -> state.aircraftRecords.map { rec ->
                AircraftGridItem(
                    icao = rec.typeCode,
                    label = rec.entry?.model ?: rec.label,
                    manufacturer = rec.entry?.manufacturer.orEmpty(),
                    family = rec.entry?.family.orEmpty(),
                    entry = rec.entry,
                    record = rec,
                )
            }
            AircraftOwnershipFilter.MISSING -> state.catalogEntries
                .filter { it.icao !in state.aircraftRecordsByIcao && !it.isNonPassenger }
                .map { entry ->
                    AircraftGridItem(entry.icao, entry.model, entry.manufacturer, entry.family, entry, null)
                }
            AircraftOwnershipFilter.ALL -> {
                val known = state.catalogEntries
                    .filter { !it.isNonPassenger || it.icao in state.aircraftRecordsByIcao }
                    .map { entry ->
                        AircraftGridItem(entry.icao, entry.model, entry.manufacturer, entry.family, entry, state.aircraftRecordsByIcao[entry.icao])
                    }
                val unknown = state.aircraftRecords.filter { !it.isKnownType }.map { rec ->
                    AircraftGridItem(rec.typeCode, rec.typeCode, "", "", null, rec)
                }
                known + unknown
            }
        }
        val filtered = base.filter { item ->
            val scopeMatch = selectedScope == null || item.entry?.scope == selectedScope
            val makerMatch = selectedMaker == null || item.manufacturer == selectedMaker
            scopeMatch && makerMatch
        }
        when (sortOrder) {
            AircraftSortOrder.RAREST -> filtered.sortedWith(
                compareByDescending<AircraftGridItem> { it.collected }
                    .thenBy { it.entry?.rarity?.ordinal ?: Int.MAX_VALUE }
                    .thenByDescending { it.record?.flights ?: 0 }
                    .thenBy { it.label }
            )
            AircraftSortOrder.MOST_FLOWN -> filtered.sortedWith(
                compareByDescending<AircraftGridItem> { it.record?.flights ?: 0 }
                    .thenBy { it.entry?.rarity?.ordinal ?: Int.MAX_VALUE }
                    .thenBy { it.label }
            )
            AircraftSortOrder.RECENT -> filtered.sortedWith(
                compareByDescending<AircraftGridItem> { it.record?.latestFlownDate.orEmpty() }
                    .thenByDescending { it.collected }
                    .thenBy { it.label }
            )
            AircraftSortOrder.MAKER -> filtered.sortedWith(
                compareBy<AircraftGridItem> { it.manufacturer.ifBlank { "zzz" } }
                    .thenBy { it.family }
                    .thenBy { it.label }
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth().testTag("aircraft-collection-section")) {
        // Slim capsule filter bar with progressive disclosure for scope/sort/manufacturer
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AircraftOwnershipFilter.entries.forEach { option ->
                    SlimCapsulePill(
                        label = strings.text(option.labelKey),
                        isSelected = option == effectiveOwnership,
                        onClick = { ownership = option },
                        tag = "aircraft-filter-${option.name.lowercase()}",
                    )
                }
            }
            TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    filtersExpanded = !filtersExpanded
                },
                modifier = Modifier.heightIn(min = 40.dp).testTag("aircraft-filter-more"),
            ) {
                Text(strings.text(UiTextAviationCollection.FILTER_MORE), style = MaterialTheme.typography.labelMedium)
                Icon(
                    if (filtersExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        AnimatedVisibility(visible = filtersExpanded) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().testTag("aircraft-filter-drawer"),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(strings.text(UiTextAviationCollection.FILTER_SCOPE), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SlimCapsulePill(strings.text(UiTextAviationCollection.FILTER_ALL), selectedScope == null, { selectedScope = null })
                        listOf(
                            AircraftCollectionScope.ESSENTIALS to UiTextAviationCollection.SCOPE_ESSENTIALS,
                            AircraftCollectionScope.COMMERCIAL to UiTextAviationCollection.SCOPE_COMMERCIAL,
                            AircraftCollectionScope.EXTENDED to UiTextAviationCollection.SCOPE_EXTENDED,
                            AircraftCollectionScope.LEGACY to UiTextAviationCollection.SCOPE_LEGACY,
                        ).forEach { (scope, key) ->
                            SlimCapsulePill(strings.text(key), selectedScope == scope, { selectedScope = scope })
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                    Text(strings.text(UiTextAviationCollection.FILTER_SORT), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AircraftSortOrder.entries.forEach { order ->
                            SlimCapsulePill(strings.text(order.labelKey), sortOrder == order, { sortOrder = order })
                        }
                    }
                    if (manufacturers.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                        Text(strings.text(UiTextAviationCollection.FILTER_MAKER), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SlimCapsulePill(strings.text(UiTextAviationCollection.FILTER_MAKER_ALL), selectedMaker == null, { selectedMaker = null })
                            manufacturers.take(10).forEach { maker ->
                                SlimCapsulePill(maker, selectedMaker == maker, { selectedMaker = maker })
                            }
                        }
                    }
                }
            }
        }

        if (!state.catalogueAvailable && state.aircraftRecords.isEmpty()) {
            Text(
                strings.text(UiTextAviationCollection.CATALOGUE_UNAVAILABLE),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            // Responsive collector grid (2 columns on wide >= 700 dp, 1 compact row-card on phone / 200% font scale)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effective = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = if (effective >= 880f) 3 else if (effective >= 560f) 2 else 1
                val spacing = 12.dp
                val cellWidth = (maxWidth - spacing * (columns - 1)) / columns
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items.take(60).forEach { item ->
                        AircraftCollectorCard(
                            item = item,
                            onClick = { onOpenAircraft(item.icao) },
                            modifier = Modifier.width(cellWidth),
                        )
                    }
                }
            }
        }

        // Curated Aircraft Albums
        if (state.aircraftAlbums.isNotEmpty()) {
            Text(
                strings.text(UiTextAviationCollection.ALBUMS_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 6.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.aircraftAlbums.forEach { album ->
                    AviationAlbumCard(
                        album = album,
                        onMemberClick = { member -> onOpenAircraft(member.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AircraftCollectorCard(
    item: AircraftGridItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val tier = item.entry?.tier
    val accent = when {
        item.entry?.isLegacy == true && item.collected -> TripventorySemanticColors.achievement
        tier != null -> tier.accent()
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val repeatTail = item.record?.repeatTails?.firstOrNull()
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (item.collected) accent.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
        modifier = modifier.heightIn(min = 96.dp).testTag("aircraft-card-${item.icao}"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AircraftCardIllustration(
                icao = item.icao,
                rarity = tier,
                collected = item.collected,
                isLegacy = item.entry?.isLegacy == true,
                modifier = Modifier.size(width = 76.dp, height = 64.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        item.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (tier != null) RarityBadge(tier)
                }
                val subtitle = listOfNotNull(
                    item.manufacturer.takeIf(String::isNotBlank),
                    item.icao,
                ).joinToString(" · ").ifBlank { strings.text(UiTextAviationCollection.UNKNOWN_TYPE) }
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.collected && item.record != null) {
                    val tailNote = repeatTail?.let { " · ${it.first} ×${it.second}" }.orEmpty()
                    Text(
                        strings.text(UiTextAviationCollection.FLIGHT_COUNT, item.record.flights) + tailNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = TripventorySemanticColors.success,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    val avail = item.entry?.availability?.name?.let { strings.text(availabilityLabelKey(it)) }
                        ?: strings.text(UiTextAviationCollection.MISSING_STATUS)
                    Text(
                        avail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AviationAlbumCard(
    album: AviationAlbumProgress,
    onMemberClick: (io.tripventory.shared.flight.AviationAlbumMember) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var expanded by remember { mutableStateOf(false) }
    val barColor = when {
        album.isComplete -> TripventorySemanticColors.achievement
        album.id.isLegacy -> TripventorySemanticColors.achievement.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (album.isComplete) TripventorySemanticColors.achievement.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth().testTag("aviation-album-${album.id.name.lowercase()}"),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().clickable {
                    focus.clearFocus(force = true)
                    expanded = !expanded
                }.heightIn(min = 48.dp),
            ) {
                AviationAlbumEmblem(album.id, album.isComplete, Modifier.size(44.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            strings.text(album.id.titleKey),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (album.isComplete) {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = strings.text(UiTextAviationCollection.ALBUM_COMPLETE),
                                tint = TripventorySemanticColors.achievement,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        strings.text(album.id.subtitleKey),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        strings.text(UiTextAviationCollection.ALBUM_PROGRESS, album.done, album.total),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (album.isComplete) TripventorySemanticColors.achievement else MaterialTheme.colorScheme.onSurface,
                    )
                    if (album.id.isLegacy) {
                        Text(
                            strings.text(UiTextAviationCollection.ALBUM_LEGACY),
                            style = MaterialTheme.typography.labelSmall,
                            color = TripventorySemanticColors.achievement,
                        )
                    } else if (album.id.kind == AviationAlbumKind.CURATED_EDITION) {
                        Text(
                            strings.text(UiTextAviationCollection.ALBUM_EDITION_BADGE),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            LinearProgressIndicator(
                progress = { album.fraction },
                color = barColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                gapSize = 0.dp,
                drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
            )
            AnimatedVisibility(visible = expanded) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    album.members.forEach { member ->
                        val chipColor = when {
                            member.collected -> TripventorySemanticColors.success.copy(alpha = 0.16f)
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        }
                        val chipTextColor = when {
                            member.collected -> TripventorySemanticColors.success
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Surface(
                            onClick = { onMemberClick(member) },
                            shape = RoundedCornerShape(50),
                            color = chipColor,
                            border = BorderStroke(
                                1.dp,
                                if (member.collected) TripventorySemanticColors.success.copy(alpha = 0.45f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                            ),
                            modifier = Modifier.heightIn(min = 32.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (member.collected) {
                                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = chipTextColor, modifier = Modifier.size(13.dp))
                                }
                                Text(member.label, style = MaterialTheme.typography.labelSmall, color = chipTextColor, fontWeight = if (member.collected) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SlimCapsulePill(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String? = null,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
        modifier = modifier
            .heightIn(min = 34.dp)
            .let { if (tag != null) it.testTag(tag) else it }
            .semantics { selected = isSelected },
    ) {
        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
