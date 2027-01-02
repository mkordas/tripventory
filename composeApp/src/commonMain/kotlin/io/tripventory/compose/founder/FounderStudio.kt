package io.tripventory.compose.founder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.StepDateField
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.CreateFounderSubjectRequestDto
import io.tripventory.shared.api.FounderQueuePlaceDto
import io.tripventory.shared.api.FounderRevisionDto
import io.tripventory.shared.api.FounderStudioDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTextField
import io.tripventory.shared.api.FounderTopic
import io.tripventory.shared.api.SaveFounderDraftRequestDto
import io.tripventory.shared.api.SetFounderMetricRequestDto
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal val FOUNDER_METRICS = listOf("COUNTRIES", "CONTINENTS", "AIRPORTS", "COUNTRY_MAP")

/** Interview questions that can become a story. The slug is also the page address. */
internal val FOUNDER_PROMPTS = listOf(
    "favorite-country", "underrated-destination", "overhyped-stop", "breathtaking-view", "unforgettable-flight", "hardest-place", "favorite-airport",
    "memorable-coffee", "biggest-mistake", "could-live", "return-tomorrow", "wildlife-dream", "favorite-road-trip", "journey-that-changed-me",
)
private val WIDE = 840.dp
private const val QUEUE_PAGE = 8

/** One write at a time, with the server's own message when it refuses. */
internal class FounderAction(private val scope: CoroutineScope, private val fallback: String) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<UserFacingError?>(null)

    fun <T> run(call: suspend () -> T, onDone: (T) -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            cancellableRunCatching { call() }.onSuccess(onDone).onFailure { error = userFacingError(it, fallback) }
            busy = false
        }
    }
}

@Composable
internal fun rememberFounderAction(key: Any? = Unit): FounderAction {
    val scope = rememberCoroutineScope()
    val fallback = LocalUiStrings.current.text(UiTextFounder.ACTION_FAILED)
    return remember(key, fallback) { FounderAction(scope, fallback) }
}

/** The link to the Studio. The server decides who gets it, and everyone else sees nothing. */
@Composable
internal fun FounderStudioEntry(founder: FounderScope) {
    val disconnected by OfflineMode.disconnected.collectAsState()
    var allowed by remember(founder, disconnected) { mutableStateOf(false) }
    LaunchedEffect(founder, disconnected) { if (!disconnected) allowed = cancellableRunCatching { founder.api.access() }.getOrDefault(false) }
    if (!allowed) return
    OutlinedButton(onClick = { founder.navigate(AppRoute.Founder(FounderSection.STUDIO.segment)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-studio-open")) {
        Text(LocalUiStrings.current.text(UiTextFounder.STUDIO_TITLE))
    }
}

@Composable
internal fun FounderStudioScreen(founder: FounderScope, placeId: String?, places: TravelDataApi) {
    val strings = LocalUiStrings.current
    FounderLoader("access" to founder, { founder.api.access() }, onlineOnly = true) { allowed, _, _ ->
        when {
            !allowed -> FounderNote(strings.text(UiTextFounder.STUDIO_DENIED), Modifier.testTag("founder-studio-denied"))
            placeId != null -> FounderStudioPlaceScreen(founder, placeId, places)
            else -> FounderLoader(founder, { founder.api.overview() }) { studio, replace, reload -> StudioOverview(founder, studio, places, replace, reload) }
        }
    }
}

@Composable
private fun StudioOverview(founder: FounderScope, studio: FounderStudioDto, places: TravelDataApi, replace: (FounderStudioDto) -> Unit, reload: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var openId by remember { mutableStateOf<String?>(null) }
    val open = studio.subjects.firstOrNull { it.id == openId }
    fun update(subject: FounderSubjectDto) = replace(studio.copy(subjects = studio.subjects.filter { it.id != subject.id } + subject))
    LaunchedEffect(studio.canPublish) { founder.canPublish = studio.canPublish }
    LaunchedEffect(studio.visitedWithoutTake) { founder.studioQueue = studio.visitedWithoutTake.map { it.geoEntityId } }
    val list: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
            PlaceQueue(founder, UiTextFounder.QUEUE_TAKE, "founder-queue-take", studio.visitedWithoutTake)
            PlaceQueue(founder, UiTextFounder.QUEUE_RATING, "founder-queue-rating", studio.visitedWithoutRating)
            if (studio.expiringFacts.isNotEmpty()) {
                PlaceQueue(founder, UiTextFounder.QUEUE_FACTS, "founder-queue-facts",
                    studio.expiringFacts.map { FounderQueuePlaceDto(it.geoEntityId, it.placeName) }.distinctBy { it.geoEntityId })
            }
            Pages(founder, studio, openId) { focus.clearFocus(force = true); openId = it }
            FounderPack(founder, places) { subject ->
                update(subject)
                subject.geoEntityId?.let { founder.navigate(AppRoute.Founder(FounderSection.STUDIO.segment, it)) } ?: run { openId = subject.id }
            }
            NewPage(founder, studio) { update(it); openId = it.id }
            if (studio.canPublish) Metrics(founder, studio, replace)
        }
    }
    Column(Modifier.testTag("founder-studio"), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(strings.text(UiTextFounder.STUDIO_TITLE), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
        FounderNote(strings.text(UiTextFounder.STUDIO_INTRO))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= WIDE
            val editor: @Composable (FounderSubjectDto) -> Unit = { subject ->
                if (subject.kind == FounderSubjectKind.JOURNEY.name && studio.canPublish) Featured(founder, subject, replace)
                FounderEditor(founder, subject, places, showPreview = wide, ensure = { subject }, onChange = ::update, onConflict = reload)
            }
            when {
                wide -> Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    Column(Modifier.weight(2f)) { list() }
                    Column(Modifier.weight(3f)) { open?.let { editor(it) } }
                }
                open != null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FounderLink("← " + strings.text(UiTextFounder.STUDIO_PAGES), Modifier.testTag("founder-studio-list")) { openId = null }
                    editor(open)
                }
                else -> list()
            }
        }
    }
}

