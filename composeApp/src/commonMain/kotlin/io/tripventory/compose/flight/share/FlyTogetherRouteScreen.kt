package io.tripventory.compose.flight.share

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import io.tripventory.compose.platform.FlightGuestTokenStore
import io.tripventory.shared.api.ClaimPublicFlightShareRequestDto
import io.tripventory.shared.api.GuestJoinRequestDto
import io.tripventory.shared.api.PublicFlightShareDto
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.api.ShareableFlightLegDto
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Shared `#/fly/{token}` route screen for both signed-in users (1-tap join/follow + atomic guest upgrade)
 * and unauthenticated guests (persistent scoped token, role switch, leave, multi-leg selection, disabled-storage warning).
 */
@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun FlyTogetherRouteScreen(
    token: String,
    api: FlightShareApi,
    signedIn: Boolean,
    strings: UiStrings,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val storageOk = remember { FlightGuestTokenStore.isStorageAvailable() }
    var guestToken by remember(token) { mutableStateOf(FlightGuestTokenStore.get(token)) }
    var state by remember(token) { mutableStateOf<PublicFlightShareDto?>(null) }
    var loading by remember(token) { mutableStateOf(true) }
    var nickname by remember(token) { mutableStateOf("") }
    var selectedLegs by remember(token) { mutableStateOf<Set<String>>(emptySet()) }
    var resultText by remember(token) { mutableStateOf<String?>(null) }
    var resultIsError by remember(token) { mutableStateOf(false) }
    var busy by remember(token) { mutableStateOf(false) }

    LaunchedEffect(token, api, signedIn) {
        loading = true
        val loaded = runShareCall { api.publicShare(token, guestToken, signedIn) }.getOrNull()
        state = loaded
        if (loaded != null && loaded.available) {
            if (guestToken != null && loaded.guestRole == null) {
                FlightGuestTokenStore.remove(token)
                guestToken = null
            }
            if (!loaded.guestNickname.isNullOrBlank()) nickname = loaded.guestNickname!!
            selectedLegs = if (loaded.acceptedLegIds.isNotEmpty()) {
                loaded.acceptedLegIds.toSet()
            } else {
                loaded.legs.map { it.legId }.toSet()
            }
        }
        loading = false
    }

    Box(modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("fly-route-screen"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Tripventory", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
            if (loading) {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                }
                return@Column
            }
            val share = state
            if (share == null || !share.available || share.legs.isEmpty()) {
                Text(strings.text(UiTextFlyTogether.FOLLOWING_REVOKED), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onDone) { Text(strings.text(UiTextFlyTogether.CLOSE)) }
                return@Column
            }
            val leg = share.legs.first()
            val previewLeg = ShareableFlightLegDto(
                flightId = leg.legId,
                flightNumber = leg.flightNumber,
                airlineCode = leg.airlineCode,
                originIata = leg.originIata,
                destinationIata = leg.destinationIata,
                originCity = leg.originCity,
                destinationCity = leg.destinationCity,
                scheduledDepartureLocal = leg.scheduledDepartureLocal,
                scheduledArrivalLocal = leg.scheduledArrivalLocal,
                scheduledDepartureUtc = leg.scheduledDepartureUtc,
                scheduledArrivalUtc = leg.scheduledArrivalUtc,
                originLat = leg.originLat,
                originLon = leg.originLon,
                destLat = leg.destLat,
                destLon = leg.destLon,
                dateOnly = leg.dateOnly,
            )
            FlightSharePreviewCard(
                leg = previewLeg,
                strings = strings,
                humanContext = share.senderDisplayName,
                statusKind = share.status?.kind,
            )
            if (!signedIn && !storageOk) {
                Text(
                    strings.text(UiTextFlyTogether.GUEST_STORAGE_DISABLED),
                    style = MaterialTheme.typography.bodySmall,
                    color = TripventorySemanticColors.warning,
                    modifier = Modifier.testTag("fly-route-storage-warning"),
                )
            }
            if (!signedIn && share.guestRole != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = TripventorySemanticColors.successContainer,
                    modifier = Modifier.fillMaxWidth().testTag("fly-route-active-guest"),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            if (share.guestRole == ShareParticipantRole.FOLLOWER) strings.text(UiTextFlyTogether.GUEST_FOLLOW_DONE)
                            else strings.text(UiTextFlyTogether.GUEST_JOIN_DONE),
                            style = MaterialTheme.typography.bodySmall,
                            color = TripventorySemanticColors.onSuccessContainer,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                val current = guestToken ?: return@TextButton
                                busy = true
                                scope.launch {
                                    val leaveRes = runShareCall { api.guestLeave(token, current) }
                                    if (leaveRes.isSuccess) {
                                        FlightGuestTokenStore.remove(token)
                                        guestToken = null
                                        state = share.copy(guestRole = null, guestNickname = null, acceptedLegIds = emptyList())
                                        resultIsError = false
                                        resultText = strings.text(UiTextFlyTogether.GUEST_LEFT)
                                    } else {
                                        resultIsError = true
                                        resultText = strings.text(UiTextFlyTogether.ACTION_FAILED)
                                    }
                                    busy = false
                                }
                            },
                            modifier = Modifier.testTag("fly-route-leave"),
                        ) { Text(strings.text(UiTextFlyTogether.FOLLOWING_LEAVE), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (share.legs.size > 1) {
                Column(Modifier.fillMaxWidth().testTag("fly-route-leg-picker"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(strings.text(UiTextFlyTogether.LEGS_SELECT_HINT), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    share.legs.forEach { item ->
                        val checked = item.legId in selectedLegs
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedLegs = if (checked && selectedLegs.size > 1) selectedLegs - item.legId
                                    else selectedLegs + item.legId
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    selectedLegs = if (checked && selectedLegs.size > 1) selectedLegs - item.legId
                                    else selectedLegs + item.legId
                                },
                            )
                            Text("${item.originIata} → ${item.destinationIata} · ${item.flightNumber}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            if (!signedIn) {
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it.take(48) },
                    label = { Text(strings.text(UiTextFlyTogether.GUEST_UNVERIFIED)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val chosenLegIds = share.legs.filter { it.legId in selectedLegs }.map { it.legId }
            val admissionsOpen = share.state == "ACTIVE" || (!signedIn && share.guestRole != null)
            if (admissionsOpen) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        enabled = !busy && chosenLegIds.isNotEmpty(),
                        onClick = {
                            busy = true
                            scope.launch {
                                if (signedIn) {
                                    val res = runShareCall {
                                        api.claimPublic(ClaimPublicFlightShareRequestDto(token, "CO_TRAVELLER", chosenLegIds, guestToken, Uuid.random().toString()))
                                    }
                                    res.onSuccess {
                                        if (it.status in setOf("ACCEPTED_JOINED", "ACCEPTED_LINKED")) {
                                            if (guestToken != null) { FlightGuestTokenStore.remove(token); guestToken = null }
                                            resultIsError = false
                                            resultText = strings.text(UiTextFlyTogether.GUEST_JOIN_DONE)
                                        } else {
                                            // A denied, revoked, or unknown result invalidates the displayed preview.
                                            state = null
                                            selectedLegs = emptySet()
                                            nickname = ""
                                            resultIsError = true
                                            resultText = strings.text(UiTextFlyTogether.FOLLOWING_REVOKED)
                                        }
                                    }.onFailure { resultIsError = true; resultText = strings.text(UiTextFlyTogether.ACTION_FAILED) }
                                } else {
                                    val res = runShareCall {
                                        api.guestJoin(token, GuestJoinRequestDto(ShareParticipantRole.GUEST_PARTICIPANT, nickname.ifBlank { null }, chosenLegIds), guestToken)
                                    }
                                    res.onSuccess {
                                        guestToken = it.guestToken
                                        FlightGuestTokenStore.put(token, it.guestToken)
                                        state = share.copy(guestRole = it.role, guestNickname = it.nickname, acceptedLegIds = chosenLegIds)
                                        resultIsError = false
                                        resultText = strings.text(UiTextFlyTogether.GUEST_JOIN_DONE)
                                    }.onFailure { resultIsError = true; resultText = strings.text(UiTextFlyTogether.ACTION_FAILED) }
                                }
                                busy = false
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-route-join"),
                    ) { Text(strings.text(UiTextFlyTogether.INBOX_JOIN)) }
                    OutlinedButton(
                        enabled = !busy && chosenLegIds.isNotEmpty(),
                        onClick = {
                            busy = true
                            scope.launch {
                                if (signedIn) {
                                    val res = runShareCall {
                                        api.claimPublic(ClaimPublicFlightShareRequestDto(token, "FOLLOWER", chosenLegIds, guestToken, Uuid.random().toString()))
                                    }
                                    res.onSuccess {
                                        if (it.status in setOf("ACCEPTED_FOLLOWING")) {
                                            if (guestToken != null) { FlightGuestTokenStore.remove(token); guestToken = null }
                                            resultIsError = false
                                            resultText = strings.text(UiTextFlyTogether.GUEST_FOLLOW_DONE)
                                        } else {
                                            // A denied, revoked, or unknown result invalidates the displayed preview.
                                            state = null
                                            selectedLegs = emptySet()
                                            nickname = ""
                                            resultIsError = true
                                            resultText = strings.text(UiTextFlyTogether.FOLLOWING_REVOKED)
                                        }
                                    }.onFailure { resultIsError = true; resultText = strings.text(UiTextFlyTogether.ACTION_FAILED) }
                                } else {
                                    val res = runShareCall {
                                        api.guestJoin(token, GuestJoinRequestDto(ShareParticipantRole.FOLLOWER, nickname.ifBlank { null }, chosenLegIds), guestToken)
                                    }
                                    res.onSuccess {
                                        guestToken = it.guestToken
                                        FlightGuestTokenStore.put(token, it.guestToken)
                                        state = share.copy(guestRole = it.role, guestNickname = it.nickname, acceptedLegIds = chosenLegIds)
                                        resultIsError = false
                                        resultText = strings.text(UiTextFlyTogether.GUEST_FOLLOW_DONE)
                                    }.onFailure { resultIsError = true; resultText = strings.text(UiTextFlyTogether.ACTION_FAILED) }
                                }
                                busy = false
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-route-follow"),
                    ) { Text(strings.text(UiTextFlyTogether.INBOX_FOLLOW)) }
                }
            }
            resultText?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (resultIsError) MaterialTheme.colorScheme.error else TripventorySemanticColors.success,
                    modifier = Modifier.testTag("fly-route-result"),
                )
            }
            TextButton(onClick = onDone, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(strings.text(UiTextFlyTogether.GUEST_OPEN_FLIGHTS))
            }
        }
    }
}
