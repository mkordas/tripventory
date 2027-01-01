package io.tripventory.compose.founder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateField
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.CopyFounderJourneyRequestDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.FounderCountryDto
import io.tripventory.shared.api.FounderGuideDto
import io.tripventory.shared.api.FounderIdentity
import io.tripventory.shared.api.FounderListingDto
import io.tripventory.shared.api.FounderProfileDto
import io.tripventory.shared.api.FounderProgressDto
import io.tripventory.shared.api.FounderStopDto
import io.tripventory.shared.api.FounderTextField
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private fun FounderProfileDto.body(field: FounderTextField) = texts.firstOrNull { it.field == field.name }?.body

@Composable
internal fun FounderProfileScreen(founder: FounderScope, route: AppRoute.Founder) {
    val strings = LocalUiStrings.current
    Column(Modifier.testTag("founder-profile"), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(FounderIdentity.NAME, style = MaterialTheme.typography.displaySmall, modifier = Modifier.semantics { heading() })
            Text(strings.text(UiTextFounder.ROLE), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
        }
        FounderStudioEntry(founder)
        FounderLoader(founder, { founder.api.profile() }, founder.pages[route] as? FounderProfileDto, { founder.remember(route, it) }) { profile, _, _ ->
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) { PublishedProfile(founder, profile) }
        }
    }
}

internal fun FounderScope.remember(route: AppRoute.Founder, page: Any?) { if (page == null) pages -= route else pages[route] = page }

