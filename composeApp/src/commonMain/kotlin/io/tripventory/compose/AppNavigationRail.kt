package io.tripventory.compose

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import io.tripventory.shared.domain.AppRoute

@Composable
internal fun AppNavigationRail(
    railWidth: Dp,
    selectedDestination: AppDestination,
    isSettings: Boolean,
    strings: UiStrings,
    navigateTo: (AppDestination) -> Unit,
    navigate: (AppRoute) -> Unit,
) {
    NavigationRail(
        modifier = Modifier.width(railWidth),
        containerColor = MaterialTheme.colorScheme.surface,
        header = {
            Text(
                "T",
                modifier = Modifier.padding(vertical = 18.dp),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Black
            )
        }
    ) {
        AppDestination.entries.forEach { destination ->
            NavigationRailItem(
                selected = !isSettings && selectedDestination == destination,
                onClick = { navigateTo(destination) },
                icon = { AppDestinationIcon(destination) },
                // Ellipsize long labels within the rail.
                label = { Text(strings.text(destination.labelKey), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                alwaysShowLabel = true,
                modifier = Modifier.testTag("navigation-${destination.name.lowercase()}")
            )
        }
        Spacer(Modifier.weight(1f))
        NavigationRailItem(
            selected = isSettings,
            onClick = { if (!isSettings) navigate(AppRoute.Settings()) },
            icon = { Icon(Icons.Filled.Settings, contentDescription = strings.text(UiText.SETTINGS_TITLE)) },
            label = { Text(strings.text(UiText.SETTINGS_TITLE)) },
            alwaysShowLabel = true,
            modifier = Modifier.testTag("navigation-options")
        )
    }
}
