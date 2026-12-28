package io.tripventory.compose.aviation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings

internal enum class FlightsMode(val labelKey: String, val testTag: String) {
    HISTORY(UiTextAviationCollection.MODE_HISTORY, "flights-mode-history"),
    COLLECTION(UiTextAviationCollection.MODE_COLLECTION, "flights-mode-collection"),
    TOOLS(UiTextAviationCollection.MODE_TOOLS, "flights-mode-tools"),
}

/** Slim segmented mode switch matching DESIGN_SYSTEM.md: History (default) | Collection | Tools. */
@Composable
internal fun FlightsModeBar(
    selectedMode: FlightsMode,
    onSelect: (FlightsMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    Surface(
        modifier = modifier.fillMaxWidth().testTag("flights-mode-bar"),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlightsMode.entries.forEach { mode ->
                val isSelected = mode == selectedMode
                Surface(
                    onClick = {
                        focus.clearFocus(force = true)
                        onSelect(mode)
                    },
                    shape = RoundedCornerShape(50),
                    color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                    else androidx.compose.ui.graphics.Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .testTag(mode.testTag)
                        .semantics {
                            role = Role.Tab
                            selected = isSelected
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            strings.text(mode.labelKey),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
