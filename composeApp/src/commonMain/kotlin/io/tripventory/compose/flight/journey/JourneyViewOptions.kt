package io.tripventory.compose.flight.journey

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import io.tripventory.compose.UiStrings
import io.tripventory.compose.globe.GlobeStyle

/** Flat map for detail, globe for the shape of the journey. Both show the same instant. */
internal enum class JourneyView { MAP, GLOBE }

/**
 * How the journey is shown, kept together above the map. Day and night and the film join only on the globe; the flat
 * map keeps its own controls.
 */
@Composable
internal fun JourneyViewOptions(
    view: JourneyView,
    onView: (JourneyView) -> Unit,
    /** Null when this device can only draw the Atlas. */
    style: GlobeStyle?,
    onNextStyle: () -> Unit,
    showDayNight: Boolean,
    onToggleDayNight: () -> Unit,
    filming: Boolean,
    onPlayFilm: (() -> Unit)?,
    strings: UiStrings,
    modifier: Modifier = Modifier,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(CircleShape).background(ControlSurface).selectableGroup().testTag("journey-view")) {
            Segment("2D", strings.text(UiTextFlightJourney.VIEW_MAP), "journey-view-map", view == JourneyView.MAP) { onView(JourneyView.MAP) }
            Segment("3D", strings.text(UiTextFlightJourney.VIEW_GLOBE), "journey-view-globe", view == JourneyView.GLOBE) { onView(JourneyView.GLOBE) }
        }
        if (view == JourneyView.GLOBE) {
            if (style != null) {
                val name = when (style) {
                    GlobeStyle.ATLAS -> UiTextFlightJourney.STYLE_ATLAS
                    GlobeStyle.SATELLITE -> UiTextFlightJourney.STYLE_SATELLITE
                    GlobeStyle.NIGHT -> UiTextFlightJourney.STYLE_NIGHT
                }
                GlobeControl(JourneyGlobeIcons.Style, strings.text(name), "journey-control-style", style != GlobeStyle.ATLAS, onNextStyle)
            }
            // City lights are shown everywhere in the night style, so the Sun has nothing to change there.
            if (style != GlobeStyle.NIGHT) GlobeControl(JourneyIcons.DayNight, strings.text(UiTextFlightJourney.DAY_NIGHT), "journey-control-day-night", showDayNight, onToggleDayNight)
            onPlayFilm?.let { GlobeControl(JourneyGlobeIcons.Film, strings.text(UiTextFlightJourney.CINEMATIC), "journey-control-cinematic", filming, it) }
        }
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
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun GlobeControl(icon: ImageVector, description: String, tag: String, active: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).testTag(tag).semantics { selected = active },
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else ControlSurface,
            contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
    }
}

/** Same translucent surface as the flat map's buttons. */
private val ControlSurface = Color(0xD90E1626)

internal object JourneyGlobeIcons {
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
