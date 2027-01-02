package io.tripventory.compose.flight.share

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.LocalAccountReadCache
import io.tripventory.compose.UiText
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.platform.FlightNearbyLifecycleBridge
import io.tripventory.shared.api.PersonalArrivalRequestDto
import io.tripventory.shared.api.RespondFlightInvitationRequestDto
import io.tripventory.shared.api.SharedFlightStatusKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Durable Fly Together section rendered at the top of Flights (near Upcoming):
 * - Pending invitations with per-leg picker and direct choices ("I'm flying too" / "Already saved · Link", "Follow flight", Dismiss/Block)
 * - Compact "Scan QR / code" entry opening code/Nearby panel inline with bounded polling while awaiting approval
 * - Host approval requests for unknown typed-code/Nearby joiners
 * - Separated read-only Following family cards with honest alert-delivery state
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalUuidApi::class)
@Composable
internal fun FlightsInboxAndFollowingSection(
    api: FlightShareApi,
    strings: UiStrings,
    onFlightsChanged: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val account = LocalAccountReadCache.current
    val epoch = account?.second?.privateReadRevocations?.collectAsState()?.value?.accountEpoch
    key(api, account, epoch) {
        AccountFlightInbox(api, strings, onFlightsChanged, modifier)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalUuidApi::class)
@Composable
private fun AccountFlightInbox(
    api: FlightShareApi,
    strings: UiStrings,
    onFlightsChanged: () -> Unit,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    val read = remember { FlightInboxReadState() }
    val inbox = read.data
    var refreshFailed by remember { mutableStateOf(false) }
    var showCodePanel by remember { mutableStateOf(false) }
    var awaitingApproval by remember { mutableStateOf(false) }
    var expandedAlertsId by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeIsError by remember { mutableStateOf(false) }
    val selectedLegsByInvite = remember { mutableStateMapOf<String, Set<String>>() }
    val fgSignal by FlightNearbyLifecycleBridge.foregroundSignal.collectAsState()
    val bgSignal by FlightNearbyLifecycleBridge.backgroundSignal.collectAsState()
    var inForeground by remember { mutableStateOf(true) }
    val initialBg = remember { bgSignal }
    val initialFg = remember { fgSignal }

    fun setError(text: String) {
        notice = text
        noticeIsError = true
    }

    fun clearSelections() {
        selectedLegsByInvite.clear()
        expandedAlertsId = null
        awaitingApproval = false
        showCodePanel = false
    }

    fun actionFailed(error: Throwable) {
        if (isFlightShareDenial(error)) {
            read.revoke()
            clearSelections()
            refreshFailed = true
        }
        setError(strings.text(UiTextFlyTogether.ACTION_FAILED))
    }

    suspend fun refresh(): Boolean {
        if (OfflineMode.disconnected.value) return false
        val revision = read.begin()
        var ok = false
        runShareCall { api.inbox() }
            .onSuccess { loaded ->
                if (!read.accept(revision, loaded)) return@onSuccess
                if (refreshFailed) notice = null
                refreshFailed = false
                val pending = loaded.pendingInvitations.associateBy { it.invitationId }
                selectedLegsByInvite.keys.toList().forEach { id ->
                    val legs = pending[id]?.legs?.map { it.flightId }?.toSet()
                    if (legs == null) selectedLegsByInvite.remove(id)
                    else selectedLegsByInvite[id] = selectedLegsByInvite.getValue(id).intersect(legs)
                }
                if (loaded.followingFlights.none { !it.revoked && it.participantId == expandedAlertsId }) expandedAlertsId = null
                ok = true
                if (awaitingApproval && loaded.pendingInvitations.isNotEmpty()) awaitingApproval = false
            }
            .onFailure { error ->
                when (read.fail(revision, error)) {
                    FlightInboxFailure.SUPERSEDED -> return@onFailure
                    FlightInboxFailure.DENIED -> {
                        clearSelections()
                        refreshFailed = true
                        setError(strings.text(UiTextFlyTogether.ACTION_FAILED))
                    }
                    FlightInboxFailure.RETAINED -> {
                        // A transport outage is not a denial: retain the same-account last successful read.
                        val offline = OfflineMode.disconnected.value || OfflineMode.unreachable.value
                        refreshFailed = true
                        if (!offline) setError(strings.text(UiTextFlyTogether.ACTION_FAILED))
                    }
                }
            }
        return ok
    }

    val disconnected by OfflineMode.disconnected.collectAsState()
    LaunchedEffect(api, disconnected) {
        if (!disconnected) refresh()
    }

    LaunchedEffect(fgSignal) {
        if (fgSignal != initialFg) {
            inForeground = true
            if (!disconnected) refresh()
        }
    }

    LaunchedEffect(bgSignal) {
        if (bgSignal != initialBg) inForeground = false
    }

    LaunchedEffect(api, disconnected, inForeground, awaitingApproval, inbox?.followingFlights?.any { !it.revoked }) {
        if (disconnected || !inForeground || awaitingApproval || inbox?.followingFlights?.none { !it.revoked } != false) return@LaunchedEffect
        var retry = 60_000L
        while (true) {
            delay(retry)
            retry = if (refresh()) 60_000L else (retry * 2).coerceAtMost(300_000L)
        }
    }

    LaunchedEffect(disconnected, awaitingApproval, showCodePanel) {
        if (disconnected || !awaitingApproval || !showCodePanel) return@LaunchedEffect
        var backoffMs = 4000L
        repeat(60) {
            if (!awaitingApproval || !showCodePanel) return@LaunchedEffect
            delay(backoffMs)
            val ok = refresh()
            backoffMs = if (ok) 4000L else (backoffMs * 2L).coerceAtMost(15_000L)
        }
        awaitingApproval = false
    }

    val data = inbox
    val hasItems = data != null && (
        data.pendingInvitations.isNotEmpty() ||
            data.followingFlights.isNotEmpty() ||
            data.hostJoinRequests.isNotEmpty() || data.recurringShares.isNotEmpty()
        )

    Column(
        modifier = modifier.fillMaxWidth().testTag("fly-flights-section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        notice?.let { msg ->
            Text(
                msg,
                style = MaterialTheme.typography.bodySmall,
                color = if (noticeIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("fly-inbox-notice"),
            )
        }

        if (refreshFailed && !disconnected) TextButton(
            onClick = { scope.launch { refresh() } },
            modifier = Modifier.heightIn(min = 48.dp).testTag("fly-inbox-retry"),
        ) { Text(strings.text(UiText.STATE_RETRY)) }

        if (!showCodePanel) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = {
                        showCodePanel = true
                    },
                    modifier = Modifier.heightIn(min = 44.dp).testTag("fly-open-join-code"),
                ) {
                    Text(strings.text(UiTextFlyTogether.INBOX_JOIN_BY_CODE))
                }
            }
        }

        if (showCodePanel) {
            JoinByCodeAndNearbyPanel(
                api = api,
                strings = strings,
                onDone = {
                    showCodePanel = false
                    awaitingApproval = false
                },
                onJoinedOrPending = {
                    awaitingApproval = true
                    scope.launch { refresh() }
                },
            )
        }

        if (!hasItems) return@Column

        data.recurringShares.forEach { share ->
            val incoming = share.direction == "INCOMING"
            fun change(target: String) {
                if (busyId != null) return
                busyId = share.shareId
                scope.launch {
                    runShareCall { api.updateRecurringStatus(share.shareId, target) }
                        .onSuccess { refresh() }
                        .onFailure { actionFailed(it) }
                    busyId = null
                }
            }
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth().padding(16.dp).testTag("fly-recurring-${share.shareId}")) {
                    val stateLabel = when (share.status) {
                        "ACTIVE" -> UiTextFlyTogether.ACTIVE
                        "PAUSED" -> UiTextFlyTogether.PAUSED
                        else -> UiTextFlyTogether.WAITING
                    }
                    Text(strings.text(stateLabel), style = MaterialTheme.typography.labelMedium)
                    Text(
                        strings.text(if (incoming) UiTextFlyTogether.INCOMING else UiTextFlyTogether.OUTGOING, share.peerDisplayName),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    FlowRow {
                        if (share.status == "PENDING" && incoming) {
                            Button(onClick = { change("ACTIVE") }, enabled = busyId == null) {
                                Text(strings.text(UiTextFlyTogether.INBOX_APPROVE))
                            }
                        }
                        if (share.status == "ACTIVE") TextButton(onClick = { change("PAUSED") }, enabled = busyId == null) {
                            Text(strings.text(UiTextFlyTogether.RECURRING_PAUSE))
                        }
                        if (share.canResume) TextButton(onClick = { change("ACTIVE") }, enabled = busyId == null) {
                            Text(strings.text(UiTextFlyTogether.RECURRING_RESUME))
                        }
                        TextButton(onClick = { change("REVOKED") }, enabled = busyId == null) {
                            Text(strings.text(if (share.status == "PENDING" && incoming) UiTextFlyTogether.INBOX_REJECT else UiTextFlyTogether.RECURRING_REVOKE))
                        }
                    }
                }
            }
        }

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
                        TextButton(
                            enabled = busyId != req.requestId,
                            onClick = {
                                busyId = req.requestId
                                scope.launch {
                                    runShareCall { api.decideJoinRequest(req.requestId, false) }
                                        .onSuccess { notice = null; refresh() }
                                        .onFailure { actionFailed(it) }
                                    busyId = null
                                }
                            },
                        ) { Text(strings.text(UiTextFlyTogether.INBOX_REJECT)) }
                        Button(
                            enabled = busyId != req.requestId,
                            onClick = {
                                busyId = req.requestId
                                scope.launch {
                                    runShareCall { api.decideJoinRequest(req.requestId, true) }
                                        .onSuccess { notice = null; refresh() }
                                        .onFailure { actionFailed(it) }
                                    busyId = null
                                }
                            },
                        ) { Text(strings.text(UiTextFlyTogether.INBOX_APPROVE)) }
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
                val chosenLegs = selectedLegsByInvite[inv.invitationId] ?: inv.legs.map { it.flightId }.toSet()
                val canRespond = busyId != inv.invitationId && chosenLegs.isNotEmpty()
                FlightSharePreviewCard(
                    leg = leg,
                    strings = strings,
                    humanContext = inv.senderDisplayName,
                    statusKind = inv.statusKind,
                    modifier = Modifier.testTag("fly-invitation-${inv.invitationId}"),
                    footer = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (inv.legs.size > 1) {
                                Text(
                                    strings.text(UiTextFlyTogether.LEGS_SELECT_HINT),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                inv.legs.forEach { item ->
                                    val checked = item.flightId in chosenLegs
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val next = if (checked) chosenLegs - item.flightId else chosenLegs + item.flightId
                                                selectedLegsByInvite[inv.invitationId] = next
                                            }
                                            .testTag("fly-invite-leg-${item.originIata}-${item.destinationIata}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { on ->
                                                selectedLegsByInvite[inv.invitationId] = if (on) chosenLegs + item.flightId else chosenLegs - item.flightId
                                            },
                                        )
                                        Text(
                                            "${item.originIata} → ${item.destinationIata} · ${item.flightNumber}",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                            val joinAction: @Composable (Modifier) -> Unit = { btnMod ->
                                Button(
                                    enabled = canRespond,
                                    onClick = {
                                        busyId = inv.invitationId
                                        scope.launch {
                                            runShareCall {
                                                api.respondInvitation(
                                                    inv.invitationId,
                                                    RespondFlightInvitationRequestDto("CO_TRAVELLER", chosenLegs.toList(), Uuid.random().toString()),
                                                )
                                            }.onSuccess {
                                                notice = null
                                                selectedLegsByInvite.remove(inv.invitationId)
                                                refresh()
                                                onFlightsChanged()
                                            }.onFailure { actionFailed(it) }
                                            busyId = null
                                        }
                                    },
                                    modifier = btnMod.heightIn(min = 48.dp).testTag("fly-invite-join"),
                                ) {
                                    Text(strings.text(if (isMatch) UiTextFlyTogether.INBOX_MATCH_LINK else UiTextFlyTogether.INBOX_JOIN), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            val followAction: @Composable (Modifier) -> Unit = { btnMod ->
                                OutlinedButton(
                                    enabled = canRespond,
                                    onClick = {
                                        busyId = inv.invitationId
                                        scope.launch {
                                            runShareCall {
                                                api.respondInvitation(
                                                    inv.invitationId,
                                                    RespondFlightInvitationRequestDto("FOLLOWER", chosenLegs.toList(), Uuid.random().toString()),
                                                )
                                            }.onSuccess {
                                                notice = null
                                                selectedLegsByInvite.remove(inv.invitationId)
                                                refresh()
                                            }.onFailure { actionFailed(it) }
                                            busyId = null
                                        }
                                    },
                                    modifier = btnMod.heightIn(min = 48.dp).testTag("fly-invite-follow"),
                                ) {
                                    Text(strings.text(UiTextFlyTogether.INBOX_FOLLOW), maxLines = 1)
                                }
                            }
                            if (isMatch) {
                                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    joinAction(Modifier.fillMaxWidth())
                                    followAction(Modifier.fillMaxWidth())
                                }
                            } else {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    joinAction(Modifier.weight(1f))
                                    followAction(Modifier.weight(1f))
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    enabled = busyId != inv.invitationId,
                                    onClick = {
                                        busyId = inv.invitationId
                                        scope.launch {
                                            runShareCall {
                                                api.respondInvitation(inv.invitationId, RespondFlightInvitationRequestDto("DECLINE", emptyList(), Uuid.random().toString()))
                                            }.onSuccess {
                                                notice = null
                                                selectedLegsByInvite.remove(inv.invitationId)
                                                refresh()
                                            }.onFailure { actionFailed(it) }
                                            busyId = null
                                        }
                                    },
                                    modifier = Modifier.testTag("fly-invite-dismiss"),
                                ) { Text(strings.text(UiTextFlyTogether.INBOX_DISMISS)) }
                                TextButton(
                                    enabled = busyId != inv.invitationId,
                                    onClick = {
                                        busyId = inv.invitationId
                                        scope.launch {
                                            runShareCall { api.blockPeer(inv.senderUserId) }
                                                .onSuccess { notice = null; refresh() }
                                                .onFailure { actionFailed(it) }
                                            busyId = null
                                        }
                                    },
                                ) {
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
                    val leg = card.status.activeLegId?.let { aid ->
                        card.legs.firstOrNull { it.flightId == aid }
                    } ?: card.legs.first()
                    val otherLegs = card.legs.filter { it.flightId != leg.flightId }
                    FlightSharePreviewCard(
                        leg = leg,
                        strings = strings,
                        humanContext = card.travellerDisplayName,
                        statusSnapshot = card.status,
                        modifier = Modifier.testTag("fly-following-card-${card.participantId}"),
                        footer = {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (otherLegs.isNotEmpty()) {
                                    otherLegs.forEach { extra ->
                                        Text(
                                            "+ ${extra.originIata} → ${extra.destinationIata} · ${extra.flightNumber}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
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
                                        TextButton(
                                            onClick = { expandedAlertsId = if (expandedAlertsId == card.participantId) null else card.participantId },
                                            modifier = Modifier.testTag("fly-following-alerts-toggle"),
                                        ) { Text(strings.text(UiTextFlyTogether.FOLLOWING_ALERTS_DELAY)) }
                                        TextButton(
                                            enabled = busyId != card.participantId,
                                            onClick = {
                                                busyId = card.participantId
                                                scope.launch {
                                                    runShareCall { api.leaveParticipant(card.participantId) }
                                                        .onSuccess { notice = null; refresh() }
                                                        .onFailure { actionFailed(it) }
                                                    busyId = null
                                                }
                                            },
                                            modifier = Modifier.testTag("fly-following-leave"),
                                        ) { Text(strings.text(UiTextFlyTogether.FOLLOWING_LEAVE)) }
                                    }
                                }
                                if (expandedAlertsId == card.participantId) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(strings.text(UiTextFlyTogether.FOLLOWING_ALERTS_DELAY), style = MaterialTheme.typography.bodySmall)
                                        Switch(
                                            checked = card.alerts.delaysAndCancellations,
                                            onCheckedChange = { enabled ->
                                                scope.launch {
                                                    runShareCall { api.updateAlerts(card.participantId, card.alerts.copy(delaysAndCancellations = enabled)) }
                                                        .onSuccess { notice = null; refresh() }
                                                        .onFailure { actionFailed(it) }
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
                                                    runShareCall { api.updateAlerts(card.participantId, card.alerts.copy(approachingArrival = enabled)) }
                                                        .onSuccess { notice = null; refresh() }
                                                        .onFailure { actionFailed(it) }
                                                }
                                            },
                                        )
                                    }
                                    if (!card.alertsDeliveryActive) {
                                        Text(
                                            strings.text(UiTextFlyTogether.ALERTS_SAVED_NOTE),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("fly-alerts-delivery-note"),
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

@Composable
internal fun rememberInviteCount(api: FlightShareApi?, account: String, onOverview: Boolean): Int {
    val epoch = LocalAccountReadCache.current?.second?.privateReadRevocations?.collectAsState()?.value?.accountEpoch
    val disconnected by OfflineMode.disconnected.collectAsState()
    var count by remember(api, account, epoch) { mutableStateOf(0) }
    LaunchedEffect(api, account, epoch, onOverview, disconnected) {
        if (onOverview && api != null && !disconnected) count = fetchPendingFlightInviteCount(api)
    }
    return count
}

internal fun LazyListScope.pendingInvitesItem(count: Int, strings: UiStrings, openFlights: () -> Unit) {
    if (count > 0) item("fly-overview-invites") { OverviewPendingInvitesBanner(count, strings, openFlights) }
}

internal fun LazyListScope.flightSharingItem(api: FlightShareApi?, strings: UiStrings, changed: () -> Unit) {
    if (api != null) item("fly-together-flights-section") { FlightsInboxAndFollowingSection(api, strings, changed) }
}

internal suspend fun fetchPendingFlightInviteCount(api: FlightShareApi): Int =
    runShareCall { api.inbox().pendingInvitations.size }.getOrDefault(0)

/** Compact Overview contextual banner shown ONLY when there are pending flight invitations. */
@Composable
internal fun OverviewPendingInvitesBanner(
    count: Int,
    strings: UiStrings,
    onOpenFlights: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
    var visible by remember(flightId) { mutableStateOf(false) }
    var errorText by remember(flightId) { mutableStateOf<String?>(null) }
    var busy by remember(flightId) { mutableStateOf(false) }

    LaunchedEffect(flightId, api) {
        val ctx = runShareCall { api.context(flightId) }.getOrNull() ?: return@LaunchedEffect
        confirmed = !ctx.personalArrivalConfirmedAt.isNullOrBlank()
        val hasAudience = ctx.activeShares.any { it.status != "REVOKED" || it.followerCount > 0 || it.acceptedTravellerCount > 0 } ||
            ctx.participants.isNotEmpty()
        visible = confirmed || hasAudience
    }
    if (!visible) return

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (confirmed) TripventorySemanticColors.successContainer else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (confirmed) TripventorySemanticColors.success else MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag("fly-personal-arrival-card"),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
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
                            errorText = null
                            scope.launch {
                                runShareCall { api.confirmArrival(flightId, PersonalArrivalRequestDto(idempotencyKey = Uuid.random().toString())) }
                                    .onSuccess { confirmed = true }
                                    .onFailure { errorText = strings.text(UiTextFlyTogether.ACTION_FAILED) }
                                busy = false
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("fly-personal-arrival-btn"),
                    ) { Text(strings.text(UiTextFlyTogether.ARRIVAL_BUTTON)) }
                }
            }
            errorText?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
