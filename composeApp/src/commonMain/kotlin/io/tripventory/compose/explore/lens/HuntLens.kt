package io.tripventory.compose.explore.lens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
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
    count: Int? = null,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val pillShape = RoundedCornerShape(14.dp)
    Surface(
        shape = pillShape,
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(pillShape)
            .clickable(role = Role.Button) {
                focus.clearFocus(force = true)
                onBack()
            }
            .testTag("explore-hunt-back"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = strings.text(UiTextWorld.EXPLORE_HUNT_BACK),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            if (count != null && count > 0) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                ) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun HuntShowOnMapButton(
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val pillShape = RoundedCornerShape(12.dp)
    Surface(
        shape = pillShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(pillShape)
            .clickable(role = Role.Button) {
                focus.clearFocus(force = true)
                onClick()
            }
            .testTag(tag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = StatIcons.Place,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = strings.text(UiTextWorld.EXPLORE_HUNT_SHOW_ON_MAP),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