@Composable
private fun PublishedProfile(founder: FounderScope, profile: FounderProfileDto) {
    val strings = LocalUiStrings.current
    val links = LocalUriHandler.current
    val focus = LocalFocusManager.current
    var map by remember { mutableStateOf(false) }
    profile.body(FounderTextField.HEADLINE)?.let { Text(it, style = MaterialTheme.typography.headlineSmall) }
    profile.body(FounderTextField.INTRO)?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    val stats = listOfNotNull(
        profile.stats.countries?.let { UiTextFounder.STAT_COUNTRIES to it },
        profile.stats.continents?.let { UiTextFounder.STAT_CONTINENTS to it },
        profile.stats.airports?.let { UiTextFounder.STAT_AIRPORTS to it },
    )
    if (stats.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { FounderStats(stats); FounderNote(strings.text(UiTextFounder.STAT_NOTE)) }
    if (profile.countries.isNotEmpty()) {
        Button(onClick = { focus.clearFocus(force = true); map = !map }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-map-toggle")) {
            Text(strings.text(if (map) UiTextFounder.MAP_HIDE else UiTextFounder.MAP_SHOW))
        }
        if (map) FounderCountries(founder, profile.countries)
    }
    profile.body(FounderTextField.STORY)?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    Listings(founder, UiTextFounder.JOURNEYS, FounderSection.JOURNEY, profile.journeys)
    Listings(founder, UiTextFounder.COLLECTIONS, FounderSection.COLLECTION, profile.collections)
    Listings(founder, UiTextFounder.STORIES, FounderSection.STORY, profile.stories)
    profile.body(FounderTextField.CLOSING)?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
    FounderTextLanguage(profile.locale)
    OutlinedButton(onClick = { founder.navigate(AppRoute.Founder(FounderSection.COMPARE.segment)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-compare-open")) {
        Text(strings.text(UiTextFounder.COMPARE_TITLE))
    }
    FounderLink(strings.text(UiTextFounder.INSTAGRAM)) { links.openUri(FounderIdentity.INSTAGRAM_URL) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FounderStats(stats: List<Pair<String, Int>>) {
    val strings = LocalUiStrings.current
    FlowRow(Modifier.testTag("founder-stats"), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        stats.forEach { (label, value) ->
            // One announcement: "Countries 133".
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(strings.integer(value.toLong()), style = MaterialTheme.typography.headlineMedium)
                FounderNote(strings.text(label))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FounderCountries(founder: FounderScope, countries: List<FounderCountryDto>) {
    FlowRow(Modifier.fillMaxWidth().testTag("founder-countries"), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        countries.forEach { country ->
            Row(
                Modifier.clickable(role = Role.Button) { founder.navigate(AppRoute.CountryProfile(country.mapKey)) }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CountryFlag(CountryItemDto(geoEntityId = country.mapKey, name = country.name, mapKey = country.mapKey, flagEmoji = country.flagEmoji), Modifier.size(28.dp, 20.dp), emojiSize = 16.sp)
                Text(country.name, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Listings(founder: FounderScope, title: String, section: FounderSection, items: List<FounderListingDto>) {
    val strings = LocalUiStrings.current
    if (items.isEmpty()) return
    FounderGroup(strings.text(title), "founder-${section.segment}-list") {
        items.forEach { item ->
            Column(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { founder.navigate(AppRoute.Founder(section.segment, item.slug)) }
                    .heightIn(min = 48.dp).padding(vertical = 8.dp).testTag("founder-open-${item.slug}"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                item.intro?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                val meta = listOfNotNull(
                    item.placeCount.takeIf { it > 0 }?.let { strings.text(UiTextFounder.PLACES, strings.integer(it.toLong())) },
                    item.updatedOn?.let { strings.text(UiTextFounder.UPDATED, strings.date(it)) },
                )
                if (meta.isNotEmpty()) FounderNote(meta.joinToString(" · "))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
internal fun FounderGuideScreen(founder: FounderScope, route: AppRoute.Founder, section: FounderSection, slug: String) {
    val strings = LocalUiStrings.current
    FounderLoader(founder, { founder.api.guide(section, slug) }, founder.pages[route] as? FounderGuideDto, { founder.remember(route, it) }) { guide, _, _ ->
        Column(Modifier.testTag("founder-guide"), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(guide.title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
                FounderNote(listOfNotNull(FounderIdentity.NAME, guide.updatedOn?.let { strings.text(UiTextFounder.UPDATED, strings.date(it)) }).joinToString(" · "))
            }
            val (opening, rest) = guide.texts.filter { it.field != FounderTextField.TITLE.name }.partition { it.field == FounderTextField.INTRO.name }
            opening.forEach { Text(it.body, style = MaterialTheme.typography.bodyLarge) }
            when (section) {
                FounderSection.COLLECTION -> {
                    FounderNote(strings.text(UiTextFounder.SELECTED_BY, FounderIdentity.NAME))
                    CollectionActions(founder, slug)
                    Stops(founder, guide.stops)
                }
                FounderSection.JOURNEY -> {
                    Stops(founder, guide.stops)
                    if (guide.stops.isNotEmpty()) JourneyCopy(founder, slug, guide.stops)
                }
                else -> Unit
            }
            if (section == FounderSection.STORY) rest.forEach { Text(it.body, style = MaterialTheme.typography.bodyLarge) } else FounderTexts(rest)
            FounderTextLanguage(guide.locale)
        }
    }
}

@Composable
private fun Stops(founder: FounderScope, stops: List<FounderStopDto>) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().testTag("founder-stops")) {
        stops.forEachIndexed { index, stop ->
            if (stop.day != null && stops.getOrNull(index - 1)?.day != stop.day) {
                Text(strings.text(UiTextFounder.DAY, stop.day.toString()), Modifier.padding(top = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            }
            FounderLink(if (stop.day == null) "${index + 1}. ${stop.name}" else stop.name) { founder.navigate(AppRoute.EntityCard(stop.geoEntityId)) }
        }
    }
}

@Composable
private fun CollectionActions(founder: FounderScope, slug: String) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<FounderProgressDto?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<UserFacingError?>(null) }
    LaunchedEffect(slug) { progress = cancellableRunCatching { founder.api.progress(slug) }.getOrNull() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        progress?.let { Text(strings.text(UiTextFounder.PROGRESS, strings.integer(it.visited.toLong()), strings.integer(it.total.toLong())), style = MaterialTheme.typography.titleMedium) }
        Button(
            enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-save-all"),
            onClick = {
                focus.clearFocus(force = true); busy = true; error = null
                scope.launch {
                    cancellableRunCatching { founder.api.saveAll(slug) }
                        .onSuccess { result = strings.text(UiTextFounder.SAVE_ALL_DONE, it.added, it.alreadySaved, it.unavailable) }
                        .onFailure { error = userFacingError(it, strings.text(UiTextFounder.ACTION_FAILED)) }
                    busy = false
                }
            },
        ) { Text(strings.text(UiTextFounder.SAVE_ALL)) }
        result?.let { ScreenStateNotice(it, tag = "founder-save-all-result") }
        error?.let { ErrorBanner(it) }
    }
}

/** Picks stops, moves them to the traveller's own first day and makes an independent plan. A repeated tap reuses the same request. */
@OptIn(ExperimentalUuidApi::class)
@Composable
private fun JourneyCopy(founder: FounderScope, slug: String, stops: List<FounderStopDto>) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(stops.map { it.position }.toSet()) }
    var startsOn by remember { mutableStateOf("") }
    val request = remember(chosen, startsOn) { CopyFounderJourneyRequestDto(Uuid.random().toString(), startsOn, chosen.sorted()) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UserFacingError?>(null) }
    if (done) {
        Column(Modifier.testTag("founder-copy-done"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ScreenStateNotice(strings.text(UiTextFounder.COPY_DONE))
            Button(onClick = { founder.navigate(AppRoute.RoadTrips) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text(UiTextFounder.COPY_OPEN)) }
        }
        return
    }
    if (!open) {
        Button(onClick = { focus.clearFocus(force = true); open = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-copy")) { Text(strings.text(UiTextFounder.COPY_TITLE)) }
        return
    }
    FounderGroup(strings.text(UiTextFounder.COPY_TITLE), "founder-copy-form") {
        FounderNote(strings.text(UiTextFounder.COPY_INTRO))
        stops.forEach { stop ->
            val checked = stop.position in chosen
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(role = Role.Checkbox) { chosen = if (checked) chosen - stop.position else chosen + stop.position }
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                Text(listOfNotNull(stop.day?.let { strings.text(UiTextFounder.DAY, it.toString()) }, stop.name).joinToString(" · "))
            }
        }
        StepDateField(startsOn, { startsOn = it }, strings.text(UiTextFounder.COPY_START), "founder-copy-start", allowFuture = true, optional = false)
        Button(
            enabled = !busy && chosen.isNotEmpty() && startsOn.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp).testTag("founder-copy-confirm"),
            onClick = {
                focus.clearFocus(force = true); busy = true; error = null
                scope.launch {
                    cancellableRunCatching { founder.api.copyJourney(slug, request) }
                        .onSuccess { done = true }
                        .onFailure { error = userFacingError(it, strings.text(UiTextFounder.ACTION_FAILED)) }
                    busy = false
                }
            },
        ) { Text(strings.text(UiTextFounder.COPY_CONFIRM, strings.integer(chosen.size.toLong()))) }
        error?.let { ErrorBanner(it) }
    }
}

@Composable
internal fun FounderCompareScreen(founder: FounderScope, route: AppRoute.Founder) {
    val strings = LocalUiStrings.current
    Column(Modifier.testTag("founder-compare"), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(strings.text(UiTextFounder.COMPARE_TITLE), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
        FounderNote(strings.text(UiTextFounder.COMPARE_NOTE))
        FounderLoader(founder, { founder.api.compare() }) { result, _, _ ->
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                listOf(
                    Triple(UiTextFounder.COMPARE_SHARED, "founder-compare-shared", result.shared),
                    Triple(UiTextFounder.COMPARE_ONLY_YOURS, "founder-compare-yours", result.onlyYours),
                    Triple(UiTextFounder.COMPARE_ONLY_FOUNDER, "founder-compare-founder", result.onlyFounders),
                ).forEach { (title, tag, countries) ->
                    FounderGroup(strings.text(title, strings.integer(countries.size.toLong())), tag) { FounderCountries(founder, countries) }
                }
                if (result.sharedPicks.isNotEmpty()) {
                    FounderGroup(strings.text(UiTextFounder.COMPARE_PICKS, strings.integer(result.sharedPicks.size.toLong())), "founder-compare-picks") { Stops(founder, result.sharedPicks) }
                }
            }
        }
    }
}
