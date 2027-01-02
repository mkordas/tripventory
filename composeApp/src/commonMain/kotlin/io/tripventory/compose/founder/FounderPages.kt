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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import io.tripventory.compose.LocalAccountReadCache
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.explore.CollectionArtwork
import io.tripventory.compose.story.EarthHorizonArt
import io.tripventory.shared.api.FOUNDER_GUIDE_CHANGED
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.FounderCountryDto
import io.tripventory.shared.api.FounderGuideDto
import io.tripventory.shared.api.FounderIdentity
import io.tripventory.shared.api.FounderListingDto
import io.tripventory.shared.api.FounderProfileDto
import io.tripventory.shared.api.FounderProgressDto
import io.tripventory.shared.api.FounderStopDto
import io.tripventory.shared.api.FounderTextField
import io.tripventory.shared.api.FounderTopic
import io.tripventory.shared.api.SaveFounderCollectionRequestDto
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.launch

private fun FounderProfileDto.body(field: FounderTextField) = texts.firstOrNull { it.field == field.name }?.body

/** Side by side from this width, measured against the reader's text size. */
private val PROFILE_WIDE = 840.dp

@Composable
internal fun FounderProfileScreen(founder: FounderScope) {
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("founder-profile")) {
        val wide = maxWidth >= PROFILE_WIDE * LocalDensity.current.fontScale
        // A quiet horizon behind the opening. It never competes with the map.
        Box(Modifier.fillMaxWidth().alpha(if (wide) 0.45f else 1f)) { EarthHorizonArt(if (wide) 280.dp else 200.dp, fadeEdges = true) }
        Column(Modifier.padding(top = if (wide) 56.dp else 128.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) {
            FounderLoader(founder, { founder.api.profile() }, onlineOnly = true,
                before = { Name(Modifier) }) { profile, _, _ -> PublishedProfile(founder, profile, wide) }
            FounderStudioEntry(founder)
        }
    }
}

@Composable
private fun Name(modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FounderMonogram(88.dp, Modifier.padding(bottom = 12.dp))
        FounderKicker(LocalUiStrings.current.text(UiTextFounder.ROLE))
        Text(FounderIdentity.NAME, style = MaterialTheme.typography.displayMedium, modifier = Modifier.semantics { heading() })
    }
}

