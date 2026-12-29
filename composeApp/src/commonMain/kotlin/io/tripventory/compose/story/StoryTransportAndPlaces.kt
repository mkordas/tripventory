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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripFlagRow
import io.tripventory.compose.TravelModeBadge
import io.tripventory.compose.TripFlagRow
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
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
        "basilica" in name || "cathedral" in name || "duomo" in name || "church" in name -> CollectibleCategory.SACRED
        "castle" in name || "palace" in name || "fort" in name -> CollectibleCategory.CASTLE
        "tower" in name -> CollectibleCategory.MONUMENT
        "colosseum" in name || "amphitheatre" in name -> CollectibleCategory.RUINS
        "historic centre" in name || "old town" in name || "old city" in name || "medina" in name -> CollectibleCategory.OLD_TOWN
        mappedFromCityId != null -> CollectibleCategory.UNESCO
        entityType == "TERRITORIAL_UNIT" -> CollectibleCategory.CAPITAL
        entityType == "ATTRACTION" -> CollectibleCategory.UNESCO
        else -> CollectibleCategory.OLD_TOWN
    }
}

/**
 * Multimodal transport stage cards with real [TravelModeBadge] icons and distinct mode accents
 * (e.g., Bicycle outbound vs Coach/Bus return vs Unknown).
 */
