package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
            if (large) {
                PrimaryNavigationTab(name, name, !isSettings && selected == destination,
                    { onDestination(destination) }, { AppDestinationIcon(destination) },
                    Modifier.fillMaxWidth().testTag("navigation-${destination.name.lowercase()}"))
            } else NavigationRailItem(
                selected = !isSettings && selected == destination,
                onClick = { onDestination(destination) },
                icon = { AppDestinationIcon(destination) },
                label = { Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    softWrap = false, overflow = TextOverflow.Ellipsis) },
                alwaysShowLabel = true,
                modifier = Modifier.testTag("navigation-${destination.name.lowercase()}")
            )
        }
        Spacer(Modifier.weight(1f))
        if (large) {
            val name = strings.text(UiText.SETTINGS_TITLE)
            PrimaryNavigationTab(name, name, isSettings, onSettings,
                { Icon(Icons.Filled.Settings, contentDescription = null) },
                Modifier.fillMaxWidth().testTag("navigation-options"))
        } else NavigationRailItem(
            selected = isSettings, onClick = onSettings,
            icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
            label = { Text(strings.text(UiText.SETTINGS_TITLE)) },
            alwaysShowLabel = true, modifier = Modifier.testTag("navigation-options")
        )
    }
}

private fun AppDestination.compactNavigationLabel(strings: UiStrings): String =
    strings.text(if (this == AppDestination.ACHIEVEMENTS) UiText.NAV_ACHIEVEMENTS_COMPACT else labelKey)

/**
 * Measure every title with the actual font scale and lay out whole titles in order.
 * Material NavigationBarItem reserves indicator and label padding independently, so
 * even a 390dp handset can ellipsize a single-line title. The shared tab below uses
 * the same pill/icon/label hierarchy but measures against its real content padding.
 */
@Composable
internal fun AppPrimaryBottomNavigation(
    width: Dp,
    strings: UiStrings,
    selected: AppDestination,
    onDestination: (AppDestination) -> Unit,
) {
    val density = LocalDensity.current
    val style = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val destinations = AppDestination.entries.toList()
    val minWidths = destinations.map { destination ->
        val measured = measurer.measure(
            AnnotatedString(destination.compactNavigationLabel(strings)),
            style, softWrap = false, maxLines = 1,
        )
        val textWidth = maxOf(measured.size.width, kotlin.math.ceil(measured.multiParagraph.width).toInt())
        // Four dp of content padding on each side and two dp for pixel rounding.
        maxOf(48.dp, with(density) { textWidth.toDp() } + 10.dp)
    }
    val color = MaterialTheme.colorScheme.surface
    InkInNavigationRegion { measured ->
        Surface(modifier = measured.fillMaxWidth(), color = color, tonalElevation = NavigationBarDefaults.Elevation) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(NavigationBarDefaults.windowInsets).selectableGroup()) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    // Inset padding can reduce the actual available width.
                    val available = minOf(width, maxWidth)
                    val rows = mutableListOf<MutableList<Int>>()
                    var used = 0.dp
                    minWidths.forEachIndexed { index, minimum ->
                        if (rows.isEmpty() || used + minimum > available) {
                            rows.add(mutableListOf())
                            used = 0.dp
                        }
                        rows.last().add(index)
                        used += minimum
                    }
                    // Balance the final pair of rows without changing destination
                    // order or wrapping a label (e.g. 3+3 instead of 4+2).
                    if (rows.size > 1) {
                        val previous = rows[rows.lastIndex - 1]
                        val last = rows.last()
                        var lastWidth = last.fold(0.dp) { total, index -> total + minWidths[index] }
                        while (previous.size > last.size + 1 && lastWidth + minWidths[previous.last()] <= available) {
                            lastWidth += minWidths[previous.last()]
                            last.add(0, previous.removeAt(previous.lastIndex))
                        }
                    }
                    Column(Modifier.fillMaxWidth()) {
                        rows.forEach { row ->
                            val remaining = (available - row.fold(0.dp) { total, index -> total + minWidths[index] })
                                .coerceAtLeast(0.dp)
                            val equal = available / row.size.toFloat()
                            val equalFits = row.all { minWidths[it] <= equal }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                row.forEach { index ->
                                    val destination = destinations[index]
                                    val label = destination.compactNavigationLabel(strings)
                                    val full = strings.text(destination.labelKey)
                                    // Retain balanced cells when possible, otherwise allocate each
                                    // cell its measured width plus an equal share of spare space.
                                    val weight = if (equalFits) 1f else minWidths[index].value +
                                        remaining.value / row.size
                                    PrimaryNavigationTab(
                                        label, full, selected == destination,
                                        { onDestination(destination) }, { AppDestinationIcon(destination) },
                                        Modifier.weight(weight).testTag("navigation-${destination.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Real tab hit bounds encompass both icon and text; accessibility retains the full title. */
@Composable
private fun PrimaryNavigationTab(
    label: String,
    fullLabel: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val labelStyle = MaterialTheme.typography.labelSmall
    val measured = rememberTextMeasurer().measure(AnnotatedString(label), labelStyle, softWrap = false, maxLines = 1)
    // The title should use the spare width already allocated to its tab, not
    // shrink-wrap back to an intrinsic integer pixel boundary. Desktop font
    // fallback can also produce fractional paragraph height; afford real
    // space for the entire paragraph without changing font scale or glyphs.
    val minLabelHeight = with(density) {
        (maxOf(measured.size.height, kotlin.math.ceil(measured.multiParagraph.height).toInt()) + 2).toDp()
    }
    Column(
        modifier = modifier.heightIn(min = 80.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .then(if (label == fullLabel) Modifier else Modifier.semantics { contentDescription = fullLabel })
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.widthIn(max = 64.dp).fillMaxWidth().height(32.dp)
                .background(if (selected) colors.secondaryContainer else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides
                    if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
                content = icon,
            )
        }
        Text(label, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = minLabelHeight),
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            style = labelStyle, textAlign = TextAlign.Center,
            // At extreme sizes a title wider than the full screen can still wrap.
            // At measured widths the entire title fits without shrinking or ellipsis.
            softWrap = true, overflow = TextOverflow.Clip)
    }
}
