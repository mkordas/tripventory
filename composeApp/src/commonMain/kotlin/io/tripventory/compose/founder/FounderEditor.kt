package io.tripventory.compose.founder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalAccountReadCache
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateField
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.ScreenStateNotice
import io.tripventory.shared.api.FounderPlaceDto
import io.tripventory.shared.api.FounderRevisionDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTextField
import io.tripventory.shared.api.FounderTransitionRequestDto
import io.tripventory.shared.api.SaveFounderDraftRequestDto
import io.tripventory.shared.offline.FOUNDER_DRAFTS_CACHE_KEY
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

internal val FOUNDER_LOCALES = listOf("en", "pl")

/** Text typed on this device and not saved yet, with the server version it started from. */
@Serializable
internal data class FounderLocalDraft(
    val texts: Map<String, String>, val base: Long? = null,
    /** Fields of a place note that do not come from being there. */
    val general: Set<String> = emptySet(),
)

private fun List<FounderTextDto>.general(): Set<String> = filter { it.firsthand == false }.map { it.field }.toSet()

/** Unsaved Studio text of the signed-in account. It survives a restart and is erased with the account's local data. */
internal class FounderDraftStore(private val cache: OfflineReadCache?) {
    private val serializer = MapSerializer(String.serializer(), FounderLocalDraft.serializer())

    private fun all(): Map<String, FounderLocalDraft> = cache?.load(FOUNDER_DRAFTS_CACHE_KEY, serializer).orEmpty()
    fun read(subject: String, locale: String): FounderLocalDraft? = all()["$subject|$locale"]
    fun write(subject: String, locale: String, draft: FounderLocalDraft?) {
        val before = all()
        val after = if (draft == null) before - "$subject|$locale" else before + ("$subject|$locale" to draft)
        if (after != before) cache?.save(FOUNDER_DRAFTS_CACHE_KEY, serializer, after)
    }
}

internal fun FounderSubjectDto.working(locale: String): FounderRevisionDto? = revisions.firstOrNull { it.locale == locale && (it.state == "DRAFT" || it.state == "APPROVED") }
internal fun FounderSubjectDto.live(locale: String): FounderRevisionDto? =
    revisions.firstOrNull { it.locale == locale && it.state == "PUBLISHED" } ?: revisions.firstOrNull { it.locale == locale && it.state == "SCHEDULED" }

