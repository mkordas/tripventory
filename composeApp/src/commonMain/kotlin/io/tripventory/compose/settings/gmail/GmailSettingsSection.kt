package io.tripventory.compose.settings.gmail

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.imports.gmail.GmailImportPreview
import io.tripventory.compose.imports.gmail.PreviewAction
import io.tripventory.compose.imports.gmail.PreviewStep
import io.tripventory.compose.imports.gmail.RangeStatus
import io.tripventory.compose.imports.gmail.SampleNotice
import io.tripventory.compose.imports.gmail.SamplePeriod
import io.tripventory.compose.imports.gmail.SampleRange
import io.tripventory.compose.imports.gmail.SampleSearch
import io.tripventory.compose.imports.gmail.SearchStage
import io.tripventory.compose.uiText
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GmailSettingsSection(accountNamespace: String) {
    // Deliberately ephemeral. Never restore a queue, consent or checkmark into another session.
    var preview by remember(accountNamespace) { mutableStateOf(GmailImportPreview()) }
    val focus = LocalFocusManager.current
    val current = preview
    fun update(next: GmailImportPreview, keepFocus: Boolean = false) {
        if (preview !== current) return
        // A choice stays on screen, so keyboard focus stays on it.
        if (!keepFocus) focus.clearFocus(force = true)
        preview = next
    }
    val panel = remember { BringIntoViewRequester() }
    val older = remember { BringIntoViewRequester() }
    var previous by remember(accountNamespace) { mutableStateOf(current.step) }
    LaunchedEffect(current.step, current.scanned) {
        if (current.step != PreviewStep.OFF) {
            withFrameNanos { }
            // Return to the search a person just changed, not to the top of a long queue.
            val fromSearch = previous == PreviewStep.PERIOD || previous == PreviewStep.REMOVE_SEARCH
            if (current.step == PreviewStep.ACCOUNT && fromSearch) older.bringIntoView() else panel.bringIntoView()
        }
        previous = current.step
    }
    Box(Modifier.fillMaxWidth().bringIntoViewRequester(panel).padding(bottom = 16.dp)) {
        GmailPreviewCard(
            current, { update(current.act(it), keepFocus = it == PreviewAction.PASSENGER) }, { update(current.review(it)) },
            choose = { update(current.choose(it), keepFocus = true) }, olderSearch = Modifier.bringIntoViewRequester(older),
        )
    }
}

@Composable
internal fun GmailPreviewCard(
    state: GmailImportPreview,
    act: (PreviewAction) -> Unit,
    review: (SampleNotice) -> Unit,
    choose: (SamplePeriod) -> Unit,
    olderSearch: Modifier = Modifier,
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("gmail-panel"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    uiText(GmailText.TITLE),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.fillMaxWidth().semantics { heading() },
                )
                Detail(uiText(GmailText.DEMO), Modifier.testTag("gmail-demo"))
            }
            when (state.step) {
                PreviewStep.OFF, PreviewStep.DENIED, PreviewStep.ERASED -> {
                    when (state.step) {
                        PreviewStep.DENIED -> Status(uiText(GmailText.DENIED), "denied")
                        PreviewStep.ERASED -> Status(uiText(GmailText.ERASED), "erased")
                        else -> Unit
                    }
                    Outlined(GmailText.OPEN, "open") { act(PreviewAction.OPEN) }
                }
                PreviewStep.CONSENT -> {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Status(uiText(GmailText.SCOPE), "scope")
                    Detail(uiText(GmailText.USE))
                    Detail(uiText(GmailText.LIMITS))
                    Detail(uiText(GmailText.CONTROLS))
                    Primary(GmailText.ALLOW, "allow") { act(PreviewAction.ALLOW) }
                    Secondary(GmailText.DENY, "deny") { act(PreviewAction.DENY) }
                }
                PreviewStep.ACCOUNT -> Account(state, act, review, olderSearch)
                PreviewStep.PERIOD -> PeriodChoice(state, act, choose)
                PreviewStep.REMOVE_SEARCH -> {
                    val label = removalLabel(state.search)
                    Status(uiText(label), "confirm-search")
                    Detail(uiText(GmailText.HISTORY_PURGE))
                    Primary(label, "delete-search") { act(PreviewAction.DELETE_SEARCH) }
                    Secondary(GmailText.HISTORY_KEEP, "cancel") { act(PreviewAction.CANCEL) }
                }
                PreviewStep.REVIEW -> Review(state, act)
                PreviewStep.ATTACHMENTS -> AttachmentConsent(act)
                PreviewStep.ERASE -> {
                    Status(uiText(GmailText.DISCONNECT), "confirm")
                    Detail(uiText(GmailText.PURGE), Modifier.testTag("gmail-purge"))
                    Detail(uiText(GmailText.REVOKE), Modifier.testTag("gmail-revoke"))
                    Primary(GmailText.ERASE, "erase") { act(PreviewAction.ERASE) }
                    Secondary(UiText.COMMON_CANCEL, "cancel") { act(PreviewAction.CANCEL) }
                }
            }
        }
    }
}