/** Puts one published journey first on the profile. Choosing another one replaces it. */
@Composable
private fun Featured(founder: FounderScope, subject: FounderSubjectDto, replace: (FounderStudioDto) -> Unit) {
    val action = rememberFounderAction(subject.id)
    CheckRow(LocalUiStrings.current.text(UiTextFounder.EDIT_FEATURED), subject.featured, "founder-featured", !action.busy) { on -> action.run({ founder.api.feature(subject.id, on) }, replace) }
    action.error?.let { ErrorBanner(it) }
}

@Composable
private fun PlaceQueue(founder: FounderScope, title: String, tag: String, places: List<FounderQueuePlaceDto>) {
    val strings = LocalUiStrings.current
    var shown by remember { mutableIntStateOf(QUEUE_PAGE) }
    if (places.isEmpty()) return
    FounderGroup(strings.text(title, strings.integer(places.size.toLong())), tag) {
        Column {
            places.take(shown).forEachIndexed { index, place ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                StudioRow({ founder.navigate(AppRoute.Founder(FounderSection.STUDIO.segment, place.geoEntityId)) }) {
                    Text(place.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        if (places.size > shown) FounderLink(strings.text(UiTextFounder.QUEUE_MORE)) { shown += QUEUE_PAGE * 3 }
    }
}

@Composable
private fun StudioRow(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(
    modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) { content(); FounderChevron() }

/** Green is live, gold waits for the founder, grey is a draft. The words carry the same meaning. */
@Composable
private fun StateChip(strings: UiStrings, revision: FounderRevisionDto) {
    val scheme = MaterialTheme.colorScheme
    val (fill, ink) = when (revision.state) {
        "PUBLISHED" -> TripventorySemanticColors.successContainer to TripventorySemanticColors.onSuccessContainer
        "APPROVED", "SCHEDULED" -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        else -> scheme.surfaceContainerHighest to scheme.onSurface
    }
    Surface(shape = RoundedCornerShape(50), color = fill, contentColor = ink) {
        Text(revisionState(strings, revision), Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

internal fun revisionState(strings: UiStrings, revision: FounderRevisionDto): String = languageName(revision.locale) + ": " +
    if (revision.state == "SCHEDULED") strings.text(UiTextFounder.STATE_SCHEDULED, revision.releaseOn?.let(strings::date).orEmpty()) else strings.text(UiTextFounder.state(revision.state))

private fun FounderSubjectDto.label(strings: UiStrings): String = placeName
    ?: revisions.firstNotNullOfOrNull { revision -> revision.texts.firstOrNull { it.field == FounderTextField.TITLE.name }?.body }
    ?: slug ?: strings.text(UiTextFounder.kind(kind))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Pages(founder: FounderScope, studio: FounderStudioDto, openId: String?, onOpen: (String) -> Unit) {
    val strings = LocalUiStrings.current
    if (studio.subjects.isEmpty()) return
    FounderGroup(strings.text(UiTextFounder.STUDIO_PAGES), "founder-pages") {
        studio.subjects.sortedWith(compareBy({ it.kind }, { it.label(strings) })).forEach { subject ->
            val place = subject.geoEntityId.takeIf { subject.kind == FounderSubjectKind.PLACE_TAKE.name }
            StudioRow(
                { if (place != null) founder.navigate(AppRoute.Founder(FounderSection.STUDIO.segment, place)) else onOpen(subject.id) },
                Modifier.testTag("founder-page-${subject.slug ?: subject.kind.lowercase()}"),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FounderNote(strings.text(UiTextFounder.kind(subject.kind)))
                    Text(subject.label(strings), style = MaterialTheme.typography.titleMedium,
                        color = if (subject.id == openId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    if (subject.revisions.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        subject.revisions.forEach { StateChip(strings, it) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewPage(founder: FounderScope, studio: FounderStudioDto, onCreated: (FounderSubjectDto) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val action = rememberFounderAction()
    var kind by remember { mutableStateOf(FounderSubjectKind.JOURNEY) }
    var slug by remember { mutableStateOf("") }
    var completedOn by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf<FounderTopic?>(null) }
    val profileStarted = studio.subjects.any { it.kind == FounderSubjectKind.PROFILE.name && it.revisions.isNotEmpty() }
    FounderGroup(strings.text(UiTextFounder.STUDIO_NEW), "founder-new") {
        if (!profileStarted) {
            OutlinedButton(onClick = { focus.clearFocus(force = true); action.run({ founder.api.importStarter() }, onCreated) }, enabled = !action.busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("founder-starter")) { Text(strings.text(UiTextFounder.STUDIO_STARTER)) }
            FounderNote(strings.text(UiTextFounder.STUDIO_STARTER_NOTE))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(FounderSubjectKind.JOURNEY, FounderSubjectKind.COLLECTION, FounderSubjectKind.STORY).forEach { option ->
                FilterChip(selected = option == kind, onClick = { kind = option }, label = { Text(strings.text(UiTextFounder.kind(option.name))) }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
        if (kind == FounderSubjectKind.STORY) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FounderTopic.entries.forEach { option ->
                FilterChip(selected = option == topic, onClick = { topic = option.takeIf { it != topic } }, label = { Text(strings.text(UiTextFounder.topic(option.name))) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("founder-topic-${option.name.lowercase()}"))
            }
        }
        OutlinedTextField(slug, { slug = it }, label = { Text(strings.text(UiTextFounder.STUDIO_SLUG)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("founder-new-slug"))
        if (kind == FounderSubjectKind.JOURNEY) StepDateField(completedOn, { completedOn = it }, strings.text(UiTextFounder.STUDIO_COMPLETED), "founder-new-completed", optional = false)
        Button(
            enabled = !action.busy && slug.isNotBlank() && (kind != FounderSubjectKind.JOURNEY || completedOn.isNotBlank()),
            modifier = Modifier.heightIn(min = 48.dp).testTag("founder-new-create"),
            onClick = {
                focus.clearFocus(force = true)
                val request = CreateFounderSubjectRequestDto(kind.name, slug = slug.trim(), completedOn = completedOn.takeIf { kind == FounderSubjectKind.JOURNEY },
                    topic = topic?.name.takeIf { kind == FounderSubjectKind.STORY })
                action.run({ founder.api.create(request) }) { slug = ""; completedOn = ""; onCreated(it) }
            },
        ) { Text(strings.text(UiTextFounder.STUDIO_CREATE)) }
        action.error?.let { ErrorBanner(it) }
    }
    val waiting = FOUNDER_PROMPTS.filter { prompt -> studio.subjects.none { it.slug == prompt } }
    if (waiting.isNotEmpty()) FounderGroup(strings.text(UiTextFounder.PROMPTS_TITLE), "founder-prompts") {
        FounderNote(strings.text(UiTextFounder.PROMPTS_NOTE))
        waiting.forEach { prompt ->
            val title = strings.text(UiTextFounder.prompt(prompt))
            FounderLink(title, enabled = !action.busy) {
                action.run({
                    val subject = founder.api.create(CreateFounderSubjectRequestDto(FounderSubjectKind.STORY.name, slug = prompt, topic = FounderTopic.QUESTIONS.name))
                    // Only the question itself is filled in. The answer is the founder's to write.
                    if (subject.revisions.isNotEmpty() || strings.language.code !in FOUNDER_LOCALES) subject
                    else founder.api.saveDraft(subject.id, SaveFounderDraftRequestDto(strings.language.code, listOf(FounderTextDto(FounderTextField.TITLE.name, title))))
                }, onCreated)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Metrics(founder: FounderScope, studio: FounderStudioDto, replace: (FounderStudioDto) -> Unit) {
    val strings = LocalUiStrings.current
    val action = rememberFounderAction()
    FounderGroup(strings.text(UiTextFounder.STUDIO_METRICS), "founder-metrics") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FOUNDER_METRICS.forEach { metric ->
                val on = metric in studio.metrics
                FilterChip(selected = on, enabled = !action.busy, label = { Text(strings.text(UiTextFounder.metric(metric))) }, modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { action.run({ founder.api.setMetric(SetFounderMetricRequestDto(metric, !on)) }, replace) })
            }
        }
        action.error?.let { ErrorBanner(it) }
    }
}
