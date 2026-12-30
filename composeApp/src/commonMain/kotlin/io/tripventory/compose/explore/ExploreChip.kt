package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** The filter stays visually light while its keyboard and pointer target spans the row. */
@Composable
internal fun ExploreChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
            .selectable(selected, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(7.dp),
            color = if (selected) colors.secondaryContainer else colors.surfaceContainer,
            contentColor = if (selected) colors.primary else colors.onSurfaceVariant,
            border = BorderStroke(1.dp, if (selected) colors.primary.copy(alpha = .42f) else colors.outlineVariant.copy(alpha = .25f)),
        ) {
            // Toolbar labels are actions, not text to select. Avoid the enclosing
            // route SelectionContainer taking the pointer gesture from the chip.
            DisableSelection {
                Row(
                    Modifier.heightIn(min = 28.dp).padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    leadingIcon?.invoke()
                    ProvideTextStyle(MaterialTheme.typography.labelMedium, label)
                }
            }
        }
    }
}
