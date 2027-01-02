package io.tripventory.compose.flight.share

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.platform.shareFlightTextAndUrl
import io.tripventory.compose.platformCopyText
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.shared.api.CreateFlightShareSessionRequestDto
import io.tripventory.shared.api.FlightShareContextDto
import io.tripventory.shared.api.FlightShareSessionDto
import io.tripventory.shared.api.FlightShareSessionMode
import io.tripventory.shared.api.HostJoinRequestDto
import io.tripventory.shared.api.MyPairingCodeDto
import io.tripventory.shared.api.NearbySessionStateDto
import io.tripventory.shared.api.SendFlightInvitationsRequestDto
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.api.ShareRecipientOptionDto
import io.tripventory.shared.api.ShareableFlightLegDto
import io.tripventory.shared.domain.FlightShareFacts
import io.tripventory.shared.domain.FlightShareText
import io.tripventory.shared.flight.share.FlightShareCardModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private enum class ShareSheetView { MAIN, QR_HOST, MANAGE, MY_CODE }

/**
 * Pure selection logic tested without Compose runtime.
 * Opening or closing the sheet creates ZERO links, sends ZERO invites, and starts ZERO radios.
 */
internal data class FlightShareSelectionState(
    val selectedUserIds: Set<String> = emptySet(),
    val selectedLegIds: Set<String> = emptySet(),
    val role: ShareParticipantRole = ShareParticipantRole.CO_TRAVELLER,
    val failedUserIds: List<String> = emptyList(),
    val lastSentInvitationIds: List<String> = emptyList(),
    val undoUntilEpochSeconds: Long? = null,
    val lastBatchIdempotencyKey: String? = null,
    val lastBatchLegIds: List<String> = emptyList(),
    val lastBatchRole: ShareParticipantRole = ShareParticipantRole.CO_TRAVELLER,
) {
    fun toggleUser(userId: String): FlightShareSelectionState = copy(
        selectedUserIds = if (userId in selectedUserIds) selectedUserIds - userId else selectedUserIds + userId,
    )

    fun toggleLeg(legId: String, primaryLegId: String): FlightShareSelectionState {
        if (legId == primaryLegId) return this
        return copy(selectedLegIds = if (legId in selectedLegIds) selectedLegIds - legId else selectedLegIds + legId)
    }

    fun isUndoWindowOpen(nowEpochSeconds: Long): Boolean {
        if (lastSentInvitationIds.isEmpty()) return false
        val deadline = undoUntilEpochSeconds ?: return true
        return nowEpochSeconds < deadline
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalUuidApi::class)
@Composable
internal fun FlightShareSheet(
    flightId: String,
    fallbackLeg: ShareableFlightLegDto,
    api: FlightShareApi,
    strings: UiStrings,
    onDismiss: () -> Unit,
) {
    val windowSize = LocalWindowInfo.current.containerSize
    if (with(LocalDensity.current) { windowSize.width.toDp() >= 720.dp }) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                modifier = Modifier.widthIn(max = 520.dp).padding(vertical = 24.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                FlightShareSheetBody(flightId, fallbackLeg, api, strings, onDismiss, Modifier.padding(top = 12.dp))
            }
        }
        return
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        FlightShareSheetBody(
            flightId = flightId,
            fallbackLeg = fallbackLeg,
            api = api,
            strings = strings,
            onDismiss = onDismiss,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalUuidApi::class)
@Composable
internal fun FlightShareSheetBody(
    flightId: String,
    fallbackLeg: ShareableFlightLegDto,
    api: FlightShareApi,
    strings: UiStrings,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val saveBinary = rememberSaveBinaryFile()
    val isDisconnected by OfflineMode.disconnected.collectAsState()
    val online = !isDisconnected

    var context by remember(flightId) { mutableStateOf<FlightShareContextDto?>(null) }
    var loading by remember(flightId) { mutableStateOf(online) }
    var view by remember(flightId) { mutableStateOf(ShareSheetView.MAIN) }
    var selection by remember(flightId) { mutableStateOf(FlightShareSelectionState(selectedLegIds = setOf(flightId))) }
    var showConnections by remember(flightId) { mutableStateOf(false) }
    var searchOpen by remember(flightId) { mutableStateOf(false) }
    var searchQuery by remember(flightId) { mutableStateOf("") }
    var pairingInput by remember(flightId) { mutableStateOf("") }
    var enteringCode by remember(flightId) { mutableStateOf(false) }
    var myCode by remember(flightId) { mutableStateOf<MyPairingCodeDto?>(null) }
    var qrSession by remember(flightId) { mutableStateOf<FlightShareSessionDto?>(null) }
    var nearbyState by remember(flightId) { mutableStateOf<NearbySessionStateDto?>(null) }
    var liveStatus by remember(flightId) { mutableStateOf("ACTIVE") }
    var liveAcceptedCount by remember(flightId) { mutableIntStateOf(0) }
    var liveJoinRequests by remember(flightId) { mutableStateOf<List<HostJoinRequestDto>>(emptyList()) }
    var lastBatchNotice by remember(flightId) { mutableStateOf<String?>(null) }
    var notice by remember(flightId) { mutableStateOf<String?>(null) }
    var noticeIsError by remember(flightId) { mutableStateOf(false) }
    var busy by remember(flightId) { mutableStateOf(false) }
    val resolvedExtras = remember(flightId) { mutableStateListOf<ShareRecipientOptionDto>() }

    fun setNotice(text: String, isError: Boolean) {
        notice = text
        noticeIsError = isError
    }

    suspend fun reloadContext() {
        runShareCall { api.context(flightId) }
            .onSuccess { loaded ->
                context = loaded
                myCode = loaded.myPairingCode
            }
            .onFailure {
                if (context == null) setNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true)
            }
        loading = false
    }

    suspend fun stopNearbySession(sessionId: String) {
        nearbyState = null
        runShareCall { api.stopNearby(sessionId) }
    }

    suspend fun refreshSessionLive(sessionId: String): Boolean {
        var ok = false
        runShareCall { api.sessionLive(sessionId) }
            .onSuccess { live ->
                if (qrSession?.sessionId == sessionId) {
                    liveStatus = live.status
                    liveAcceptedCount = live.acceptedCount
                    liveJoinRequests = live.pendingJoinRequests
                }
                ok = true
            }
        return ok
    }

    LaunchedEffect(flightId, online) {
        if (online) reloadContext() else loading = false
    }

    // Live polling while the QR host screen is visible, with exponential backoff and stale-response guard.
    LaunchedEffect(qrSession?.sessionId, view, online) {
        val activeId = qrSession?.sessionId ?: return@LaunchedEffect
        if (view != ShareSheetView.QR_HOST || !online) return@LaunchedEffect
        var backoffMs = 2500L
        while (view == ShareSheetView.QR_HOST && qrSession?.sessionId == activeId) {
            val ok = refreshSessionLive(activeId)
            backoffMs = if (ok) 2500L else (backoffMs * 2L).coerceAtMost(15_000L)
            delay(backoffMs)
        }
    }

    // Hide the Undo CTA automatically once the server-provided undo window expires.
    LaunchedEffect(selection.undoUntilEpochSeconds, selection.lastSentInvitationIds) {
        val deadline = selection.undoUntilEpochSeconds ?: return@LaunchedEffect
        if (selection.lastSentInvitationIds.isEmpty()) return@LaunchedEffect
        while (Clock.System.now().epochSeconds < deadline) {
            delay(1000L)
        }
        selection = selection.copy(lastSentInvitationIds = emptyList(), undoUntilEpochSeconds = null)
    }

    // Ensure Nearby stops on the backend when the sheet leaves composition while advertising.
    DisposableEffect(Unit) {
        onDispose {
            val activeId = qrSession?.sessionId
            if (activeId != null && nearbyState?.active == true) {
                scope.launch { runShareCall { api.stopNearby(activeId) } }
            }
        }
    }

    val primaryLeg = context?.primaryLeg ?: fallbackLeg
    val journeyLegs = context?.journeyLegs.orEmpty().filter { it.flightId != primaryLeg.flightId }
    val allPeople = remember(context, resolvedExtras.size) {
        val base = context?.recentPeople.orEmpty()
        (resolvedExtras + base).distinctBy { it.userId }
    }
    val filteredPeople = if (searchQuery.isBlank()) allPeople else {
        allPeople.filter { it.displayName.contains(searchQuery.trim(), ignoreCase = true) }
    }
    val hasSharedContent = (context?.activeShares?.isNotEmpty() == true) ||
        (context?.pendingJoinRequests?.isNotEmpty() == true) ||
        (context?.pendingSentInvitations?.isNotEmpty() == true) ||
        (context?.participants?.isNotEmpty() == true)

    fun sendBatch(
        recipientIds: List<String>,
        legIds: List<String> = selection.selectedLegIds.toList().ifEmpty { listOf(flightId) },
        retryKey: String? = null,
        retryRole: ShareParticipantRole? = null,
    ) {
        if (recipientIds.isEmpty() || busy) return
        busy = true
        val batchKey = retryKey ?: Uuid.random().toString()
        val effectiveRole = retryRole ?: selection.role
        scope.launch {
            val req = SendFlightInvitationsRequestDto(
                recipientUserIds = recipientIds,
                flightIds = legIds,
                role = effectiveRole,
                idempotencyKey = batchKey,
                delayedUndoSeconds = 10,
            )
            runShareCall { api.sendInvitations(flightId, req) }
                .onSuccess { res ->
                    val sent = res.outcomes.filter { it.status == "SENT" }
                    val failed = res.outcomes.filter { it.status == "FAILED" }
                    val undoEpoch = res.undoUntilUtc?.let { runCatching { Instant.parse(it).epochSeconds }.getOrNull() }
                    selection = selection.copy(
                        selectedUserIds = emptySet(),
                        failedUserIds = failed.map { it.recipientUserId },
                        lastSentInvitationIds = sent.mapNotNull { it.invitationId },
                        undoUntilEpochSeconds = if (sent.isNotEmpty()) undoEpoch else null,
                        lastBatchIdempotencyKey = if (failed.isNotEmpty()) batchKey else null,
                        lastBatchLegIds = if (failed.isNotEmpty()) legIds else emptyList(),
                        lastBatchRole = effectiveRole,
                    )
                    val skipped = res.outcomes.size - sent.size
                    val summary = strings.text(UiTextFlyTogether.RESULT, sent.size, skipped)
                    lastBatchNotice = summary
                    setNotice(summary, skipped != 0)
                    reloadContext()
                }
                .onFailure {
                    setNotice(strings.text(if (!online) UiTextFlyTogether.OFFLINE_NOTE else UiTextFlyTogether.ACTION_FAILED), true)
                }
            busy = false
        }
    }

    fun openQr(startNearbyImmediately: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val legs = selection.selectedLegIds.toList().ifEmpty { listOf(flightId) }
            runShareCall {
                api.createSession(flightId, CreateFlightShareSessionRequestDto(FlightShareSessionMode.QR_SESSION, legs))
            }.onSuccess { session ->
                qrSession = session
                liveStatus = session.status
                liveAcceptedCount = session.acceptedCount
                liveJoinRequests = emptyList()
                nearbyState = null
                view = ShareSheetView.QR_HOST
                if (startNearbyImmediately) {
                    runShareCall { api.startNearby(session.sessionId) }
                        .onSuccess { nearbyState = it }
                        .onFailure { setNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                }
            }.onFailure {
                setNotice(strings.text(if (!online) UiTextFlyTogether.OFFLINE_NOTE else UiTextFlyTogether.ACTION_FAILED), true)
            }
            busy = false
        }
    }

    fun clearQrState() {
        qrSession = null
        nearbyState = null
        liveJoinRequests = emptyList()
        liveAcceptedCount = 0
        liveStatus = "ACTIVE"
    }

    fun shareExternalLink(copyOnly: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val legs = selection.selectedLegIds.toList().ifEmpty { listOf(flightId) }
            // Always create a dedicated PUBLIC_LINK for the current leg selection (never reuse qrSession).
            val session = runShareCall {
                api.createSession(flightId, CreateFlightShareSessionRequestDto(FlightShareSessionMode.PUBLIC_LINK, legs))
            }.getOrNull()
            if (session != null && !session.shareUrl.isNullOrBlank()) {
                val url = session.shareUrl!!
                val text = FlightShareCardModel.messengerFallbackText(
                    languageCode = strings.language.code,
                    originCityOrIata = primaryLeg.originCity ?: primaryLeg.originIata,
                    destinationCityOrIata = primaryLeg.destinationCity ?: primaryLeg.destinationIata,
                    shareUrl = null,
                )
                if (copyOnly) {
                    platformCopyText(url)
                    setNotice(strings.text(UiTextFlyTogether.LINK_COPIED), false)
                } else {
                    if (!shareFlightTextAndUrl("${primaryLeg.originIata} → ${primaryLeg.destinationIata}", text, url)) {
                        platformCopyText("$text\n$url")
                        setNotice(strings.text(UiTextFlyTogether.LINK_COPIED), false)
                    }
                }
                reloadContext()
            } else {
                val safeText = FlightShareText.build(
                    FlightShareFacts(
                        flightId = primaryLeg.flightId,
                        flightNumber = primaryLeg.flightNumber,
                        originIata = primaryLeg.originIata,
                        destinationIata = primaryLeg.destinationIata,
                        originName = primaryLeg.originCity,
                        destinationName = primaryLeg.destinationCity,
                        departureLocal = primaryLeg.scheduledDepartureLocal.orEmpty(),
                        arrivalLocal = primaryLeg.scheduledArrivalLocal.orEmpty(),
                        departureInstantUtc = primaryLeg.scheduledDepartureUtc.orEmpty(),
                        arrivalInstantUtc = primaryLeg.scheduledArrivalUtc.orEmpty(),
                        bookingCode = null,
                    ),
                )
                platformCopyText(safeText)
                val msgKey = when {
                    !online -> UiTextFlyTogether.OFFLINE_NOTE
                    session != null && session.shareUrl.isNullOrBlank() -> UiTextFlyTogether.WEB_LINK_UNCONFIGURED
                    else -> UiTextFlyTogether.ACTION_FAILED
                }
                setNotice(strings.text(msgKey), true)
            }
            busy = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 520.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
            .testTag("fly-share-sheet"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (view != ShareSheetView.MAIN) {
                    IconButton(
                        onClick = {
                            if (view == ShareSheetView.QR_HOST && nearbyState?.active == true) {
                                qrSession?.sessionId?.let { id -> scope.launch { stopNearbySession(id) } }
                            }
                            view = ShareSheetView.MAIN
                        },
                        modifier = Modifier.testTag("fly-sheet-back"),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.text(UiTextFlyTogether.CLOSE))
                    }
                }
                Text(
                    when (view) {
                        ShareSheetView.QR_HOST -> strings.text(UiTextFlyTogether.QR_TITLE)
                        ShareSheetView.MANAGE -> strings.text(UiTextFlyTogether.MANAGE)
                        ShareSheetView.MY_CODE -> strings.text(if (enteringCode) UiTextFlyTogether.INVITE_BY_CODE else UiTextFlyTogether.MY_CODE)
                        ShareSheetView.MAIN -> strings.text(UiTextFlyTogether.SHEET_TITLE)
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            IconButton(
                onClick = {
                    if (nearbyState?.active == true) {
                        qrSession?.sessionId?.let { id -> scope.launch { stopNearbySession(id) } }
                    }
                    onDismiss()
                },
                modifier = Modifier.testTag("fly-sheet-close"),
            ) {
                Icon(Icons.Filled.Close, contentDescription = strings.text(UiTextFlyTogether.CLOSE))
            }
        }

        if (!online) {
            Text(
                strings.text(UiTextFlyTogether.OFFLINE_NOTE),
                style = MaterialTheme.typography.bodySmall,
                color = TripventorySemanticColors.warning,
                modifier = Modifier.testTag("fly-offline-note"),
            )
        }

        if (loading) {
            Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp))
            }
            return@Column
        }

        val undoOpen = selection.isUndoWindowOpen(Clock.System.now().epochSeconds)
        val showInlineSentUndo = view == ShareSheetView.MAIN && undoOpen && notice == lastBatchNotice

        when (view) {
            ShareSheetView.QR_HOST -> {
                val active = qrSession
                if (active != null) {
                    FlightQrHostPanel(
                        session = active,
                        strings = strings,
                        liveStatus = liveStatus,
                        liveAcceptedCount = liveAcceptedCount,
                        liveJoinRequests = liveJoinRequests,
                        busy = busy,
                        onDecideJoinRequest = { reqId, approve ->
                            busy = true
                            scope.launch {
                                runShareCall { api.decideJoinRequest(reqId, approve) }
                                    .onSuccess {
                                        refreshSessionLive(active.sessionId)
                                        reloadContext()
                                    }
                                    .onFailure { setNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                                busy = false
                            }
                        },
                        onRenew = {
                            busy = true
                            scope.launch {
                                runShareCall { api.renewSession(active.sessionId) }
                                    .onSuccess { renewed ->
                                        qrSession = renewed
                                        liveStatus = renewed.status
                                        liveAcceptedCount = renewed.acceptedCount
                                        nearbyState = renewed.nearby
                                    }
                                    .onFailure { setNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                                busy = false
                            }
                        },
                        onEnd = {
                            busy = true
                            scope.launch {
                                runShareCall { api.closeAdmissions(active.sessionId) }
                                    .onSuccess {
                                        if (nearbyState?.active == true) stopNearbySession(active.sessionId)
                                        clearQrState()
                                        view = ShareSheetView.MAIN
                                        reloadContext()
                                    }
                                    .onFailure { setNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                                busy = false
                            }
                        },
                        onStartNearby = {
                            busy = true
                            scope.launch {
                                runShareCall { api.startNearby(active.sessionId) }
                                    .onSuccess { nearbyState = it }
                                    .onFailure { setNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                                busy = false
                            }
                        },
                    )
                    nearbyState?.takeIf { it.active }?.let { nb ->
                        NearbyHostBadgeCard(
                            nearby = nb,
                            strings = strings,
                            onRestart = {
                                scope.launch {
                                    runShareCall { api.startNearby(active.sessionId) }
                                        .onSuccess { nearbyState = it }
                                        .onFailure { setNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                                }
                            },
                            onStop = {
                                scope.launch { stopNearbySession(active.sessionId) }
                            },
                        )
                    }
                }
            }

            ShareSheetView.MY_CODE -> FlightShareMyCodePanel(
                api = api,
                strings = strings,
                scope = scope,
                myCode = myCode,
                enteringCode = enteringCode,
                pairingInput = pairingInput,
                busy = busy,
                onMyCodeChanged = { myCode = it },
                onPairingInputChanged = { pairingInput = it },
                onBusyChanged = { busy = it },
                onPeerResolved = { peer ->
                    resolvedExtras.add(0, peer)
                    selection = selection.toggleUser(peer.userId)
                    pairingInput = ""
                    view = ShareSheetView.MAIN
                },
                onNotice = ::setNotice,
            )

            ShareSheetView.MANAGE -> FlightShareManagePanel(
                ctx = context,
                primaryLeg = primaryLeg,
                api = api,
                strings = strings,
                scope = scope,
                busy = busy,
                onBusyChanged = { busy = it },
                onReload = ::reloadContext,
                onNotice = ::setNotice,
                saveBinary = saveBinary,
                onSessionRevoked = { revokedId ->
                    if (qrSession?.sessionId == revokedId) clearQrState()
                },
            )

            ShareSheetView.MAIN -> {
                FlightSharePreviewCard(
                    leg = primaryLeg,
                    strings = strings,
                    companions = context?.confirmedCompanions.orEmpty(),
                    footer = if (journeyLegs.isNotEmpty()) {
                        {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = { showConnections = !showConnections }, modifier = Modifier.testTag("fly-toggle-legs")) {
                                    Text(strings.text(UiTextFlyTogether.ADD_CONNECTIONS))
                                }
                                if (showConnections) {
                                    journeyLegs.forEach { leg ->
                                        val picked = leg.flightId in selection.selectedLegIds
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (picked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selection = selection.toggleLeg(leg.flightId, primaryLeg.flightId)
                                                    clearQrState()
                                                }
                                                .testTag("fly-leg-${leg.originIata}-${leg.destinationIata}"),
                                        ) {
                                            Row(
                                                Modifier.padding(10.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text("${leg.originIata} → ${leg.destinationIata} · ${leg.flightNumber}", style = MaterialTheme.typography.labelLarge)
                                                if (leg.isReturn) Text(strings.text(UiTextFlyTogether.LEG_RETURN), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else null,
                )

                context?.repeatSuggestion?.takeIf { online }?.let { repeat ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth().testTag("fly-repeat-card"),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        strings.text(UiTextFlyTogether.REPEAT_ACTION, repeat.recipients.size),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Text(
                                        strings.text(UiTextFlyTogether.REPEAT_CONTEXT, repeat.destinationCity),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                    )
                                }
                                Row {
                                    repeat.recipients.take(3).forEachIndexed { i, r ->
                                        CompanionAvatarCircle(r.initials, r.avatarColorKey, size = 28.dp, borderColor = MaterialTheme.colorScheme.primaryContainer)
                                        if (i < 2) Spacer(Modifier.width(2.dp))
                                    }
                                    if (repeat.recipients.size > 3) Text(
                                        "+${repeat.recipients.size - 3}", modifier = Modifier.padding(4.dp),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(
                                    onClick = { selection = selection.copy(role = ShareParticipantRole.CO_TRAVELLER, selectedUserIds = repeat.recipients.map { it.userId }.toSet()) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-repeat-edit"),
                                ) { Text(strings.text(UiTextFlyTogether.REPEAT_EDIT), color = MaterialTheme.colorScheme.onPrimaryContainer) }
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        if (repeat.ambiguous) {
                                            selection = selection.copy(role = ShareParticipantRole.CO_TRAVELLER, selectedUserIds = repeat.recipients.map { it.userId }.toSet())
                                        } else {
                                            sendBatch(repeat.recipients.map { it.userId }, retryRole = ShareParticipantRole.CO_TRAVELLER)
                                        }
                                    },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-repeat-send"),
                                ) { Text(strings.text(UiTextFlyTogether.REPEAT_ACTION, repeat.recipients.size), maxLines = 1) }
                            }
                        }
                    }
                }

                val hasRecent = allPeople.isNotEmpty()
                val nearbySupported = remember { io.tripventory.compose.platform.flightNearbySupported() }
                val qrNearbyRow: @Composable () -> Unit = {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(
                            enabled = online && !busy,
                            onClick = { openQr(startNearbyImmediately = false) },
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("fly-action-show-qr"),
                        ) {
                            MiniQrGlyph(Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.text(UiTextFlyTogether.SHOW_QR), maxLines = 1)
                        }
                        if (nearbySupported) {
                            FilledTonalButton(
                                enabled = online && !busy,
                                onClick = { openQr(startNearbyImmediately = true) },
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("fly-action-nearby"),
                            ) {
                                MiniNearbyGlyph(Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.text(UiTextFlyTogether.NEARBY), maxLines = 1)
                            }
                        }
                    }
                }
                val enterCode: () -> Unit = {
                    enteringCode = true
                    view = ShareSheetView.MY_CODE
                }
                val openCodePanel: () -> Unit = {
                    enteringCode = false
                    scope.launch {
                        runShareCall { api.myPairingCode() }
                            .onSuccess { myCode = it }
                            .onFailure { setNotice(strings.text(UiTextFlyTogether.ACTION_FAILED), true) }
                    }
                    view = ShareSheetView.MY_CODE
                }

                if (!hasRecent) {
                    qrNearbyRow()
                    if (online) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = !busy,
                                onClick = enterCode,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-action-invite-by-code"),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.text(UiTextFlyTogether.INVITE_BY_CODE), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            TextButton(
                                enabled = !busy,
                                onClick = openCodePanel,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("fly-action-my-code"),
                            ) { Text(strings.text(UiTextFlyTogether.MY_CODE), maxLines = 1) }
                        }
                    }
                }

                if (online && hasRecent) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(strings.text(UiTextFlyTogether.PEOPLE_TITLE), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { searchOpen = !searchOpen }) {
                                Text(strings.text(UiTextFlyTogether.PEOPLE_SEARCH_HINT))
                            }
                            TextButton(
                                onClick = openCodePanel,
                                modifier = Modifier.testTag("fly-action-my-code"),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(strings.text(UiTextFlyTogether.MY_CODE))
                            }
                        }
                    }
                    if (searchOpen) {
                        TextButton(onClick = enterCode, modifier = Modifier.testTag("fly-action-invite-by-code")) {
                            Text(strings.text(UiTextFlyTogether.INVITE_BY_CODE))
                        }
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text(strings.text(UiTextFlyTogether.PEOPLE_SEARCH_HINT)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (filteredPeople.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            filteredPeople.forEach { person ->
                                val isSelected = person.userId in selection.selectedUserIds
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .widthIn(min = 56.dp, max = 72.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable(enabled = !person.alreadyInvited) {
                                            selection = selection.toggleUser(person.userId)
                                        }
                                        .padding(4.dp)
                                        .semantics { selected = isSelected }
                                        .testTag("fly-person-${person.userId}"),
                                ) {
                                    Box(
                                        Modifier
                                            .size(48.dp)
                                            .border(
                                                width = if (isSelected) 2.5.dp else 0.dp,
                                                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                                shape = CircleShape,
                                            )
                                            .padding(if (isSelected) 3.dp else 0.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CompanionAvatarCircle(person.initials, person.avatarColorKey, size = 44.dp)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        person.displayName,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }

                if (selection.selectedUserIds.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(ShareParticipantRole.CO_TRAVELLER, ShareParticipantRole.FOLLOWER).forEach { role ->
                            val active = selection.role == role
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.clickable { selection = selection.copy(role = role) },
                            ) {
                                Text(
                                    strings.text(if (role == ShareParticipantRole.CO_TRAVELLER) UiTextFlyTogether.ROLE_TRAVELLER else UiTextFlyTogether.ROLE_FOLLOWER),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                    Button(
                        enabled = !busy,
                        onClick = { sendBatch(selection.selectedUserIds.toList()) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("fly-send-selected"),
                    ) {
                        Text(strings.text(UiTextFlyTogether.SEND_COUNT, selection.selectedUserIds.size), fontWeight = FontWeight.Bold)
                    }
                }

                if (hasRecent) qrNearbyRow()

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { shareExternalLink(copyOnly = false) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-action-share-via"),
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.text(if (online) UiTextFlyTogether.SHARE_VIA else UiTextFlyTogether.COPY_SAFE_TEXT), maxLines = 1)
                    }
                    if (online) {
                        OutlinedButton(
                            enabled = !busy,
                            onClick = { shareExternalLink(copyOnly = true) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-action-copy-link"),
                        ) { Text(strings.text(UiTextFlyTogether.COPY_LINK), maxLines = 1) }
                    }
                }

                if (selection.failedUserIds.isNotEmpty()) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            sendBatch(
                                recipientIds = selection.failedUserIds,
                                legIds = selection.lastBatchLegIds.ifEmpty { listOf(flightId) },
                                retryKey = selection.lastBatchIdempotencyKey,
                                retryRole = selection.lastBatchRole,
                            )
                        },
                        modifier = Modifier.testTag("fly-retry-failed"),
                    ) { Text(strings.text(UiTextFlyTogether.SEND_RETRY)) }
                }

                if (undoOpen) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                lastBatchNotice ?: strings.text(UiTextFlyTogether.SEND_SUCCESS),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    val ids = selection.lastSentInvitationIds
                                    busy = true
                                    scope.launch {
                                        var withdrawn = 0
                                        var alreadyAccepted = 0
                                        val failedIds = mutableListOf<String>()
                                        ids.forEach { id ->
                                            runShareCall { api.withdrawInvitation(id) }
                                                .onSuccess { res ->
                                                    when (res.status) {
                                                        "WITHDRAWN" -> withdrawn++
                                                        "ALREADY_ACCEPTED" -> alreadyAccepted++
                                                        else -> Unit
                                                    }
                                                }
                                                .onFailure { failedIds += id }
                                        }
                                        selection = selection.copy(
                                            lastSentInvitationIds = failedIds,
                                            undoUntilEpochSeconds = if (failedIds.isEmpty()) null else selection.undoUntilEpochSeconds,
                                        )
                                        when {
                                            failedIds.isNotEmpty() -> setNotice(strings.text(UiTextFlyTogether.UNDO_PARTIAL, withdrawn, failedIds.size), true)
                                            alreadyAccepted > 0 -> setNotice(strings.text(UiTextFlyTogether.UNDO_ALREADY_ACCEPTED), true)
                                            else -> setNotice(strings.text(UiTextFlyTogether.UNDONE), false)
                                        }
                                        reloadContext()
                                        busy = false
                                    }
                                },
                                modifier = Modifier.testTag("fly-undo-send"),
                            ) { Text(strings.text(UiTextFlyTogether.UNDO)) }
                        }
                    }
                }

                if (hasSharedContent || hasRecent) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    TextButton(
                        onClick = { view = ShareSheetView.MANAGE },
                        modifier = Modifier.align(Alignment.CenterHorizontally).testTag("fly-action-manage"),
                    ) { Text(strings.text(UiTextFlyTogether.MANAGE)) }
                }
            }
        }

        if (!showInlineSentUndo) {
            notice?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (noticeIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().testTag("fly-sheet-notice"),
                )
            }
        }
    }
}

