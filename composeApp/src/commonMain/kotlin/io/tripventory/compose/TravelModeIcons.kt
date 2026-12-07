package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.AirportShuttle
import androidx.compose.material.icons.filled.Commute
import androidx.compose.material.icons.filled.DirectionsBoat
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material.icons.filled.PedalBike
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.TravelMode

/** One vector per transport mode, used by the mode picker and the trip list. */
internal fun TravelMode.icon(): ImageVector = when (this) {
    TravelMode.CAR -> Icons.Filled.DirectionsCar
    TravelMode.MOTORCYCLE -> Icons.Filled.TwoWheeler
    TravelMode.CAMPER -> Icons.Filled.AirportShuttle
    TravelMode.TRAIN -> Icons.Filled.Train
    TravelMode.BUS -> Icons.Filled.DirectionsBus
    TravelMode.FERRY -> Icons.Filled.DirectionsBoat
    TravelMode.BICYCLE -> Icons.Filled.PedalBike
    TravelMode.WALKING -> Icons.AutoMirrored.Filled.DirectionsWalk
    TravelMode.HIKING -> Icons.Filled.Hiking
    TravelMode.OTHER -> Icons.Filled.Commute
}

/** Soft badge colours (container, content), the same fixed palette idea as the flight status pills. */
internal fun TravelMode.accent(): Pair<Color, Color> = when (this) {
    TravelMode.CAR -> Color(0xFFDCE9FB) to Color(0xFF1E3A8A)
    TravelMode.MOTORCYCLE -> Color(0xFFFDE2D3) to Color(0xFF8A2F0B)
    TravelMode.CAMPER -> Color(0xFFFDEBC8) to Color(0xFF7C4A03)
    TravelMode.TRAIN -> Color(0xFFE6DCF7) to Color(0xFF4C1D95)
    TravelMode.BUS -> Color(0xFFD5F0F2) to Color(0xFF0F5961)
    TravelMode.FERRY -> Color(0xFFD3E8F8) to Color(0xFF0C4A6E)
    TravelMode.BICYCLE -> Color(0xFFD7F0DD) to Color(0xFF14532D)
    TravelMode.WALKING -> Color(0xFFE3F0CF) to Color(0xFF3F6212)
    TravelMode.HIKING -> Color(0xFFEADFC9) to Color(0xFF5B4219)
    TravelMode.OTHER -> Color(0xFFE5E7EB) to Color(0xFF374151)
}

/** The round coloured badge that carries the mode vector. */
@Composable
internal fun TravelModeBadge(mode: TravelMode, modifier: Modifier = Modifier, size: Int = 44) {
    val (container, content) = mode.accent()
    Box(modifier.size(size.dp).background(container, CircleShape), contentAlignment = Alignment.Center) {
        Icon(mode.icon(), contentDescription = null, tint = content, modifier = Modifier.size((size * 0.55f).dp))
    }
}

/** Modes offered when adding a trip. On foot is covered by hiking; older walking trips still display fine. */
internal val selectableTravelModes: List<TravelMode> = TravelMode.entries.filter { it != TravelMode.WALKING }

/**
 * The standard Material exposed drop-down, kept compact (never wider than [MODE_FIELD_MAX_WIDTH]): a read-only outlined field with the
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
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val current = if (selected == TravelMode.WALKING) TravelMode.HIKING else selected
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { expanded = it && enabled }, modifier = modifier.widthIn(max = MODE_FIELD_MAX_WIDTH).fillMaxWidth()) {
        OutlinedTextField(
            value = localizedTravelMode(strings, current),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            singleLine = true,
            label = { Text(strings.text(UiText.TRAVEL_MODE)) },
            leadingIcon = { TravelModeBadge(current, size = 28) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled).fillMaxWidth().testTag(tagPrefix)
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            androidx.compose.foundation.text.selection.DisableSelection {
                selectableTravelModes.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(localizedTravelMode(strings, option), fontWeight = if (option == current) FontWeight.Bold else FontWeight.Normal) },
                        leadingIcon = { TravelModeBadge(option, size = 28) },
                        onClick = { expanded = false; onSelect(option) },
                        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                        modifier = Modifier.testTag("$tagPrefix-${option.name}")
                    )
                }
            }
        }
    }
}

private val MODE_FIELD_MAX_WIDTH = 280.dp
