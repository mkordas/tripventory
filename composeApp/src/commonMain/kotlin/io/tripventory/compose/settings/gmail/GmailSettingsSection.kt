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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import io.tripventory.compose.imports.gmail.SampleNotice
import io.tripventory.compose.uiText

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GmailSettingsSection(accountNamespace: String) {
    // Deliberately ephemeral. Never restore a queue, consent or checkmark into another session.
    var preview by remember(accountNamespace) { mutableStateOf(GmailImportPreview()) }
    val focus = LocalFocusManager.current
    val current = preview
    fun update(next: GmailImportPreview) {
        if (preview !== current) return
        focus.clearFocus(force = true)
        preview = next
    }
    val panel = remember { BringIntoViewRequester() }
    LaunchedEffect(current.step, current.scanned) {
        if (current.step != PreviewStep.OFF) {
            withFrameNanos { }
            panel.bringIntoView()
        }
    }
    Box(Modifier.fillMaxWidth().bringIntoViewRequester(panel).padding(bottom = 16.dp)) {
        GmailPreviewCard(current, { update(current.act(it)) }, { update(current.review(it)) })
    }
}

@Composable
internal fun GmailPreviewCard(
    state: GmailImportPreview,
    act: (PreviewAction) -> Unit,
    review: (SampleNotice) -> Unit,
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
                PreviewStep.ACCOUNT -> Account(state, act, review)
                PreviewStep.REVIEW -> Review(state, act)
                PreviewStep.ATTACHMENTS -> AttachmentConsent(act)
                PreviewStep.ERASE -> {
                    Status(uiText(GmailText.DISCONNECT), "confirm")
                    Detail(uiText(GmailText.PURGE))
                    Detail(uiText(GmailText.REVOKE))
                    Primary(GmailText.ERASE, "erase") { act(PreviewAction.ERASE) }
                    Secondary(UiText.COMMON_CANCEL, "cancel") { act(PreviewAction.CANCEL) }
                }
            }
        }
    }
}

@Composable
private fun Account(state: GmailImportPreview, act: (PreviewAction) -> Unit, review: (SampleNotice) -> Unit) {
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
    if (state.scanned) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (state.unread) Status(uiText(GmailText.ATTACHMENTS_UNREAD), "attachments-unread")
        if (state.plans.isNotEmpty()) {
            Status(uiText(GmailText.PLANNED, state.plans.joinToString { it.flight }), "planned")
        }
        if (state.inbox.isEmpty()) {
            Detail(uiText(GmailText.EMPTY))
        } else {
            Text(uiText(GmailText.REVIEW), Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall)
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
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    AttachmentAccess(state, act)
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Secondary(GmailText.DISCONNECT, "disconnect") { act(PreviewAction.DISCONNECT) }
    Secondary(GmailText.CLOSE, "close") { act(PreviewAction.CLOSE) }
}

private fun SampleNotice.label() = when (this) {
    SampleNotice.BOOKING, SampleNotice.ATTACHED_OUTBOUND, SampleNotice.ATTACHED_RETURN -> GmailText.BOOKING
    SampleNotice.POSSIBLE_MATCH -> GmailText.MATCH
    SampleNotice.REBOOKING -> GmailText.CHANGE
    SampleNotice.CANCELLATION -> GmailText.CANCELLATION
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
    if (notice.plannable) {
        Detail(uiText(GmailText.PLAN_NOTE))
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
internal fun Status(text: String, tag: String) {
    Text(
        text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().testTag("gmail-$tag").semantics { liveRegion = LiveRegionMode.Polite },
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