/** Who he is and one thing to do, the map, a journey to start with, his story, then everything else. Empty parts take no room. */
@Composable
private fun PublishedProfile(founder: FounderScope, profile: FounderProfileDto, wide: Boolean) {
    val strings = LocalUiStrings.current
    val links = LocalUriHandler.current
    val opening: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Name(Modifier)
            profile.body(FounderTextField.HEADLINE)?.let { Text(it, style = MaterialTheme.typography.headlineSmall) }
            profile.body(FounderTextField.INTRO)?.let { FounderProse(it) }
            if (profile.countries.isNotEmpty()) Button(
                onClick = { founder.navigate(AppRoute.Founder(FounderSection.COMPARE.segment)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-compare-open"),
            ) { Text(strings.text(UiTextFounder.COMPARE_TITLE)) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(40.dp)) {
        if (wide && profile.countries.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
            opening(Modifier.weight(5f))
            FounderWorld(founder, profile.countries, Modifier.weight(7f))
        } else {
            opening(Modifier)
            if (profile.countries.isNotEmpty()) FounderWorld(founder, profile.countries, Modifier)
        }
        Figures(profile)
        val (featured, journeys) = profile.journeys.partition { it.featured }
        Listings(founder, UiTextFounder.FEATURED, FounderSection.JOURNEY, featured, tag = "featured")
        profile.body(FounderTextField.STORY)?.let { FounderProse(it) }
        Listings(founder, UiTextFounder.JOURNEYS, FounderSection.JOURNEY, journeys)
        Listings(founder, UiTextFounder.COLLECTIONS, FounderSection.COLLECTION, profile.collections)
        Listings(founder, UiTextFounder.STORIES, FounderSection.STORY, profile.stories.filter { story -> FounderTopic.entries.none { it.name == story.topic } })
        FounderTopic.entries.forEach { topic ->
            Listings(founder, UiTextFounder.topic(topic.name), FounderSection.STORY, profile.stories.filter { it.topic == topic.name }, tag = topic.name.lowercase())
        }
        profile.body(FounderTextField.CLOSING)?.let {
            Column(Modifier.widthIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { FounderRule(); Text(it, style = MaterialTheme.typography.headlineSmall) }
        }
        FounderTextLanguage(profile.locale)
        FounderLink(strings.text(UiTextFounder.INSTAGRAM)) { links.openUri(FounderIdentity.INSTAGRAM_URL) }
        FounderVisibilityChoice(founder)
    }
}

/** The countries he has made public. Tapping one names it; the full list opens only on request. */
@Composable
private fun FounderWorld(founder: FounderScope, countries: List<FounderCountryDto>, modifier: Modifier) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val gold = MaterialTheme.colorScheme.tertiary
    val picked = MaterialTheme.colorScheme.primary
    var listed by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<FounderCountryDto?>(null) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FounderAtlas(
            Modifier.fillMaxWidth().aspectRatio(ATLAS_WORLD_RATIO).clip(MaterialTheme.shapes.large).testTag("founder-map"),
            fills = remember(countries, gold, picked, selected) { countries.associate { it.mapKey to if (it == selected) picked else gold } },
            onPick = { key -> selected = countries.firstOrNull { it.mapKey == key } },
        )
        val names = countries.map { it.name }.sorted()
        Text(
            if (names.size <= SUMMARY_NAMES) strings.text(UiTextFounder.MAP_ONE, names.joinToString(", "))
            else strings.text(UiTextFounder.MAP_SUMMARY, strings.integer(names.size.toLong()), names.take(SUMMARY_NAMES).joinToString(", ")),
            Modifier.testTag("founder-map-summary"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        selected?.let { Box(Modifier.testTag("founder-map-selected")) { FounderCountries(founder, listOf(it)) } }
        OutlinedButton(onClick = { focus.clearFocus(force = true); listed = !listed }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-map-toggle")) {
            Text(strings.text(if (listed) UiTextFounder.MAP_HIDE else UiTextFounder.MAP_SHOW))
        }
        if (listed) FounderCountries(founder, countries)
    }
}

private const val SUMMARY_NAMES = 5

@Composable
private fun Figures(profile: FounderProfileDto) {
    val strings = LocalUiStrings.current
    val stats = listOfNotNull(
        profile.stats.countries?.let { UiTextFounder.STAT_COUNTRIES to it },
        profile.stats.continents?.let { UiTextFounder.STAT_CONTINENTS to it },
        profile.stats.airports?.let { UiTextFounder.STAT_AIRPORTS to it },
    )
    if (stats.isEmpty() && profile.countries.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (stats.isNotEmpty()) FounderStats(stats)
        if (profile.countingRules.isNotEmpty()) FounderNote(strings.text(UiTextFounder.STAT_NOTE, countingRules(strings, profile.countingRules)))
    }
}

/** The names of the country groups his settings count, as in everyone's own settings. */
private fun countingRules(strings: UiStrings, rules: List<String>) = rules.joinToString(", ") { strings.text("country.category.$it") }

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
private fun Listings(founder: FounderScope, title: String, section: FounderSection, items: List<FounderListingDto>, tag: String = section.segment) {
    val strings = LocalUiStrings.current
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("founder-$tag-list"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
internal fun FounderGuideScreen(founder: FounderScope, section: FounderSection, slug: String) {
    val strings = LocalUiStrings.current
    val disconnected by OfflineMode.disconnected.collectAsState()
    val account = LocalAccountReadCache.current?.first
    var reselection by remember(founder, account, strings.language.code, section, slug, disconnected) { mutableStateOf<FounderCopyReselection?>(null) }
    FounderLoader(Triple(founder, section, slug), { founder.api.guide(section, slug) },
        onlineOnly = true, onLoadRejected = { reselection = null },
    ) { guide, _, reload ->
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
                    CollectionActions(founder, guide, reload)
                    Stops(founder, guide.stops)
                }
                FounderSection.JOURNEY -> {
                    if (points.size > 1) FounderNote(strings.text(UiTextFounder.ROUTE_NOTE))
                    JourneyStops(founder, guide, reselection,
                        consumeReselection = { reselection = null },
                        onConflict = { rejected -> reselection = rejected; reload() },
                    )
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
private fun CollectionActions(founder: FounderScope, guide: FounderGuideDto, reload: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<FounderProgressDto?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<UserFacingError?>(null) }
    LaunchedEffect(guide.slug, guide.version) { progress = cancellableRunCatching { founder.api.progress(guide.slug) }.getOrNull() }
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
                    cancellableRunCatching { founder.api.saveAll(guide.slug, SaveFounderCollectionRequestDto(guide.version, guide.locale)) }
                        .onSuccess { result = strings.text(UiTextFounder.SAVE_ALL_DONE, it.added, it.alreadySaved, it.unavailable) }
                        .onFailure {
                            // The list below is replaced by the current one; nothing is saved until the traveller asks again.
                            if ((it as? ApiCallException)?.conflict == FOUNDER_GUIDE_CHANGED) { result = strings.text(UiTextFounder.SAVE_ALL_CHANGED); reload() }
                            else error = userFacingError(it, strings.text(UiTextFounder.ACTION_FAILED))
                        }
                    busy = false
                }
            },
        ) { Text(strings.text(UiTextFounder.SAVE_ALL)) }
        result?.let { ScreenStateNotice(it, tag = "founder-save-all-result") }
        error?.let { ErrorBanner(it) }
    }
}

@Composable
internal fun FounderCompareScreen(founder: FounderScope) {
    val strings = LocalUiStrings.current
    Column(Modifier.testTag("founder-compare"), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(strings.text(UiTextFounder.COMPARE_TITLE), style = MaterialTheme.typography.displaySmall, modifier = Modifier.semantics { heading() })
        FounderNote(strings.text(UiTextFounder.COMPARE_NOTE))
        FounderLoader(founder, { founder.api.compare() }, onlineOnly = true) { result, _, _ ->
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
                if (result.countingRules.isNotEmpty()) FounderNote(strings.text(UiTextFounder.COMPARE_RULES, countingRules(strings, result.countingRules)))
                result.taste?.let { taste ->
                    FounderGroup(strings.text(UiTextFounder.TASTE_TITLE, strings.integer(taste.percent.toLong())), "founder-taste") {
                        FounderNote(strings.text(UiTextFounder.TASTE_NOTE, strings.integer(taste.shared.toLong()), strings.integer(taste.total.toLong())))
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
