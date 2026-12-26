package io.tripventory.compose.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextLiveSharing
import io.tripventory.compose.UiText
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.SharingCircleDto
import io.tripventory.shared.api.SharingCirclesResponseDto
import io.tripventory.shared.livemoments.LiveConsentKind
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Settings rows for live sharing (TV-1054): circles, one consent per kind with its expiry, active links with revoke,
 * and revoke-all. Every change is followed by a reload, so what is shown is what the server enforces.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveSharingSettingsSection(unboundApi: TravelDataApi, accountNamespace: String, modifier: Modifier = Modifier) =
    key(unboundApi, accountNamespace) {
    val api = remember(unboundApi, accountNamespace) { unboundApi.forSharingAccount(accountNamespace) }
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()

    var response by remember(api) { mutableStateOf<SharingCirclesResponseDto?>(null) }
    var now by remember(api) { mutableStateOf<Instant>(Clock.System.now()) }
    var loading by remember(api) { mutableStateOf(true) }
    var busy by remember(api) { mutableStateOf(false) }
    var error by remember(api) { mutableStateOf<String?>(null) }
    var newName by remember(api) { mutableStateOf("") }
    var confirmRevokeAll by remember(api) { mutableStateOf(false) }
    val chosenDays = remember(api) { mutableStateMapOf<String, Int>() }

    suspend fun reload() {
        loading = true
        val loaded = cancellableRunCatching { api.sharingCircles() }
        currentCoroutineContext().ensureActive()
        now = Clock.System.now()
        loaded.onSuccess { response = it; error = null }
            .onFailure {
                // A failed private read is never authorization to keep stale circle data or controls.
                response = null
                chosenDays.clear()
                confirmRevokeAll = false
                error = strings.text(UiTextLiveSharing.LOAD_FAILED)
            }
        loading = false
    }

    /** Runs one change, then reloads; the busy flag keeps a second tap from racing the first. */
    fun mutate(block: suspend () -> Unit) {
        if (busy || loading || response == null) return
        busy = true
        scope.launch {
            val result = cancellableRunCatching { block() }
            currentCoroutineContext().ensureActive()
            reload()
            // A successful GET cannot turn a failed revoke or expiry update into a success.
            if (result.isFailure) error = strings.text(UiTextLiveSharing.UPDATE_FAILED)
            busy = false
        }
    }

    LaunchedEffect(api) {
        reload()
        while (true) {
            delay(30_000L)
            now = Clock.System.now()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag("live-sharing-section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = strings.text(UiTextLiveSharing.TITLE),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = strings.text(UiTextLiveSharing.INTRO),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        error?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("live-sharing-error"),
            )
        }
        val circles = response?.circles.orEmpty()
        if (loading && response == null) {
            Text(
                text = strings.text(UiTextLiveSharing.LOADING),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (response == null) {
            TextButton(onClick = { scope.launch { reload() } }, enabled = !busy && !loading,
                modifier = Modifier.heightIn(min = 48.dp).testTag("live-sharing-retry")) { Text(strings.text(UiText.STATE_RETRY)) }
        } else if (circles.isEmpty()) {
            Text(
                text = strings.text(UiTextLiveSharing.EMPTY),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("live-sharing-empty"),
            )
        }

        circles.forEach { circle ->
            val days = chosenDays[circle.id] ?: selectedDurationDays(circle, now)
            CircleCard(
                circle = circle,
                days = days,
                now = now,
                busy = busy,
                onToggle = { kind, on ->
                    mutate {
                        if (on) {
                            api.grantCircleConsent(circle.id, kind, expiryAfterDays(Clock.System.now(), days))
                        } else {
                            api.revokeCircleConsent(circle.id, kind)
                        }
                    }
                },
                onDuration = { picked ->
                    // Re-read the clock at the tap, and require the exact active version set on
                    // the server. An expired or externally revoked grant can never be revived.
                    val tappedAt = Clock.System.now()
                    val active = LIVE_SHARING_KINDS.mapNotNull { activeConsent(circle, it, tappedAt) }
                    if (active.isEmpty()) chosenDays[circle.id] = picked
                    else mutate {
                        api.updateActiveCircleConsentExpiry(circle.id, expiryAfterDays(tappedAt, picked), active)
                        chosenDays[circle.id] = picked
                    }
                },
                onRevokeLink = { id -> mutate { api.revokeLiveLink(id) } },
                onDelete = { mutate { api.deleteSharingCircle(circle.id) } },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it.take(60) },
                label = { Text(strings.text(UiTextLiveSharing.NAME_LABEL)) },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("live-sharing-new-name"),
            )
            OutlinedButton(
                onClick = {
                    val name = newName.trim()
                    if (name.isNotEmpty()) {
                        mutate { api.createSharingCircle(name); newName = "" }
                    }
                },
                enabled = !busy && !loading && response != null && newName.isNotBlank(),
                modifier = Modifier.heightIn(min = 48.dp).testTag("live-sharing-add"),
            ) { Text(strings.text(UiTextLiveSharing.ADD_ACTION)) }
        }

        if (circles.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Text(
                text = strings.text(UiTextLiveSharing.REVOKE_ALL_HINT),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!confirmRevokeAll) {
                OutlinedButton(
                    onClick = { confirmRevokeAll = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("live-sharing-revoke-all"),
                ) { Text(strings.text(UiTextLiveSharing.REVOKE_ALL)) }
            } else {
                Text(
                    text = strings.text(UiTextLiveSharing.REVOKE_ALL_CONFIRM),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { confirmRevokeAll = false; mutate { api.revokeAllSharing() } },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("live-sharing-revoke-all-confirm"),
                    ) { Text(strings.text(UiTextLiveSharing.REVOKE_ALL)) }
                    TextButton(
                        onClick = { confirmRevokeAll = false },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("live-sharing-revoke-all-cancel"),
                    ) { Text(strings.text(UiTextLiveSharing.CANCEL)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CircleCard(
    circle: SharingCircleDto,
    days: Int,
    now: Instant,
    busy: Boolean,
    onToggle: (LiveConsentKind, Boolean) -> Unit,
    onDuration: (Int) -> Unit,
    onRevokeLink: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val strings = LocalUiStrings.current
    Card(
        modifier = Modifier.fillMaxWidth().testTag("live-sharing-circle-${circle.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = circle.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onDelete,
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("live-sharing-delete-${circle.id}"),
                ) { Text(strings.text(UiTextLiveSharing.DELETE_ACTION), color = MaterialTheme.colorScheme.error) }
            }
            LIVE_SHARING_KINDS.forEach { kind ->
                val consent = activeConsent(circle, kind, now)
                val label = strings.text(liveSharingKindLabelKey(kind))
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .testTag("live-sharing-${circle.id}-${kind.name.lowercase()}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        if (consent != null) {
                            Text(
                                text = remainingLabel(consent.expiresAt, now, strings),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Switch(
                        checked = consent != null,
                        onCheckedChange = { onToggle(kind, it) },
                        enabled = !busy,
                        modifier = Modifier
                            .testTag("live-sharing-switch-${circle.id}-${kind.name.lowercase()}")
                            .semantics { contentDescription = label; role = Role.Switch },
                    )
                }
            }
            Text(
                text = strings.text(UiTextLiveSharing.DURATION_LABEL),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LIVE_SHARING_DURATION_DAYS.forEach { option ->
                    FilterChip(
                        selected = option == days,
                        onClick = { onDuration(option) },
                        enabled = !busy,
                        label = { Text(strings.text(UiTextLiveSharing.DURATION_DAYS, option)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("live-sharing-${circle.id}-days-$option"),
                    )
                }
            }
            val links = activeLinks(circle, now)
            Text(
                text = strings.text(UiTextLiveSharing.LINKS_TITLE),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (links.isEmpty()) {
                Text(
                    text = strings.text(UiTextLiveSharing.LINKS_NONE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("live-sharing-${circle.id}-no-links"),
                )
            }
            links.forEach { link ->
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("live-sharing-link-${link.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = strings.text(UiTextLiveSharing.LINK_ROW, remainingLabel(link.expiresAt, now, strings)),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { onRevokeLink(link.id) },
                        enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("live-sharing-revoke-link-${link.id}"),
                    ) { Text(strings.text(UiTextLiveSharing.REVOKE_LINK)) }
                }
            }
        }
    }
}
