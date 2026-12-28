package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.InkInNavigationBar
import io.tripventory.compose.explore.InkInNavigationRegion

private const val LARGE_NAVIGATION_FONT_SCALE = 1.5f

@Composable
internal fun appNavigationRailWidth(expanded: Boolean, strings: UiStrings): Dp {
    if (!expanded) return 0.dp
    val density = LocalDensity.current
    if (density.fontScale < LARGE_NAVIGATION_FONT_SCALE) return 96.dp
    val measurer = rememberTextMeasurer()
    val typography = MaterialTheme.typography
    val labels = AppDestination.entries.map { strings.text(it.labelKey) }
    val destinationWidth = labels.maxOf { measurer.measure(AnnotatedString(it),
        typography.labelSmall, softWrap = false, maxLines = 1).size.width }
    // The Settings label uses the default Material text style; a body-large
    // measurement is conservative even when the rail provides a smaller style.
    val settingsWidth = measurer.measure(AnnotatedString(strings.text(UiText.SETTINGS_TITLE)),
        typography.bodyLarge, softWrap = false, maxLines = 1).size.width
    return maxOf(96.dp, with(density) { maxOf(destinationWidth, settingsWidth).toDp() } + 32.dp)
}

@Composable
internal fun AppPrimaryRail(
    width: Dp,
    strings: UiStrings,
    selected: AppDestination,
    isSettings: Boolean,
    onDestination: (AppDestination) -> Unit,
    onSettings: () -> Unit,
) {
    val large = LocalDensity.current.fontScale >= LARGE_NAVIGATION_FONT_SCALE
    NavigationRail(
        modifier = Modifier.width(width).testTag("main-navigation-rail"),
        containerColor = MaterialTheme.colorScheme.surface,
        header = {
            Text("T", modifier = Modifier.padding(vertical = 18.dp),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black)
        },
    ) {
        AppDestination.entries.forEach { destination ->
            val name = strings.text(destination.labelKey)
            NavigationRailItem(
                selected = !isSettings && selected == destination,
                onClick = { onDestination(destination) },
                icon = { AppDestinationIcon(destination) },
                label = { Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    softWrap = false, overflow = if (large) TextOverflow.Clip else TextOverflow.Ellipsis) },
                alwaysShowLabel = true,
                modifier = Modifier.testTag("navigation-${destination.name.lowercase()}")
            )
        }
        Spacer(Modifier.weight(1f))
        NavigationRailItem(
            selected = isSettings, onClick = onSettings,
            icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
            label = { Text(strings.text(UiText.SETTINGS_TITLE), softWrap = !large) },
            alwaysShowLabel = true, modifier = Modifier.testTag("navigation-options")
        )
    }
}

private fun AppDestination.compactNavigationLabel(strings: UiStrings): String =
    strings.text(if (this == AppDestination.ACHIEVEMENTS) UiText.NAV_ACHIEVEMENTS_COMPACT else labelKey)

/** Keep the ordinary five-item rail/dock unchanged; at large text use whole-word
 * measured rows instead of reducing the user's requested font or breaking words. */
@Composable
internal fun AppPrimaryBottomNavigation(
    width: Dp,
    strings: UiStrings,
    selected: AppDestination,
    onDestination: (AppDestination) -> Unit,
) {
    val density = LocalDensity.current
    val large = density.fontScale >= LARGE_NAVIGATION_FONT_SCALE
    val color = MaterialTheme.colorScheme.surface
    val destinations = AppDestination.entries.toList()
    val style = MaterialTheme.typography.labelSmall
    if (!large) {
        InkInNavigationBar(containerColor = color) { PrimaryNavigationItems(destinations, strings, selected, large, onDestination) }
        return
    }
    val measurer = rememberTextMeasurer()
    val widest = destinations.maxOf {
        measurer.measure(AnnotatedString(it.compactNavigationLabel(strings)), style,
            softWrap = false, maxLines = 1).size.width
    }
    // Reserve Material's horizontal label/indicator padding in addition to the
    // natural text width. All rows remain on screen and retain actual tab targets.
    val itemWidth = maxOf(48.dp, with(density) { widest.toDp() } + 32.dp)
    val columns = (width.value / itemWidth.value).toInt().coerceIn(1, destinations.size)
    val rows = destinations.chunked(columns)
    InkInNavigationRegion { measured ->
        Column(measured.fillMaxWidth()) {
            rows.forEachIndexed { index, row ->
                NavigationBar(
                    containerColor = color,
                    // Draw the platform navigation inset once, on the bottom row;
                    // the overlay host observes the combined dock height.
                    windowInsets = if (index == rows.lastIndex) NavigationBarDefaults.windowInsets else WindowInsets(0, 0, 0, 0),
                ) { PrimaryNavigationItems(row, strings, selected, large, onDestination) }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.PrimaryNavigationItems(
    items: List<AppDestination>,
    strings: UiStrings,
    selected: AppDestination,
    large: Boolean,
    onDestination: (AppDestination) -> Unit,
) {
    val style = MaterialTheme.typography.labelSmall
    items.forEach { destination ->
        val label = destination.compactNavigationLabel(strings)
        val full = strings.text(destination.labelKey)
        NavigationBarItem(
            selected = selected == destination,
            onClick = { onDestination(destination) },
            icon = { AppDestinationIcon(destination) },
            label = {
                Text(label, style = style, textAlign = TextAlign.Center,
                    maxLines = if (large) 1 else 2, softWrap = !large,
                    overflow = if (large) TextOverflow.Clip else TextOverflow.Ellipsis)
            },
            alwaysShowLabel = true,
            modifier = Modifier.testTag("navigation-${destination.name.lowercase()}").then(
                if (label == full) Modifier else Modifier.semantics { contentDescription = full })
        )
    }
}
