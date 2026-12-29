package io.tripventory.compose.wrapped

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** A titled group of filter chips in the style of the Overview "Sections" switches; [badge] is an optional "n/m" counter. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WrappedFilterGroup(label: String, badge: String? = null, active: Boolean = true, content: @Composable () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            badge?.let {
                Surface(shape = RoundedCornerShape(50), color = if (active) primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant) {
                    Text(
                        it, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
                        color = if (active) primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) { content() }
    }
}

/** The card the groups sit in. Depth comes from the surface, not from a border. */
@Composable
internal fun WrappedFilterCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
    }
}

/** A slim capsule with a comfortable target around it. The check mark takes the place of the icon, so a choice never moves its neighbours. */
@Composable
internal fun WrappedChip(label: String, icon: ImageVector?, selected: Boolean, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.primary else colors.onSurfaceVariant
    Surface(
        selected = selected, onClick = onClick, enabled = enabled, shape = RoundedCornerShape(50),
        color = if (selected) colors.primary.copy(alpha = 0.16f) else colors.surfaceContainerHigh,
        contentColor = if (enabled) tint else tint.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, if (selected) colors.primary.copy(alpha = 0.5f) else Color.Transparent),
        modifier = Modifier.testTag(tag),
    ) {
        Row(Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            (if (selected) Icons.Filled.Check else icon)?.let { Icon(it, contentDescription = null, modifier = Modifier.size(15.dp)) }
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
        }
    }
}

@Composable
internal fun WrappedOpenAction(title: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, enabled = enabled, modifier = modifier) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(title, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 4.dp))
    }
}
