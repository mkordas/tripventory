package io.tripventory.compose

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** A small (i): the explanation appears on hover (web/desktop), on long press, or when the icon is tapped. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InfoHint(text: String, modifier: Modifier = Modifier, tag: String? = null) {
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { DisableSelection { PlainTooltip { Text(text, style = MaterialTheme.typography.bodySmall) } } },
        state = state,
        modifier = modifier
    ) {
        IconButton(
            onClick = { scope.launch { if (state.isVisible) state.dismiss() else state.show() } },
            modifier = Modifier.size(28.dp).let { if (tag != null) it.testTag(tag) else it }
        ) {
            Icon(Icons.Outlined.Info, contentDescription = text, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
