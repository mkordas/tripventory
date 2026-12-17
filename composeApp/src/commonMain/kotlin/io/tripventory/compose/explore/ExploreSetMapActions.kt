package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld

/** Collection handoff stays in-memory; private visit data and collection IDs never enter the route. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreSetMapActions(tag: String, onBrowse: (SetMemberFilter) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(strings.text(UiTextWorld.EXPLORE_SET_OPEN_MAP), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SetMemberFilter.entries.forEach { filter ->
                val label = when (filter) {
                    SetMemberFilter.ALL -> UiTextEntity.SET_FILTER_ALL
                    SetMemberFilter.COLLECTED -> UiTextEntity.SET_FILTER_COLLECTED
                    SetMemberFilter.MISSING -> UiTextEntity.SET_FILTER_MISSING
                }
                OutlinedButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        onBrowse(filter)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("explore-set-map-$tag-${filter.name.lowercase()}"),
                ) { Text(strings.text(label)) }
            }
        }
    }
}
