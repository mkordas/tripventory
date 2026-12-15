package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.accent
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.UnescoKind

/** One member preview row inside an expanded [WorldSetCard]. */
internal data class WorldSetMemberPreview(
    val label: String,
    val detail: String? = null,
    val visited: Boolean = false,
    /** Canonical entity id; when set (and the card has `onOpenMember`) the row opens its entity card with 1-tap check-in. */
    val entityId: String? = null,
    val unescoKind: UnescoKind? = null,
    val artKey: String? = null,
    val categoryCode: String? = null,
    val worldSetCodes: List<String> = emptyList(),
    val entityType: String = "ATTRACTION",
    val thumbnailCategoryCode: String? = null,
    val rank: Int? = null,
    val relatedUnescoKind: UnescoKind? = null,
    val relatedUnescoRefs: List<String> = emptyList(),
    val relatedUnescoLabels: Map<String, String> = emptyMap()
)

/** Summary model for a curated collectible World Set card on Explore. */
internal data class WorldSetSummary(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val collected: Int,
    val total: Int,
    val category: CollectibleCategory,
    val accentTier: RarityTier? = null,
    val members: List<WorldSetMemberPreview> = emptyList(),
    val actionLabel: String? = null
) {
    fun fraction(): Float = if (total <= 0) 0f else (collected.toFloat() / total).coerceIn(0f, 1f)
}

