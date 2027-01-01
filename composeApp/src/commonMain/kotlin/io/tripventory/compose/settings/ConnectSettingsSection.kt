package io.tripventory.compose.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextConnect
import io.tripventory.compose.platformCopyText
import io.tripventory.shared.api.ConnectConnectionDto
import io.tripventory.shared.api.ConnectOverviewDto
import io.tripventory.shared.api.ConnectProviderAvailabilityDto
import io.tripventory.shared.api.ConnectProviderInfoDto
import kotlinx.coroutines.launch

/**
 * Settings -> Connected AI assistants (Tripventory Connect).
 * Follows DESIGN_SYSTEM.md: dark Material 3 surface hierarchy, 16 dp cards, 48 dp touch targets,
 * honest provider availability badges, copyable MCP endpoint, and 2-step access revocation.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConnectSettingsSection(
    api: TravelDataApi,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()

    var overview by remember { mutableStateOf<ConnectOverviewDto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    var pendingRevokeId by remember { mutableStateOf<String?>(null) }
    var revokingId by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            loading = true
            errorMessage = null
            runCatching { api.getConnectOverview() }
                .onSuccess { overview = it }
                .onFailure { errorMessage = strings.text(UiTextConnect.LOAD_FAILED) }
            loading = false
        }
    }

    LaunchedEffect(api) { reload() }

    Column(
        modifier = modifier.fillMaxWidth().testTag("connect-settings-section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = strings.text(UiTextConnect.SECTION_TITLE),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )

        if (loading && overview == null) {
            Text(
                text = strings.text(UiTextConnect.LOADING),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        errorMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("connect-error")
            )
        }

        val current = overview
        if (current != null) {
            if (current.enabled) {
                Text(
                    text = strings.text(UiTextConnect.SECTION_INTRO),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("connect-intro")
                )
                if (current.availableScopes.none { it.id == "visits:request" }) {
                    Text(
                        text = strings.text(UiTextConnect.PREVIEW_READ_ONLY),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = strings.text(UiTextConnect.SERVER_URL_LABEL),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = current.mcpServerUrl,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.testTag("connect-server-url")
                        )
                        OutlinedButton(
                            onClick = {
                                platformCopyText(current.mcpServerUrl)
                                copied = true
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("connect-copy-url")
                        ) {
                            Text(strings.text(if (copied) UiTextConnect.COPIED else UiTextConnect.COPY_URL))
                        }
                    }
                }

                current.providers.forEach { provider ->
                    ProviderCard(provider = provider)
                }
            } else {
                Text(
                    text = strings.text(UiTextConnect.DISABLED),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("connect-disabled")
                )
            }

            val active = current.connections.filter { it.status == "ACTIVE" }
            // Existing connections remain revocable even when new connections
            // are disabled. An empty off state needs no duplicate empty section.
            if (current.enabled || active.isNotEmpty()) {
                HorizontalDivider()

                Text(
                    text = strings.text(UiTextConnect.ACTIVE_TITLE),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )

                if (active.isEmpty()) {
                    Text(
                        text = strings.text(UiTextConnect.ACTIVE_EMPTY),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("connect-active-empty")
                    )
                } else {
                    active.forEach { conn ->
                        ActiveConnectionCard(
                            connection = conn,
                            confirming = pendingRevokeId == conn.id,
                            busy = revokingId == conn.id,
                            onRequestRevoke = { pendingRevokeId = conn.id },
                            onCancelRevoke = { pendingRevokeId = null },
                            onConfirmRevoke = {
                                revokingId = conn.id
                                errorMessage = null
                                scope.launch {
                                    runCatching { api.revokeConnectConnection(conn.id) }
                                        .onSuccess {
                                            pendingRevokeId = null
                                            reload()
                                        }
                                        .onFailure {
                                            errorMessage = strings.text(UiTextConnect.REVOKE_FAILED)
                                        }
                                    revokingId = null
                                }
                            }
                        )
                    }
                }

                Text(
                    text = strings.text(UiTextConnect.DATA_PRIVACY_NOTE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("connect-privacy-note")
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderCard(provider: ConnectProviderInfoDto) {
    val strings = LocalUiStrings.current
    var expanded by remember(provider.id) { mutableStateOf(false) }

    val (statusKey, statusColor) = when (provider.availability) {
        ConnectProviderAvailabilityDto.AVAILABLE -> UiTextConnect.STATUS_AVAILABLE to MaterialTheme.colorScheme.primary
        ConnectProviderAvailabilityDto.REGIONAL_LIMITED -> UiTextConnect.STATUS_REGIONAL to MaterialTheme.colorScheme.tertiary
        ConnectProviderAvailabilityDto.EXPERIMENTAL -> UiTextConnect.STATUS_EXPERIMENTAL to MaterialTheme.colorScheme.tertiary
        ConnectProviderAvailabilityDto.UNSUPPORTED -> UiTextConnect.STATUS_UNSUPPORTED to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth().testTag("connect-provider-${provider.id}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = provider.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = strings.text(statusKey),
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor
                )
            }

            if (provider.supportsInteractiveUi) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = strings.text(UiTextConnect.INTERACTIVE_UI_BADGE),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            provider.eligibilityNote?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.heightIn(min = 48.dp).testTag("connect-toggle-${provider.id}")
            ) {
                Text(strings.text(if (expanded) UiTextConnect.SETUP_HIDE else UiTextConnect.SETUP_SHOW))
            }

            if (expanded) {
                provider.setupSteps.forEachIndexed { idx, step ->
                    Text(
                        text = "${idx + 1}. $step",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (provider.examplePrompts.isNotEmpty()) {
                    Text(
                        text = strings.text(UiTextConnect.EXAMPLE_PROMPTS),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    provider.examplePrompts.forEach { prompt ->
                        Text(
                            text = "• “$prompt”",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveConnectionCard(
    connection: ConnectConnectionDto,
    confirming: Boolean,
    busy: Boolean,
    onRequestRevoke: () -> Unit,
    onCancelRevoke: () -> Unit,
    onConfirmRevoke: () -> Unit
) {
    val strings = LocalUiStrings.current
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth().testTag("connect-connection-${connection.id}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = connection.displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = connection.grantedScopes.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            connection.lastUsedAt?.let { last ->
                Text(
                    text = "${strings.text(UiTextConnect.LAST_USED)}: ${last.take(16).replace('T', ' ')}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!confirming) {
                TextButton(
                    onClick = onRequestRevoke,
                    enabled = !busy,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("connect-revoke-${connection.id}")
                ) {
                    Text(strings.text(UiTextConnect.DISCONNECT))
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onConfirmRevoke,
                        enabled = !busy,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("connect-confirm-revoke-${connection.id}")
                    ) {
                        Text(strings.text(UiTextConnect.CONFIRM_DISCONNECT))
                    }
                    TextButton(
                        onClick = onCancelRevoke,
                        enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(strings.text(UiTextConnect.CANCEL))
                    }
                }
            }
        }
    }
}
