package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld

/** One compact action; canonical scope stays in memory and private history never enters the route. */
@Composable
internal fun ExploreSetMapActions(tag: String, onBrowse: (SetMemberFilter) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var expanded by remember(tag) { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { focus.clearFocus(force = true); expanded = true },
            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-set-map-$tag"),
        ) { Text(strings.text(UiTextWorld.EXPLORE_SET_OPEN_MAP)) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SetMemberFilter.entries.forEach { filter ->
                val label = when (filter) {
                    SetMemberFilter.ALL -> UiTextEntity.SET_FILTER_ALL
                    SetMemberFilter.COLLECTED -> UiTextEntity.SET_FILTER_COLLECTED
                    SetMemberFilter.MISSING -> UiTextEntity.SET_FILTER_MISSING
                }
                DropdownMenuItem(
                    text = { Text(strings.text(label)) },
                    onClick = {
                        focus.clearFocus(force = true)
                        expanded = false
                        onBrowse(filter)
                    },
                    modifier = Modifier.testTag("explore-set-map-$tag-${filter.name.lowercase()}"),
                )
            }
        }
    }
}
