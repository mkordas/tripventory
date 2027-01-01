package io.tripventory.compose.founder

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.CountryFlag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateField
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.explore.CollectionArtwork
import io.tripventory.compose.story.EarthHorizonArt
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
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.launch

private fun FounderProfileDto.body(field: FounderTextField) = texts.firstOrNull { it.field == field.name }?.body

@Composable
internal fun FounderProfileScreen(founder: FounderScope, route: AppRoute.Founder) {
    val strings = LocalUiStrings.current
    Column(Modifier.testTag("founder-profile"), verticalArrangement = Arrangement.spacedBy(28.dp)) {
        Box(Modifier.fillMaxWidth()) {
            EarthHorizonArt(200.dp, fadeEdges = true)
            Column(Modifier.padding(top = 128.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FounderMonogram(88.dp, Modifier.padding(bottom = 12.dp))
                FounderKicker(strings.text(UiTextFounder.ROLE))
                Text(FounderIdentity.NAME, style = MaterialTheme.typography.displayMedium, modifier = Modifier.semantics { heading() })
            }
        }
        FounderStudioEntry(founder)
        FounderLoader(founder, { founder.api.profile() }, founder.pages[route] as? FounderProfileDto, { founder.remember(route, it) }) { profile, _, _ ->
            Column(verticalArrangement = Arrangement.spacedBy(36.dp)) { PublishedProfile(founder, profile) }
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        profile.body(FounderTextField.HEADLINE)?.let { Text(it, style = MaterialTheme.typography.headlineSmall) }
        profile.body(FounderTextField.INTRO)?.let { FounderProse(it) }
    }
    val stats = listOfNotNull(
        profile.stats.countries?.let { UiTextFounder.STAT_COUNTRIES to it },
        profile.stats.continents?.let { UiTextFounder.STAT_CONTINENTS to it },
        profile.stats.airports?.let { UiTextFounder.STAT_AIRPORTS to it },
    )
    if (stats.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { FounderStats(stats); FounderNote(strings.text(UiTextFounder.STAT_NOTE)) }
    if (profile.countries.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val gold = MaterialTheme.colorScheme.tertiary
        FounderAtlas(
            Modifier.fillMaxWidth().aspectRatio(ATLAS_WORLD_RATIO).clip(MaterialTheme.shapes.large).testTag("founder-map"),
            fills = remember(profile.countries, gold) { profile.countries.associate { it.mapKey to gold } },
        )
        OutlinedButton(onClick = { focus.clearFocus(force = true); map = !map }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-map-toggle")) {
            Text(strings.text(if (map) UiTextFounder.MAP_HIDE else UiTextFounder.MAP_SHOW))
        }
        if (map) FounderCountries(founder, profile.countries)
    }
    profile.body(FounderTextField.STORY)?.let { FounderProse(it) }
    Listings(founder, UiTextFounder.JOURNEYS, FounderSection.JOURNEY, profile.journeys)
    Listings(founder, UiTextFounder.COLLECTIONS, FounderSection.COLLECTION, profile.collections)
    Listings(founder, UiTextFounder.STORIES, FounderSection.STORY, profile.stories)
    profile.body(FounderTextField.CLOSING)?.let {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { FounderRule(); Text(it, style = MaterialTheme.typography.headlineSmall) }
    }
    FounderTextLanguage(profile.locale)
    OutlinedButton(onClick = { founder.navigate(AppRoute.Founder(FounderSection.COMPARE.segment)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-compare-open")) {
        Text(strings.text(UiTextFounder.COMPARE_TITLE))
    }
    FounderLink(strings.text(UiTextFounder.INSTAGRAM)) { links.openUri(FounderIdentity.INSTAGRAM_URL) }
}

@Composable
private fun FounderStats(stats: List<Pair<String, Int>>) {
    val strings = LocalUiStrings.current
    val line = MaterialTheme.colorScheme.outlineVariant
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("founder-stats")) {
        val figure: @Composable (Pair<String, Int>, Modifier) -> Unit = { (label, value), modifier ->
            // One announcement: "Countries 133".
            Column(modifier.semantics(mergeDescendants = true) {}) {
                Text(strings.integer(value.toLong()), style = MaterialTheme.typography.displayMedium, maxLines = 1)
                FounderNote(strings.text(label))
            }
        }
        if (maxWidth / stats.size < 96.dp * LocalDensity.current.fontScale) Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            stats.forEach { figure(it, Modifier) }
        } else Row(Modifier.fillMaxWidth()) {
            stats.forEachIndexed { index, stat ->
                figure(stat, if (index == 0) Modifier.weight(1f) else Modifier.weight(1f).drawBehind {
                    drawLine(line, Offset(0f, 8.dp.toPx()), Offset(0f, size.height - 4.dp.toPx()), 1.dp.toPx())
                }.padding(start = 16.dp))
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
    Column(Modifier.fillMaxWidth().testTag("founder-${section.segment}-list"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(strings.text(title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (items.size > 1 && maxWidth >= 600.dp * LocalDensity.current.fontScale) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEach { ListingCard(founder, section, it, Modifier.weight(1f)) }
                        if (row.size < columns) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** The cover is drawn from the page's own places: a route for a journey, points for a collection. */
@Composable
private fun ListingCard(founder: FounderScope, section: FounderSection, item: FounderListingDto, modifier: Modifier) {
    val strings = LocalUiStrings.current
    Column(
        modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(role = Role.Button) { founder.navigate(AppRoute.Founder(section.segment, item.slug)) }.testTag("founder-open-${item.slug}"),
    ) {
        if (item.cover.isNotEmpty()) FounderAtlas(Modifier.fillMaxWidth().height(148.dp), points = item.cover, connected = section == FounderSection.JOURNEY)
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                FounderChevron()
            }
            item.intro?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            val meta = listOfNotNull(
                item.placeCount.takeIf { it > 0 }?.let { strings.text(UiTextFounder.PLACES, strings.integer(it.toLong())) },
                item.updatedOn?.let { strings.text(UiTextFounder.UPDATED, strings.date(it)) },
            )
            if (meta.isNotEmpty()) FounderNote(meta.joinToString(" · "))
        }
    }
}

private fun listTitle(section: FounderSection) = when (section) {
    FounderSection.JOURNEY -> UiTextFounder.JOURNEYS
    FounderSection.COLLECTION -> UiTextFounder.COLLECTIONS
    else -> UiTextFounder.STORIES
}

@Composable
internal fun FounderGuideScreen(founder: FounderScope, route: AppRoute.Founder, section: FounderSection, slug: String) {
    val strings = LocalUiStrings.current
    FounderLoader(founder, { founder.api.guide(section, slug) }, founder.pages[route] as? FounderGuideDto, { founder.remember(route, it) }) { guide, _, _ ->
        Column(Modifier.testTag("founder-guide"), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FounderKicker(strings.text(listTitle(section)))
                Text(guide.title, style = MaterialTheme.typography.displaySmall, modifier = Modifier.semantics { heading() })
                Row(Modifier.padding(top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FounderMonogram(32.dp)
                    FounderNote(listOfNotNull(FounderIdentity.NAME, guide.updatedOn?.let { strings.text(UiTextFounder.UPDATED, strings.date(it)) }).joinToString(" · "))
                }
                FounderRule()
            }
            val (opening, rest) = guide.texts.filter { it.field != FounderTextField.TITLE.name }.partition { it.field == FounderTextField.INTRO.name }
            opening.forEach { Text(it.body, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Normal) }
            val points = guide.stops.mapNotNull { it.point }
            if (points.isNotEmpty()) FounderAtlas(Modifier.fillMaxWidth().height(240.dp).clip(MaterialTheme.shapes.large).testTag("founder-route"),
                points = points, connected = section == FounderSection.JOURNEY, labels = if (guide.stops.size == points.size && points.size <= 10) guide.stops.map { it.name } else emptyList())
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
            if (section == FounderSection.STORY) rest.forEach { FounderProse(it.body) } else FounderTexts(rest)
            FounderTextLanguage(guide.locale)
        }
    }
}

/** A journey runs along one line, day by day. A collection is a numbered list. */
@Composable
internal fun Stops(founder: FounderScope, stops: List<FounderStopDto>) {
    val strings = LocalUiStrings.current
    val line = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
    Column(Modifier.fillMaxWidth().testTag("founder-stops")) {
        stops.forEachIndexed { index, stop ->
            if (stop.day != null && stops.getOrNull(index - 1)?.day != stop.day) {
                Text(strings.text(UiTextFounder.DAY, stop.day.toString()),
                    Modifier.fillMaxWidth().drawBehind { if (index > 0) drawLine(line, Offset(24.dp.toPx(), 0f), Offset(24.dp.toPx(), size.height), 1.5.dp.toPx()) }
                        .padding(start = 64.dp, top = if (index == 0) 0.dp else 20.dp, bottom = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
            }
            val rail = if (stop.day == null) Modifier else Modifier.drawBehind {
                val x = 24.dp.toPx()
                val middle = size.height / 2
                drawLine(line, Offset(x, if (index > 0) 0f else middle), Offset(x, if (index < stops.lastIndex) size.height else middle), 1.5.dp.toPx())
            }
            Row(
                Modifier.fillMaxWidth().then(rail).clip(MaterialTheme.shapes.medium)
                    .clickable(role = Role.Button) { founder.navigate(AppRoute.EntityCard(stop.geoEntityId)) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (stop.day == null) Text(strings.integer(index + 1L), Modifier.widthIn(min = 28.dp), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.tertiary)
                Box(Modifier.background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp))) {
                    CollectionArtwork(stop.artKey, stop.categoryCode, kind = null, visited = true, entityType = stop.entityType)
                }
                Text(stop.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                FounderChevron()
            }
            if (stop.day == null && index < stops.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
        progress?.let {
            Text(strings.text(UiTextFounder.PROGRESS, strings.integer(it.visited.toLong()), strings.integer(it.total.toLong())), style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = { if (it.total == 0) 0f else it.visited.toFloat() / it.total }, color = MaterialTheme.colorScheme.tertiary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).height(6.dp).clearAndSetSemantics {},
            )
        }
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
        Text(strings.text(UiTextFounder.COMPARE_TITLE), style = MaterialTheme.typography.displaySmall, modifier = Modifier.semantics { heading() })
        FounderNote(strings.text(UiTextFounder.COMPARE_NOTE))
        FounderLoader(founder, { founder.api.compare() }) { result, _, _ ->
            val scheme = MaterialTheme.colorScheme
            val groups = listOf(
                CompareGroup(UiTextFounder.COMPARE_SHARED, "founder-compare-shared", TripventorySemanticColors.success, result.shared),
                CompareGroup(UiTextFounder.COMPARE_ONLY_YOURS, "founder-compare-yours", scheme.primary, result.onlyYours),
                CompareGroup(UiTextFounder.COMPARE_ONLY_FOUNDER, "founder-compare-founder", scheme.tertiary, result.onlyFounders),
            )
            Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
                FounderAtlas(
                    Modifier.fillMaxWidth().aspectRatio(ATLAS_WORLD_RATIO).clip(MaterialTheme.shapes.large),
                    fills = remember(result) { groups.flatMap { group -> group.countries.map { it.mapKey to group.color } }.toMap() },
                )
                groups.forEach { group ->
                    Column(Modifier.fillMaxWidth().testTag(group.tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(14.dp).background(group.color, CircleShape))
                            Text(strings.text(group.title, strings.integer(group.countries.size.toLong())), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                        }
                        FounderCountries(founder, group.countries)
                    }
                }
                if (result.sharedPicks.isNotEmpty()) {
                    FounderGroup(strings.text(UiTextFounder.COMPARE_PICKS, strings.integer(result.sharedPicks.size.toLong())), "founder-compare-picks") { Stops(founder, result.sharedPicks) }
                }
            }
        }
    }
}

private class CompareGroup(val title: String, val tag: String, val color: Color, val countries: List<FounderCountryDto>)
