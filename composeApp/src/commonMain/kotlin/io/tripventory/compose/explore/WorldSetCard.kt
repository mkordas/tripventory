package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.accent
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.shared.domain.RarityTier

/** One member preview row inside an expanded [WorldSetCard]. */
internal data class WorldSetMemberPreview(
    val label: String,
    val detail: String? = null,
    val visited: Boolean = false,
    /** Canonical entity id; when set (and the card has `onOpenMember`) the row opens its entity card with 1-tap check-in. */
    val entityId: String? = null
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

@Composable
internal fun WorldSetCard(
    summary: WorldSetSummary,
    onAction: (() -> Unit)? = null,
    onOpenMember: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    var expanded by remember(summary.id) { mutableStateOf(false) }
    var visibleCount by remember(summary.id) { mutableStateOf(WORLD_SET_PAGE_SIZE) }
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
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = summary.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    summary.subtitle?.let { sub ->
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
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

            WorldSetProgressBar(summary.fraction(), tint)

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
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
                    summary.members.take(visibleCount).forEach { member ->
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = member.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (member.visited) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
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
                    val remaining = summary.members.size - visibleCount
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
