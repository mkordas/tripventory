package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
 * A compact wrapping row of icon tiles instead of a wide drop-down: the vector carries the meaning, the name sits under it,
 * and the chosen mode is filled with its own colour.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TravelModeSelector(
    selected: TravelMode,
    strings: UiStrings,
    enabled: Boolean,
    tagPrefix: String,
    onSelect: (TravelMode) -> Unit,
    modifier: Modifier = Modifier
) {
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        selectableTravelModes.forEach { option ->
            val isSelected = option == selected || (selected == TravelMode.WALKING && option == TravelMode.HIKING)
            val (container, content) = option.accent()
            val name = localizedTravelMode(strings, option)
            Column(
                Modifier
                    .width(62.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isSelected) container else Color.Transparent)
                    .border(1.dp, if (isSelected) content else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(option) })
                    .padding(vertical = 8.dp, horizontal = 2.dp)
                    .testTag("$tagPrefix-${option.name}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(option.icon(), contentDescription = null, tint = if (isSelected) content else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                Text(
                    name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) content else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
