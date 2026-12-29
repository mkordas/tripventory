package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.TravelMode

private val helicopterIcon by lazy {
    ImageVector.Builder("Helicopter", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            // Main rotor and mast.
            moveTo(6f, 3f); horizontalLineTo(22f); verticalLineTo(5f)
            horizontalLineTo(15f); verticalLineTo(7f); horizontalLineTo(13f)
            verticalLineTo(5f); horizontalLineTo(6f); close()
            // Tail boom, cabin and open windscreen.
            moveTo(1f, 7f); horizontalLineTo(3f); lineTo(5f, 10f)
            horizontalLineTo(9f); lineTo(11f, 7f); horizontalLineTo(16f)
            curveTo(19f, 7f, 23f, 11f, 23f, 14f)
            curveTo(23f, 16f, 21f, 17f, 18f, 17f)
            horizontalLineTo(12f); lineTo(9f, 13f); lineTo(2f, 12f); close()
            moveTo(15f, 9f); verticalLineTo(13f); horizontalLineTo(20.5f)
            curveTo(19f, 10f, 17f, 9f, 15f, 9f); close()
            // Landing skids.
            moveTo(7f, 19f); horizontalLineTo(12f); verticalLineTo(17f)
            horizontalLineTo(14f); verticalLineTo(19f); horizontalLineTo(17f)
            verticalLineTo(17f); horizontalLineTo(19f); verticalLineTo(19f)
            lineTo(22f, 18f); verticalLineTo(20f); lineTo(19f, 21f)
            horizontalLineTo(7f); close()
        }
    }.build()
}

/** One vector per transport mode, used by the mode picker and the trip list. */
internal fun TravelMode.icon(): ImageVector = when (this) {
    TravelMode.CAR -> TripventoryIcons.DirectionsCar
    TravelMode.MOTORCYCLE -> TripventoryIcons.TwoWheeler
    TravelMode.CAMPER -> TripventoryIcons.AirportShuttle
    TravelMode.TRAIN -> TripventoryIcons.Train
    TravelMode.BUS -> TripventoryIcons.DirectionsBus
    TravelMode.HELICOPTER -> helicopterIcon
    TravelMode.FERRY -> TripventoryIcons.DirectionsBoat
    TravelMode.BICYCLE -> TripventoryIcons.PedalBike
    TravelMode.WALKING -> TripventoryIcons.DirectionsWalk
    TravelMode.HIKING -> TripventoryIcons.Hiking
    TravelMode.OTHER -> TripventoryIcons.Other
    TravelMode.UNKNOWN -> TripventoryIcons.UnknownTransport
}

/** Soft badge colours (container, content), the same fixed palette idea as the flight status pills. */
internal fun TravelMode.accent(): Pair<Color, Color> = when (this) {
    TravelMode.CAR -> Color(0xFFDCE9FB) to Color(0xFF1E3A8A)
    TravelMode.MOTORCYCLE -> Color(0xFFFDE2D3) to Color(0xFF8A2F0B)
    TravelMode.CAMPER -> Color(0xFFFDEBC8) to Color(0xFF7C4A03)
    TravelMode.TRAIN -> Color(0xFFE6DCF7) to Color(0xFF4C1D95)
    TravelMode.BUS -> Color(0xFFD5F0F2) to Color(0xFF0F5961)
    TravelMode.HELICOPTER -> Color(0xFFFFDFE9) to Color(0xFF812451)
    TravelMode.FERRY -> Color(0xFFD3E8F8) to Color(0xFF0C4A6E)
    TravelMode.BICYCLE -> Color(0xFFD7F0DD) to Color(0xFF14532D)
    TravelMode.WALKING -> Color(0xFFE3F0CF) to Color(0xFF3F6212)
    TravelMode.HIKING -> Color(0xFFEADFC9) to Color(0xFF5B4219)
    TravelMode.OTHER -> Color(0xFFE5E7EB) to Color(0xFF374151)
    TravelMode.UNKNOWN -> Color(0xFF2B3548) to Color(0xFFB6C2D9)
}

/** The round coloured badge that carries the mode vector. */
@Composable
internal fun TravelModeBadge(mode: TravelMode, modifier: Modifier = Modifier, size: Int = 44, tonal: Boolean = false) {
    val (container, content) = if (tonal) {
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    } else mode.accent()
    Box(modifier.size(size.dp).background(container, CircleShape), contentAlignment = Alignment.Center) {
        Icon(mode.icon(), contentDescription = null, tint = content, modifier = Modifier.size((size * 0.55f).dp))
    }
}

/** Modes offered when adding a trip. On foot is covered by hiking; older walking trips still display fine. */
internal val selectableTravelModes: List<TravelMode> = TravelMode.entries.filter { it != TravelMode.WALKING }

/**
 * The standard Material exposed drop-down, kept compact (never wider than [MODE_FIELD_MAX_WIDTH]): a tonal selector with the
 * mode's coloured vector and name, and a menu of the same icon + name rows. Tags: the field is `tagPrefix`, each row `tagPrefix-MODE`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TravelModeSelector(
    selected: TravelMode,
    strings: UiStrings,
    enabled: Boolean,
    tagPrefix: String,
    onSelect: (TravelMode) -> Unit,
    modifier: Modifier = Modifier,
    selectionRequired: Boolean = false,
    tonal: Boolean = false,
    onMenuPresenceChanged: (Boolean) -> Unit = {}
) {
    var expanded by remember { mutableStateOf(false) }
    val reportMenuPresence by rememberUpdatedState(onMenuPresenceChanged)
    val current = if (selected == TravelMode.WALKING) TravelMode.HIKING else selected
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { expanded = it && enabled }, modifier = modifier.widthIn(max = MODE_FIELD_MAX_WIDTH).fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled).fillMaxWidth().testTag(tagPrefix)
        ) {
            Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!selectionRequired) {
                    if (tonal) Icon(current.icon(), null, Modifier.size(20.dp))
                    else TravelModeBadge(current, size = 28)
                }
                Text(if (selectionRequired) strings.text(UiTextQuickCapture.CHOOSE_MODE) else localizedTravelMode(strings, current),
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
            }
        }
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            // The popup remains mounted during its exit transition. Its focus
            // must be released before a caller moves focus to another field.
            DisposableEffect(Unit) {
                reportMenuPresence(true)
                onDispose { reportMenuPresence(false) }
            }
            androidx.compose.foundation.text.selection.DisableSelection {
                selectableTravelModes.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(localizedTravelMode(strings, option), fontWeight = if (!selectionRequired && option == current) FontWeight.Bold else FontWeight.Normal) },
                        leadingIcon = { TravelModeBadge(option, size = 28, tonal = tonal) },
                        onClick = { expanded = false; onSelect(option) },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                        modifier = Modifier.testTag("$tagPrefix-${option.name}")
                    )
                }
            }
        }
    }
}

private val MODE_FIELD_MAX_WIDTH = 212.dp