@Composable
private fun Account(
    state: GmailImportPreview,
    act: (PreviewAction) -> Unit,
    review: (SampleNotice) -> Unit,
    olderSearch: Modifier,
) {
    val strings = LocalUiStrings.current
    Status(
        uiText(if (state.running) GmailText.ACTIVE else GmailText.PAUSED),
        if (state.running) "active" else "paused",
    )
    if (state.scanned) {
        Detail(uiText(GmailText.LAST, strings.dateTime("2027-03-10T09:30")), Modifier.testTag("gmail-last"))
    } else {
        Detail(uiText(GmailText.NEVER))
    }
    if (state.running) {
        Outlined(GmailText.PAUSE, "pause") { act(PreviewAction.PAUSE) }
    } else {
        Primary(GmailText.START, "start") { act(PreviewAction.START) }
    }
    // Revoking active attachment access must not require scrolling past either notice source.
    if (state.attachments) AccountAccessControls(state, act)
    if (state.scanned) {
        // Keep a running or finished historical search in view, before its
        // suggestions. The initial daily inbox still comes first.
        if (state.search != null) {
            HistoricalSearchSection(state, act, olderSearch)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (state.unread) Status(uiText(GmailText.ATTACHMENTS_UNREAD), "attachments-unread")
        state.planned.forEach { Status(uiText(GmailText.PLANNED, it.flight), "planned-${it.name.lowercase()}") }
        if (state.inbox.isEmpty()) {
            Detail(uiText(GmailText.EMPTY))
        } else {
            Text(uiText(GmailText.REVIEW), Modifier.fillMaxWidth().testTag("gmail-review-heading"), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.fillMaxWidth().testTag("gmail-inbox")) {
                state.inbox.forEach { notice ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("gmail-row-${notice.name.lowercase()}")
                            .clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button) { review(notice) }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                uiText(notice.label()),
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Detail("${notice.flight} · ${strings.date(notice.departure)}")
                            if (notice.attachment) Detail(uiText(GmailText.ATTACHMENTS_SOURCE))
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
            }
        }
        if (state.search == null && state.canSearch) {
            HistoricalSearchSection(state, act, olderSearch)
        }
    }
    if (!state.attachments) AccountAccessControls(state, act)
}

@Composable
private fun AccountAccessControls(state: GmailImportPreview, act: (PreviewAction) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    AttachmentAccess(state, act)
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Secondary(GmailText.DISCONNECT, "disconnect") { act(PreviewAction.DISCONNECT) }
    Secondary(GmailText.CLOSE, "close") { act(PreviewAction.CLOSE) }
}

@Composable
private fun HistoricalSearchSection(state: GmailImportPreview, act: (PreviewAction) -> Unit, modifier: Modifier) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OlderSearch(state, act)
    }
}

