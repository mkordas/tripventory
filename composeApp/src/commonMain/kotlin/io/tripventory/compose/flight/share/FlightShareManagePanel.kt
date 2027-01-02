package io.tripventory.compose.flight.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.FlightShareContextDto
import io.tripventory.shared.api.FlightShareSessionMode
import io.tripventory.shared.api.MyPairingCodeDto
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.api.ShareRecipientOptionDto
import io.tripventory.shared.api.ShareableFlightLegDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Extracted My Code panel so FlightShareSheet stays well under the 48 KB target. */
@Composable
internal fun FlightShareMyCodePanel(
    api: FlightShareApi,
    strings: UiStrings,
    scope: CoroutineScope,
    myCode: MyPairingCodeDto?,
    enteringCode: Boolean,
    pairingInput: String,
    busy: Boolean,
    onMyCodeChanged: (MyPairingCodeDto?) -> Unit,
    onPairingInputChanged: (String) -> Unit,
    onBusyChanged: (Boolean) -> Unit,
    onPeerResolved: (ShareRecipientOptionDto) -> Unit,
    onNotice: (String, Boolean) -> Unit,
) {
    Text(
        strings.text(UiTextFlyTogether.PERSONAL_CODE_NOTE),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (enteringCode) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(focus) { focus.requestFocus() }
        OutlinedTextField(
            value = pairingInput,
            onValueChange = { raw ->
                onPairingInputChanged(raw.trim().uppercase().filter { it.isLetterOrDigit() || it == '-' }.take(12))
            },
            label = { Text(strings.text(UiTextFlyTogether.RESOLVE_CODE_HINT)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("fly-pairing-input"),
        )
        Button(
            enabled = pairingInput.replace("-", "").length >= 6 && !busy,
            onClick = {
                onBusyChanged(true)
                scope.launch {
                    runShareCall { api.resolvePairingCode(pairingInput.trim()) }
                        .onSuccess { peer ->
                            onPeerResolved(
                                ShareRecipientOptionDto(
                                    userId = peer.userId,
                                    displayName = peer.displayName,
                                    initials = peer.initials,
                                    avatarColorKey = peer.avatarColorKey,
                                    reasonKind = "PAIRING_CODE",
                                ),
                            )
                        }
                        .onFailure { err ->
                            val msg = err.message.orEmpty()
                            val isNotFound = msg.contains("400") || msg.contains("404") || msg.contains("invalid", ignoreCase = true)
                            onNotice(
                                strings.text(if (isNotFound) UiTextFlyTogether.CODE_INVALID else UiTextFlyTogether.ACTION_FAILED),
                                true,
                            )
                        }
                    onBusyChanged(false)
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("fly-pairing-resolve-btn"),
        ) { Text(strings.text(UiTextFlyTogether.RESOLVE_CODE_ACTION)) }
        return
    }
    Text(
        strings.text(UiTextFlyTogether.MY_CODE_HINT),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            myCode?.code ?: "—",
            style = MaterialTheme.typography.headlineMedium.copy(
                fontFamily = FontFamily.Monospace,
                letterSpacing = 2.sp,
                fontWeight = FontWeight.Bold,
            ),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(20.dp).testTag("fly-my-pairing-code"),
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            enabled = !busy,
            onClick = {
                onBusyChanged(true)
                scope.launch {
                    runShareCall { api.rotatePairingCode() }
                        .onSuccess { onMyCodeChanged(it) }
                        .onFailure { onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                    onBusyChanged(false)
                }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-my-code-rotate"),
        ) { Text(strings.text(UiTextFlyTogether.MY_CODE_ROTATE)) }
        TextButton(
            enabled = !busy && myCode != null,
            onClick = {
                onBusyChanged(true)
                scope.launch {
                    runShareCall { api.revokePairingCode() }
                        .onSuccess { onMyCodeChanged(null) }
                        .onFailure { onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                    onBusyChanged(false)
                }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-my-code-revoke"),
        ) { Text(strings.text(UiTextFlyTogether.MY_CODE_REVOKE)) }
    }
}

/** Extracted Manage Sharing panel with pending sent invitations, honest withdraw results, approvals, and safe export. */
@Composable
internal fun FlightShareManagePanel(
    ctx: FlightShareContextDto?,
    primaryLeg: ShareableFlightLegDto,
    api: FlightShareApi,
    strings: UiStrings,
    scope: CoroutineScope,
    busy: Boolean,
    onBusyChanged: (Boolean) -> Unit,
    onReload: suspend () -> Unit,
    onNotice: (String, Boolean) -> Unit,
    saveBinary: (String, String, ByteArray, Boolean) -> Boolean,
    onSessionRevoked: (String) -> Unit = {},
) {
    var outgoing by remember(primaryLeg.flightId) {
        mutableStateOf<List<io.tripventory.shared.api.RecurringFlightShareDto>?>(null)
    }
    suspend fun reloadRecurring() {
        runShareCall { api.inbox() }
            .onSuccess { data -> outgoing = data.recurringShares.filter { it.direction == "OUTGOING" } }
            .onFailure { onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
    }
    LaunchedEffect(api, primaryLeg.flightId) { reloadRecurring() }
    outgoing?.let { shares ->
        val peers = ctx?.recentPeople.orEmpty().filter { person -> shares.none { it.peerUserId == person.userId } }
        if (shares.isNotEmpty() || peers.isNotEmpty()) {
            var expanded by remember { mutableStateOf(false) }
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("fly-manage-recurring")) {
                Text(strings.text(UiTextFlyTogether.RECURRING_TITLE))
            }
            if (expanded) {
                peers.forEach { person ->
                    OutlinedButton(enabled = !busy, onClick = {
                        onBusyChanged(true)
                        scope.launch {
                            runShareCall { api.createRecurring(person.userId) }
                                .onSuccess { reloadRecurring() }
                                .onFailure { onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                            onBusyChanged(false)
                        }
                    }) { Text(strings.text(UiTextFlyTogether.RECURRING_REQUEST) + " · " + person.displayName) }
                }
                shares.forEach { share ->
                    val id = primaryLeg.flightId
                    val excluded = id in share.excludedFlightIds
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            share.peerDisplayName + " · " + primaryLeg.flightNumber.ifBlank { strings.text(UiTextFlyTogether.THIS_FLIGHT) } + "\n" + strings.text(UiTextFlyTogether.PRIVATE_FLIGHT),
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.Switch(checked = excluded, enabled = !busy, onCheckedChange = { omit ->
                            onBusyChanged(true)
                            scope.launch {
                                runShareCall { api.setRecurringExclusion(share.shareId, id, omit) }
                                    .onSuccess { reloadRecurring(); onReload() }
                                    .onFailure { onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                                onBusyChanged(false)
                            }
                        })
                    }
                }
            }
        }
    }
    ctx?.pendingJoinRequests?.forEach { req ->
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().testTag("fly-manage-request-${req.requestId}"),
        ) {
            Row(
                Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompanionAvatarCircle(req.requesterInitials, "blue", size = 34.dp)
                Column(Modifier.weight(1f)) {
                    Text(req.requesterName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    req.matchLabel?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        onBusyChanged(true)
                        scope.launch {
                            runShareCall { api.decideJoinRequest(req.requestId, false) }
                                .onSuccess { onReload() }
                                .onFailure { onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                            onBusyChanged(false)
                        }
                    },
                ) { Text(strings.text(UiTextFlyTogether.INBOX_REJECT)) }
                Button(
                    enabled = !busy,
                    onClick = {
                        onBusyChanged(true)
                        scope.launch {
                            runShareCall { api.decideJoinRequest(req.requestId, true) }
                                .onSuccess { onReload() }
                                .onFailure { onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                            onBusyChanged(false)
                        }
                    },
                ) { Text(strings.text(UiTextFlyTogether.INBOX_APPROVE)) }
            }
        }
    }

    ctx?.pendingSentInvitations?.forEach { inv ->
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().testTag("fly-pending-invite-${inv.invitationId}"),
        ) {
            Row(
                Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompanionAvatarCircle(inv.recipientInitials, inv.recipientAvatarColorKey, size = 32.dp)
                Column(Modifier.weight(1f)) {
                    Text(inv.recipientDisplayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(roleLabel(inv.role, strings), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(
                    enabled = !busy,
                    onClick = {
                        onBusyChanged(true)
                        scope.launch {
                            runShareCall { api.withdrawInvitation(inv.invitationId) }
                                .onSuccess { res ->
                                    when (res.status) {
                                        "WITHDRAWN" -> onNotice(strings.text(UiTextFlyTogether.UNDONE), false)
                                        "ALREADY_ACCEPTED" -> onNotice(strings.text(UiTextFlyTogether.UNDO_ALREADY_ACCEPTED), true)
                                        else -> Unit
                                    }
                                    onReload()
                                }
                                .onFailure {
                                    onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true)
                                }
                            onBusyChanged(false)
                        }
                    },
                    modifier = Modifier.testTag("fly-withdraw-invite-${inv.invitationId}"),
                ) { Text(strings.text(UiTextFlyTogether.PENDING_WITHDRAW), color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    ctx?.activeShares?.forEach { share ->
        val modeLabel = when (share.mode) {
            FlightShareSessionMode.QR_SESSION -> strings.text(UiTextFlyTogether.SHOW_QR)
            FlightShareSessionMode.PUBLIC_LINK -> strings.text(UiTextFlyTogether.COPY_LINK)
            FlightShareSessionMode.DIRECT_ONLY -> strings.text(UiTextFlyTogether.PEOPLE_TITLE)
        }
        val statusSuffix = when (share.status) {
            "ACTIVE" -> ""
            "ADMISSIONS_CLOSED" -> " · ${strings.text(UiTextFlyTogether.QR_END)}"
            "REVOKED", "EXPIRED" -> " · ${strings.text(UiTextFlyTogether.STATUS_UNAVAILABLE)}"
            else -> ""
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().testTag("fly-active-share-${share.sessionId}"),
        ) {
            Row(
                Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("$modeLabel$statusSuffix", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        strings.text(UiTextFlyTogether.QR_ACCEPTED, share.acceptedTravellerCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (share.status != "REVOKED") {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            onBusyChanged(true)
                            scope.launch {
                                runShareCall { api.revokeSession(share.sessionId) }
                                    .onSuccess {
                                        onSessionRevoked(share.sessionId)
                                        onReload()
                                    }
                                    .onFailure { onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                                onBusyChanged(false)
                            }
                        },
                        modifier = Modifier.testTag("fly-revoke-session"),
                    ) { Text(strings.text(UiTextFlyTogether.REVOKE_SESSION), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    ctx?.participants?.forEach { part ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CompanionAvatarCircle(part.initials, part.avatarColorKey, size = 32.dp)
            Column(Modifier.weight(1f)) {
                Text(part.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    if (part.isGuest) strings.text(UiTextFlyTogether.GUEST_UNVERIFIED) else roleLabel(part.role, strings),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                enabled = !busy,
                onClick = {
                    onBusyChanged(true)
                    scope.launch {
                        runShareCall { api.removeParticipant(part.participantId) }
                            .onSuccess { onReload() }
                            .onFailure { onNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                        onBusyChanged(false)
                    }
                },
            ) { Text(strings.text(UiTextFlyTogether.REMOVE_PARTICIPANT)) }
        }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                val spec = landscapeExportSpec()
                renderSafeFlightExportPng(primaryLeg, spec)?.let { bytes ->
                    saveBinary(safeExportFileName(primaryLeg, spec), "image/png", bytes, true)
                    onNotice(strings.text(UiTextFlyTogether.EXPORT_SAVED), false)
                }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-export-landscape"),
        ) { Text(strings.text(UiTextFlyTogether.EXPORT_LANDSCAPE), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        OutlinedButton(
            onClick = {
                val spec = storyExportSpec()
                renderSafeFlightExportPng(primaryLeg, spec)?.let { bytes ->
                    saveBinary(safeExportFileName(primaryLeg, spec), "image/png", bytes, true)
                    onNotice(strings.text(UiTextFlyTogether.EXPORT_SAVED), false)
                }
            },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-export-story"),
        ) { Text(strings.text(UiTextFlyTogether.EXPORT_STORY), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

private fun roleLabel(role: ShareParticipantRole, strings: UiStrings): String = when (role) {
    ShareParticipantRole.CO_TRAVELLER -> strings.text(UiTextFlyTogether.ROLE_TRAVELLER)
    ShareParticipantRole.FOLLOWER -> strings.text(UiTextFlyTogether.ROLE_FOLLOWER)
    ShareParticipantRole.GUEST_PARTICIPANT -> strings.text(UiTextFlyTogether.GUEST_UNVERIFIED)
}
