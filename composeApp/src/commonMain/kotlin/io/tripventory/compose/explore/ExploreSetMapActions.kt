package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

/** Inline disclosure so scoped collection actions stay in the scroll and accessibility order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreSetMapActions(tag: String, onBrowse: (SetMemberFilter) -> Unit) {
    val strings = LocalUiStrings.current
    var expanded by remember(tag) { mutableStateOf(false) }
    Column {
        OutlinedButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-set-map-$tag"),
        ) { Text(strings.text(UiTextWorld.EXPLORE_SET_OPEN_MAP)) }
        if (expanded) {
            SetMapOptions(tag) { filter ->
                expanded = false
                onBrowse(filter)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SetMapOptions(tag: String, onBrowse: (SetMemberFilter) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        SetMemberFilter.entries.forEach { filter ->
            val label = when (filter) {
                SetMemberFilter.ALL -> UiTextEntity.SET_FILTER_ALL
                SetMemberFilter.COLLECTED -> UiTextEntity.SET_FILTER_COLLECTED
                SetMemberFilter.MISSING -> UiTextEntity.SET_FILTER_MISSING
            }
            TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    onBrowse(filter)
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-set-map-$tag-${filter.name.lowercase()}"),
            ) { Text(strings.text(label)) }
        }
    }
}