private fun SampleNotice.label() = when (this) {
    SampleNotice.BOOKING, SampleNotice.ATTACHED_OUTBOUND, SampleNotice.ATTACHED_RETURN -> GmailText.BOOKING
    SampleNotice.POSSIBLE_MATCH -> GmailText.MATCH
    SampleNotice.REBOOKING -> GmailText.CHANGE
    SampleNotice.CANCELLATION -> GmailText.CANCELLATION
    SampleNotice.OLDER_UPCOMING, SampleNotice.OLDER_PAST -> GmailText.HISTORY_BOOKING
}

private fun SamplePeriod.label() = when (this) {
    SamplePeriod.YEAR -> GmailText.HISTORY_YEAR
    SamplePeriod.FIVE_YEARS -> GmailText.HISTORY_FIVE_YEARS
    SamplePeriod.ALL -> GmailText.HISTORY_ALL
}

private fun removalLabel(search: SampleSearch?) =
    if (search?.finished == true) GmailText.HISTORY_REMOVE else GmailText.HISTORY_CANCEL

@Composable
private fun PeriodChoice(state: GmailImportPreview, act: (PreviewAction) -> Unit, choose: (SamplePeriod) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Status(uiText(GmailText.HISTORY_TITLE), "period", Modifier.semantics { heading() })
    Detail(uiText(GmailText.HISTORY_USE))
    // No preselection: the period is part of the consent.
    val choice = uiText(GmailText.HISTORY_OPEN)
    Column(Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = choice }) {
        SamplePeriod.entries.forEach { period ->
            val selected = state.period == period
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("gmail-period-${period.name.lowercase()}")
                    .clip(MaterialTheme.shapes.small)
                    .selectable(selected, role = Role.RadioButton) { choose(period) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected, onClick = null)
                Text(uiText(period.label()), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    Detail(uiText(GmailText.HISTORY_LIMITS))
    Detail(uiText(GmailText.HISTORY_CONTROLS))
    Primary(GmailText.HISTORY_ALLOW, "search", state.period != null) { act(PreviewAction.SEARCH) }
    Secondary(UiText.COMMON_CANCEL, "cancel") { act(PreviewAction.CANCEL) }
}

@Composable
private fun OlderSearch(state: GmailImportPreview, act: (PreviewAction) -> Unit) {
    Text(
        uiText(GmailText.HISTORY_TITLE), Modifier.fillMaxWidth().semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
    )
    val search = state.search
    if (search == null) {
        Detail(uiText(GmailText.HISTORY_OFFER))
        Outlined(GmailText.HISTORY_OPEN, "older") { act(PreviewAction.CHOOSE_PERIOD) }
        return
    }
    val status = when (search.stage) {
        SearchStage.SEARCHING -> GmailText.HISTORY_SEARCHING
        SearchStage.PAUSED -> GmailText.HISTORY_PAUSED
        SearchStage.GAP -> GmailText.HISTORY_PARTIAL
        SearchStage.COMPLETE -> GmailText.HISTORY_FINISHED
    }
    Status(uiText(status, uiText(search.period.label())), "search-status")
    Column(
        Modifier.fillMaxWidth().testTag("gmail-ranges"), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { search.ranges.forEach { CoverageRow(it) } }
    if (search.finished) Detail(uiText(GmailText.HISTORY_NOTE), Modifier.testTag("gmail-search-note"))
    when (search.stage) {
        SearchStage.SEARCHING -> {
            Outlined(GmailText.HISTORY_PAUSE, "pause-search") { act(PreviewAction.PAUSE_SEARCH) }
            Secondary(GmailText.HISTORY_FINISH, "finish-search") { act(PreviewAction.FINISH_SEARCH) }
        }
        // A paused account holds the search too. Its own start button continues both.
        SearchStage.PAUSED -> if (state.running) {
            Outlined(GmailText.HISTORY_RESUME, "resume-search") { act(PreviewAction.RESUME_SEARCH) }
        }
        SearchStage.GAP -> if (state.running) {
            Outlined(GmailText.HISTORY_RETRY, "resume-search") { act(PreviewAction.RESUME_SEARCH) }
        }
        SearchStage.COMPLETE -> Unit
    }
    Secondary(removalLabel(search), "remove-search") { act(PreviewAction.REMOVE_SEARCH) }
}

/** The label carries the meaning. Icon and color only repeat it. */
@Composable
private fun CoverageRow(range: SampleRange) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val (icon, tint, label) = when (range.status) {
        RangeStatus.CHECKED -> Triple(Icons.Filled.Check, colors.primary, GmailText.HISTORY_CHECKED)
        RangeStatus.GAP -> Triple(Icons.Filled.Warning, colors.error, GmailText.HISTORY_GAP)
        RangeStatus.WAITING -> Triple(Icons.Filled.DateRange, colors.onSurfaceVariant, GmailText.HISTORY_WAITING)
    }
    val from = range.from
    val dates = if (from == null) uiText(GmailText.HISTORY_BEFORE, strings.date(range.until.toString()))
    else "${strings.date(from.toString())} – ${strings.date(range.until.minus(1, DateTimeUnit.DAY).toString())}"
    Row(
        Modifier.fillMaxWidth().testTag("gmail-range-${range.status.name.lowercase()}")
            .semantics(mergeDescendants = true) { },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(uiText(label), Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelLarge)
            Detail(dates)
        }
    }
}

@Composable
private fun Review(state: GmailImportPreview, act: (PreviewAction) -> Unit) {
    val notice = requireNotNull(state.selected)
    Status(uiText(notice.label()), "selected")
    // Unverified sample codes have no canonical airport identity or detail destination.
    Text(notice.route, Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Detail("${notice.flight} · ${LocalUiStrings.current.date(notice.departure)}")
        if (notice.attachment) Detail(uiText(GmailText.ATTACHMENTS_SOURCE), Modifier.testTag("gmail-source"))
    }
    if (notice.attachment) Detail(uiText(GmailText.ATTACHMENTS_LEGS))
    if (notice.bookable) {
        if (notice.past) Detail(uiText(GmailText.HISTORY_PAST), Modifier.testTag("gmail-past"))
        else Detail(uiText(GmailText.PLAN_NOTE))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("gmail-passenger")
                .clip(MaterialTheme.shapes.small)
                .toggleable(state.passenger, role = Role.Checkbox) { act(PreviewAction.PASSENGER) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Checkbox(state.passenger, onCheckedChange = null)
            Text(uiText(GmailText.PASSENGER), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        }
        Primary(GmailText.PLAN, "plan", state.canPlan) { act(PreviewAction.PLAN) }
    } else {
        Detail(uiText(if (notice == SampleNotice.POSSIBLE_MATCH) GmailText.COMPARE else GmailText.EDIT))
    }
    Secondary(UiTextAviation.QUALITY_INBOX_DISMISS, "dismiss") { act(PreviewAction.DISMISS) }
    Secondary(UiText.COMMON_CANCEL, "cancel") { act(PreviewAction.CANCEL) }
}

@Composable
internal fun Status(text: String, tag: String, modifier: Modifier = Modifier) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = modifier.fillMaxWidth().testTag("gmail-$tag").semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
internal fun Detail(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier = modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun actionBounds(tag: String) = Modifier.widthIn(max = 360.dp).fillMaxWidth()
    .heightIn(min = 48.dp).testTag("gmail-$tag")

@Composable
private fun ActionLabel(label: String) {
    // Give short labels the available line width too, even at large font scales.
    Text(uiText(label), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
}

@Composable
internal fun Primary(label: String, tag: String, enabled: Boolean = true, click: () -> Unit) {
    Button(click, modifier = actionBounds(tag), enabled = enabled, shape = MaterialTheme.shapes.medium) {
        ActionLabel(label)
    }
}

@Composable
internal fun Outlined(label: String, tag: String, click: () -> Unit) {
    OutlinedButton(click, modifier = actionBounds(tag), shape = MaterialTheme.shapes.medium) {
        ActionLabel(label)
    }
}

@Composable
internal fun Secondary(label: String, tag: String, click: () -> Unit) {
    TextButton(click, modifier = actionBounds(tag), shape = MaterialTheme.shapes.medium) {
        ActionLabel(label)
    }
}
