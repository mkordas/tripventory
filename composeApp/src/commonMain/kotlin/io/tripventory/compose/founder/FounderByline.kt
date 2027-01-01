package io.tripventory.compose.founder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.FounderIdentity
import io.tripventory.shared.domain.AppRoute

internal fun founderByline(strings: UiStrings): String = strings.text(UiTextFounder.BYLINE, FounderIdentity.NAME)

/**
 * Names the author of the score beside it. The score itself is drawn once, by its own component.
 * Michał scores places he has not visited too, so the sheet says what the byline does not claim.
 */
@Composable
internal fun FounderByline(modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var open by remember { mutableStateOf(false) }
    // One node for assistive technology: the text and its action. Gold marks authorship, never rarity.
    DisableSelection {
        Row(
            modifier.testTag("founder-byline")
                .clickable(onClickLabel = strings.text(UiTextFounder.BYLINE_OPEN), role = Role.Button) { focus.clearFocus(force = true); open = true }
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FounderMonogram(24.dp)
            Text(founderByline(strings), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
        }
    }
    if (open) FounderAuthorSheet { open = false }
}

@Composable
private fun FounderAuthorSheet(onDismiss: () -> Unit) {
    val strings = LocalUiStrings.current
    val founder = LocalFounder.current
    // Resolve only when the sheet opens. Never offer a destination that was withdrawn or never published.
    val disconnected by OfflineMode.disconnected.collectAsState()
    var available by remember(founder, disconnected) { mutableStateOf(false) }
    LaunchedEffect(founder, disconnected) {
        if (founder != null && !disconnected) available = cancellableRunCatching { founder.api.profile() }.isSuccess
    }
    // The app-wide SelectionContainer must never register text inside a dialog.
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag("founder-author-sheet"),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            icon = { FounderMonogram(64.dp) },
            title = { Text(strings.text(UiTextFounder.SHEET_TITLE), style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(strings.text(UiTextFounder.SHEET_BODY, FounderIdentity.NAME), style = MaterialTheme.typography.bodyMedium)
                    Text(strings.text(UiTextFounder.SHEET_VISIT), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                if (founder != null && available) TextButton(onClick = { onDismiss(); founder.navigate(AppRoute.Founder()) }, modifier = Modifier.testTag("founder-author-profile")) {
                    Text(strings.text(UiTextFounder.MEET))
                }
            },
            dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("founder-author-close")) { Text(strings.text(UiTextWorld.EXPLORE_OVERLAP_CLOSE)) } },
        )
    }
}
