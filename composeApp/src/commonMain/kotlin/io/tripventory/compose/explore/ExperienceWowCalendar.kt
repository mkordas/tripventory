package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextExperience
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.ExperienceCalendarEntryDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.experience.MonthWindow
import io.tripventory.shared.experience.SeasonTimingVerdict
import io.tripventory.shared.experience.isPeakIn
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** Seasonal discovery from confirmed fresh windows, joined to existing localized/user-scoped catalogue. */
@OptIn(ExperimentalLayoutApi::class)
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
    var month by remember(accountNamespace) { mutableStateOf(Clock.System.todayIn(TimeZone.currentSystemDefault()).monthNumber) }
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
    Column(Modifier.fillMaxWidth().testTag("experience-wow-calendar")) {
        ExperienceDrawerGroup {
            ExperienceDrawerRow(
                title = strings.text(UiTextExperience.WOW_CALENDAR),
                icon = StatIcons.CalendarMonth,
                expanded = open,
                tag = "experience-wow-calendar-toggle",
                badge = items?.let { strings.integer(it.size.toLong()) },
                onToggle = {
                    if (open) focus.clearFocus(force = true)
                    open = !open
                },
            ) {
                val entries = items
                if (failed) {
                    TextButton(onClick = { retry++ }, modifier = Modifier.heightIn(min = 44.dp)) {
                        Text(strings.text(UiTextExperience.CALENDAR_RETRY))
                    }
                } else if (entries == null) {
                    Text(strings.text(UiTextExperience.CALENDAR_LOADING), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    val matching = eligible.filter { (_, entry) -> entry.summary.isPeakIn(month) || matchingVariants(entry).isNotEmpty() }
                        .sortedWith(
                            compareByDescending<Pair<SightCatalogItemDto, ExperienceCalendarEntryDto>> {
                                scores[it.first.geoEntityId]?.totalTenThousandths ?: -1
                            }.thenBy { it.second.summary.detourWorthiness?.ordinal ?: Int.MAX_VALUE }.thenBy { it.first.name },
                        )

                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ExperiencePill(
                            label = strings.text(UiTextExperience.UNVISITED_ONLY),
                            selected = onlyUnvisited,
                            onClick = { onlyUnvisited = !onlyUnvisited },
                        )
                        Text(
                            strings.text(UiTextExperience.CALENDAR_COVERAGE, matching.size, entries.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }

                    ExperienceCalendarMonthChart(monthCounts, month) { month = it }

                    if (matching.isEmpty()) {
                        Text(strings.text(UiTextExperience.CALENDAR_EMPTY), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val columns = if (maxWidth >= 680.dp) 2 else 1
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                matching.take(limit).chunked(columns).forEach { line ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        line.forEach { (sight, entry) ->
                                            val variants = if (entry.summary.isPeakIn(month)) emptyList()
                                            else matchingVariants(entry).map { strings.text(UiTextExperience.variantKey(it.kind)) }
                                            val subtitle = (listOfNotNull(sight.countryName) + variants).joinToString(" · ")
                                            val rarity = sight.rarityTier?.let { name -> RarityTier.entries.firstOrNull { it.name == name } }
                                            Surface(
                                                onClick = { focus.clearFocus(force = true); onOpenEntity(sight.geoEntityId) },
                                                modifier = Modifier.weight(1f).heightIn(min = 54.dp).testTag("experience-calendar-entry"),
                                                shape = RoundedCornerShape(12.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            ) {
                                                Row(
                                                    Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    PlaceArt(
                                                        artKey = sight.illustrationAssetKey,
                                                        category = CollectibleCategory.fromPlaceCode(sight.thumbnailCategoryCode ?: sight.categoryCode)
                                                            ?: CollectibleCategory.LANDMARK,
                                                        state = if (sight.visited) InkState.INKED else InkState.GHOST,
                                                        size = 36.dp,
                                                        rarity = rarity,
                                                        reducedMotion = true,
                                                    )
                                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                                        Text(sight.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                                                        if (subtitle.isNotBlank()) {
                                                            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                        }
                                                    }
                                                    MiniSeasonSparkline(summary = entry.summary, selectedMonth = month)
                                                    scores[sight.geoEntityId]?.let { SightScoreBadge(it) }
                                                    Icon(
                                                        ExperienceGlyphs.ChevronRight,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(15.dp),
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                        }
                                        if (line.size < columns) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        if (matching.size > limit) {
                            TextButton(onClick = { limit += 12 }, modifier = Modifier.heightIn(min = 40.dp)) {
                                Text(strings.text(UiTextExperience.CALENDAR_MORE), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}
