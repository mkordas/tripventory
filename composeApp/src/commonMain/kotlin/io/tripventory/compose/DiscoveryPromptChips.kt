package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.DiscoveryPromptDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.displayRarity

/** Where the Discovery Inbox can send the user from a prompt (TV-256): the add-flight and past-trip screens, and a place's full card. */
class DiscoveryNavigation(
    val addFlight: () -> Unit,
    val addPastTrip: () -> Unit,
    val openEntity: (String) -> Unit,
    /** Opens the road trips screen with the airports of the trip between them as its first stops (TV-289). */
    val addAirportTrip: (List<PlaceDto>) -> Unit = {}
)

/**
 * A prompt sentence in which airports and the sight's name are rounded, tappable chips. Plain text is broken into words so the line
 * wraps naturally around the chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PromptSentence(
    segments: List<DiscoveryPromptLogic.Segment>,
    sightCategory: CollectibleCategory,
    airportTier: (String) -> RarityTier?,
    onAirport: (String) -> Unit,
    onSight: (DiscoveryPromptLogic.Segment.Sight) -> Unit,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    textColor: Color = MaterialTheme.colorScheme.onSurface
) {
    // Punctuation straight after a chip ("FRA," / "FRA.") stays glued to it, so a wrapped line never starts with a lone comma.
    val units = glueTrailingPunctuation(segments)
    FlowRow(modifier, verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        units.forEach { unit ->
            when (unit) {
                is SentenceUnit.Word -> Text(unit.text, style = textStyle, color = textColor)
                is SentenceUnit.Chip -> Row(verticalAlignment = Alignment.CenterVertically) {
                    when (val segment = unit.segment) {
                        is DiscoveryPromptLogic.Segment.Airport ->
                            PlaceChip(TripventoryIcons.Flight, segment.iata, "discovery-chip-airport-${segment.iata}", airportTier(segment.iata)?.accent()) { onAirport(segment.iata) }
                        is DiscoveryPromptLogic.Segment.Sight ->
                            PlaceChip(CollectibleEmblems.of(sightCategory), segment.name, "discovery-chip-sight") { onSight(segment) }
                        is DiscoveryPromptLogic.Segment.Words -> Unit
                    }
                    if (unit.trailing.isNotEmpty()) Text(unit.trailing, style = textStyle, color = textColor)
                }
            }
        }
    }
}

/** A sight name is ordinary wrapping text, with one accessible click target and no enclosing pill. */
@Composable
internal fun DiscoveryPromptContent(
    prompt: DiscoveryPromptDto,
    strings: UiStrings,
    sightCategory: CollectibleCategory,
    airportTier: (String) -> RarityTier?,
    onAirport: (String) -> Unit,
    onSight: (DiscoveryPromptLogic.Segment.Sight) -> Unit,
    modifier: Modifier = Modifier,
    showSightIcon: Boolean = true,
    distanceOnly: Boolean = false
) {
    val segments = DiscoveryPromptLogic.segments(strings, prompt)
    val sight = segments.filterIsInstance<DiscoveryPromptLogic.Segment.Sight>().singleOrNull()
    if (sight == null) {
        PromptSentence(segments, sightCategory, airportTier, onAirport, onSight, modifier)
        return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            if (showSightIcon) {
                Icon(CollectibleEmblems.of(sightCategory), contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp).size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier.fillMaxWidth().testTag("discovery-chip-sight")
                        .clip(MaterialTheme.shapes.small)
                        .clickable(enabled = sight.sightId != null, role = Role.Button) { onSight(sight) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(sight.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                    if (sight.sightId != null) {
                        Icon(Icons.Default.KeyboardArrowRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
                if (sight.unesco) {
                    Text("UNESCO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                PromptSentence(
                    (if (distanceOnly) DiscoveryPromptLogic.nearbyDistanceSegments(strings, prompt) else DiscoveryPromptLogic.nearbyContextSegments(strings, prompt)), sightCategory, airportTier, onAirport, onSight,
                    textStyle = MaterialTheme.typography.bodySmall, textColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** A quiet Material 3 tonal action, without shrinking the default touch target or fixing the text height. */
@Composable
internal fun DiscoveryVisitButton(enabled: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier) {
    FilledTonalButton(
        onClick = onClick, enabled = enabled, modifier = modifier,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

internal sealed interface SentenceUnit {
    data class Word(val text: String) : SentenceUnit
    data class Chip(val segment: DiscoveryPromptLogic.Segment, val trailing: String) : SentenceUnit
}

/** Words become one unit each; a chip takes the non-space text that follows it (a comma, a full stop) as its own trailing text. */
internal fun glueTrailingPunctuation(segments: List<DiscoveryPromptLogic.Segment>): List<SentenceUnit> {
    val units = mutableListOf<SentenceUnit>()
    segments.forEachIndexed { index, segment ->
        when (segment) {
            is DiscoveryPromptLogic.Segment.Words -> {
                var text = segment.text
                val previous = units.lastOrNull()
                if (index > 0 && previous is SentenceUnit.Chip && text.isNotEmpty() && !text[0].isWhitespace()) {
                    val glued = text.takeWhile { !it.isWhitespace() }
                    units[units.lastIndex] = previous.copy(trailing = glued)
                    text = text.removePrefix(glued)
                }
                words(text).forEach { units += SentenceUnit.Word(it) }
            }
            else -> units += SentenceUnit.Chip(segment, "")
        }
    }
    return units
}

/** "Hello big world." -> "Hello ", "big ", "world.": each word keeps its trailing space, so chips next to punctuation stay tight. */
internal fun words(text: String): List<String> {
    val result = mutableListOf<String>()
    var start = 0
    var index = 0
    while (index < text.length) {
        if (text[index].isWhitespace()) {
            var end = index
            while (end < text.length && text[end].isWhitespace()) end++
            result += text.substring(start, end)
            start = end
            index = end
        } else index++
    }
    if (start < text.length) result += text.substring(start)
    return result
}

/** A compact rounded chip that sits inside a sentence: tight padding, no touch-target inflation, so lines keep their rhythm. */
@Composable
private fun PlaceChip(icon: ImageVector, label: String, tag: String, accent: Color? = null, onClick: () -> Unit) {
    val base = accent ?: MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .padding(horizontal = 1.dp)
            .clip(RoundedCornerShape(50))
            .background(if (accent != null) accent.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, base.copy(alpha = if (accent != null) 0.45f else 0.25f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 8.dp, top = 1.dp, bottom = 1.dp)
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = accent ?: MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** The shell both chip cards share: a tinted hero circle with the vector, the title, then the details and a close button. */
@Composable
internal fun ChipCardShell(
    icon: ImageVector,
    title: String,
    tag: String,
    closeLabel: String,
    onDismiss: () -> Unit,
    primaryLabel: String? = null,
    onPrimary: (() -> Unit)? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    content: @Composable () -> Unit
) {
    // A dialog has its own layout root; never register its text with the page selection manager.
    DisableSelection {
        Dialog(onDismissRequest = onDismiss) {
            val focus = androidx.compose.ui.platform.LocalFocusManager.current
            val close = {
                focus.clearFocus(force = true)
                onDismiss()
            }
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.widthIn(max = 380.dp).fillMaxWidth().testTag(tag)
            ) {
                Column(
                    Modifier
                        .heightIn(max = 600.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center
                    ) { Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(28.dp)) }
                    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    content()
                    if (primaryLabel != null && onPrimary != null) {
                        FilledTonalButton(onClick = onPrimary, modifier = Modifier.fillMaxWidth().testTag("discovery-sight-open-full"),
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface)) { Text(primaryLabel) }
                        TextButton(onClick = close, modifier = Modifier.fillMaxWidth().testTag("discovery-card-close"),
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text(closeLabel) }
                    } else {
                        FilledTonalButton(onClick = close, modifier = Modifier.fillMaxWidth().testTag("discovery-card-close"),
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface)) { Text(closeLabel) }
                    }
                }
            }
        }
    }
}

@Composable
private fun IconLine(icon: ImageVector, tint: Color, text: String, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The card an airport chip opens: name, place, codes and rarity from the airport snapshot the app already holds (no request). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirportChipDialog(iata: String, airports: Map<String, AirportSnapshotEntryDto>, strings: UiStrings, onDismiss: () -> Unit) {
    val airport = airports[iata]
    val rarity = airport?.displayRarity()
    val tier = rarity?.tier
    val tint = tier?.accent() ?: MaterialTheme.colorScheme.primary
    val codeTint = if (tier == null || tier == RarityTier.COMMON) MaterialTheme.colorScheme.onSurface else tint
    ChipCardShell(TripventoryIcons.Flight, airport?.name ?: iata, "discovery-airport-card", strings.text(UiTextDiscovery.CARD_CLOSE), onDismiss) {
        if (airport != null && rarity != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(airport.iataCode, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = codeTint, letterSpacing = 2.sp)
                airport.icaoCode?.let {
                    Text(it, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                }
            }
            val place = listOfNotNull(airport.cityName, airport.countryName).distinct().joinToString(" · ")
            if (place.isNotBlank()) IconLine(Icons.Default.Place, codeTint, place)
            if (tier != null) {
                val estimated = rarity.explanation?.name.isEstimatedRarityExplanation()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    RarityBadge(tier, Modifier.testTag("airport-rarity-${tier.name.lowercase()}"))
                    Text(
                        strings.text(tier.labelKey()),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (estimated) AirportEstimateLabel(Modifier.testTag("airport-rarity-estimated-${airport.iataCode}"))
                    if (rarity.isVaulted) GoldenCrest()
                }
            }
            if (rarity.traits.isNotEmpty()) {
                CardDetailsDisclosure(airport.geoEntityId, "discovery-airport-details") {
                    AirportCollectorDetails(airport, counters = null, showExplanation = false)
                }
            }
            LocalPlaceQuickActions.current?.let { qa ->
                val focus = androidx.compose.ui.platform.LocalFocusManager.current
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilledTonalButton(
                        onClick = { focus.clearFocus(force = true); onDismiss(); qa.onAddFlight() },
                        modifier = Modifier.testTag("airport-chip-add-flight"),
                    ) {
                        Icon(StatIcons.FlightTakeoff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_FLIGHT), modifier = Modifier.padding(start = 6.dp))
                    }
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onDismiss(); qa.onOpenEntityCard(airport.geoEntityId, false) },
                        modifier = Modifier.testTag("airport-chip-open-profile"),
                    ) {
                        Text(strings.text(UiTextPlaceActions.OPEN_AIRPORT_PROFILE))
                    }
                }
            }
        }
    }
}

/** The card a sight chip opens: its pin, type, country and rarity tier (with the plain-language reason), loaded from the entity card. */
@Composable
internal fun SightChipDialog(
    sightId: String,
    name: String,
    category: CollectibleCategory,
    unesco: Boolean,
    api: TravelDataApi?,
    strings: UiStrings,
    onOpenFull: ((String) -> Unit)?,
    onDismiss: () -> Unit
) {
    var detail by remember(sightId) { mutableStateOf<EntityDetailDto?>(null) }
    var failed by remember(sightId) { mutableStateOf(api == null) }
    LaunchedEffect(sightId, api) {
        if (api == null) return@LaunchedEffect
        runCatching { api.entityDetail(sightId) }
            .onSuccess { detail = it; failed = it == null }
            .onFailure { failed = true }
    }
    val card = detail
    val pin = category
    val tier = card?.rarityTier?.let { value -> RarityTier.entries.firstOrNull { it.name == value } }
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    val country = card?.let { entity ->
        entity.countrySides.firstOrNull()?.name ?: entity.ancestors.lastOrNull { it.entityType == "TERRITORIAL_UNIT" }?.name
    }
    ChipCardShell(CollectibleEmblems.of(pin), card?.name ?: name, "discovery-sight-card", strings.text(UiTextDiscovery.CARD_CLOSE), onDismiss,
        primaryLabel = if (card != null && onOpenFull != null) strings.text(UiTextDiscovery.CARD_OPEN_FULL) else null,
        onPrimary = onOpenFull?.let { open -> { onDismiss(); open(sightId) } }
    ) {
        when {
            card != null -> {
                if (unesco) {
                    IconLine(CollectibleEmblems.of(CollectibleCategory.UNESCO), tint, strings.text(UiTextDiscovery.TYPE_UNESCO), Modifier.testTag("discovery-sight-unesco"))
                } else {
                    Text(strings.text(UiTextEntity.TYPE_ATTRACTION), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                country?.let { IconLine(Icons.Default.Place, tint, it, Modifier.testTag("discovery-sight-country")) }
                if (tier != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RarityBadge(tier)
                        card.tp?.let { Text(strings.text(UiTextEntity.TP, it), fontWeight = FontWeight.SemiBold) }
                    }
                    card.rarityBecause?.let {
                        Text(strings.text(UiTextEntity.BECAUSE, it), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    }
                } else {
                    Text(strings.text(UiTextEntity.NO_RARITY), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
            }
            failed -> Text(strings.text(UiTextEntity.LOAD_FAILED), color = MaterialTheme.colorScheme.error)
            else -> Text(strings.text(UiTextEntity.LOADING))
        }
    }
}
