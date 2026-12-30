package io.tripventory.compose.flight.share

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.FlightShareInboxResponseDto
import io.tripventory.shared.api.PersonalArrivalRequestDto
import io.tripventory.shared.api.RespondFlightInvitationRequestDto
import io.tripventory.shared.api.SharedFlightStatusKind
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Durable Fly Together section rendered at the top of Flights (near Upcoming):
 * - Pending invitations with direct choices ("I'm flying too" / "Already saved · Link", "Follow flight", Dismiss/Block)
 * - Compact "Scan QR / code" entry opening code/Nearby panel inline
 * - Host approval requests for unknown typed-code/Nearby joiners
 * - Separated read-only Following family cards
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalUuidApi::class)
@Composable
internal fun FlightsInboxAndFollowingSection(
    api: FlightShareApi,
    strings: UiStrings,
    onFlightsChanged: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var inbox by remember { mutableStateOf<FlightShareInboxResponseDto?>(null) }
    var showCodePanel by remember { mutableStateOf(false) }
    var expandedAlertsId by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }

    suspend fun refresh() {
        inbox = runCatching { api.inbox() }.getOrNull()
    }

    LaunchedEffect(api) { refresh() }

    val data = inbox
    val hasItems = data != null && (
        data.pendingInvitations.isNotEmpty() ||
            data.followingFlights.isNotEmpty() ||
            data.hostJoinRequests.isNotEmpty()
        )

    Column(
        modifier = modifier.fillMaxWidth().testTag("fly-flights-section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { showCodePanel = !showCodePanel },
                modifier = Modifier.heightIn(min = 44.dp).testTag("fly-open-join-code"),
            ) {
                Text(strings.text(UiTextFlyTogether.INBOX_JOIN_BY_CODE))
            }
        }

        if (showCodePanel) {
            JoinByCodeAndNearbyPanel(
                api = api,
                strings = strings,
                onDone = { showCodePanel = false },
                onJoinedOrPending = { scope.launch { refresh() } },
            )
        }

        if (!hasItems) return@Column

        // Host join request approvals
        if (data.hostJoinRequests.isNotEmpty()) {
            Text(
                strings.text(UiTextFlyTogether.INBOX_REQUESTS_TITLE),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            data.hostJoinRequests.forEach { req ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().testTag("fly-host-request-${req.requestId}"),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CompanionAvatarCircle(req.requesterInitials, "blue", size = 34.dp)
                        Column(Modifier.weight(1f)) {
                            Text(req.requesterName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            req.matchLabel?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        TextButton(onClick = { scope.launch { runCatching { api.decideJoinRequest(req.requestId, false) }; refresh() } }) {
                            Text(strings.text(UiTextFlyTogether.INBOX_REJECT))
                        }
                        Button(onClick = { scope.launch { runCatching { api.decideJoinRequest(req.requestId, true) }; refresh() } }) {
                            Text(strings.text(UiTextFlyTogether.INBOX_APPROVE))
                        }
                    }
                }
            }
        }

        // Durable pending invitations
        if (data.pendingInvitations.isNotEmpty()) {
            Text(
                strings.text(UiTextFlyTogether.INBOX_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("fly-inbox-heading"),
            )
            data.pendingInvitations.forEach { inv ->
                val leg = inv.legs.firstOrNull() ?: return@forEach
                val isMatch = !inv.existingMatchingFlightId.isNullOrBlank()
                FlightSharePreviewCard(
                    leg = leg,
                    strings = strings,
                    humanContext = inv.senderDisplayName,
                    statusKind = inv.statusKind,
                    modifier = Modifier.testTag("fly-invitation-${inv.invitationId}"),
                    footer = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = busyId != inv.invitationId,
                                    onClick = {
                                        busyId = inv.invitationId
                                        scope.launch {
                                            runCatching {
                                                api.respondInvitation(
                                                    inv.invitationId,
                                                    RespondFlightInvitationRequestDto("CO_TRAVELLER", inv.legs.map { it.flightId }, Uuid.random().toString()),
                                                )
                                            }
                                            refresh()
                                            onFlightsChanged()
                                            busyId = null
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-invite-join"),
                                ) {
                                    Text(strings.text(if (isMatch) UiTextFlyTogether.INBOX_MATCH_LINK else UiTextFlyTogether.INBOX_JOIN), maxLines = 1)
                                }
                                OutlinedButton(
                                    enabled = busyId != inv.invitationId,
                                    onClick = {
                                        busyId = inv.invitationId
                                        scope.launch {
                                            runCatching {
                                                api.respondInvitation(
                                                    inv.invitationId,
                                                    RespondFlightInvitationRequestDto("FOLLOWER", inv.legs.map { it.flightId }, Uuid.random().toString()),
                                                )
                                            }
                                            refresh()
                                            busyId = null
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-invite-follow"),
                                ) {
                                    Text(strings.text(UiTextFlyTogether.INBOX_FOLLOW), maxLines = 1)
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching {
                                            api.respondInvitation(inv.invitationId, RespondFlightInvitationRequestDto("DECLINE", emptyList(), Uuid.random().toString()))
                                        }
                                        refresh()
                                    }
                                }, modifier = Modifier.testTag("fly-invite-dismiss")) {
                                    Text(strings.text(UiTextFlyTogether.INBOX_DISMISS))
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        runCatching { api.blockPeer(inv.senderUserId) }
                                        refresh()
                                    }
                                }) {
                                    Text(strings.text(UiTextFlyTogether.INBOX_BLOCK), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    },
                )
            }
        }

        // Clearly separated read-only Following family cards
        if (data.followingFlights.isNotEmpty()) {
            Text(
                strings.text(UiTextFlyTogether.FOLLOWING_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("fly-following-heading"),
            )
            data.followingFlights.forEach { card ->
                if (card.revoked || card.legs.isEmpty()) {
                    Card(
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().testTag("fly-following-revoked"),
                    ) {
                        Text(
                            strings.text(UiTextFlyTogether.FOLLOWING_REVOKED),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                } else {
                    val leg = card.legs.first()
                    FlightSharePreviewCard(
                        leg = leg,
                        strings = strings,
                        humanContext = card.travellerDisplayName,
                        statusKind = card.status.kind,
                        modifier = Modifier.testTag("fly-following-card-${card.participantId}"),
                        footer = {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (card.status.kind == SharedFlightStatusKind.PERSONALLY_CONFIRMED) {
                                    Text(
                                        strings.text(UiTextFlyTogether.ARRIVAL_PERSONAL_LINE, card.status.personalConfirmedByName ?: card.travellerDisplayName),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TripventorySemanticColors.success,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                } else if (card.status.kind == SharedFlightStatusKind.LANDED) {
                                    Text(
                                        strings.text(UiTextFlyTogether.ARRIVAL_LANDED_ONLY),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    card.status.destinationLocalTime?.let {
                                        Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    } ?: Spacer(Modifier.width(1.dp))
                                    Row {
                                        TextButton(onClick = { expandedAlertsId = if (expandedAlertsId == card.participantId) null else card.participantId }) {
                                            Text(strings.text(UiTextFlyTogether.FOLLOWING_ALERTS_DELAY))
                                        }
                                        TextButton(onClick = { scope.launch { runCatching { api.leaveParticipant(card.participantId) }; refresh() } }) {
                                            Text(strings.text(UiTextFlyTogether.FOLLOWING_LEAVE))
                                        }
                                    }
                                }
                                if (expandedAlertsId == card.participantId) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(strings.text(UiTextFlyTogether.FOLLOWING_ALERTS_DELAY), style = MaterialTheme.typography.bodySmall)
                                        Switch(
                                            checked = card.alerts.delaysAndCancellations,
                                            onCheckedChange = { enabled ->
                                                scope.launch {
                                                    runCatching { api.updateAlerts(card.participantId, card.alerts.copy(delaysAndCancellations = enabled)) }
                                                    refresh()
                                                }
                                            },
                                        )
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(strings.text(UiTextFlyTogether.FOLLOWING_ALERTS_ARRIVAL), style = MaterialTheme.typography.bodySmall)
                                        Switch(
                                            checked = card.alerts.approachingArrival,
                                            onCheckedChange = { enabled ->
                                                scope.launch {
                                                    runCatching { api.updateAlerts(card.participantId, card.alerts.copy(approachingArrival = enabled)) }
                                                    refresh()
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Compact Overview contextual banner shown ONLY when there are pending flight invitations. */
@Composable
internal fun OverviewPendingInvitesBanner(
    api: FlightShareApi,
    strings: UiStrings,
    onOpenFlights: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var count by remember { mutableStateOf(0) }
    LaunchedEffect(api) {
        count = runCatching { api.inbox().pendingInvitations.size }.getOrDefault(0)
    }
    if (count <= 0) return
    Surface(
        onClick = onOpenFlights,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = modifier.fillMaxWidth().testTag("fly-overview-banner"),
    ) {
        Text(
            strings.text(UiTextFlyTogether.OVERVIEW_PENDING, count),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

/** Explicit personal arrival button on FlightDetailPage (separate from aircraft landing & Live Moments). */
@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun PersonalArrivalCard(
    flightId: String,
    api: FlightShareApi,
    strings: UiStrings,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var confirmed by remember(flightId) { mutableStateOf(false) }
    var hasFollowers by remember(flightId) { mutableStateOf(false) }
    var busy by remember(flightId) { mutableStateOf(false) }

    LaunchedEffect(flightId, api) {
        val ctx = runCatching { api.context(flightId) }.getOrNull() ?: return@LaunchedEffect
        confirmed = !ctx.personalArrivalConfirmedAt.isNullOrBlank()
        hasFollowers = ctx.activeShares.any { it.followerCount > 0 || it.acceptedTravellerCount > 0 }
    }
    if (!confirmed && !hasFollowers) return

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (confirmed) TripventorySemanticColors.successContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (confirmed) TripventorySemanticColors.success else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag("fly-personal-arrival-card"),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                strings.text(if (confirmed) UiTextFlyTogether.ARRIVAL_CONFIRMED else UiTextFlyTogether.ARRIVAL_BUTTON),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (confirmed) TripventorySemanticColors.onSuccessContainer else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (!confirmed) {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching { api.confirmArrival(flightId, PersonalArrivalRequestDto(idempotencyKey = Uuid.random().toString())) }
                                .onSuccess { confirmed = true }
                            busy = false
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("fly-personal-arrival-btn"),
                ) { Text(strings.text(UiTextFlyTogether.ARRIVAL_BUTTON)) }
            }
        }
    }
}