/** Members shown per page in an expanded [WorldSetCard]; larger sets (UNESCO, 1,273) page with *Show more*. */
internal const val WORLD_SET_PAGE_SIZE = 30

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorldSetCard(
    summary: WorldSetSummary,
    onAction: (() -> Unit)? = null,
    onOpenMember: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    onBrowseUnesco: ((UnescoKind?) -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var expanded by remember(summary.id) { mutableStateOf(false) }
    var pageIndex by remember(summary.id) { mutableStateOf(0) }
    val pageStart = remember(summary.id) { BringIntoViewRequester() }
    var scrollToPage by remember(summary.id) { mutableStateOf(false) }
    var selectedKind by remember(summary.id) { mutableStateOf<UnescoKind?>(null) }
    val classified = summary.id == "unesco-heritage" && summary.members.any { it.unescoKind != null }
    val filteredMembers = remember(summary.members, selectedKind) {
        if (selectedKind == null) summary.members else summary.members.filter { it.unescoKind == selectedKind }
    }
    val currentPage = pageIndex.coerceIn(0, (filteredMembers.size - 1).coerceAtLeast(0) / WORLD_SET_PAGE_SIZE)
    val offset = currentPage * WORLD_SET_PAGE_SIZE
    val pageMembers = remember(filteredMembers, offset) {
        filteredMembers.subList(offset, (offset + WORLD_SET_PAGE_SIZE).coerceAtMost(filteredMembers.size))
    }
    var relatedExpandedId by remember(summary.id, currentPage, selectedKind, expanded) { mutableStateOf<String?>(null) }
    val toggleRelated: (String) -> Unit = { id ->
        relatedExpandedId = if (relatedExpandedId == id) null else id
    }
    LaunchedEffect(currentPage, expanded, scrollToPage) {
        if (expanded && scrollToPage && pageMembers.isNotEmpty()) {
            pageStart.bringIntoView()
            scrollToPage = false
        }
    }
    val tint = summary.accentTier?.accent() ?: MaterialTheme.colorScheme.primary

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        modifier = modifier.fillMaxWidth().testTag("world-set-${summary.id}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(tint.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (summary.id == "unesco-sights") {
                        Icon(CollectibleEmblems.WorldIcons, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                    } else {
                        CollectibleEmblem(
                            category = summary.category,
                            tint = tint,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Text(
                    text = summary.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = tint.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "${summary.collected} / ${summary.total}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                            .semantics { stateDescription = strings.text(UiTextWorld.EXPLORE_SET_PROGRESS, summary.collected, summary.total) }
                            .testTag("world-set-progress-${summary.id}")
                    )
                }
                if (summary.members.isNotEmpty()) IconButton(
                    onClick = { focus.clearFocus(force = true); expanded = !expanded },
                    modifier = Modifier.testTag("world-set-toggle-${summary.id}")
                ) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = strings.text(if (expanded) UiTextWorld.EXPLORE_SET_HIDE_MEMBERS else UiTextWorld.EXPLORE_SET_SHOW_MEMBERS),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            summary.subtitle?.let { subtitle ->
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            WorldSetProgressBar(summary.fraction(), tint)

            if (classified) {
                val counts = remember(summary.members) {
                    summary.members.groupBy { it.unescoKind }.mapValues { (_, rows) -> rows.count { it.visited } to rows.size }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 640.dp) 3 else 1
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        UnescoKind.entries.chunked(columns).forEach { group ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { kind ->
                                    val (collected, total) = counts[kind] ?: (0 to 0)
                                    val selected = selectedKind == kind
                                    val color = kind.tint()
                                    Surface(
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .selectable(selected = selected, role = Role.Tab) {
                                                focus.clearFocus(force = true)
                                                selectedKind = if (selected) null else kind
                                                expanded = true
                                                pageIndex = 0
                                            }.testTag("unesco-filter-${kind.name.lowercase()}"),
                                        color = color.copy(alpha = if (selected) 0.18f else 0.06f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = if (selected) BorderStroke(1.dp, color.copy(alpha = 0.75f)) else null
                                    ) {
                                        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                UnescoKindIcon(kind, Modifier.size(20.dp))
                                                Text(strings.text(kind.labelKey()), modifier = Modifier.weight(1f),
                                                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                                Text("$collected / $total", style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant, softWrap = false)
                                            }
                                            WorldSetProgressBar(if (total == 0) 0f else collected.toFloat() / total, color)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val unknownCount = counts[null]?.second ?: 0
                if (unknownCount > 0) Text("${strings.text(UiTextWorld.UNESCO_UNKNOWN)} · $unknownCount", style = MaterialTheme.typography.labelSmall)
            }
            val hasActions = (classified && (selectedKind != null || onBrowseUnesco != null)) ||
                (onAction != null && summary.actionLabel != null)
            val showTopPager = expanded && filteredMembers.size > WORLD_SET_PAGE_SIZE
            val topPager: @Composable (Modifier) -> Unit = { pagerModifier ->
                CollectionPageControls(
                    offset = offset,
                    count = pageMembers.size,
                    total = filteredMembers.size,
                    previousTag = "world-set-previous-${summary.id}",
                    nextTag = "world-set-more-${summary.id}",
                    onPrevious = if (currentPage > 0) ({
                        focus.clearFocus(force = true)
                        pageIndex = currentPage - 1
                        scrollToPage = false
                    }) else null,
                    modifier = pagerModifier,
                    onNext = if (offset + pageMembers.size < filteredMembers.size) ({
                        focus.clearFocus(force = true)
                        pageIndex = currentPage + 1
                        scrollToPage = false
                    }) else null
                )
            }
            if (hasActions) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.Start),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (classified && selectedKind != null) TextButton(
                        onClick = { focus.clearFocus(force = true); selectedKind = null; pageIndex = 0 }
                    ) { Text(strings.text(UiTextWorld.UNESCO_ALL)) }
                    if (classified && onBrowseUnesco != null) TextButton(
                        onClick = { focus.clearFocus(force = true); onBrowseUnesco(selectedKind) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("unesco-browse-explore")
                    ) { Text(strings.text(UiTextWorld.UNESCO_BROWSE), style = MaterialTheme.typography.labelMedium) }
                    if (onAction != null && summary.actionLabel != null) TextButton(
                        onClick = onAction,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.testTag("world-set-action-${summary.id}")
                    ) { Text(summary.actionLabel, style = MaterialTheme.typography.labelMedium) }
                    if (showTopPager) topPager(Modifier)
                }
            }

            if (expanded && summary.members.isNotEmpty()) {
                if (!hasActions) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                if (!hasActions && showTopPager) topPager(Modifier.fillMaxWidth())
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 840.dp) 2 else 1
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        pageMembers.chunked(columns).forEachIndexed { index, group ->
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).let { if (index == 0) it.bringIntoViewRequester(pageStart) else it },
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { member ->
                                    key(member.entityId ?: member.label) {
                                        WorldSetMemberRow(
                                            member, summary, onOpenMember, Modifier.weight(1f).fillMaxHeight(),
                                            relatedExpanded = member.entityId != null && member.entityId == relatedExpandedId,
                                            onToggleRelated = { member.entityId?.let(toggleRelated) }
                                        )
                                    }
                                }
                                if (group.size < columns) Box(Modifier.weight(1f))
                            }
                            group.firstOrNull { it.entityId != null && it.entityId == relatedExpandedId &&
                                it.unescoKind == null && it.relatedUnescoKind != null && it.relatedUnescoRefs.isNotEmpty() }?.let { member ->
                                RelatedUnescoDetails(
                                    member.label, member.relatedUnescoRefs, member.relatedUnescoLabels,
                                    "world-${summary.id}-${member.entityId}",
                                    onClose = { toggleRelated(requireNotNull(member.entityId)) }
                                )
                            }
                        }
                    }
                }
                if (pageMembers.isEmpty()) Text(strings.text(UiText.STATE_EMPTY), style = MaterialTheme.typography.bodyMedium)
                if (filteredMembers.size > WORLD_SET_PAGE_SIZE) CollectionPageControls(
                    offset = offset,
                    count = pageMembers.size,
                    total = filteredMembers.size,
                    previousTag = "world-set-previous-footer-${summary.id}",
                    nextTag = "world-set-more-footer-${summary.id}",
                    onPrevious = if (currentPage > 0) ({
                        focus.clearFocus(force = true)
                        pageIndex = currentPage - 1
                        scrollToPage = true
                    }) else null,
                    onNext = if (offset + pageMembers.size < filteredMembers.size) ({
                        focus.clearFocus(force = true)
                        pageIndex = currentPage + 1
                        scrollToPage = true
                    }) else null
                )
            }
        }
    }
}