@OptIn(ExperimentalLayoutApi::class)
private fun legModeLabel(strings: io.tripventory.compose.UiStrings, leg: StoryLegDraftDto): String =
    if (leg.travelMode == "HELICOPTER") strings.text(io.tripventory.compose.UiText.LEG_HELICOPTER)
    else localizedTravelMode(strings, TravelMode.fromStoryApi(leg.travelMode))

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
    val scheme = MaterialTheme.colorScheme

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = strings.text(UiTextStory.JOURNEY_TRANSPORT),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onBackground,
            modifier = Modifier.semantics { heading() }
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            legs.forEachIndexed { idx, leg ->
                val mode = TravelMode.fromStoryApi(leg.travelMode)
                val (badgeBg, badgeFg) = mode.accent()
                val brightAccent = if (mode == TravelMode.UNKNOWN) badgeFg else badgeBg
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
                    !fromText.isNullOrBlank() -> strings.text(UiTextStory.HERO_FROM, fromText)
                    !toText.isNullOrBlank() -> strings.text(UiTextStory.LEG_TO, toText)
                    leg.originEditableGuess -> strings.text(UiTextStory.LEG_ORIGIN_UNKNOWN)
                    else -> null
                }
                val isAssumed = leg.originInferred || leg.originSource in setOf("INFERRED_BASE", "SAVED_BASE")

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = scheme.surfaceContainerHigh,
                    border = BorderStroke(
                        1.dp,
                        if (isAssumed) TripventorySemanticColors.warning.copy(alpha = 0.45f)
                        else brightAccent.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .testTag("story-leg-stage-${leg.direction.lowercase()}-${leg.travelMode.lowercase()}-$idx")
                        .then(if (onEditLeg != null) Modifier.clickable(role = Role.Button) { onEditLeg(leg) } else Modifier)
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
                                color = if (mode == TravelMode.UNKNOWN) TripventorySemanticColors.warning else Color(badgeBg.red, badgeBg.green, badgeBg.blue, 0.92f)
                            )
                            Text(
                                text = legModeLabel(strings, leg),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurface
                            )
                            leg.dates?.let { dates ->
                                val range = if (dates.endsOn == null || dates.endsOn == dates.startsOn) dates.startsOn
                                    else "${dates.startsOn} – ${dates.endsOn}"
                                Text(if (dates.approximate) "≈ $range" else range, style = MaterialTheme.typography.labelMedium)
                            }
                            if (endpoints != null) {
                                Text(
                                    text = endpoints,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isAssumed) TripventorySemanticColors.warning else scheme.onSurfaceVariant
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
    originLabel: String? = null,
    returnLabel: String? = null,
    modifier: Modifier = Modifier
) {
    val outbound = legs.firstOrNull { it.direction == "OUTBOUND" }
    val ret = legs.firstOrNull { it.direction == "RETURN" }
    val showCluster = stopNames.isNotEmpty() || hasAdditionalStops
    if (outbound == null && ret == null && !showCluster) return
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val outOrigin = outbound?.originLabel?.takeIf { it.isNotBlank() } ?: originLabel?.takeIf { it.isNotBlank() }
    val retDest = ret?.destinationLabel?.takeIf { it.isNotBlank() } ?: returnLabel?.takeIf { it.isNotBlank() }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainerLow,
        border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.3f)),
        modifier = modifier.fillMaxWidth().testTag("story-partial-order-diagram")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = strings.text(UiTextStory.PARTIAL_KNOWN_SEQUENCE),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = TripventorySemanticColors.warning,
                modifier = Modifier.semantics { heading() }
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                if (outbound != null) {
                    val m = TravelMode.fromStoryApi(outbound.travelMode)
                    // Bind outbound pill + arrow atomically so arrows never orphan at line end.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(shape = RoundedCornerShape(12.dp), color = scheme.surfaceContainerHigh) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TravelModeBadge(m, size = 24)
                                Column {
                                    Text(legModeLabel(strings, outbound), style = MaterialTheme.typography.labelMedium)
                                    if (outOrigin != null) {
                                        Text(
                                            text = strings.text(UiTextStory.HERO_FROM, outOrigin),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                        if (showCluster || ret != null) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                if (showCluster) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = TripventorySemanticColors.warningContainer.copy(alpha = 0.78f),
                        border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.4f))
                    ) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            if (stopNames.isNotEmpty()) {
                                Text(
                                    text = stopNames.joinToString(" · ") + if (hasAdditionalStops) " · +" else "",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = scheme.onSurface
                                )
                            }
                            Text(
                                text = strings.text(
                                    if (hasAdditionalStops) UiTextStory.PARTIAL_UNORDERED_EXTRA
                                    else UiTextStory.PARTIAL_UNORDERED_EXACT
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = TripventorySemanticColors.onWarningContainer
                            )
                        }
                    }
                }

                if (ret != null) {
                    val m = TravelMode.fromStoryApi(ret.travelMode)
                    // Bind arrow + return pill atomically so arrows never orphan at line start/end.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (showCluster) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Surface(shape = RoundedCornerShape(12.dp), color = scheme.surfaceContainerHigh) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TravelModeBadge(m, size = 24)
                                Column {
                                    Text(
                                        text = legModeLabel(strings, ret) + if (ret.originEditableGuess) " (?)" else "",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    if (retDest != null) {
                                        Text(
                                            text = strings.text(UiTextStory.HERO_BACK_TO, retDest),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onSurfaceVariant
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
}

/**
 * Visual grid of visited places for **Story Review** (readable single-row cards on phones).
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
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val usableWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val cols = when {
            usableWidth >= 840f -> 3
            usableWidth >= 560f -> 2
            else -> 1
        }
        val rows = visits.chunked(cols)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { visit ->
                        val cat = storyArtCategoryFor(visit.entityType, visit.mappedFromCityId, visit.displayName)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (visit.included) scheme.surfaceContainer else scheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                when {
                                    !visit.included -> scheme.outlineVariant.copy(alpha = 0.45f)
                                    visit.needsResolution -> TripventorySemanticColors.warning.copy(alpha = 0.6f)
                                    visit.isRepeatInStory -> scheme.primary.copy(alpha = 0.55f)
                                    else -> scheme.outlineVariant
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .testTag("story-visit-row-${visit.clientKey}")
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(10.dp),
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
                                            color = scheme.surfaceContainerHigh,
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                StoryPlaceArt(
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
                                                color = scheme.primary,
                                                modifier = Modifier.align(Alignment.TopStart)
                                            ) {
                                                Text(
                                                    "${visit.orderRank}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = scheme.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (cols == 1) {
                                        Text(
                                            text = visit.displayName ?: visit.rawMention,
                                            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (visit.included) scheme.onSurface else scheme.onSurfaceVariant,
                                        )
                                    }
                                    visit.flagEmoji?.takeIf { it.isNotBlank() }?.let { TripFlagRow(listOf(it), preferStableCountryCodes = true, emojiSize = 16.sp) }
                                }

                                if (cols > 1) Text(
                                    text = visit.displayName ?: visit.rawMention,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (visit.included) scheme.onSurface else scheme.onSurfaceVariant,
                                    maxLines = 3,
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
                                            scheme.primary
                                        } else scheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (visit.rawMention != visit.displayName && visit.displayName != null) {
                                    Text(
                                        text = "“${visit.rawMention}”",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                val visitWindow = formatStoryPeriod(visit.time, strings)
                                if (visitWindow.isNotBlank()) {
                                    Text(
                                        text = if (visit.time.inheritedFromJourney) strings.text(UiTextStory.TIME_WITHIN, visitWindow) else visitWindow,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (visit.mappedFromCityId != null || visit.justTheTown) {
                                    TextButton(
                                        onClick = { onToggleJustTheTown(visit.clientKey) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-just-town-${visit.clientKey}")
                                    ) {
                                        Text(
                                            text = if (visit.justTheTown) strings.text(UiTextStory.REVIEW_SHOW_ATTRACTION)
                                            else strings.text(UiTextStory.REVIEW_JUST_THE_TOWN),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                if (visit.needsResolution && visit.candidates.isNotEmpty()) {
                                    TextButton(
                                        onClick = { onOpenPicker(visit) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-pick-place-${visit.clientKey}")
                                    ) {
                                        Text(
                                            strings.text(UiTextStory.REVIEW_PICK_PLACE),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TripventorySemanticColors.warning
                                        )
                                    }
                                }

                                Spacer(Modifier.weight(1f))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    TextButton(
                                        onClick = { onEditVisit(visit) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-edit-visit-${visit.clientKey}")
                                    ) {
                                        Text(
                                            strings.text(UiTextStory.REVIEW_EDIT),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(
                                        onClick = { onToggleIncluded(visit.clientKey) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-toggle-visit-${visit.clientKey}")
                                    ) {
                                        Text(
                                            if (visit.included) strings.text(UiTextStory.REVIEW_REMOVE)
                                            else strings.text(UiTextStory.REVIEW_RESTORE),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (visit.included) scheme.onSurfaceVariant else scheme.primary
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
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val usableWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val cols = when {
            usableWidth >= 840f -> 3
            usableWidth >= 560f -> 2
            else -> 1
        }
        val rows = members.chunked(cols)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { member ->
                        val cat = storyArtCategoryFor(member.entityType, member.mappedFromCityId, member.displayName)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = scheme.surface,
                            border = BorderStroke(1.dp, TripventorySemanticColors.success.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .testTag("journey-member-${member.memberId}")
                                .then(
                                    if (member.geoEntityId != null) Modifier.clickable(role = Role.Button) { onOpenPlace(member.geoEntityId!!) }
                                    else Modifier
                                )
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(12.dp),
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
                                            color = scheme.surfaceContainerHigh,
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                StoryPlaceArt(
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
                                                color = TripventorySemanticColors.success,
                                                modifier = Modifier.align(Alignment.TopStart)
                                            ) {
                                                Text(
                                                    "${member.orderRank}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = TripventorySemanticColors.onSuccess,
                                                    modifier = Modifier.padding(horizontal = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (cols == 1) {
                                        Text(
                                            text = member.displayName,
                                            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.onSurface,
                                        )
                                    }
                                    member.flagEmoji?.takeIf { it.isNotBlank() }?.let { TripFlagRow(listOf(it), preferStableCountryCodes = true, emojiSize = 16.sp) }
                                }

                                if (cols > 1) Text(
                                    text = member.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSurface,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val period = formatStoryPeriod(member.time, strings)
                                val meta = listOfNotNull(
                                    member.countryName,
                                    if (period.isNotBlank()) {
                                        if (member.time.inheritedFromJourney) strings.text(UiTextStory.TIME_WITHIN, period) else period
                                    } else null
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) {
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (member.rawMention != null && !member.rawMention.equals(member.displayName, ignoreCase = true)) {
                                    Text(
                                        text = "“${member.rawMention}”",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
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
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (flight.needsPassengerConfirmation) TripventorySemanticColors.warning.copy(alpha = 0.45f) else scheme.outlineVariant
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
                    .background(scheme.primaryContainer, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    TripventoryIcons.Flight,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val fromLabel = flight.originIata ?: flight.originLabel ?: strings.text(UiTextStory.EDITOR_UNKNOWN)
                val toLabel = flight.destinationIata ?: flight.destinationLabel ?: strings.text(UiTextStory.EDITOR_UNKNOWN)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = fromLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = toLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                }
                val details = listOfNotNull(
                    flight.flightNumber,
                    flight.departureDate ?: flight.knownYear?.toString() ?: strings.text(UiTextStory.EDITOR_UNKNOWN),
                    flight.status.takeIf { it == "PLANNED" }?.let { strings.text(UiTextStory.FLIGHT_PLANNED) }
                ).joinToString(" · ")
                Text(
                    text = details,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant
                )
            }
            if (onToggleIncluded != null) {
                TextButton(onClick = onToggleIncluded, modifier = Modifier.heightIn(min = 48.dp).testTag("story-toggle-flight-${flight.clientKey}")) {
                    Text(
                        text = if (flight.included) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}
