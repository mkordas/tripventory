package io.tripventory.compose.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.domain.RarityTier
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.ExperienceCalendarEntryDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.experience.isPeakIn
import io.tripventory.shared.experience.MonthWindow
import io.tripventory.shared.experience.SeasonTimingVerdict
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** Seasonal discovery from confirmed fresh windows, joined to existing localized/user-scoped catalogue. */
@Composable
internal fun ExperienceWowCalendar(
    api: TravelDataApi,
    accountNamespace: String,
    sights: List<SightCatalogItemDto>,
    scores: Map<String, SightScore>,
    onOpenEntity: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var open by remember(accountNamespace) { mutableStateOf(false) }
    val currentMonth = Clock.System.todayIn(TimeZone.currentSystemDefault()).monthNumber
    var month by remember(accountNamespace) { mutableStateOf(currentMonth) }
    var onlyUnvisited by remember(accountNamespace) { mutableStateOf(false) }
    var items by remember(accountNamespace) { mutableStateOf<List<ExperienceCalendarEntryDto>?>(null) }
    var failed by remember(accountNamespace) { mutableStateOf(false) }
    var retry by remember(accountNamespace) { mutableStateOf(0) }
    var limit by remember(month, onlyUnvisited, accountNamespace) { mutableStateOf(12) }

    LaunchedEffect(open, retry, api, accountNamespace) {
        if (open && items == null) {
            failed = false
            cancellableRunCatching { api.experienceCalendar() }
                .onSuccess { items = it }
                .onFailure { failed = true }
        }
    }
    Column(Modifier.fillMaxWidth().testTag("experience-wow-calendar"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ExperienceDisclosure(strings.text(UiTextExperience.WOW_CALENDAR), io.tripventory.compose.StatIcons.CalendarMonth, open, "experience-wow-calendar-toggle") {
            if (open) focus.clearFocus(force = true)
            open = !open
        }
        if (open) {
            ChoicePill(strings.text(UiTextExperience.UNVISITED_ONLY), onlyUnvisited, "experience-unvisited") {
                onlyUnvisited = !onlyUnvisited
            }
            val entries = items
            if (failed) {
                TextButton(onClick = { focus.clearFocus(force = true); retry++ }) { Text(strings.text(UiTextExperience.CALENDAR_RETRY)) }
            } else if (entries == null) {
                Text(strings.text(UiTextExperience.CALENDAR_LOADING))
            } else {
                fun matchingVariants(entry: ExperienceCalendarEntryDto, targetMonth: Int = month) = entry.variantSeasons.filter {
                    MonthWindow.assessVisitMonths(it.bestMonthsMask, it.avoidMonthsMask, setOf(targetMonth)) == SeasonTimingVerdict.PEAK_WINDOW
                }
                val eligible = remember(entries, sights, onlyUnvisited) {
                    val byId = sights.associateBy { it.geoEntityId }
                    entries.mapNotNull { entry -> byId[entry.attractionId]?.let { it to entry } }
                        .filter { (sight, _) -> !onlyUnvisited || !sight.visited }
                }
                val monthCounts = remember(eligible) {
                    (1..12).map { target -> eligible.count { (_, entry) -> entry.summary.isPeakIn(target) || matchingVariants(entry, target).isNotEmpty() } }
                }
                ExperienceCalendarMonthChart(monthCounts, month, currentMonth) { month = it }
                val matching = eligible.filter { (_, entry) -> entry.summary.isPeakIn(month) || matchingVariants(entry).isNotEmpty() }
                    .sortedWith(compareByDescending<Pair<SightCatalogItemDto, ExperienceCalendarEntryDto>> {
                        scores[it.first.geoEntityId]?.totalTenThousandths ?: -1
                    }.thenBy { it.second.summary.detourWorthiness?.ordinal ?: Int.MAX_VALUE }.thenBy { it.first.name })
                Text(strings.shortMonthName(month) + "   " + strings.text(UiTextExperience.CALENDAR_COVERAGE, matching.size, entries.size), style = MaterialTheme.typography.bodySmall)
                if (matching.isEmpty()) Text(strings.text(UiTextExperience.CALENDAR_EMPTY), style = MaterialTheme.typography.bodyMedium)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val columns = when {
                        effectiveWidth >= 800f -> 3
                        effectiveWidth >= 540f -> 2
                        else -> 1
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        matching.take(limit).chunked(columns).forEach { group ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                group.forEach { (sight, entry) ->
                                    Surface(
                                        onClick = { focus.clearFocus(force = true); onOpenEntity(sight.geoEntityId) },
                                        modifier = Modifier.weight(1f).heightIn(min = 74.dp).testTag("experience-calendar-entry"),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    ) {
                                        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            PlaceArt(
                                                artKey = sight.illustrationAssetKey,
                                                category = CollectibleCategory.fromPlaceCode(sight.thumbnailCategoryCode ?: sight.categoryCode)
                                                    ?: CollectibleCategory.LANDMARK,
                                                state = if (sight.visited) InkState.INKED else InkState.GHOST,
                                                size = 36.dp,
                                                rarity = sight.rarityTier?.let { name -> RarityTier.entries.firstOrNull { it.name == name } },
                                                reducedMotion = true,
                                            )
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Text(sight.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                                                val variants = if (entry.summary.isPeakIn(month)) emptyList() else matchingVariants(entry).map { variant ->
                                                    strings.text(variant.label?.let(UiTextExperience::variantLabelKey)
                                                        ?: UiTextExperience.variantKey(variant.kind))
                                                }
                                                val subtitle = (listOfNotNull(sight.countryName) + variants).joinToString(" · ")
                                                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                MiniSeasonStrip(entry = entry, selectedMonth = month)
                                            }
                                            scores[sight.geoEntityId]?.let { ScorePreview(it) }
                                            Icon(ExperienceGlyphs.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                if (matching.size > limit) TextButton(onClick = { focus.clearFocus(force = true); limit += 12 }) { Text(strings.text(UiTextExperience.CALENDAR_MORE)) }
            }
        }
    }
}

@Composable
private fun MiniSeasonStrip(
    entry: ExperienceCalendarEntryDto,
    selectedMonth: Int,
    modifier: Modifier = Modifier,
) {
    val bestMask = if (entry.summary.bestMonthsMask != 0) entry.summary.bestMonthsMask
    else entry.variantSeasons.fold(0) { acc, v -> acc or v.bestMonthsMask }
    val avoidMask = entry.summary.avoidMonthsMask
    if (bestMask == 0 && avoidMask == 0) return
    val success = TripventorySemanticColors.success
    val selectedPeak = lerp(success, Color.White, 0.35f)
    val warning = TripventorySemanticColors.warning.copy(alpha = 0.65f)
    val unrated = MaterialTheme.colorScheme.surfaceContainerHighest

    Canvas(modifier.fillMaxWidth().padding(top = 2.dp).height(5.dp)) {
        val gap = 2.dp.toPx()
        val barW = ((size.width - gap * 11f) / 12f).coerceAtLeast(1f)
        val corner = CornerRadius(size.height / 2f, size.height / 2f)
        for (m in 1..12) {
            val bit = 1 shl (m - 1)
            val color = when {
                (bestMask and bit) != 0 && m == selectedMonth -> selectedPeak
                (bestMask and bit) != 0 -> success.copy(alpha = 0.85f)
                (avoidMask and bit) != 0 -> warning
                else -> unrated
            }
            drawRoundRect(
                color = color,
                topLeft = Offset((m - 1) * (barW + gap), 0f),
                size = Size(barW, size.height),
                cornerRadius = corner,
            )
        }
    }
}