@Composable
private fun WorldSetMemberRow(
    member: WorldSetMemberPreview,
    summary: WorldSetSummary,
    onOpenMember: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    relatedExpanded: Boolean = false,
    onToggleRelated: () -> Unit = {}
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val memberId = member.entityId
    val status = strings.text(if (member.visited) UiText.VISITED else UiText.NOT_VISITED)
    var published by remember(member.artKey) { mutableStateOf(false) }
    val relatedKind = member.relatedUnescoKind.takeIf { memberId != null && member.unescoKind == null && member.relatedUnescoRefs.isNotEmpty() }
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (member.visited) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                else MaterialTheme.colorScheme.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f).heightIn(min = 64.dp)
                .let {
                    if (memberId != null && onOpenMember != null) {
                        it.clickable(role = Role.Button) { focus.clearFocus(force = true); onOpenMember(memberId) }
                            .testTag("world-set-member-${summary.id}-$memberId${if (published) "-published" else ""}")
                    } else it
                }.semantics { stateDescription = status }.padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CollectionArtwork(member.artKey, member.categoryCode, member.unescoKind ?: member.relatedUnescoKind, member.visited,
                member.entityType, summary.category, onPublishedArt = { published = it },
                thumbnailCategoryCode = member.thumbnailCategoryCode)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = member.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (member.visited) FontWeight.SemiBold else FontWeight.Medium
                )
                member.unescoKind?.let {
                    if (summary.id == "unesco-heritage") {
                        Text(strings.text(it.labelKey()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        UnescoAttractionMetadata(member.categoryCode?.takeUnless { code -> code == "LANDMARK" }, member.worldSetCodes)
                    } else {
                        Text("UNESCO · ${strings.text(it.labelKey())}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        UnescoAttractionMetadata(member.categoryCode?.takeUnless { code -> code == "LANDMARK" },
                            member.worldSetCodes.filterNot { code -> summary.id == "unesco-sights" && code == "WORLD_ICONS_250" })
                    }
                }
                member.detail?.let { d ->
                    Text(
                        text = d,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (member.rank != null || member.visited) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    member.rank?.let { rank ->
                        Text("#$rank", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium)
                    }
                    if (member.visited) CollectionVisitMark()
                }
            }
        }
        relatedKind?.let { kind ->
            RelatedUnescoLabel(kind, member.relatedUnescoRefs, relatedExpanded,
                "world-${summary.id}-$memberId", onToggleRelated,
                modifier = Modifier.padding(end = 8.dp, top = 4.dp, bottom = 4.dp).widthIn(max = 132.dp))
        }
    }
}

