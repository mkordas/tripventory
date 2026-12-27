package io.tripventory.compose.settings.gmail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.imports.gmail.GmailImportPreview
import io.tripventory.compose.imports.gmail.PreviewAction
import io.tripventory.compose.uiText

/** A second opt-in on top of mailbox access. Off until the user reads what changes and agrees. */
@Composable
internal fun AttachmentAccess(state: GmailImportPreview, act: (PreviewAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AttachmentTitle()
        if (state.attachments) {
            Detail(uiText(GmailText.ATTACHMENTS_ON), Modifier.testTag("gmail-attachments-on"))
        } else {
            Detail(uiText(GmailText.ATTACHMENTS_OFF), Modifier.testTag("gmail-attachments-off"))
        }
    }
    if (state.attachments) {
        if (state.unread) Detail(uiText(GmailText.ATTACHMENTS_UNREAD), Modifier.testTag("gmail-attachments-unread"))
        Detail(uiText(GmailText.ATTACHMENTS_CONTROL))
        Outlined(GmailText.ATTACHMENTS_STOP, "attachments-stop") { act(PreviewAction.ATTACHMENTS_STOP) }
    } else {
        Outlined(GmailText.ATTACHMENTS_OPEN, "attachments-open") { act(PreviewAction.ATTACHMENTS) }
    }
}

@Composable
internal fun AttachmentConsent(act: (PreviewAction) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    AttachmentTitle()
    Status(uiText(GmailText.ATTACHMENTS_SCOPE), "attachments-scope")
    Detail(uiText(GmailText.ATTACHMENTS_USE))
    Detail(uiText(GmailText.ATTACHMENTS_DATA))
    Detail(uiText(GmailText.ATTACHMENTS_CONTROL))
    Primary(GmailText.ATTACHMENTS_ALLOW, "attachments-allow") { act(PreviewAction.ATTACHMENTS_ALLOW) }
    Secondary(GmailText.ATTACHMENTS_DENY, "attachments-deny") { act(PreviewAction.CANCEL) }
}

@Composable
private fun AttachmentTitle() = Text(
    uiText(GmailText.ATTACHMENTS),
    Modifier.fillMaxWidth().semantics { heading() },
    style = MaterialTheme.typography.titleSmall,
)
