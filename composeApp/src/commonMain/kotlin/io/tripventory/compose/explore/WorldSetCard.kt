package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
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
    val worldSetCodes: List<String> = emptyList()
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
    var expanded by remember(summary.id) { mutableStateOf(false) }
    var visibleCount by remember(summary.id) { mutableStateOf(WORLD_SET_PAGE_SIZE) }
    var selectedKind by remember(summary.id) { mutableStateOf<UnescoKind?>(null) }
    val classified = summary.id == "unesco-heritage" && summary.members.any { it.unescoKind != null }
    val filteredMembers = remember(summary.members, selectedKind) {
        summary.members.filter { selectedKind == null || it.unescoKind == selectedKind }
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(tint.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    CollectibleEmblem(
                        category = summary.category,
                        tint = tint,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = summary.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = tint.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = "${summary.collected} / ${summary.total}",
                        style = MaterialTheme.typography.labelSmall,
                        color = tint,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                            .testTag("world-set-progress-${summary.id}")
                    )
                }
            }

            summary.subtitle?.let { sub ->
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().testTag("world-set-description-${summary.id}")
                )
            }
            WorldSetProgressBar(summary.fraction(), tint)

            if (classified) {
                val kindTile: @Composable (UnescoKind, Modifier) -> Unit = { kind, tileModifier ->
                    val members = summary.members.filter { it.unescoKind == kind }
                    val collected = members.count { it.visited }
                    val selected = selectedKind == kind
                    Row(
                        modifier = tileModifier.heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) kind.tint().copy(alpha = 0.12f) else Color.Transparent)
                            .selectable(selected = selected, role = Role.Tab) {
                                selectedKind = if (selected) null else kind
                                expanded = true
                                visibleCount = WORLD_SET_PAGE_SIZE
                            }
                            .padding(4.dp).testTag("unesco-filter-${kind.name.lowercase()}"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        UnescoKindIcon(kind, Modifier.size(22.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(strings.text(kind.labelKey()), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            val percent = if (members.isEmpty()) 0 else (collected * 100.0 / members.size).toInt()
                            Text("$collected / ${members.size} · $percent%", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            WorldSetProgressBar(if (members.isEmpty()) 0f else collected.toFloat() / members.size, kind.tint())
                        }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (maxWidth >= 700.dp && LocalDensity.current.fontScale <= 1.3f) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            UnescoKind.entries.forEach { kind -> kindTile(kind, Modifier.weight(1f)) }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            UnescoKind.entries.forEach { kind -> kindTile(kind, Modifier.fillMaxWidth()) }
                        }
                    }
                }
                val unknownCount = summary.members.count { it.unescoKind == null }
                if (unknownCount > 0) Text("${strings.text(UiTextWorld.UNESCO_UNKNOWN)} · $unknownCount", style = MaterialTheme.typography.labelSmall)
                if (selectedKind != null) TextButton(onClick = { selectedKind = null; visibleCount = WORLD_SET_PAGE_SIZE }) {
                    Text(strings.text(UiTextWorld.UNESCO_ALL))
                }
                if (onBrowseUnesco != null) TextButton(
                    onClick = { onBrowseUnesco(selectedKind) },
                    modifier = Modifier.testTag("unesco-browse-explore")
                ) { Text(strings.text(UiTextWorld.UNESCO_BROWSE)) }
            }

            if (summary.members.isNotEmpty() || (onAction != null && summary.actionLabel != null)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_SET_PROGRESS, summary.collected, summary.total),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (summary.members.isNotEmpty()) {
                            TextButton(
                                onClick = { expanded = !expanded },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("world-set-toggle-${summary.id}")
                            ) {
                                Text(
                                    text = strings.text(
                                        if (expanded) UiTextWorld.EXPLORE_SET_HIDE_MEMBERS else UiTextWorld.EXPLORE_SET_SHOW_MEMBERS
                                    ),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                        if (onAction != null && summary.actionLabel != null) {
                            TextButton(
                                onClick = onAction,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("world-set-action-${summary.id}")
                            ) {
                                Text(summary.actionLabel, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            if (expanded && summary.members.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    filteredMembers.take(visibleCount).forEach { member ->
                        val memberId = member.entityId
                        Row(
                            modifier = Modifier.fillMaxWidth().let {
                                if (memberId != null && onOpenMember != null) {
                                    it.clickable { onOpenMember(memberId) }.testTag("world-set-member-$memberId")
                                } else it
                            },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (member.artKey != null || member.unescoKind != null) PlaceArt(
                                artKey = member.artKey,
                                category = CollectibleCategory.fromPlaceCode(member.categoryCode),
                                state = if (member.visited) InkState.INKED else InkState.GHOST,
                                size = 48.dp,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = member.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (member.visited) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                member.unescoKind?.let {
                                    UnescoKindLabel(it)
                                    UnescoAttractionMetadata(member.categoryCode, member.worldSetCodes)
                                }
                                member.detail?.let { d ->
                                    Text(
                                        text = d,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (member.visited) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = strings.text(UiText.VISITED),
                                    tint = tint,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                    val remaining = filteredMembers.size - visibleCount
                    if (remaining > 0) {
                        TextButton(
                            onClick = { visibleCount += WORLD_SET_PAGE_SIZE },
                            modifier = Modifier.testTag("world-set-more-${summary.id}")
                        ) {
                            Text(strings.text(UiTextWorld.EXPLORE_SET_SHOW_MORE, remaining), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}


/** Shared accessible progress treatment for World Sets and the entity card. */
@Composable
internal fun WorldSetProgressBar(fraction: Float, tint: Color) {
    LinearProgressIndicator(
        progress = { fraction.coerceIn(0f, 1f) },
        color = tint,
        trackColor = tint.copy(alpha = 0.14f),
        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
    )
}
