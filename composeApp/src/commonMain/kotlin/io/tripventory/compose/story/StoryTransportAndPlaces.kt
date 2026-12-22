package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelModeBadge
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.localizedTravelMode
import io.tripventory.shared.api.SavedJourneyMemberDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.domain.TravelMode

/** Resolves an honest [CollectibleCategory] emblem when no dedicated PlaceArt vector exists. */
internal fun storyArtCategoryFor(entityType: String?, mappedFromCityId: String?, displayName: String?): CollectibleCategory {
    val name = displayName?.lowercase().orEmpty()
    return when {
        mappedFromCityId != null -> CollectibleCategory.UNESCO
        entityType == "TERRITORIAL_UNIT" -> CollectibleCategory.CAPITAL
        "basilica" in name || "cathedral" in name || "duomo" in name || "church" in name -> CollectibleCategory.SACRED
        "castle" in name || "palace" in name || "fort" in name -> CollectibleCategory.CASTLE
        "historic centre" in name || "old town" in name || "old city" in name || "medina" in name -> CollectibleCategory.OLD_TOWN
        entityType == "ATTRACTION" -> CollectibleCategory.UNESCO
        else -> CollectibleCategory.OLD_TOWN
    }
}

/**
 * Multimodal transport stage cards with real [TravelModeBadge] icons and distinct mode accents
 * (e.g., emerald Bicycle outbound vs teal Coach/Bus return vs slate Unknown).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MultimodalTransportStages(
    legs: List<StoryLegDraftDto>,
    journeyOriginLabel: String?,
    journeyReturnLabel: String?,
    onEditLeg: ((StoryLegDraftDto) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (legs.isEmpty()) return
    val strings = LocalUiStrings.current

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = strings.text(UiTextStory.JOURNEY_TRANSPORT),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            legs.forEachIndexed { idx, leg ->
                val mode = TravelMode.fromStoryApi(leg.travelMode)
                val (badgeBg, badgeFg) = mode.accent()
                val dirLabel = when (leg.direction.uppercase()) {
                    "OUTBOUND" -> strings.text(UiTextStory.LEG_OUTBOUND)
                    "RETURN" -> strings.text(UiTextStory.LEG_RETURN)
                    "INTERNAL" -> strings.text(UiTextStory.LEG_ONWARD)
                    else -> strings.text(UiTextStory.JOURNEY_TRANSPORT)
                }
                val fromText = leg.originLabel
                    ?: if (leg.direction == "OUTBOUND") journeyOriginLabel else null
                val toText = leg.destinationLabel
                    ?: if (leg.direction == "RETURN") journeyReturnLabel else null
                val endpoints = when {
                    !fromText.isNullOrBlank() && !toText.isNullOrBlank() -> "$fromText → $toText"
                    !fromText.isNullOrBlank() -> "From $fromText"
                    !toText.isNullOrBlank() -> "To $toText"
                    leg.originEditableGuess -> "Departure city not stated"
                    else -> null
                }
                val isAssumed = leg.originInferred || leg.originSource in setOf("INFERRED_BASE", "SAVED_BASE")

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StoryPalette.SurfaceHigh,
                    border = BorderStroke(
                        1.dp,
                        if (isAssumed) StoryPalette.Warning.copy(alpha = 0.45f)
                        else badgeFg.copy(alpha = 0.25f)
                    ),
                    modifier = Modifier
                        .testTag("story-leg-stage-${leg.direction.lowercase()}-${leg.travelMode.lowercase()}-$idx")
                        .then(if (onEditLeg != null) Modifier.clickable { onEditLeg(leg) } else Modifier)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TravelModeBadge(mode = mode, size = 38)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = dirLabel.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (mode == TravelMode.UNKNOWN) StoryPalette.Warning else Color(badgeBg.red, badgeBg.green, badgeBg.blue, 0.92f)
                            )
                            Text(
                                text = localizedTravelMode(strings, mode),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (endpoints != null) {
                                Text(
                                    text = endpoints,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isAssumed) StoryPalette.Warning else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Visual partial-order chronology diagram shown when `orderMode == "PARTIAL"`.
 * Clearly separates anchored outbound/return legs from the unordered internal visit cluster.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartialOrderDiagram(
    legs: List<StoryLegDraftDto>,
    stopNames: List<String>,
    hasAdditionalStops: Boolean,
    modifier: Modifier = Modifier
) {
    val outbound = legs.firstOrNull { it.direction == "OUTBOUND" }
    val ret = legs.firstOrNull { it.direction == "RETURN" }
    val strings = LocalUiStrings.current

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF151E30),
        border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.3f)),
        modifier = modifier.fillMaxWidth().testTag("story-partial-order-diagram")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = strings.text(UiTextStory.PARTIAL_KNOWN_SEQUENCE),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = StoryPalette.Warning
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                if (outbound != null) {
                    val m = TravelMode.fromStoryApi(outbound.travelMode)
                    Surface(shape = RoundedCornerShape(12.dp), color = StoryPalette.SurfaceHigh) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TravelModeBadge(m, size = 24)
                            Text(localizedTravelMode(strings, m), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text("→", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StoryPalette.WarningContainer.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.4f))
                ) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(
                            text = stopNames.joinToString(" · ") + if (hasAdditionalStops) " · +" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (hasAdditionalStops) "Order unknown · possibly other stops" else "Order between these stops unknown",
                            style = MaterialTheme.typography.labelSmall,
                            color = StoryPalette.Warning
                        )
                    }
                }

                if (ret != null) {
                    Text("→", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
                    val m = TravelMode.fromStoryApi(ret.travelMode)
                    Surface(shape = RoundedCornerShape(12.dp), color = StoryPalette.SurfaceHigh) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TravelModeBadge(m, size = 24)
                            Text(
                                text = localizedTravelMode(strings, m) + if (ret.originEditableGuess) " (from ?)" else "",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Visual grid of visited places for **Story Review** (2 cols on phone, 3 cols on wide).
 */
