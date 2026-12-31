package io.tripventory.compose.imports

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import io.tripventory.compose.aviation.LocalJournal
import io.tripventory.shared.domain.AppRoute
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.TripFlagRow
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAchievements
import io.tripventory.compose.UiTextImportCleanup
import io.tripventory.compose.accent
import io.tripventory.compose.labelKey
import io.tripventory.shared.api.ImportRevealDto
import io.tripventory.shared.api.RevealAircraftDto
import io.tripventory.shared.api.RevealAirportDto
import io.tripventory.shared.api.RevealCountryDto
import io.tripventory.shared.api.RevealTransitHubDto
import io.tripventory.shared.api.RevealTrophyDto
import io.tripventory.shared.api.RevealWorldSetDto
import io.tripventory.shared.domain.RarityTier

/**
 * Interactive post-import **World Reveal** modal (`TV-255`: "Your World, Reconstructed").
 * Presents newly unlocked countries (with excluded short-transit hubs), `Epic..Mythic` & `VAULTED`
 * airports, `AircraftRarity` fleet highlights, populated World Sets, and retroactively unlocked
 * 6-tier Trophies + `TP` delta.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorldRevealModal(
    reveal: ImportRevealDto,
    onDismiss: () -> Unit,
    repeatVisitsNote: Int? = null,
    onExploreMap: (() -> Unit)? = null,
    onTellAnotherStory: (() -> Unit)? = null,
    subtitleOverride: String? = null,
    emptyOverride: String? = null
) {
    val strings = LocalUiStrings.current
    val hasSecondaryActions = onExploreMap != null || onTellAnotherStory != null

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .then(if (hasSecondaryActions) Modifier.widthIn(max = 640.dp) else Modifier)
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .testTag("world-reveal-modal")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                RevealHeader(reveal = reveal, strings = strings, subtitleOverride = subtitleOverride)

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .testTag("world-reveal-content")
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (!reveal.hasAnyHighlights && (repeatVisitsNote == null || repeatVisitsNote <= 0)) {
                        Text(
                            text = emptyOverride ?: strings.text(UiTextImportCleanup.WORLD_REVEAL_EMPTY),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("world-reveal-empty")
                        )
                    }

                    if (repeatVisitsNote != null && repeatVisitsNote > 0) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth().testTag("world-reveal-repeat-note")
                        ) {
                            Text(
                                text = if (repeatVisitsNote == 1) {
                                    strings.text(io.tripventory.compose.story.UiTextStory.REVEAL_REPEAT_NOTE_ONE)
                                } else {
                                    strings.text(io.tripventory.compose.story.UiTextStory.REVEAL_REPEAT_NOTE, repeatVisitsNote)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    if (reveal.newlyUnlockedCountries.isNotEmpty() || reveal.excludedTransitHubs.isNotEmpty()) {
                        CountriesRevealSection(
                            countries = reveal.newlyUnlockedCountries,
                            excludedTransitHubs = reveal.excludedTransitHubs,
                            transitThresholdMinutes = reveal.transitThresholdMinutes,
                            strings = strings
                        )
                    }

                    if (reveal.rareAirports.isNotEmpty() || reveal.newlyUnlockedAirportsCount > 0) {
                        AirportsRevealSection(
                            newlyUnlockedAirportsCount = reveal.newlyUnlockedAirportsCount,
                            rareAirports = reveal.rareAirports,
                            dismiss = onDismiss,
                            strings = strings
                        )
                    }

                    if (reveal.fleetHighlights.isNotEmpty()) {
                        FleetRevealSection(fleet = reveal.fleetHighlights, strings = strings, dismiss = onDismiss)
                    }

                    if (reveal.populatedWorldSets.isNotEmpty()) {
                        WorldSetsRevealSection(sets = reveal.populatedWorldSets, strings = strings)
                    }

                    if (reveal.unlockedTrophies.isNotEmpty()) {
                        TrophiesRevealSection(trophies = reveal.unlockedTrophies, strings = strings)
                    }
                    // Secondary destinations belong after all highlights, not in a fixed footer
                    // that can consume most of a compact or large-text viewport.
                    if (hasSecondaryActions) {
                        // Keep the final controls inside the scroll viewport even at maximum
                        // scroll, with breathing room before the sticky Done action.
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                            val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                            val stackButtons = effectiveWidth < 300f
                            if (stackButtons) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (onExploreMap != null) {
                                        androidx.compose.material3.OutlinedButton(
                                            onClick = onExploreMap,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("world-reveal-explore-map")
                                        ) { Text(strings.text(io.tripventory.compose.story.UiTextStory.REVEAL_EXPLORE_MAP), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                                    }
                                    if (onTellAnotherStory != null) {
                                        androidx.compose.material3.OutlinedButton(
                                            onClick = onTellAnotherStory,
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("world-reveal-tell-another")
                                        ) { Text(strings.text(io.tripventory.compose.story.UiTextStory.REVEAL_TELL_ANOTHER), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (onExploreMap != null) {
                                        androidx.compose.material3.OutlinedButton(
                                            onClick = onExploreMap,
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("world-reveal-explore-map")
                                        ) { Text(strings.text(io.tripventory.compose.story.UiTextStory.REVEAL_EXPLORE_MAP), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                                    }
                                    if (onTellAnotherStory != null) {
                                        androidx.compose.material3.OutlinedButton(
                                            onClick = onTellAnotherStory,
                                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("world-reveal-tell-another")
                                        ) { Text(strings.text(io.tripventory.compose.story.UiTextStory.REVEAL_TELL_ANOTHER), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                                    }
                                }
                            }
                        }
                    }

                }

                if (hasSecondaryActions) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                io.tripventory.compose.wrapped.MotionShareAction(
                    visible = io.tripventory.shared.domain.motion.MotionShareEligibility.importReveal(reveal.hasAnyHighlights, reveal.batchId),
                    labelKey = io.tripventory.compose.wrapped.MotionShareLabels.IMPORT,
                    testTag = "world-reveal-share-video",
                    launch = io.tripventory.compose.wrapped.importStory(reveal.batchId),
                    onOpened = onDismiss,
                )
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("world-reveal-close")
                ) {
                    Text(strings.text(UiTextImportCleanup.WORLD_REVEAL_CLOSE))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RevealHeader(reveal: ImportRevealDto, strings: UiStrings, subtitleOverride: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.text(UiTextImportCleanup.WORLD_REVEAL_TITLE),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() }.testTag("world-reveal-title")
                )
                Text(
                    text = subtitleOverride ?: strings.text(UiTextImportCleanup.WORLD_REVEAL_SUBTITLE, reveal.importedFlightsCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (reveal.tpDelta > 0) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.testTag("world-reveal-tp-delta")
                ) {
                    Text(
                        text = strings.text(UiTextImportCleanup.WORLD_REVEAL_TP_GAIN, strings.integer(reveal.tpDelta.toLong())),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }
        }
        if (reveal.tpDelta > 0 || reveal.tpAfter > 0) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = strings.text(UiTextImportCleanup.WORLD_REVEAL_TP_TOTAL, strings.integer(reveal.tpAfter.toLong())),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (reveal.entityTpDelta > 0 || reveal.trophyTpDelta > 0) {
                    Text(
                        text = strings.text(
                            UiTextImportCleanup.WORLD_REVEAL_TP_BREAKDOWN,
                            strings.integer(reveal.entityTpDelta.toLong()),
                            strings.integer(reveal.trophyTpDelta.toLong())
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CountriesRevealSection(
    countries: List<RevealCountryDto>,
    excludedTransitHubs: List<RevealTransitHubDto>,
    transitThresholdMinutes: Int,
    strings: UiStrings
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("world-reveal-countries")) {
        if (countries.isNotEmpty()) {
            Text(
                text = strings.text(UiTextImportCleanup.WORLD_REVEAL_COUNTRIES_TITLE, countries.size),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                countries.forEach { country ->
                    val tier = parseTier(country.rarityTier)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, tier?.accent()?.copy(alpha = 0.55f) ?: MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            country.flagEmoji?.let { TripFlagRow(listOf(it), emojiSize = 16.sp) }
                            Text(country.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            tier?.let { RarityBadge(it) }
                        }
                    }
                }
            }
        }
        if (excludedTransitHubs.isNotEmpty()) {
            val hours = (transitThresholdMinutes / 60).coerceAtLeast(1)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("world-reveal-transit-hubs")
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = strings.text(UiTextImportCleanup.WORLD_REVEAL_TRANSIT_NOTE, hours),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                    excludedTransitHubs.forEach { hub ->
                        val code = hub.iataCode?.let { "$it · " }.orEmpty()
                        val country = hub.countryName?.let { " ($it)" }.orEmpty()
                        Text(
                            text = "• $code${hub.airportName}$country",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirportsRevealSection(
    newlyUnlockedAirportsCount: Int,
    rareAirports: List<RevealAirportDto>,
    dismiss: () -> Unit,
    strings: UiStrings
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("world-reveal-airports")) {
        Text(
            text = if (rareAirports.isNotEmpty()) {
                strings.text(UiTextImportCleanup.WORLD_REVEAL_AIRPORTS_TITLE, rareAirports.size)
            } else {
                strings.text(UiTextImportCleanup.WORLD_REVEAL_AIRPORTS_TOTAL_NEW, newlyUnlockedAirportsCount)
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        if (rareAirports.isNotEmpty() && newlyUnlockedAirportsCount > rareAirports.size) {
            Text(
                text = strings.text(UiTextImportCleanup.WORLD_REVEAL_AIRPORTS_TOTAL_NEW, newlyUnlockedAirportsCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val journal = LocalJournal.current
        rareAirports.forEach { airport ->
            val tier = parseTier(airport.rarityTier)
            val title = listOfNotNull(airport.iataCode, airport.name).joinToString(" · ")
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tier?.accent()?.copy(alpha = 0.6f) ?: MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("world-reveal-airport-${airport.geoEntityId}")
                    .then(if (journal == null) Modifier else Modifier.clickable(role = Role.Button) {
                        dismiss()
                        journal.navigate(AppRoute.EntityCard(airport.geoEntityId))
                    }.semantics {
                        contentDescription = title
                        tier?.let { stateDescription = strings.text(it.labelKey()) }
                    })
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            val location = listOfNotNull(airport.cityName, airport.countryName).joinToString(", ")
                            if (location.isNotBlank()) {
                                Text(location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (airport.vaulted) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.tertiaryContainer
                                ) {
                                    Text(
                                        text = strings.text(UiTextAchievements.VAULTED),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            tier?.let { RarityBadge(it, announce = journal == null) }
                        }
                    }
                    if (airport.traits.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            airport.traits.forEach { trait ->
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        text = trait.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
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

@Composable
private fun FleetRevealSection(fleet: List<RevealAircraftDto>, strings: UiStrings, dismiss: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("world-reveal-fleet")) {
        Text(
            text = strings.text(UiTextImportCleanup.WORLD_REVEAL_FLEET_TITLE, fleet.size),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        val journal = LocalJournal.current
        fleet.forEach { aircraft ->
            val tier = parseTier(aircraft.rarityTier)
            val title = "${aircraft.typeCode} · ${aircraft.label}"
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tier?.accent()?.copy(alpha = 0.55f) ?: MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("world-reveal-aircraft-${aircraft.typeCode}")
                    .then(if (journal == null) Modifier else Modifier.clickable(role = Role.Button) {
                        dismiss()
                        journal.navigate(AppRoute.AircraftPassport(aircraft.typeCode))
                    }.semantics {
                        contentDescription = title
                        tier?.let { stateDescription = strings.text(it.labelKey()) }
                    })
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    io.tripventory.compose.aviation.AircraftCardIllustration(
                        aircraft.typeCode, tier, true, false, Modifier.size(60.dp).padding(end = 8.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = strings.text(UiTextImportCleanup.WORLD_REVEAL_FLEET_FLIGHTS, aircraft.flightsCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (aircraft.isNewType) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = strings.text(UiTextImportCleanup.WORLD_REVEAL_FLEET_NEW_TYPE),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        tier?.let { RarityBadge(it, announce = journal == null) }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldSetsRevealSection(sets: List<RevealWorldSetDto>, strings: UiStrings) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("world-reveal-sets")) {
        Text(
            text = strings.text(UiTextImportCleanup.WORLD_REVEAL_SETS_TITLE, sets.size),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        sets.forEach { worldSet ->
            val label = strings.textOrFallback(worldSet.nameKey, worldSet.name)
            val progress = if (worldSet.totalCount > 0) {
                (worldSet.afterCount.toFloat() / worldSet.totalCount.toFloat()).coerceIn(0f, 1f)
            } else 0f
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = strings.text(
                                UiTextImportCleanup.WORLD_REVEAL_SETS_PROGRESS,
                                worldSet.beforeCount,
                                worldSet.afterCount,
                                worldSet.totalCount,
                                worldSet.delta
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun TrophiesRevealSection(trophies: List<RevealTrophyDto>, strings: UiStrings) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("world-reveal-trophies")) {
        Text(
            text = strings.text(UiTextImportCleanup.WORLD_REVEAL_TROPHIES_TITLE, trophies.size),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        trophies.forEach { trophy ->
            val tier = parseTier(trophy.tier)
            val title = strings.textOrFallback(trophy.titleKey, trophy.familyId)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tier?.accent()?.copy(alpha = 0.65f) ?: MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("world-reveal-trophy-card")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = strings.text(
                                UiTextImportCleanup.WORLD_REVEAL_TROPHY_PROGRESS,
                                strings.integer(trophy.collected.toLong()),
                                strings.integer(trophy.threshold.toLong()),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        tier?.let { RarityBadge(it) }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = strings.text(UiTextImportCleanup.WORLD_REVEAL_TROPHY_BONUS, strings.integer(trophy.trophyBonusTp.toLong())),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun UiStrings.textOrFallback(key: String?, fallback: String): String =
    key?.let { text(it).takeIf { resolved -> resolved != it } } ?: fallback

private fun parseTier(name: String?): RarityTier? =
    name?.let { value -> RarityTier.entries.firstOrNull { it.name == value } }
