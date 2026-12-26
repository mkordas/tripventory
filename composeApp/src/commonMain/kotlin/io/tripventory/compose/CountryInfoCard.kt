package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.border
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.CountryStatus
import io.tripventory.shared.domain.TravelSafety
import io.tripventory.shared.domain.RarityTier

/** What the card offers below the country's facts. */
internal sealed interface CountryCardActions {
    /** A country already in the flag collection: facts only. */
    data object None : CountryCardActions

    /**
     * A country not visited yet: a "Mark as visited" button. When marking by hand is allowed it marks at once (with an optional
     * year); otherwise it first explains that flights and trips are the better way and lets the user allow marking by hand.
     */
    class Record(
        val onAddFlight: () -> Unit,
        val onAddTrip: () -> Unit,
        /** Marks the country visited, in [year] when the user gave one. */
        val onMarkVisited: (year: Int?) -> Unit,
        val marking: Boolean,
        /** Whether marking by hand is already allowed in the profile. */
        val manualAllowed: Boolean,
        /** Allows marking by hand (the profile setting) and then marks the country. */
        val onAllowManualAndMark: () -> Unit
    ) : CountryCardActions
}

/**
 * The card for one country, shared by the flag collection and the map: the flag, name, rarity tier, how many tourists
 * reach it a year, whether it is on the user's map, and (map only) how best to record a visit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryInfoCard(
    country: CountryItemDto,
    actions: CountryCardActions,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Set when the Overview shows one year and the country was visited, but in another year (it is grey on that year's map). */
    notVisitedInYear: Int? = null,
    /** With [notVisitedInYear]: the Overview shows the Era up to that year (cumulative), so the country was first visited later. */
    eraView: Boolean = false,
    /** Set for a country picked on the map: whether it counts under the user's definition and quick ways to change that. */
    definition: CountryDefinitionUi? = null,
    /** How many times the country was visited in the period; shown as a ×2, ×3... badge from two on. */
    visits: Int = 1,
    /** The name of the country a dependent territory belongs to, when the catalogue knows it. */
    dependentOf: String? = null,
    measureLine: String? = null,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val rarity = CountryRarity.of(country.annualVisitors)
    val accent = rarity?.accent() ?: MaterialTheme.colorScheme.outline
    val shape = RoundedCornerShape(22.dp)
    val tier = rarity?.tier
    val highlighted = tier != null && tier != RarityTier.COMMON
    val reduced = io.tripventory.compose.common.rememberReducedMotion() || platformPrefersReducedMotion()
    val glow = tier.glow()
    // The glow breathes: the rarer the country, the faster and deeper. The value is read while drawing, so the card is not recomposed.
    val breath = if (highlighted && !reduced) androidx.compose.animation.core.rememberInfiniteTransition().animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(glow.breathMillis, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            androidx.compose.animation.core.RepeatMode.Reverse
        )
    ) else null
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (highlighted) 1.5.dp else 1.dp,
            if (highlighted) accent.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = modifier.fillMaxWidth().drawBehind {
            if (breath != null) {
                val pulse = 1f - glow.depth * (1f - breath.value)
                drawGlow(accent, glow.strength * pulse, 22.dp.toPx(), (10f + 6f * pulse).dp.toPx())
            }
        }
            .testTag("overview-country-panel")
    ) {
        Column(Modifier.background(Brush.verticalGradient(listOf(accent.copy(alpha = if (highlighted) 0.12f else 0.035f), accent.copy(alpha = 0.0f)))).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    Modifier.size(width = 64.dp, height = 52.dp).clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) { CountryFlag(country, Modifier.size(width = 36.dp, height = 24.dp)) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(country.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("overview-country-name"))
                        if (visits >= 2) Text(
                            "×$visits", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = accent,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 2.dp)
                                .testTag("overview-country-visits")
                        )
                    }
                    if (dependentOf != null && CountryStatus.DEPENDENT in CountryStatus.of(country.categoryCodes)) {
                        Text(strings.text(UiTextWorld.OVERVIEW_DEPENDENT_OF, dependentOf), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (rarity != null) RarityBadge(rarity.tier)
                        StatusPill(visited = country.visited, onMapOtherYear = notVisitedInYear != null, strings = strings)
                    }
                }
                TextButton(onClick = { focus.clearFocus(force = true); onClose() }, modifier = Modifier.size(48.dp).semantics { contentDescription = strings.text(UiTextWorld.OVERVIEW_COUNTRY_CLOSE) }.testTag("overview-country-close")) { Text("✕") }
            }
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
            if (actions is CountryCardActions.Record && !country.visited && notVisitedInYear == null) MarkVisitedRow(actions)
            val openProfile = io.tripventory.compose.countryprofile.LocalOpenCountryProfile.current
            if (openProfile != null) {
                TextButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        openProfile(country.mapKey)
                    },
                    modifier = Modifier.testTag("overview-country-open-profile"),
                ) {
                    Text(strings.text(UiTextCountryProfile.OPEN_PROFILE))
                }
            }
            definition?.let { ui ->
                androidx.compose.runtime.key(country.geoEntityId) { CountryDefinitionSection(ui) }
            }
            CardDetailsDisclosure(country.geoEntityId, "overview-country-facts-toggle") {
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
                CountryFactsRow(country.population, country.annualVisitors, accent)
            }
        }
    }
}

