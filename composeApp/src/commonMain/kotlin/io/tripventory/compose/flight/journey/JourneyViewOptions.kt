package io.tripventory.compose.flight.journey

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiStrings
import io.tripventory.compose.globe.GlobeStyle

/** Flat map for detail, globe for the shape of the journey. Both show the same instant. */
internal enum class JourneyView { MAP, GLOBE }

/**
 * How the journey is shown, kept together above the map. Day and night and the film join only on the globe; the flat
 * map keeps its own controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JourneyViewOptions(
    view: JourneyView,
    onView: (JourneyView) -> Unit,
    style: GlobeStyle?,
    onStyle: (GlobeStyle) -> Unit,
    showDayNight: Boolean,
    dayNightAvailable: Boolean,
    onToggleDayNight: () -> Unit,
    filming: Boolean,
    onPlayFilm: (() -> Unit)?,
    strings: UiStrings,
    modifier: Modifier = Modifier,
    flags: Boolean = false,
    onFlags: (() -> Unit)? = null,
) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.clip(CircleShape).background(controlSurface()).selectableGroup().testTag("journey-view")) {
            Segment("2D", strings.text(UiTextFlightJourney.VIEW_MAP), "journey-view-map", view == JourneyView.MAP) { onView(JourneyView.MAP) }
            Segment("3D", strings.text(UiTextFlightJourney.VIEW_GLOBE), "journey-view-globe", view == JourneyView.GLOBE) { onView(JourneyView.GLOBE) }
        }
        if (view == JourneyView.GLOBE) {
            if (style != null) {
                GlobeStyleMenu(style, onStyle, strings)
            }
            // A theme brings its own light, so the real Sun has nothing to switch.
            if (style?.theme == null && dayNightAvailable) GlobeControl(TripventoryIcons.DayNight,
                strings.text(UiTextFlightJourney.DAY_NIGHT), "journey-control-day-night", showDayNight, onToggleDayNight)
            onFlags?.let { GlobeControl(JourneyGlobeIcons.Flag, strings.text(UiTextFlightJourney.FLAGS), "journey-control-flags", flags, it) }
            onPlayFilm?.let { GlobeControl(JourneyGlobeIcons.Film, strings.text(UiTextFlightJourney.CINEMATIC), "journey-control-cinematic", filming, it) }
        }
    }
}

/** Every look of the globe in one menu, the same wherever a globe is shown. */
@Composable
internal fun GlobeStyleMenu(style: GlobeStyle, onStyle: (GlobeStyle) -> Unit, strings: UiStrings, tag: String = "journey-control-style") {
    var expanded by remember { mutableStateOf(false) }
    Box {
        GlobeMenuButton(
            icon = JourneyGlobeIcons.Style,
            label = strings.text(style.shortKey()),
            description = strings.text(style.labelKey()),
            tag = tag,
            expanded = expanded,
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            // The popup has its own layout root; its labels must stay out of the app-wide SelectionContainer,
            // otherwise a mouse press on Web hangs the menu.
            DisableSelection {
                GlobeStyle.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(strings.text(option.shortKey())) },
                        onClick = { expanded = false; onStyle(option) },
                        modifier = Modifier.testTag("journey-style-${option.name.lowercase()}")
                            .semantics { selected = style == option },
                        leadingIcon = {
                            Icon(JourneyGlobeIcons.Style, null,
                                tint = if (style == option) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        trailingIcon = if (style == option) ({ Text("✓", color = MaterialTheme.colorScheme.primary) }) else null,
                    )
                }
            }
        }
    }
}

private fun GlobeStyle.labelKey() = when (this) {
    GlobeStyle.ATLAS -> UiTextFlightJourney.STYLE_ATLAS
    GlobeStyle.SATELLITE -> UiTextFlightJourney.STYLE_SATELLITE
    GlobeStyle.NIGHT -> UiTextFlightJourney.STYLE_NIGHT
    GlobeStyle.DAY -> UiTextFlightJourney.STYLE_DAY
    GlobeStyle.SUNSET -> UiTextFlightJourney.STYLE_SUNSET
}

internal fun GlobeStyle.shortKey() = when (this) {
    GlobeStyle.ATLAS -> UiTextFlightJourney.STYLE_SHORT_ATLAS
    GlobeStyle.SATELLITE -> UiTextFlightJourney.STYLE_SHORT_SATELLITE
    GlobeStyle.NIGHT -> UiTextFlightJourney.STYLE_SHORT_NIGHT
    GlobeStyle.DAY -> UiTextFlightJourney.STYLE_SHORT_DAY
    GlobeStyle.SUNSET -> UiTextFlightJourney.STYLE_SHORT_SUNSET
}

