package io.tripventory.compose.aviation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.flight.AircraftCatalogEntry
import io.tripventory.shared.flight.AircraftCollectionBuilder
import io.tripventory.shared.flight.AircraftFamilyProgress
import io.tripventory.shared.flight.CollectedAircraftRecord
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AircraftPassportPersonalSection(
    record: CollectedAircraftRecord?,
    airportsByIata: Map<String, AirportSnapshotEntryDto>,
    onOpenAirport: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().testTag("aircraft-passport-personal"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiTextAviationCollection.PASSPORT_PERSONAL), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (record == null || record.flights == 0) {
                Text(strings.text(UiTextAviationCollection.PASSPORT_NOT_FLOWN), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effective = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val cols = if (effective >= 420f) 3 else 2
                val spacing = 10.dp
                val cellW = (maxWidth - spacing * (cols - 1)) / cols
                FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    record.firstFlownDate?.let { d ->
                        PassportMetricTile(strings.text(UiTextAviationCollection.PASSPORT_FIRST_FLOWN), d, Modifier.width(cellW))
                    }
                    record.latestFlownDate?.let { d ->
                        PassportMetricTile(strings.text(UiTextAviationCollection.PASSPORT_LATEST_FLOWN), d, Modifier.width(cellW))
                    }
                    record.totalDistanceKm?.let { km ->
                        PassportMetricTile(
                            strings.text(UiTextAviationCollection.PASSPORT_DISTANCE),
                            "${km.roundToInt()} km",
                            Modifier.width(cellW),
                        )
                    }
                }
            }

            if (record.tails.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f))
                Text(strings.text(UiTextAviationCollection.PASSPORT_TAILS), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    record.tails.forEach { (tail, count) ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (count > 1) TripventorySemanticColors.achievement.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                if (count > 1) "$tail ×$count" else tail,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (count > 1) TripventorySemanticColors.achievement else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (count > 1) FontWeight.SemiBold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            if (record.airlines.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f))
                Text(strings.text(UiTextAviationCollection.PASSPORT_AIRLINES), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    record.airlines.forEach { (code, count) ->
                        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Text(
                                if (count > 1) "$code · $count" else code,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }

            if (record.airports.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f))
                Text(strings.text(UiTextAviationCollection.PASSPORT_AIRPORTS), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    record.airports.forEach { (iata, count) ->
                        val entityId = airportsByIata[iata]?.geoEntityId
                        val chipLabel = if (count > 1) "$iata ×$count" else iata
                        if (entityId != null) {
                            Surface(
                                onClick = { onOpenAirport(entityId) },
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)),
                                modifier = Modifier.heightIn(min = 34.dp),
                            ) {
                                Text(
                                    chipLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                )
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.heightIn(min = 34.dp),
                            ) {
                                Text(
                                    chipLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PassportMetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AircraftPassportFamilySection(
    family: AircraftFamilyProgress,
    activeIcao: String,
    onOpenAircraft: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().testTag("aircraft-passport-family"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "${strings.text(UiTextAviationCollection.PASSPORT_FAMILY)} · ${family.family}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (family.totalCount == 0) strings.text(UiTextAviationCollection.SCOPE_EXTENDED)
                    else strings.text(UiTextAviationCollection.SCOPE_COMMERCIAL) + " · " +
                        strings.text(UiTextAviationCollection.ALBUM_PROGRESS, family.collectedCount, family.totalCount),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (family.isComplete) TripventorySemanticColors.achievement else MaterialTheme.colorScheme.primary,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                family.variants.forEach { variant ->
                    val isCollected = variant.icao in family.collectedIcaos
                    val isCurrent = variant.icao == activeIcao
                    Surface(
                        onClick = { onOpenAircraft(variant.icao) },
                        shape = RoundedCornerShape(10.dp),
                        color = when {
                            isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            isCollected -> TripventorySemanticColors.success.copy(alpha = 0.14f)
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = BorderStroke(
                            1.dp,
                            when {
                                isCurrent -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                isCollected -> TripventorySemanticColors.success.copy(alpha = 0.45f)
                                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                            },
                        ),
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (isCollected) {
                                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = TripventorySemanticColors.success, modifier = Modifier.size(15.dp))
                            }
                            Text(
                                if (variant.isCommercialGoal) variant.model else
                                    variant.model + " · " + strings.text(availabilityLabelKey(variant.availability.name)),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isCurrent || isCollected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else if (isCollected) TripventorySemanticColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AircraftPassportSpecsSection(entry: AircraftCatalogEntry) {
    val strings = LocalUiStrings.current
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().testTag("aircraft-passport-specs"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextAviationCollection.PASSPORT_SPECS), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            SpecRow(strings.text(UiTextAviationCollection.PASSPORT_MANUFACTURER), entry.manufacturer)
            SpecRow(strings.text(UiTextAviationCollection.PASSPORT_FAMILY), entry.family)
            if (entry.propulsion.isNotBlank()) SpecRow(strings.text(UiTextAviationCollection.PASSPORT_PROPULSION), entry.propulsion)
            SpecRow(strings.text(UiTextAviationCollection.PASSPORT_AVAILABILITY), strings.text(availabilityLabelKey(entry.availability.name)))
            if (entry.productionStatus.isNotBlank()) SpecRow(strings.text(UiTextAviationCollection.PASSPORT_PRODUCTION), entry.productionStatus.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() })
            if (entry.produced > 0) SpecRow(strings.text(UiTextAviationCollection.PASSPORT_PRODUCED), "~${entry.produced}")
            entry.seatCapacity?.let { seats ->
                val basis = entry.seatBasis?.replace('_', ' ')?.lowercase().orEmpty()
                SpecRow(strings.text(UiTextAviationCollection.PASSPORT_SEATS), if (basis.isNotEmpty()) "$seats ($basis)" else "$seats")
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f))
            Text(strings.text(UiTextAviationCollection.PASSPORT_WHY_RARITY), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(
                strings.text(AircraftCollectionBuilder.rarityExplanationKey(entry), entry.produced),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SpecRow(label: String, value: String) {
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = fontScale >= 1.35f || maxWidth.value / fontScale < 240f
        if (stack) {
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.46f))
                Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(0.54f))
            }
        }
    }
}

@Composable
internal fun AircraftPassportFlightsSection(
    flights: List<SavedFlightOption>,
    onOpenFlight: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().testTag("aircraft-passport-flights"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextAviationCollection.PASSPORT_FLIGHTS), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            flights.forEachIndexed { index, flight ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.18f))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenFlight(flight.id) }.heightIn(min = 48.dp).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(flight.routeLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        val date = (flight.actualDepartureLocal ?: flight.scheduledDepartureLocal ?: flight.departureSpanStart)?.take(10)
                        val meta = listOfNotNull(flight.flightNumber.takeIf(String::isNotBlank), date).joinToString(" · ")
                        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    flight.actualAircraftRegistration?.takeIf(String::isNotBlank)?.let { reg ->
                        Text(reg, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
