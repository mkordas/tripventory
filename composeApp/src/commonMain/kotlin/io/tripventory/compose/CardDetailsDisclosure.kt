package io.tripventory.compose

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** Secondary facts stay reachable without taking over the first viewport. State belongs to the displayed entity. */
@Composable
internal fun CardDetailsDisclosure(
    identity: String,
    tag: String,
    label: String = LocalUiStrings.current.text(UiTextSightAchievements.DETAILS),
    leading: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val strings = LocalUiStrings.current
    val triggerFocus = remember(identity) { FocusRequester() }
    var expanded by remember(identity) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) Column(Modifier.weight(1f)) { leading() }
            TextButton(
                onClick = {
                    // The trigger remains mounted. Keep actual Compose focus here, including when
                    // activation came through a pointer or an accessibility action instead of a key.
                    // This also moves focus out of a descendant before its subtree is removed.
                    triggerFocus.requestFocus()
                    expanded = !expanded
                },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                modifier = (if (leading == null) Modifier.fillMaxWidth().heightIn(min = 48.dp) else Modifier.size(48.dp))
                    .focusRequester(triggerFocus).testTag(tag).semantics {
                        stateDescription = strings.text(if (expanded) UiTextWorld.OVERVIEW_FLAGS_SHOW_LESS else UiTextEntity.SET_SHOW_MORE)
                    }
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    if (leading == null) Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = if (leading != null) label else null, modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
        if (expanded) Column(
            Modifier.fillMaxWidth().focusGroup().testTag("$tag-content"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) { content() }
    }
}
