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
    val journal = LocalJournal.current ?: remember { CollectionJournal {} }
    var ownership by journal.ownershipState
    var selectedScope by journal.scopeState
    var sortOrder by journal.sortState
    var selectedMaker by journal.makerState
    var filtersExpanded by journal.filtersState

    // Default to All when user hasn't collected any aircraft yet so they can explore what exists.
    val effectiveOwnership = remember(ownership, state.aircraftRecords.size) {
        if (ownership == AircraftOwnershipFilter.COLLECTED && state.aircraftRecords.isEmpty() && state.catalogueAvailable) {
            AircraftOwnershipFilter.ALL
        } else ownership
    }

    val manufacturers = remember(state.catalogEntries) {
        state.catalogEntries.mapNotNull { it.manufacturer.takeIf(String::isNotBlank) }.distinct().sorted()
    }

    val query = journal.query.trim()
    val tier = journal.tier
    val items = remember(state, effectiveOwnership, selectedScope, sortOrder, selectedMaker, query, tier, journal.goalOnly, journal.goals) {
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
            scopeMatch && makerMatch && (tier == null || item.entry?.tier?.name == tier) &&
                (!journal.goalOnly || item.icao in journal.goals) &&
                (query.isBlank() || listOf(item.icao, item.label, item.manufacturer, item.family)
                    .any { it.contains(query, ignoreCase = true) })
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
        CollectionSearch(journal.query) { journal.query = it }
        RaritySelection()
        if (items.isEmpty()) {
            Text("0 / ${state.catalogEntries.size}", style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = {
                journal.query = ""
                journal.tier = null
                journal.goalOnly = false
                selectedMaker = null
                selectedScope = null
                ownership = AircraftOwnershipFilter.ALL
            }) { Text(strings.text(UiTextAviationCollection.FILTER_ALL)) }
        }
        if (journal.goals.isNotEmpty()) {
            SlimCapsulePill(journalText("goal"), journal.goalOnly, {
                journal.goalOnly = !journal.goalOnly
                if (journal.goalOnly) ownership = AircraftOwnershipFilter.ALL
            }, tag = "aircraft-goals")
        }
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
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        io.tripventory.shared.domain.RarityTier.entries.reversed().forEach { level ->
                            FilterTier(level, journal)
                        }
                    }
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
                            manufacturers.forEach { maker ->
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
            // Keep at least 141 effective dp for each tile, including at larger text scales.
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effective = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = when {
                    effective >= 960f -> 5
                    effective >= 710f -> 4
                    effective >= 510f -> 3
                    effective >= 294f -> 2
                    else -> 1
                }
                val spacing = 12.dp
                val cellWidth = (maxWidth - spacing * (columns - 1)) / columns
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items.take(journal.limit).forEach { item ->
                        AircraftCollectorCard(
                            item = item,
                            onClick = { onOpenAircraft(item.icao) },
                            modifier = Modifier.width(cellWidth),
                        )
                    }
                }
            }
        }

        if (items.size > journal.limit) {
            androidx.compose.material3.TextButton(onClick = { journal.limit += 12 }, modifier = Modifier.fillMaxWidth()) {
                Text(journalText("more") + " · ${journal.limit} / ${items.size}")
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
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (item.collected) accent.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)),
        modifier = modifier.heightIn(min = 96.dp).testTag("aircraft-card-${item.icao}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            AircraftCardIllustration(
                icao = item.icao, rarity = tier, collected = item.collected,
                isLegacy = item.entry?.isLegacy == true,
                modifier = Modifier.fillMaxWidth().height(112.dp),
            )
            Text(item.icao, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(item.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (tier != null) RarityBadge(tier)
            val count = item.record?.flights
            Text(
                if (count != null) strings.text(UiTextAviationCollection.FLIGHT_COUNT, count)
                else strings.text(UiTextAviationCollection.MISSING_STATUS),
                style = MaterialTheme.typography.labelMedium,
                color = if (item.collected) TripventorySemanticColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AviationAlbumCard(
    album: AviationAlbumProgress,
    initiallyExpanded: Boolean = false,
    onMemberClick: (io.tripventory.shared.flight.AviationAlbumMember) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var expanded by remember(album.id, initiallyExpanded) { mutableStateOf(initiallyExpanded) }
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
                    if (album.isComplete) {
                        Column {
                            Text(journalText("complete"), color = TripventorySemanticColors.achievement)
                            AviationStory(strings.text(album.id.titleKey), journalText("complete"),
                                album.members.firstOrNull { album.id.category == io.tripventory.shared.flight.AviationAlbumCategory.AIRCRAFT }?.key,
                                TripventorySemanticColors.achievement)
                        }
                    }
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
                            enabled = (!member.isFamily || member.variantCodes.isNotEmpty()) &&
                                (album.id.category == io.tripventory.shared.flight.AviationAlbumCategory.AIRCRAFT || member.entityId != null),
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

@Composable
private fun FilterTier(tier: io.tripventory.shared.domain.RarityTier, journal: CollectionJournal) {
    val selected = tier.name == journal.tier
    Surface(
        modifier = Modifier.heightIn(min = 44.dp).testTag("aircraft-tier-${tier.name}"),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        onClick = { journal.tier = if (selected) null else tier.name },
    ) {
        Box(Modifier.padding(8.dp), contentAlignment = Alignment.Center) { RarityBadge(tier) }
    }
}