@Composable
private fun MiniQrGlyph(modifier: Modifier = Modifier) {
    val tint = androidx.compose.material3.LocalContentColor.current
    androidx.compose.foundation.Canvas(modifier) {
        val u = size.minDimension / 7f
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = u * 0.8f)
        drawRect(tint, topLeft = androidx.compose.ui.geometry.Offset(u * 0.4f, u * 0.4f), size = androidx.compose.ui.geometry.Size(u * 2.4f, u * 2.4f), style = stroke)
        drawRect(tint, topLeft = androidx.compose.ui.geometry.Offset(u * 4.2f, u * 0.4f), size = androidx.compose.ui.geometry.Size(u * 2.4f, u * 2.4f), style = stroke)
        drawRect(tint, topLeft = androidx.compose.ui.geometry.Offset(u * 0.4f, u * 4.2f), size = androidx.compose.ui.geometry.Size(u * 2.4f, u * 2.4f), style = stroke)
        drawRect(tint, topLeft = androidx.compose.ui.geometry.Offset(u * 4.2f, u * 4.2f), size = androidx.compose.ui.geometry.Size(u * 1.1f, u * 1.1f))
        drawRect(tint, topLeft = androidx.compose.ui.geometry.Offset(u * 5.5f, u * 5.5f), size = androidx.compose.ui.geometry.Size(u * 1.1f, u * 1.1f))
    }
}

