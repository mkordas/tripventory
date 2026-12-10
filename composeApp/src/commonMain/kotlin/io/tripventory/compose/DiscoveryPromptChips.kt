package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.domain.RarityTier

/** Where the Discovery Inbox can send the user from a prompt (TV-256): the add-flight and past-trip screens, and a place's full card. */
class DiscoveryNavigation(
    val addFlight: () -> Unit,
    val addPastTrip: () -> Unit,
    val openEntity: (String) -> Unit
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
    onAirport: (String) -> Unit,
    onSight: (DiscoveryPromptLogic.Segment.Sight) -> Unit,
    modifier: Modifier = Modifier
) {
    FlowRow(modifier, verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        segments.forEach { segment ->
            when (segment) {
                is DiscoveryPromptLogic.Segment.Words -> words(segment.text).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                is DiscoveryPromptLogic.Segment.Airport ->
                    PlaceChip(TripventoryIcons.Flight, segment.iata, "discovery-chip-airport-${segment.iata}") { onAirport(segment.iata) }
                is DiscoveryPromptLogic.Segment.Sight ->
                    PlaceChip(CollectibleEmblems.of(sightCategory), segment.name, "discovery-chip-sight") { onSight(segment) }
            }
        }
    }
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

@Composable
private fun PlaceChip(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
        modifier = Modifier.padding(horizontal = 2.dp).testTag(tag)
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

/** The card an airport chip opens: name, place, codes and rarity from the airport snapshot the app already holds (no request). */
@Composable
internal fun AirportChipDialog(iata: String, airports: Map<String, AirportSnapshotEntryDto>, strings: UiStrings, onDismiss: () -> Unit) {
    val airport = airports[iata]
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("discovery-airport-card"),
        title = { Text(airport?.name ?: iata, fontWeight = FontWeight.SemiBold) },
        text = {
            if (airport == null) {
                Text(iata, style = MaterialTheme.typography.titleMedium)
            } else {
                AirportRarityCard(airport) {
                    Text(
                        listOfNotNull(airport.cityName, airport.countryName).distinct().joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        listOfNotNull(airport.iataCode, airport.icaoCode).joinToString(" · "),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    AirportRarityBadge(airport)
                    AirportCollectorDetails(airport, counters = null)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(strings.text(UiTextDiscovery.CARD_CLOSE)) } }
    )
}

/** The card a sight chip opens: its pin, type, country and rarity tier (with the plain-language reason), loaded from the entity card. */
@Composable
internal fun SightChipDialog(
    sightId: String,
    name: String,
    category: CollectibleCategory,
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
    val pin = CollectibleCategory.fromPlaceCode(card?.categoryCode) ?: category
    val tier = card?.rarityTier?.let { value -> RarityTier.entries.firstOrNull { it.name == value } }
    val country = card?.let { entity ->
        entity.countrySides.firstOrNull()?.name ?: entity.ancestors.lastOrNull { it.entityType == "TERRITORIAL_UNIT" }?.name
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("discovery-sight-card"),
        icon = { Icon(CollectibleEmblems.of(pin), contentDescription = null, tint = tier?.accent() ?: MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp)) },
        title = { Text(card?.name ?: name, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    card != null -> {
                        Text(strings.text(UiTextEntity.TYPE_ATTRACTION), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        country?.let { Text(strings.text(UiTextWorld.ENTITY_COUNTRY) + ": " + it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("discovery-sight-country")) }
                        if (tier != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                RarityBadge(tier)
                                card.tp?.let { Text(strings.text(UiTextEntity.TP, it), fontWeight = FontWeight.SemiBold) }
                            }
                            card.rarityBecause?.let { Text(strings.text(UiTextEntity.BECAUSE, it), style = MaterialTheme.typography.bodySmall) }
                        } else {
                            Text(strings.text(UiTextEntity.NO_RARITY), style = MaterialTheme.typography.bodySmall)
                        }
                        if (onOpenFull != null) {
                            OutlinedButton(onClick = { onDismiss(); onOpenFull(sightId) }, modifier = Modifier.testTag("discovery-sight-open-full")) {
                                Text(strings.text(UiTextDiscovery.CARD_OPEN_FULL))
                            }
                        }
                    }
                    failed -> Text(strings.text(UiTextEntity.LOAD_FAILED), color = MaterialTheme.colorScheme.error)
                    else -> Text(strings.text(UiTextEntity.LOADING))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(strings.text(UiTextDiscovery.CARD_CLOSE)) } }
    )
}
