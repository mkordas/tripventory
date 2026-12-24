package io.tripventory.compose.story

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.api.CityEquivalentDto

/**
 * Reusable OD-64 control ("city becomes its attraction") used across every trip entry form:
 * shows the attraction name by default with a one-tap **"Just the town" / "Tylko miasto"** toggle
 * (and flips back to **"Show attraction"** in one tap).
 */
@Composable
internal fun CityEquivalentBanner(
    cityName: String,
    equivalent: CityEquivalentDto,
    justTheTown: Boolean,
    onToggleJustTheTown: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    occurrenceSuffix: String = ""
) {
    val strings = LocalUiStrings.current
    Row(
        modifier = modifier.fillMaxWidth().testTag("city-equivalent-${equivalent.cityGeoEntityId}$occurrenceSuffix"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (justTheTown) cityName else equivalent.attractionName,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        DisableSelection {
            TextButton(
                onClick = onToggleJustTheTown,
                enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp).testTag("city-equivalent-toggle-${equivalent.cityGeoEntityId}$occurrenceSuffix")
            ) {
                Text(
                    text = if (justTheTown) strings.text(UiTextStory.REVIEW_SHOW_ATTRACTION)
                    else strings.text(UiTextStory.REVIEW_JUST_THE_TOWN),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}
