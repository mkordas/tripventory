package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.CountryStatus
import io.tripventory.shared.domain.TravelSafety

internal class CountryVisitActions(
    val onAddFlight: () -> Unit,
    val onAddTrip: () -> Unit,
    val onMarkVisited: (year: Int?) -> Unit,
    val marking: Boolean,
    val manualAllowed: Boolean,
    val onAllowManualAndMark: () -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryInfoCard(
    country: CountryItemDto,
    actions: CountryVisitActions?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    notVisitedInYear: Int? = null,
    eraView: Boolean = false,
    definition: CountryDefinitionUi? = null,
    visits: Int = 1,
    /** The name of the country a dependent territory belongs to, when the catalogue knows it. */
    dependentOf: String? = null,
    measureLine: String? = null,
    // Map dock owns bounded content; Mappa's parent list already scrolls the card.
    scrollContent: Boolean = true,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val rarity = CountryRarity.of(country.annualVisitors)
    val accent = rarity?.accent() ?: MaterialTheme.colorScheme.outline
    val openProfile = io.tripventory.compose.countryprofile.LocalOpenCountryProfile.current
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth().testTag("overview-country-panel")
    ) {
        Column(
            (if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = openProfile != null) {
                            focus.clearFocus(force = true)
                            openProfile?.invoke(country.mapKey)
                        }.heightIn(min = 52.dp).testTag("overview-country-open-profile"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AtlasCountryFlag(country)
                    Column(Modifier.weight(1f)) {
                        Text(country.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("overview-country-name"))
                        if (dependentOf != null && CountryStatus.DEPENDENT in CountryStatus.of(country.categoryCodes)) {
                            Text(strings.text(UiTextWorld.OVERVIEW_DEPENDENT_OF, dependentOf),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (openProfile != null) Icon(Icons.AutoMirrored.Filled.ArrowForward,
                        strings.text(UiTextCountryProfile.OPEN_PROFILE), tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = { focus.clearFocus(force = true); onClose() },
                    modifier = Modifier.testTag("overview-country-close")) {
                    Icon(Icons.Filled.Close, strings.text(UiTextWorld.OVERVIEW_COUNTRY_CLOSE))
                }
            }
            CountrySnapshot(country)
            if (measureLine != null) Text(
                measureLine, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("mappa-country-measure")
            )
            TravelSafety.of(country.safetyLevel)?.let { TravelSafetyBadge(it) }
            if (notVisitedInYear != null) {
                Text(
                    strings.text(if (eraView) UiTextWorld.OVERVIEW_COUNTRY_VISITED_AFTER_ERA else UiTextWorld.OVERVIEW_COUNTRY_VISITED_OTHER_YEAR, notVisitedInYear),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("overview-country-other-year")
                )
            } else if (country.visited && country.lastVisitedOn != null) {
                Text(
                    strings.text(UiTextWorld.OVERVIEW_LAST_VISIT, strings.date(country.lastVisitedOn!!)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            definition?.takeIf { it.actions.isNotEmpty() }?.let { CountryDefinitionSection(it) }
            if (!country.visited && notVisitedInYear == null && actions != null && actions.manualAllowed) {
                MarkVisitedRow(actions)
            }
            CardDetailsDisclosure(country.geoEntityId, "overview-country-definition-toggle", leading = {
                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    if (rarity != null) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.13f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RarityBadge(rarity.tier)
                            Text(strings.text(rarity.labelKey()), style = MaterialTheme.typography.labelLarge,
                                color = androidx.compose.ui.graphics.lerp(accent, MaterialTheme.colorScheme.onSurface, 0.55f),
                                modifier = Modifier.testTag("overview-country-rarity"))
                        }
                    }
                    if (country.visited || notVisitedInYear != null) {
                        StatusPill(strings)
                        if (visits >= 2) Text("×$visits", style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.testTag("overview-country-visits"))
                    } else if (actions != null && !actions.manualAllowed) {
                        MarkVisitedRow(actions)
                    }
                }
            }) {
                definition?.takeIf { it.actions.isEmpty() }?.let { CountryDefinitionSection(it) }
                definition?.compare?.let { CountryComparePanel(it, strings) }
                var explained by remember(country.geoEntityId) { mutableStateOf<CountryStatus?>(null) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CountryStatus.of(country.categoryCodes).forEach { status ->
                        val interaction = remember { MutableInteractionSource() }
                        val hovered by interaction.collectIsHoveredAsState()
                        val explains = status.noteKey() != null
                        // Hovering (or tapping) a status label explains it right in the card; a floating tooltip layer froze the web build.
                        if (explains) LaunchedEffect(hovered) { if (hovered) explained = status else if (explained == status) explained = null }
                        Box(
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
                                .then(if (explains) Modifier.heightIn(min = 48.dp).hoverable(interaction).clickable(interactionSource = interaction, indication = null) { explained = if (explained == status) null else status } else Modifier)
                                .padding(horizontal = 10.dp, vertical = 6.dp).testTag("overview-country-status"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(strings.text(status.labelKey()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                explained?.noteKey()?.let { noteKey -> Text(
                    strings.text(noteKey), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("overview-country-status-note")
                ) }
            }
        }
    }
}

/** Static, locale-aware figures for quick map comparisons. Omit unknowns. */
@Composable
private fun CountrySnapshot(country: CountryItemDto) {
    val population = country.population
    val visitors = country.annualVisitors
    if (population == null && visitors == null) return
    val strings = LocalUiStrings.current
    val benchmarks = LocalCountryBenchmarks.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        if (population != null) SnapshotMetric(StatIcons.Groups, strings.text(UiTextWorld.OVERVIEW_FACT_POPULATION),
            if (population < 100_000) strings.integer(population) else strings.compactVisitors(population),
            benchmarks?.populationShare(population), Modifier.weight(1f).testTag("overview-country-population"))
        if (visitors != null) SnapshotMetric(StatIcons.Luggage, strings.text(UiTextWorld.OVERVIEW_FACT_VISITORS),
            if (visitors < 100) "<100" else strings.compactVisitors(visitors),
            benchmarks?.visitorShare(visitors), Modifier.weight(1f).testTag("overview-country-visitors"))
    }
}

@Composable
private fun SnapshotMetric(icon: ImageVector, label: String, value: String, rank: Float?, modifier: Modifier) {
    val tint = MaterialTheme.colorScheme.primary
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, Modifier.size(16.dp), tint = tint)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (rank != null) Box(Modifier.fillMaxWidth().height(2.dp).background(tint.copy(alpha = 0.14f))) {
            Box(Modifier.fillMaxWidth(rank.coerceIn(0f, 1f)).height(2.dp).background(tint))
        }
    }
}

@Composable
private fun StatusPill(strings: UiStrings) {
    val color = MaterialTheme.colorScheme.primary
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.12f)) {
        Text(
            "✓ " + strings.text(UiTextWorld.OVERVIEW_COUNTRY_VISITED),
            style = MaterialTheme.typography.labelMedium,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
        )
    }
}

/** The one action on a country that is not visited: mark it, optionally with the year; the explaining dialog comes first unless marking by hand is allowed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarkVisitedRow(actions: CountryVisitActions) {
    val strings = LocalUiStrings.current
    var info by remember { mutableStateOf(false) }
    var year by remember { mutableStateOf("") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        if (actions.manualAllowed) {
            StepYearField(year, { year = it }, strings.text(UiTextWorld.OVERVIEW_MARK_YEAR), "overview-mark-year")
        }
        TextButton(
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            onClick = { if (actions.manualAllowed) actions.onMarkVisited(year.toIntOrNull()) else info = true },
            enabled = !actions.marking,
            modifier = Modifier.heightIn(min = 48.dp).testTag("overview-mark-visited")
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(strings.text(UiTextWorld.OVERVIEW_MARK_VISITED), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 3.dp))
        }
    }
    if (info) androidx.compose.foundation.text.selection.DisableSelection {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { info = false },
            title = { Text(strings.text(UiTextWorld.OVERVIEW_MARK_VISITED)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(strings.text(UiTextWorld.OVERVIEW_COUNTRY_RECORD_TIP), modifier = Modifier.testTag("overview-country-record-tip"))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalButton(onClick = { info = false; actions.onAddFlight() }, modifier = Modifier.testTag("overview-add-flight")) {
                            androidx.compose.material3.Icon(StatIcons.FlightTakeoff, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_FLIGHT), modifier = Modifier.padding(start = 8.dp))
                        }
                        OutlinedButton(onClick = { info = false; actions.onAddTrip() }, modifier = Modifier.testTag("overview-add-trip")) {
                            androidx.compose.material3.Icon(StatIcons.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_TRIP), modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { info = false; actions.onAllowManualAndMark() }, modifier = Modifier.testTag("overview-allow-manual")) {
                    Text(strings.text(UiTextWorld.OVERVIEW_MARK_ALLOW))
                }
            },
            dismissButton = { TextButton(onClick = { info = false }) { Text(strings.text(UiText.COMMON_CANCEL)) } }
        )
    }
}

/** Concentric rounded outlines that fade outwards, a soft glow that the surrounding card (16 dp of padding) has room for. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlow(color: androidx.compose.ui.graphics.Color, strength: Float, corner: Float, spread: Float) {
    val steps = 24
    for (i in 1..steps) {
        val t = i / steps.toFloat()
        val d = spread * t
        val alpha = strength * 0.5f * (1f - t) * (1f - t)
        drawRoundRect(
            color = color.copy(alpha = alpha.coerceIn(0f, 1f)),
            topLeft = androidx.compose.ui.geometry.Offset(-d, -d),
            size = androidx.compose.ui.geometry.Size(size.width + 2 * d, size.height + 2 * d),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner + d),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = spread / steps * 1.6f)
        )
    }
}