@Composable
private fun MiniNearbyGlyph(modifier: Modifier = Modifier) {
    val tint = androidx.compose.material3.LocalContentColor.current
    androidx.compose.foundation.Canvas(modifier) {
        val c = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.45f
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = size.minDimension * 0.1f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(tint, radius = r * 0.22f, center = c)
        drawArc(tint, startAngle = -45f, sweepAngle = 90f, useCenter = false, topLeft = androidx.compose.ui.geometry.Offset(c.x - r * 0.58f, c.y - r * 0.58f), size = androidx.compose.ui.geometry.Size(r * 1.16f, r * 1.16f), style = stroke)
        drawArc(tint, startAngle = 135f, sweepAngle = 90f, useCenter = false, topLeft = androidx.compose.ui.geometry.Offset(c.x - r * 0.58f, c.y - r * 0.58f), size = androidx.compose.ui.geometry.Size(r * 1.16f, r * 1.16f), style = stroke)
        drawArc(tint, startAngle = -45f, sweepAngle = 90f, useCenter = false, topLeft = androidx.compose.ui.geometry.Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f), style = stroke)
        drawArc(tint, startAngle = 135f, sweepAngle = 90f, useCenter = false, topLeft = androidx.compose.ui.geometry.Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f), style = stroke)
    }
}
