package io.tripventory.compose.explore.lens

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.explore.Counts
import io.tripventory.shared.explore.ExploreResult

/** Exact held IDs are global, so the synchronized list counts mapped and unmapped members together. */
internal fun huntLensCounts(result: ExploreResult): Counts = Counts(
    total = result.mappedCounts.total + result.unmappedCounts.total,
    been = result.mappedCounts.been + result.unmappedCounts.been,
    want = result.mappedCounts.want + result.unmappedCounts.want,
)

@Composable
internal fun HuntLensBackLink(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    TextButton(
        onClick = {
            focus.clearFocus(force = true)
            onBack()
        },
        modifier = modifier.heightIn(min = 48.dp).testTag("explore-hunt-back"),
    ) {
        Text(strings.text(UiTextWorld.EXPLORE_HUNT_BACK))
    }
}
