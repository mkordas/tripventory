package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextExperience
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
    Column(Modifier.fillMaxWidth().testTag("experience-wow-calendar"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(
            onClick = { if (open) focus.clearFocus(force = true); open = !open },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text(strings.text(UiTextExperience.WOW_CALENDAR), style = MaterialTheme.typography.titleMedium) }
        if (open) {
            ExperienceMonthPicker(month) { month = it }
            FilterChip(
                selected = onlyUnvisited, onClick = { onlyUnvisited = !onlyUnvisited },
                label = { Text(strings.text(UiTextExperience.UNVISITED_ONLY)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            val entries = items
            if (failed) {
                TextButton(onClick = { retry++ }) { Text(strings.text(UiTextExperience.CALENDAR_RETRY)) }
            } else if (entries == null) {
                Text(strings.text(UiTextExperience.CALENDAR_LOADING))
            } else {
                val byId = sights.associateBy { it.geoEntityId }
                fun matchingVariants(entry: ExperienceCalendarEntryDto) = entry.variantSeasons.filter {
                    MonthWindow.assessVisitMonths(it.bestMonthsMask, it.avoidMonthsMask, setOf(month)) == SeasonTimingVerdict.PEAK_WINDOW
                }
                val matching = entries.filter { it.summary.isPeakIn(month) || matchingVariants(it).isNotEmpty() }
                    .mapNotNull { entry -> byId[entry.attractionId]?.let { it to entry } }
                    .filter { (sight, _) -> !onlyUnvisited || !sight.visited }
                    .sortedWith(compareByDescending<Pair<SightCatalogItemDto, ExperienceCalendarEntryDto>> {
                        scores[it.first.geoEntityId]?.totalTenThousandths ?: -1
                    }.thenBy { it.second.summary.detourWorthiness?.ordinal ?: Int.MAX_VALUE }.thenBy { it.first.name })
                Text(strings.text(UiTextExperience.CALENDAR_COVERAGE, matching.size, entries.size), style = MaterialTheme.typography.bodySmall)
                matching.take(limit).forEach { (sight, entry) ->
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onOpenEntity(sight.geoEntityId) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("experience-calendar-entry"),
                    ) {
                        val variants = if (entry.summary.isPeakIn(month)) emptyList() else matchingVariants(entry).map { strings.text(UiTextExperience.variantKey(it.kind)) }
                        Text((listOfNotNull(sight.name, sight.countryName) + variants).joinToString(" · "))
                    }
                }
                if (matching.size > limit) TextButton(onClick = { limit += 12 }) { Text(strings.text(UiTextExperience.CALENDAR_MORE)) }
            }
        }
    }
}