@Composable
private fun StatusPill(visited: Boolean, onMapOtherYear: Boolean, strings: UiStrings) {
    val visited = visited || onMapOtherYear
    val color = if (visited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.12f)) {
        Text(
            (if (visited) "✓ " else "") + strings.text(if (visited) UiTextWorld.OVERVIEW_COUNTRY_VISITED else UiTextWorld.OVERVIEW_COUNTRY_NOT_VISITED),
            style = MaterialTheme.typography.labelMedium,
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
        )
    }
}

/** The one action on a country that is not visited: mark it, optionally with the year; the explaining dialog comes first unless marking by hand is allowed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarkVisitedRow(actions: CountryCardActions.Record) {
    val strings = LocalUiStrings.current
    var info by remember { mutableStateOf(false) }
    val yearState = rememberTextFieldState()
    // Digits only, at most four, enforced by rewriting the field whenever a non-digit slips in.
    LaunchedEffect(yearState) {
        snapshotFlow { yearState.text.toString() }.collect { raw ->
            val digits = raw.filter(Char::isDigit).take(4)
            if (digits != raw) yearState.edit { replace(0, length, digits) }
        }
    }
    val year = yearState.text.toString()
    val parsedYear = year.toIntOrNull()?.takeIf { it in 1900..2100 }
    val yearValid = year.isEmpty() || parsedYear != null
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        if (actions.manualAllowed) {
            // A compact pill field (the stock outlined field is 56 dp tall and dwarfs the button beside it).
            val outline = if (yearValid) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error
            androidx.compose.foundation.text.BasicTextField(
                state = yearState, lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                modifier = Modifier.width(150.dp).height(40.dp).testTag("overview-mark-year"),
                decorator = { inner ->
                    Box(
                        Modifier.fillMaxSize().border(1.dp, outline, RoundedCornerShape(50)).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (year.isEmpty()) Text(strings.text(UiTextWorld.OVERVIEW_MARK_YEAR), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        inner()
                    }
                }
            )
        }
        FilledTonalButton(
            onClick = { if (actions.manualAllowed) actions.onMarkVisited(parsedYear) else info = true },
            enabled = !actions.marking && yearValid,
            modifier = Modifier.testTag("overview-mark-visited")
        ) {
            androidx.compose.material3.Icon(StatIcons.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(strings.text(UiTextWorld.OVERVIEW_MARK_VISITED), modifier = Modifier.padding(start = 8.dp))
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
