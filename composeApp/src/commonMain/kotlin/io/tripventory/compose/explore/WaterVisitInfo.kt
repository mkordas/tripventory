package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextEntity

internal val WATER_SET_CODES = setOf(
    "WORLD_RIVERS_LONGEST_100", "WORLD_RIVERS_BEAUTIFUL", "WORLD_LAKES_LARGEST_100", "WORLD_LAKES_BEAUTIFUL",
)

/** True for a river or lake, including a lake whose stored category predates [WATER_SET_CODES] (the Dead Sea). */
internal fun isWaterPlace(categoryCode: String?, setCodes: Collection<String>): Boolean =
    categoryCode == "RIVER" || categoryCode == "LAKE" || setCodes.any(WATER_SET_CODES::contains)

/** An (i) row that explains what counts as visiting a river or lake: being by it, sailing it or bathing in it. */
@Composable
internal fun WaterVisitInfo(modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.heightIn(min = 48.dp).toggleable(open, role = Role.Button) { open = it }.testTag("water-visit-info"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(strings.text(UiTextEntity.WATER_VISIT_TITLE), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        if (open) {
            Text(
                strings.text(UiTextEntity.WATER_VISIT_BODY),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp).testTag("water-visit-info-body"),
            )
        }
    }
}