/** A fixed window keeps the composed row count bounded even after browsing the entire set. */
@Composable
internal fun CollectionPageControls(
    offset: Int,
    count: Int,
    total: Int?,
    previousTag: String,
    nextTag: String,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    val strings = LocalUiStrings.current
    Row(modifier, horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onPrevious?.invoke() }, enabled = onPrevious != null,
            modifier = Modifier.testTag(previousTag)) {
            Icon(Icons.Filled.KeyboardArrowLeft,
                contentDescription = strings.text(UiTextWorld.EXPLORE_SET_PREVIOUS_PAGE))
        }
        val range = if (count == 0) "0" else "${offset + 1}–${offset + count}"
        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(if (total != null) "$range / $total" else range,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        }
        IconButton(onClick = { onNext?.invoke() }, enabled = onNext != null,
            modifier = Modifier.testTag(nextTag)) {
            Icon(Icons.Filled.KeyboardArrowRight,
                contentDescription = strings.text(UiTextWorld.EXPLORE_SET_NEXT_PAGE))
        }
    }
}

/** Geographic association, not a collected UNESCO property. Stable trigger stays mounted on collapse. */
@Composable
internal fun RelatedUnescoLabel(
    kind: UnescoKind,
    refs: List<String>,
    expanded: Boolean,
    scope: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val count = if (refs.size > 1) " · ${strings.text(UiTextWorld.UNESCO_RELATED_COUNT, refs.size)}" else ""
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = modifier.heightIn(min = 48.dp).clip(shape)
            .clickable(role = Role.Button,
                onClickLabel = strings.text(if (expanded) UiTextWorld.UNESCO_RELATED_HIDE else UiTextWorld.UNESCO_RELATED_SHOW),
                onClick = onToggle)
            .testTag("related-unesco-${refs.joinToString("-")}-$scope"),
        shape = shape,
        color = if (expanded) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("UNESCO · ${strings.text(kind.labelKey())}$count",
                style = MaterialTheme.typography.labelMedium,
                color = if (expanded) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false))
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null, tint = kind.tint(), modifier = Modifier.size(16.dp))
        }
    }
}

/** Inline sibling of the navigation row: no modal overlay or click-through into the entity. */
@Composable
internal fun RelatedUnescoDetails(
    subject: String,
    refs: List<String>,
    labels: Map<String, String>,
    scope: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    Surface(
        modifier = modifier.fillMaxWidth().testTag("related-unesco-details-$scope"),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(subject, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(strings.text(UiTextWorld.UNESCO_RELATED_TITLE),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                androidx.compose.material3.FilledTonalButton(onClick = onClose, modifier = Modifier.testTag("related-unesco-done-$scope")) {
                    Text(strings.text(UiText.DONE))
                }
            }
            Text(strings.text(UiTextWorld.UNESCO_RELATED_EXPLANATION),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            refs.filter { it.isNotEmpty() && it.all(Char::isDigit) }.forEach { ref ->
                Surface(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { runCatching { uriHandler.openUri("https://whc.unesco.org/en/list/$ref/") } }
                        .testTag("related-unesco-property-$ref-$scope"),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            labels[ref]?.let { Text(it, style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface) }
                            Text("UNESCO #$ref", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/** A collected place is distinct even when its individual illustration is still pending. */
@Composable
internal fun CollectionVisitMark() {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.17f)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Check, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }
    }
}

/** Shared accessible progress treatment for World Sets and the entity card. */
@Composable
internal fun WorldSetProgressBar(fraction: Float, tint: Color) {
    val progress = fraction.coerceIn(0f, 1f)
    Box(
        Modifier.fillMaxWidth().height(4.dp).progressSemantics(progress)
            .clip(RoundedCornerShape(50)).background(tint.copy(alpha = 0.14f))
    ) {
        if (progress > 0f) Box(Modifier.fillMaxWidth(progress).height(4.dp).background(tint))
    }
}