/** [ensure] creates the page on the first save, so opening a place leaves nothing behind. [draftKey] is stable before that. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FounderEditor(
    founder: FounderScope,
    subject: FounderSubjectDto,
    places: TravelDataApi,
    showPreview: Boolean,
    ensure: suspend () -> FounderSubjectDto,
    onChange: (FounderSubjectDto) -> Unit,
    onConflict: () -> Unit,
    draftKey: String = subject.id,
    published: FounderPlaceDto? = null,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var locale by remember(draftKey) { mutableStateOf(strings.language.code.takeIf { it in FOUNDER_LOCALES } ?: FOUNDER_LOCALES.first()) }
    Column(Modifier.fillMaxWidth().testTag("founder-editor"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (published == null) Text(strings.text(UiTextFounder.kind(subject.kind)) + (subject.slug?.let { " · $it" }.orEmpty()),
            style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FOUNDER_LOCALES.forEach { option ->
                FilterChip(selected = option == locale, onClick = { focus.clearFocus(force = true); locale = option }, label = { Text(languageName(option)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("founder-locale-$option"))
            }
        }
        key(draftKey, locale) { LocaleEditor(founder, subject, locale, showPreview, ensure, onChange, onConflict, draftKey, published) }
        if (subject.kind == FounderSubjectKind.JOURNEY.name || subject.kind == FounderSubjectKind.COLLECTION.name) FounderStopsEditor(founder, subject, places, onChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocaleEditor(
    founder: FounderScope, subject: FounderSubjectDto, locale: String, showPreview: Boolean, ensure: suspend () -> FounderSubjectDto,
    onChange: (FounderSubjectDto) -> Unit, onConflict: () -> Unit, draftKey: String, published: FounderPlaceDto?,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val cache = LocalAccountReadCache.current?.second
    val store = remember(cache) { FounderDraftStore(cache) }
    val action = rememberFounderAction(draftKey)
    val kind = FounderSubjectKind.entries.firstOrNull { it.name == subject.kind } ?: return
    val working = subject.working(locale)
    val live = subject.live(locale)
    val saved = remember(working, live) { (working ?: live)?.texts.orEmpty().associate { it.field to it.body } }
    val savedGeneral = remember(working, live) { (working ?: live)?.texts.orEmpty().general() }
    val recovered = remember { store.read(draftKey, locale) }
    // The version this text started from. A different server version means another device saved in between.
    var base by remember { mutableStateOf(recovered?.base ?: working?.rowVersion.takeIf { recovered == null }) }
    var texts by remember { mutableStateOf(recovered?.texts ?: saved) }
    var general by remember { mutableStateOf(recovered?.general ?: savedGeneral) }
    var translates by remember(working?.id) { mutableStateOf(false) }
    var notice by remember { mutableStateOf(if (recovered != null) UiTextFounder.EDIT_RESTORED else null) }
    var preview by remember { mutableStateOf(false) }
    val written = texts.filterValues(String::isNotBlank)
    val unsaved = written != saved || general.intersect(written.keys) != savedGeneral
    val conflict = unsaved && base != working?.rowVersion
    fun persistDraft() {
        val nonBlank = texts.filterValues(String::isNotBlank)
        val changed = nonBlank != saved || general.intersect(nonBlank.keys) != savedGeneral
        store.write(draftKey, locale, if (changed) FounderLocalDraft(texts, base, general) else null)
    }
    // Local edits survive instant loss of the server access gate: no pending debounce is
    // required to preserve an input before the private Studio screen is removed.
    fun accept(next: FounderSubjectDto, message: String?) {
        val revision = next.working(locale)
        texts = (revision ?: next.live(locale))?.texts.orEmpty().associate { it.field to it.body }
        general = (revision ?: next.live(locale))?.texts.orEmpty().general()
        base = revision?.rowVersion
        notice = message
        store.write(draftKey, locale, null)
        onChange(next)
    }
    val states = listOfNotNull(working, live)
    if (states.isNotEmpty()) FounderNote(states.joinToString(" · ") { revisionState(strings, it) })
    if (states.any { it.stale }) ScreenStateNotice(strings.text(UiTextFounder.STATE_STALE), tag = "founder-stale")
    notice?.let { ScreenStateNotice(strings.text(it), tag = "founder-editor-notice") }
    if (conflict) Column(Modifier.testTag("founder-conflict"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ScreenStateNotice(strings.text(UiTextFounder.EDIT_CONFLICT), tag = "founder-conflict-notice")
        FounderTexts(saved.map { FounderTextDto(it.key, it.value) })
        FlowRow {
            TextButton(onClick = { focus.clearFocus(force = true); texts = saved; general = savedGeneral; base = working?.rowVersion; notice = null; persistDraft() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text(UiTextFounder.EDIT_USE_SAVED)) }
            TextButton(onClick = { focus.clearFocus(force = true); base = working?.rowVersion; persistDraft() }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-keep-mine")) { Text(strings.text(UiTextFounder.EDIT_KEEP_MINE)) }
        }
    }
    FounderTextField.entries.filter { it in kind.fields }.sortedBy { FIELD_ORDER.indexOf(it) }.forEach { field ->
        val label = strings.text(UiTextFounder.field(field.name)) + if (field.firsthand) " · " + strings.text(UiTextFounder.FIRSTHAND) else ""
        OutlinedTextField(
            texts[field.name].orEmpty(), { texts = texts + (field.name to it); notice = null; persistDraft() }, label = { Text(label) },
            singleLine = field == FounderTextField.TITLE, minLines = if (field == FounderTextField.STORY) 5 else 1,
            modifier = Modifier.fillMaxWidth().testTag("founder-field-${field.name.lowercase()}"),
        )
        // Advice can be true without a visit. He says which it is, and a first-hand one needs the visit to be public.
        if (kind == FounderSubjectKind.PLACE_TAKE && !field.firsthand && !texts[field.name].isNullOrBlank()) {
            val own = field.name !in general
            CheckRow(strings.text(UiTextFounder.EDIT_FIRSTHAND), own, "founder-firsthand-${field.name.lowercase()}") { general = if (own) general + field.name else general - field.name; notice = null; persistDraft() }
        }
    }
    FounderVoice("$draftKey|$locale", cache)
    // Saving over a live translation keeps its link only when the founder confirms it again.
    subject.revisions.firstOrNull { it.locale != locale && it.state == "PUBLISHED" }?.let { original ->
        CheckRow(strings.text(UiTextFounder.EDIT_TRANSLATION, languageName(original.locale)), translates) { translates = it }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            enabled = !action.busy && (unsaved || translates) && !conflict && texts.values.any(String::isNotBlank), modifier = Modifier.heightIn(min = 48.dp).testTag("founder-save"),
            onClick = {
                focus.clearFocus(force = true)
                val original = subject.revisions.firstOrNull { it.locale != locale && it.state == "PUBLISHED" }?.id.takeIf { translates }
                val request = SaveFounderDraftRequestDto(locale, written.map {
                    FounderTextDto(it.key, it.value, if (kind == FounderSubjectKind.PLACE_TAKE) it.key !in general else null)
                }, base, original)
                action.run({ founder.api.saveDraft(ensure().id, request) }) { accept(it, UiTextFounder.EDIT_SAVED) }
            },
        ) { Text(strings.text(UiTextFounder.EDIT_SAVE)) }
        if (unsaved && !conflict) TextButton(onClick = { focus.clearFocus(force = true); texts = saved; general = savedGeneral; notice = null }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-undo")) { Text(strings.text(UiTextFounder.EDIT_UNDO)) }
        if (!showPreview) TextButton(onClick = { focus.clearFocus(force = true); preview = !preview }, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-preview-toggle")) { Text(strings.text(UiTextFounder.EDIT_PREVIEW)) }
    }
    if (showPreview || preview) Preview(subject, texts, locale, published)
    if (!unsaved) Release(founder, action, working, live, subject, ::accept)
    action.error?.let {
        ErrorBanner(it)
        // A refused write can mean another device was faster; the fresh page then shows both versions.
        TextButton(onClick = { focus.clearFocus(force = true); action.error = null; onConflict() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text(UiText.STATE_RETRY)) }
    }
}

@Composable
internal fun CheckRow(label: String, checked: Boolean, tag: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().then(if (tag == null) Modifier else Modifier.testTag(tag))
        .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(end = 12.dp))
    Text(label, style = MaterialTheme.typography.bodyMedium)
}

private val FIELD_ORDER = listOf(FounderTextField.TITLE, FounderTextField.HEADLINE) + FounderTextField.entries.filter { it != FounderTextField.TITLE && it != FounderTextField.HEADLINE }

/** Exactly what an anonymous visitor would read, without any Studio control. */
@Composable
private fun Preview(subject: FounderSubjectDto, texts: Map<String, String>, locale: String, published: FounderPlaceDto?) {
    val strings = LocalUiStrings.current
    val visible = texts.filterValues(String::isNotBlank).map { FounderTextDto(it.key, it.value) }
    FounderGroup(strings.text(UiTextFounder.EDIT_PREVIEW), "founder-preview") {
        when {
            published != null -> published.copy(texts = visible, locale = locale).let { if (it.isEmpty) FounderNote(strings.text(UiTextFounder.EDIT_PREVIEW_EMPTY)) else FounderTake(it) }
            visible.isEmpty() -> FounderNote(strings.text(UiTextFounder.EDIT_PREVIEW_EMPTY))
            else -> visible.sortedBy { text -> FIELD_ORDER.indexOfFirst { it.name == text.field } }.forEach { text ->
                val heading = text.field == FounderTextField.TITLE.name || text.field == FounderTextField.HEADLINE.name
                Text(text.body, style = if (heading) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge)
            }
        }
        if (subject.draftStops.isNotEmpty()) FounderNote(subject.draftStops.joinToString(" · ") { it.name })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Release(founder: FounderScope, action: FounderAction, working: FounderRevisionDto?, live: FounderRevisionDto?, subject: FounderSubjectDto, accept: (FounderSubjectDto, String?) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var releaseOn by remember(working?.id) { mutableStateOf("") }
    var withdrawing by remember(live?.id) { mutableStateOf(false) }
    // Names the exact text and list of places on this screen. A newer one on the server is refused.
    fun exact(revision: FounderRevisionDto, date: String? = null) = FounderTransitionRequestDto(revision.rowVersion, date, revision.stopsVersion)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!founder.canPublish) { FounderNote(strings.text(UiTextFounder.STUDIO_EDITOR), Modifier.testTag("founder-editor-role")); return@Column }
        if (working?.state == "DRAFT" && working.missing.isNotEmpty()) {
            FounderNote(strings.text(UiTextFounder.EDIT_MISSING, working.missing.joinToString(", ") { strings.text(UiTextFounder.field(it)) }), Modifier.testTag("founder-missing"))
        }
        when (working?.state) {
            "DRAFT" -> Button(enabled = !action.busy && working.missing.isEmpty(), modifier = Modifier.heightIn(min = 48.dp).testTag("founder-approve"), onClick = {
                focus.clearFocus(force = true); action.run({ founder.api.approve(working.id, exact(working)) }) { accept(it, null) }
            }) { Text(strings.text(UiTextFounder.EDIT_APPROVE)) }
            "APPROVED" -> {
                Button(enabled = !action.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-publish"), onClick = {
                    focus.clearFocus(force = true); action.run({ founder.api.publish(working.id, exact(working)) }) { accept(it, null) }
                }) { Text(strings.text(UiTextFounder.EDIT_PUBLISH)) }
                StepDateField(releaseOn, { releaseOn = it }, strings.text(UiTextFounder.EDIT_PUBLISH_ON), "founder-release-on", allowFuture = true, showToday = false)
                if (releaseOn.isNotBlank()) OutlinedButton(enabled = !action.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-schedule"), onClick = {
                    focus.clearFocus(force = true); action.run({ founder.api.publish(working.id, exact(working, releaseOn)) }) { accept(it, null) }
                }) { Text(strings.text(UiTextFounder.EDIT_SCHEDULE)) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (live != null && !withdrawing) OutlinedButton(enabled = !action.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-withdraw"), onClick = {
                focus.clearFocus(force = true); withdrawing = true
            }) { Text(strings.text(UiTextFounder.EDIT_WITHDRAW)) }
            if (working != null) TextButton(enabled = !action.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-discard"), onClick = {
                focus.clearFocus(force = true); action.run({ founder.api.discard(working.id, working.rowVersion) }) { accept(it, null) }
            }) { Text(strings.text(UiTextFounder.EDIT_DISCARD), color = MaterialTheme.colorScheme.error) }
        }
        if (live != null && withdrawing) Column(Modifier.testTag("founder-withdraw-impact"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FounderNote(strings.text(UiTextFounder.EDIT_WITHDRAW_IMPACT))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !action.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-withdraw-confirm"), onClick = {
                    focus.clearFocus(force = true); action.run({ founder.api.withdraw(subject.id) }) { withdrawing = false; accept(it, null) }
                }) { Text(strings.text(UiTextFounder.EDIT_WITHDRAW)) }
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { focus.clearFocus(force = true); withdrawing = false }) { Text(strings.text(UiText.COMMON_CANCEL)) }
            }
        }
    }
}
