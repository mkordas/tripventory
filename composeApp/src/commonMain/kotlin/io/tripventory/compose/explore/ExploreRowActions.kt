package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.DisableSelection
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.explore.ExplorePlace

@Composable
internal fun ExploreRowActions(place: ExplorePlace, model: PlaceActionModel, session: ExploreActionSession, dense: Boolean = false) {
    val strings = LocalUiStrings.current
    val visitLabel = when {
        model.been -> strings.text(UiTextWorld.HOME_SIGHTS_FILTER_VISITED)
        place.countryIso3.size > 1 -> strings.text(UiTextEntity.MARK_VISITED)
        else -> strings.text(UiTextEntity.MARK_VISITED) + " · " + strings.text(UiTextEntity.CHECKIN_UNDATED)
    }
    val wantLabel = strings.text(when {
        model.wantSelected -> UiTextWorld.EXPLORE_ACTION_CLEAR_WANT
        model.been -> UiTextWorld.EXPLORE_STATE_GO_AGAIN
        else -> UiTextWorld.EXPLORE_STATE_WANT
    })
    Row {
        RowAction(
            dense = dense,
            icon = if (model.been) ExploreIcons.Visited else ExploreIcons.Visit,
            label = "$visitLabel · ${place.name}", tag = "explore-been-${place.id}",
            active = model.been, enabled = !session.busy && !model.been,
            accent = TripventorySemanticColors.success,
        ) { session.been(place.id) }
        RowAction(
            dense = dense,
            icon = if (model.been && !model.wantSelected) ExploreIcons.Return else ExploreIcons.Want,
            label = "$wantLabel · ${place.name}", tag = "explore-want-${place.id}",
            active = model.wantSelected, enabled = !session.busy && !model.wantBlocked,
            accent = TripventorySemanticColors.warning,
        ) { session.launch { session.want(place.id, model.wantAction) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RowAction(
    dense: Boolean, icon: ImageVector, label: String, tag: String, active: Boolean, enabled: Boolean,
    accent: Color, onClick: () -> Unit,
) {
    val focus = LocalFocusManager.current
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { DisableSelection { PlainTooltip { Text(label) } } },
        state = rememberTooltipState(),
    ) {
        IconButton(
            enabled = enabled,
            modifier = Modifier.size(if (dense) 40.dp else 48.dp).testTag(tag).semantics { selected = active },
            onClick = {
                focus.clearFocus(force = true)
                onClick()
            },
        ) {
            Icon(icon, label, Modifier.size(19.dp), tint = when {
                active -> accent
                enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .8f)
                else -> MaterialTheme.colorScheme.outline
            })
        }
    }
}