@Composable
internal fun ReviewPlacesGrid(
    visits: List<StoryVisitDraftDto>,
    orderMode: String,
    onToggleIncluded: (String) -> Unit,
    onToggleJustTheTown: (String) -> Unit,
    onOpenPicker: (StoryVisitDraftDto) -> Unit,
    onEditVisit: (StoryVisitDraftDto) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cols = if (maxWidth >= 560.dp) 3 else 2
        val rows = visits.chunked(cols)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { visit ->
                        val cat = storyArtCategoryFor(visit.entityType, visit.mappedFromCityId, visit.displayName)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (visit.included) Color(0xFF1A2438) else Color(0xFF151C2A),
                            border = BorderStroke(
                                1.dp,
                                when {
                                    !visit.included -> StoryPalette.SubtleBorder.copy(alpha = 0.45f)
                                    visit.needsResolution -> StoryPalette.Warning.copy(alpha = 0.6f)
                                    visit.isRepeatInStory -> StoryPalette.BrandBlue.copy(alpha = 0.55f)
                                    else -> StoryPalette.SubtleBorder
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("story-visit-row-${visit.clientKey}")
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Box {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = StoryPalette.SurfaceHigh,
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                PlaceArt(
                                                    artKey = visit.artSlug,
                                                    category = cat,
                                                    state = if (visit.included) InkState.WANT else InkState.GHOST,
                                                    size = 38.dp,
                                                    darkTheme = true,
                                                    plateBackground = false
                                                )
                                            }
                                        }
                                        if (orderMode == "ORDERED" && visit.orderRank != null) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = StoryPalette.BrandBlue,
                                                modifier = Modifier.align(Alignment.TopStart)
                                            ) {
                                                Text(
                                                    "${visit.orderRank}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = StoryPalette.Background,
                                                    modifier = Modifier.padding(horizontal = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(visit.flagEmoji ?: "·", style = MaterialTheme.typography.titleMedium)
                                }

                                Text(
                                    text = visit.displayName ?: visit.rawMention,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (visit.included) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )

                                val subtitle = buildList {
                                    visit.countryName?.let(::add)
                                    when {
                                        visit.isRepeatInStory -> add(strings.text(UiTextStory.REVIEW_REPEAT_BADGE))
                                        visit.alreadyInHistory -> add(strings.text(UiTextStory.REVIEW_EXISTING_BADGE))
                                        visit.geoEntityId != null -> add(strings.text(UiTextStory.REVIEW_NEW_BADGE))
                                    }
                                }.joinToString(" · ")
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (visit.isRepeatInStory || (!visit.alreadyInHistory && visit.geoEntityId != null)) {
                                            StoryPalette.BrandBlue
                                        } else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (visit.rawMention != visit.displayName && visit.displayName != null) {
                                    Text(
                                        text = "“${visit.rawMention}”",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                val visitWindow = formatStoryPeriod(visit.time)
                                if (visitWindow.isNotBlank()) {
                                    Text(
                                        text = if (visit.time.inheritedFromJourney) "Within $visitWindow" else visitWindow,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (visit.mappedFromCityId != null || visit.justTheTown) {
                                    TextButton(
                                        onClick = { onToggleJustTheTown(visit.clientKey) },
                                        modifier = Modifier.heightIn(min = 36.dp).testTag("story-just-town-${visit.clientKey}")
                                    ) {
                                        Text(
                                            text = if (visit.justTheTown) strings.text(UiTextStory.REVIEW_SHOW_ATTRACTION)
                                            else strings.text(UiTextStory.REVIEW_JUST_THE_TOWN),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = StoryPalette.BrandBlue,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                if (visit.needsResolution && visit.candidates.isNotEmpty()) {
                                    TextButton(
                                        onClick = { onOpenPicker(visit) },
                                        modifier = Modifier.heightIn(min = 36.dp).testTag("story-pick-place-${visit.clientKey}")
                                    ) {
                                        Text(
                                            strings.text(UiTextStory.REVIEW_PICK_PLACE),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = StoryPalette.Warning
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    TextButton(
                                        onClick = { onEditVisit(visit) },
                                        modifier = Modifier.heightIn(min = 36.dp).testTag("story-edit-visit-${visit.clientKey}")
                                    ) {
                                        Text(
                                            strings.text(UiTextStory.REVIEW_EDIT),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(
                                        onClick = { onToggleIncluded(visit.clientKey) },
                                        modifier = Modifier.heightIn(min = 36.dp)
                                    ) {
                                        Text(
                                            if (visit.included) strings.text(UiTextStory.REVIEW_REMOVE)
                                            else strings.text(UiTextStory.REVIEW_RESTORE),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (visit.included) MaterialTheme.colorScheme.onSurfaceVariant else StoryPalette.BrandBlue
                                        )
                                    }
                                }
                            }
                        }
                    }
                    repeat(cols - rowItems.size) {
                        Box(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * Interactive visual grid of confirmed saved places on **Journey Detail Screen**.
 * Tapping any tile navigates directly to `AppRoute.EntityCard(geoEntityId)`!
 */
@Composable
internal fun SavedPlacesGrid(
    members: List<SavedJourneyMemberDto>,
    orderMode: String,
    onOpenPlace: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (members.isEmpty()) return
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cols = if (maxWidth >= 560.dp) 3 else 2
        val rows = members.chunked(cols)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { rowItems ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowItems.forEach { member ->
                        val cat = storyArtCategoryFor(member.entityType, null, member.displayName)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = StoryPalette.Surface,
                            border = BorderStroke(1.dp, StoryPalette.Confirmed.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("journey-member-${member.memberId}")
                                .then(
                                    if (member.geoEntityId != null) Modifier.clickable { onOpenPlace(member.geoEntityId!!) }
                                    else Modifier
                                )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Box {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = StoryPalette.SurfaceHigh,
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                PlaceArt(
                                                    artKey = member.artSlug,
                                                    category = cat,
                                                    state = InkState.INKED,
                                                    size = 40.dp,
                                                    darkTheme = true,
                                                    plateBackground = false
                                                )
                                            }
                                        }
                                        // Rank badge ONLY when orderMode == ORDERED!
                                        if (orderMode == "ORDERED" && member.orderRank != null) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = StoryPalette.Confirmed,
                                                modifier = Modifier.align(Alignment.TopStart)
                                            ) {
                                                Text(
                                                    "${member.orderRank}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = StoryPalette.Background,
                                                    modifier = Modifier.padding(horizontal = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(member.flagEmoji ?: "·", style = MaterialTheme.typography.titleMedium)
                                }

                                Text(
                                    text = member.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val period = formatStoryPeriod(member.time)
                                val meta = listOfNotNull(
                                    member.countryName,
                                    if (period.isNotBlank()) {
                                        if (member.time.inheritedFromJourney) "Within $period" else period
                                    } else null
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (member.rawMention != null && !member.rawMention.equals(member.displayName, ignoreCase = true)) {
                                    Text(
                                        text = "From “${member.rawMention}”",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    repeat(cols - rowItems.size) {
                        Box(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Flight strip card with prominent IATA route code, flight number, date precision, and include toggle. */
@Composable
internal fun StoryFlightCard(
    flight: StoryFlightDraftDto,
    onToggleIncluded: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StoryPalette.SurfaceHigh,
        border = BorderStroke(
            1.dp,
            if (flight.needsPassengerConfirmation) StoryPalette.Warning.copy(alpha = 0.45f) else StoryPalette.SubtleBorder
        ),
        modifier = modifier.fillMaxWidth().testTag("story-flight-card-${flight.clientKey}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(StoryPalette.BrandBlueContainer, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    TripventoryIcons.Flight,
                    contentDescription = null,
                    tint = StoryPalette.BrandBlue,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${flight.originIata ?: flight.originLabel ?: "?"}  →  ${flight.destinationIata ?: flight.destinationLabel ?: "?"}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val details = listOfNotNull(
                    flight.flightNumber,
                    flight.departureDate ?: flight.knownYear?.toString() ?: "Date unknown",
                    flight.status.takeIf { it == "PLANNED" }?.let { "Planned" }
                ).joinToString(" · ")
                Text(
                    text = details,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (onToggleIncluded != null) {
                TextButton(onClick = onToggleIncluded, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(
                        text = if (flight.included) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}
