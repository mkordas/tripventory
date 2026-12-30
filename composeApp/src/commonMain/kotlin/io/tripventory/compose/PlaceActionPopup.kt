package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.countryprofile.CountryMiniSilhouette
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.atlas_flags
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.displayRarity
import org.jetbrains.compose.resources.Font

/** Target identity for the shared unvisited-place quick-action popup. */
internal sealed interface PlaceActionTarget {
    data class Country(
        val mapKey: String,
        val name: String,
        val countryItem: CountryItemDto? = null,
    ) : PlaceActionTarget

    data class Sight(
        val entityId: String,
        val name: String,
        val subtitle: String? = null,
        val artKey: String? = null,
        val categoryCode: String? = null,
    ) : PlaceActionTarget

    data class Airport(
        val iata: String,
        val name: String,
        val airport: AirportSnapshotEntryDto? = null,
    ) : PlaceActionTarget

    data class FlightGoal(
        val title: String,
        val subtitle: String? = null,
    ) : PlaceActionTarget
}

/**
 * Polished dark-theme quick-action popup opened when tapping an unvisited country, place, airport,
 * or flight milestone anywhere in achievements, collections, or overview lists.
 * Always clears focus before closing or navigating so Compose Web never drops a focused layout node.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UnvisitedPlaceActionDialog(
    target: PlaceActionTarget,
    actions: PlaceQuickActions,
    onDismiss: () -> Unit,
    onNavigateAway: () -> Unit = onDismiss,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scheme = MaterialTheme.colorScheme
    val gold = TripventorySemanticColors.achievement
    val emerald = TripventorySemanticColors.success

    val accent = when (target) {
        is PlaceActionTarget.Country -> CountryRarity.of(target.countryItem?.annualVisitors)?.accent() ?: scheme.primary
        is PlaceActionTarget.Airport -> target.airport?.displayRarity()?.tier?.accent() ?: scheme.primary
        is PlaceActionTarget.Sight -> gold
        is PlaceActionTarget.FlightGoal -> scheme.primary
    }

    val close: () -> Unit = {
        focus.clearFocus(force = true)
        onDismiss()
    }
    val navigateWith: (() -> Unit) -> Unit = { block ->
        focus.clearFocus(force = true)
        onNavigateAway()
        block()
    }

    val statusText = when (target) {
        is PlaceActionTarget.Country -> strings.text("achievements.to_visit")
        else -> strings.text("achievements.missing")
    }
    val hintText = when (target) {
        is PlaceActionTarget.Country -> strings.text(UiTextPlaceActions.COUNTRY_HINT)
        is PlaceActionTarget.Sight -> strings.text(UiTextPlaceActions.SIGHT_HINT)
        is PlaceActionTarget.Airport -> strings.text(UiTextPlaceActions.AIRPORT_HINT)
        is PlaceActionTarget.FlightGoal -> strings.text(UiTextPlaceActions.FLIGHT_GOAL_HINT)
    }

    DisableSelection {
        Dialog(
            onDismissRequest = close,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 20.dp)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .testTag("place-action-dialog"),
                shape = RoundedCornerShape(28.dp),
                color = scheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
                shadowElevation = 16.dp,
                tonalElevation = 0.dp,
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 640.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    // Atmospheric tinted header
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(accent.copy(alpha = 0.16f), Color.Transparent)
                                )
                            )
                            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(scheme.onSurface.copy(alpha = 0.08f))
                                    .border(1.dp, scheme.outlineVariant.copy(alpha = 0.65f), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    Modifier.size(8.dp)
                                        .border(1.5.dp, accent, CircleShape)
                                )
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = close,
                                modifier = Modifier.size(48.dp).testTag("place-action-close"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = strings.text(UiTextAchievements.DETAIL_CLOSE),
                                    tint = scheme.onSurfaceVariant,
                                )
                            }
                        }

                        // Hero identity row
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            when (target) {
                                is PlaceActionTarget.Country -> {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 74.dp, height = 52.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                                    ) {
                                        CountryMiniSilhouette(
                                            mapKey = target.mapKey,
                                            accent = accent,
                                            modifier = Modifier.size(width = 74.dp, height = 52.dp),
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            target.countryItem?.let { item ->
                                                val flagFont = Font(Res.font.atlas_flags)
                                                CountryFlag(
                                                    item,
                                                    Modifier.size(width = 24.dp, height = 17.dp),
                                                    emojiSize = 15.sp,
                                                    emojiFamily = remember(flagFont) { FontFamily(flagFont) },
                                                )
                                            }
                                            Text(
                                                text = target.name,
                                                style = MaterialTheme.typography.headlineSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = scheme.onSurface,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                        }
                                        val rarity = CountryRarity.of(target.countryItem?.annualVisitors)
                                        if (rarity != null) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                                itemVerticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                RarityBadge(rarity.tier)
                                                Text(
                                                    text = strings.text(rarity.labelKey()),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = androidx.compose.ui.graphics.lerp(accent, scheme.onSurface, 0.45f),
                                                )
                                            }
                                        }
                                    }
                                }
                                is PlaceActionTarget.Sight -> {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(accent.copy(alpha = 0.12f))
                                            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(14.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        PlaceArt(
                                            artKey = target.artKey,
                                            category = CollectibleCategory.fromPlaceCode(target.categoryCode),
                                            state = InkState.GHOST,
                                            size = 44.dp,
                                            reducedMotion = true,
                                            contentDescription = target.name,
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = target.name,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = scheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        target.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                                            Text(
                                                text = sub,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = scheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                is PlaceActionTarget.Airport -> {
                                    val rarity = target.airport?.displayRarity()
                                    val tier = rarity?.tier
                                    Column(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(accent.copy(alpha = 0.14f))
                                            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = target.iata,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Black,
                                            color = if (tier == null || tier == RarityTier.COMMON) scheme.onSurface else accent,
                                            letterSpacing = 1.5.sp,
                                        )
                                        target.airport?.icaoCode?.let { icao ->
                                            Text(
                                                text = icao,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = scheme.onSurfaceVariant,
                                                letterSpacing = 0.8.sp,
                                            )
                                        }
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = target.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = scheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val location = target.airport?.let {
                                            listOfNotNull(it.cityName, it.countryName).distinct().joinToString(" · ")
                                        }.orEmpty()
                                        if (location.isNotBlank()) {
                                            Text(
                                                text = location,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = scheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (tier != null) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                itemVerticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                RarityBadge(tier)
                                                Text(
                                                    text = strings.text(tier.labelKey()),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = scheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                                is PlaceActionTarget.FlightGoal -> {
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(CircleShape)
                                            .background(accent.copy(alpha = 0.16f))
                                            .border(1.dp, accent.copy(alpha = 0.35f), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = TripventoryIcons.Flight,
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(26.dp),
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = target.title,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = scheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        target.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                                            Text(
                                                text = sub,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = scheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Text(
                            text = hintText,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }

                    // Tactile action tiles
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when (target) {
                            is PlaceActionTarget.Country -> {
                                ActionTile(
                                    icon = StatIcons.FlightTakeoff,
                                    accent = scheme.primary,
                                    title = strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_FLIGHT),
                                    subtitle = strings.text(UiTextPlaceActions.ADD_FLIGHT_SUB),
                                    testTag = "place-action-add-flight",
                                    onClick = { navigateWith { actions.onAddFlight() } },
                                )
                                ActionTile(
                                    icon = StatIcons.Explore,
                                    accent = emerald,
                                    title = strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_TRIP),
                                    subtitle = strings.text(UiTextPlaceActions.ADD_TRIP_SUB),
                                    testTag = "place-action-add-trip",
                                    onClick = { navigateWith { actions.onAddTrip() } },
                                )
                                ActionTile(
                                    icon = StatIcons.Public,
                                    accent = gold,
                                    title = strings.text(UiTextCountryProfile.OPEN_PROFILE),
                                    subtitle = strings.text(UiTextPlaceActions.OPEN_COUNTRY_SUB),
                                    testTag = "place-action-open-profile",
                                    onClick = { navigateWith { actions.onOpenCountryProfile(target.mapKey) } },
                                )
                            }
                            is PlaceActionTarget.Sight -> {
                                ActionTile(
                                    icon = Icons.Filled.Add,
                                    accent = emerald,
                                    title = strings.text(UiTextPlaceActions.ADD_VISIT),
                                    subtitle = strings.text(UiTextPlaceActions.ADD_VISIT_SUB),
                                    testTag = "place-action-add-visit",
                                    onClick = { navigateWith { actions.onOpenEntityCard(target.entityId, true) } },
                                )
                                ActionTile(
                                    icon = StatIcons.Explore,
                                    accent = scheme.primary,
                                    title = strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_TRIP),
                                    subtitle = strings.text(UiTextPlaceActions.ADD_TRIP_SUB),
                                    testTag = "place-action-add-trip",
                                    onClick = { navigateWith { actions.onAddTrip() } },
                                )
                                ActionTile(
                                    icon = Icons.AutoMirrored.Filled.ArrowForward,
                                    accent = gold,
                                    title = strings.text(UiTextPlaceActions.OPEN_PLACE_PROFILE),
                                    subtitle = strings.text(UiTextPlaceActions.OPEN_PLACE_SUB),
                                    testTag = "place-action-open-profile",
                                    onClick = { navigateWith { actions.onOpenEntityCard(target.entityId, false) } },
                                )
                            }
                            is PlaceActionTarget.Airport -> {
                                ActionTile(
                                    icon = StatIcons.FlightTakeoff,
                                    accent = scheme.primary,
                                    title = strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_FLIGHT),
                                    subtitle = strings.text(UiTextPlaceActions.ADD_FLIGHT_SUB),
                                    testTag = "place-action-add-flight",
                                    onClick = { navigateWith { actions.onAddFlight() } },
                                )
                                ActionTile(
                                    icon = StatIcons.Explore,
                                    accent = emerald,
                                    title = strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_TRIP),
                                    subtitle = strings.text(UiTextPlaceActions.ADD_TRIP_SUB),
                                    testTag = "place-action-add-trip",
                                    onClick = { navigateWith { actions.onAddTrip() } },
                                )
                                target.airport?.geoEntityId?.let { airportEntityId ->
                                    ActionTile(
                                        icon = Icons.AutoMirrored.Filled.ArrowForward,
                                        accent = gold,
                                        title = strings.text(UiTextPlaceActions.OPEN_AIRPORT_PROFILE),
                                        subtitle = strings.text(UiTextPlaceActions.OPEN_AIRPORT_SUB),
                                        testTag = "place-action-open-profile",
                                        onClick = { navigateWith { actions.onOpenEntityCard(airportEntityId, false) } },
                                    )
                                }
                            }
                            is PlaceActionTarget.FlightGoal -> {
                                ActionTile(
                                    icon = StatIcons.FlightTakeoff,
                                    accent = scheme.primary,
                                    title = strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_FLIGHT),
                                    subtitle = strings.text(UiTextPlaceActions.ADD_FLIGHT_SUB),
                                    testTag = "place-action-add-flight",
                                    onClick = { navigateWith { actions.onAddFlight() } },
                                )
                                ActionTile(
                                    icon = StatIcons.Explore,
                                    accent = emerald,
                                    title = strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_TRIP),
                                    subtitle = strings.text(UiTextPlaceActions.ADD_TRIP_SUB),
                                    testTag = "place-action-add-trip",
                                    onClick = { navigateWith { actions.onAddTrip() } },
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
private fun ActionTile(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val borderColor = when {
        pressed -> accent.copy(alpha = 0.65f)
        hovered -> accent.copy(alpha = 0.45f)
        else -> scheme.outlineVariant.copy(alpha = 0.65f)
    }
    val containerColor = when {
        pressed -> accent.copy(alpha = 0.14f)
        hovered -> scheme.surfaceContainerHighest
        else -> scheme.surfaceContainer
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(RoundedCornerShape(16.dp))
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = "$title. $subtitle" }
            .testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (hovered || pressed) accent else scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
