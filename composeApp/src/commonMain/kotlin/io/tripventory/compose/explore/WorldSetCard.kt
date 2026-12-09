package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
    val visited: Boolean = false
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

@Composable
internal fun WorldSetCard(
    summary: WorldSetSummary,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    var expanded by remember(summary.id) { mutableStateOf(false) }
    val tint = summary.accentTier?.accent() ?: MaterialTheme.colorScheme.primary

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth().testTag("world-set-${summary.id}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CollectibleEmblem(category = summary.category, tint = tint)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = summary.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    summary.subtitle?.let { sub ->
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_SET_PROGRESS, summary.collected, summary.total),
                    style = MaterialTheme.typography.labelLarge,
                    color = tint,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("world-set-progress-${summary.id}")
                )
            }

            LinearProgressIndicator(
                progress = { summary.fraction() },
                color = tint,
                trackColor = tint.copy(alpha = 0.16f),
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
            )

            if (summary.members.isNotEmpty() || onAction != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (summary.members.isNotEmpty()) {
                        TextButton(
                            onClick = { expanded = !expanded },
                            modifier = Modifier.testTag("world-set-toggle-${summary.id}")
                        ) {
                            Text(
                                strings.text(
                                    if (expanded) UiTextWorld.EXPLORE_SET_HIDE_MEMBERS else UiTextWorld.EXPLORE_SET_SHOW_MEMBERS
                                )
                            )
                        }
                    }
                    if (onAction != null && summary.actionLabel != null) {
                        TextButton(
                            onClick = onAction,
                            modifier = Modifier.testTag("world-set-action-${summary.id}")
                        ) {
                            Text(summary.actionLabel)
                        }
                    }
                }
            }

            if (expanded && summary.members.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    summary.members.take(30).forEach { member ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = member.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (member.visited) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                member.detail?.let { d ->
                                    Text(
                                        text = d,
                                        style = MaterialTheme.typography.bodySmall,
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
                                    tint = tint
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