@Composable
internal fun GlobeMenuButton(
    icon: ImageVector,
    label: String,
    description: String,
    tag: String,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).widthIn(max = 120.dp).testTag(tag)
            .semantics { contentDescription = description; selected = expanded },
        shape = CircleShape,
        colors = ButtonDefaults.textButtonColors(containerColor = controlSurface(),
            contentColor = MaterialTheme.colorScheme.onSurface),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, modifier = Modifier.padding(start = 4.dp).weight(1f, fill = false),
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun Segment(label: String, description: String, tag: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .testTag(tag)
            .clip(CircleShape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(4.dp)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun GlobeControl(icon: ImageVector, description: String, tag: String, active: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).testTag(tag).semantics { selected = active },
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else controlSurface(),
            contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
    }
}

/** Same translucent surface as the flat map's buttons. */
@Composable
private fun controlSurface() = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)

internal object JourneyGlobeIcons {
    val Flag: ImageVector by lazy {
        ImageVector.Builder("JourneyFlag", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(5f, 3f); lineTo(7f, 3f); lineTo(7f, 4f); lineTo(20f, 4f); lineTo(17f, 9f); lineTo(20f, 14f)
            lineTo(7f, 14f); lineTo(7f, 21f); lineTo(5f, 21f); close()
        }.build()
    }

    val Earth: ImageVector by lazy {
        ImageVector.Builder("JourneyEarth", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(12f, 2f); curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f); curveTo(2f, 17.52f, 6.48f, 22f, 12f, 22f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f); curveTo(22f, 6.48f, 17.52f, 2f, 12f, 2f); close()
            moveTo(12f, 4f); curveTo(16.42f, 4f, 20f, 7.58f, 20f, 12f); curveTo(20f, 16.42f, 16.42f, 20f, 12f, 20f)
            curveTo(7.58f, 20f, 4f, 16.42f, 4f, 12f); curveTo(4f, 7.58f, 7.58f, 4f, 12f, 4f); close()
            // Meridians and equator.
            moveTo(11f, 4f); curveTo(7f, 8f, 7f, 16f, 11f, 20f); lineTo(12.5f, 19.5f)
            curveTo(9f, 15.5f, 9f, 8.5f, 12.5f, 4.5f); close()
            moveTo(13f, 4f); curveTo(17f, 8f, 17f, 16f, 13f, 20f); lineTo(11.5f, 19.5f)
            curveTo(15f, 15.5f, 15f, 8.5f, 11.5f, 4.5f); close()
            moveTo(4f, 11f); lineTo(20f, 11f); lineTo(20f, 13f); lineTo(4f, 13f); close()
        }.build()
    }

    /** Aircraft from behind above a curved horizon. */
    val Chase: ImageVector by lazy {
        ImageVector.Builder("JourneyChase", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(12f, 3f); curveTo(12.9f, 3f, 13.5f, 4f, 13.5f, 5.4f); lineTo(13.5f, 8.2f); lineTo(22f, 11.2f); lineTo(22f, 13f)
            lineTo(13.5f, 12.2f); lineTo(13.1f, 14f); lineTo(16f, 15f); lineTo(16f, 16.2f); lineTo(8f, 16.2f); lineTo(8f, 15f)
            lineTo(10.9f, 14f); lineTo(10.5f, 12.2f); lineTo(2f, 13f); lineTo(2f, 11.2f); lineTo(10.5f, 8.2f); lineTo(10.5f, 5.4f)
            curveTo(10.5f, 4f, 11.1f, 3f, 12f, 3f); close()
            moveTo(3f, 21.5f); curveTo(8.6f, 18.4f, 15.4f, 18.4f, 21f, 21.5f); lineTo(20.2f, 22.9f); curveTo(15f, 20.1f, 9f, 20.1f, 3.8f, 22.9f); close()
        }.build()
    }

    /** Two stacked map sheets. */
    val Style: ImageVector by lazy {
        ImageVector.Builder("JourneyGlobeStyle", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(12f, 3f); lineTo(21f, 9.5f); lineTo(12f, 16f); lineTo(3f, 9.5f); close()
            moveTo(12f, 18.4f); lineTo(4.6f, 13.1f); lineTo(3f, 14.3f); lineTo(12f, 20.8f); lineTo(21f, 14.3f); lineTo(19.4f, 13.1f); close()
        }.build()
    }

    val Film: ImageVector by lazy {
        ImageVector.Builder("JourneyFilm", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
            moveTo(17f, 10.5f); lineTo(17f, 7f); curveTo(17f, 6.45f, 16.55f, 6f, 16f, 6f); lineTo(4f, 6f); curveTo(3.45f, 6f, 3f, 6.45f, 3f, 7f)
            lineTo(3f, 17f); curveTo(3f, 17.55f, 3.45f, 18f, 4f, 18f); lineTo(16f, 18f); curveTo(16.55f, 18f, 17f, 17.55f, 17f, 17f)
            lineTo(17f, 13.5f); lineTo(21f, 17.5f); lineTo(21f, 6.5f); close()
        }.build()
    }
}
