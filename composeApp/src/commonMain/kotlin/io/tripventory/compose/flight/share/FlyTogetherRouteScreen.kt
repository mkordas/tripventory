package io.tripventory.compose.flight.share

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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import io.tripventory.shared.api.ClaimPublicFlightShareRequestDto
import io.tripventory.shared.api.GuestJoinRequestDto
import io.tripventory.shared.api.PublicFlightShareDto
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.api.ShareableFlightLegDto
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Shared `#/fly/{token}` route screen for both signed-in users (1-tap join/follow)
 * and unauthenticated guests (no forced signup, optional nickname, safe copy/calendar).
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
    var state by remember(token) { mutableStateOf<PublicFlightShareDto?>(null) }
    var loading by remember(token) { mutableStateOf(true) }
    var nickname by remember(token) { mutableStateOf("") }
    var resultText by remember(token) { mutableStateOf<String?>(null) }
    var busy by remember(token) { mutableStateOf(false) }

    LaunchedEffect(token, api) {
        loading = true
        state = runCatching { api.publicShare(token) }.getOrNull()
        loading = false
    }

    Box(modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().testTag("fly-route-screen"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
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
            if (!signedIn) {
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it.take(48) },
                    label = { Text(strings.text(UiTextFlyTogether.GUEST_UNVERIFIED)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            if (signedIn) {
                                runCatching {
                                    api.claimPublic(ClaimPublicFlightShareRequestDto(token, "CO_TRAVELLER", emptyList(), null, Uuid.random().toString()))
                                }.onSuccess { resultText = strings.text(UiTextFlyTogether.GUEST_JOIN_DONE) }
                            } else {
                                runCatching {
                                    api.guestJoin(token, GuestJoinRequestDto(ShareParticipantRole.GUEST_PARTICIPANT, nickname.ifBlank { null }))
                                }.onSuccess { resultText = strings.text(UiTextFlyTogether.GUEST_JOIN_DONE) }
                            }
                            busy = false
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-route-join"),
                ) { Text(strings.text(UiTextFlyTogether.INBOX_JOIN)) }
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            if (signedIn) {
                                runCatching {
                                    api.claimPublic(ClaimPublicFlightShareRequestDto(token, "FOLLOWER", emptyList(), null, Uuid.random().toString()))
                                }.onSuccess { resultText = strings.text(UiTextFlyTogether.GUEST_FOLLOW_DONE) }
                            } else {
                                runCatching {
                                    api.guestJoin(token, GuestJoinRequestDto(ShareParticipantRole.FOLLOWER, nickname.ifBlank { null }))
                                }.onSuccess { resultText = strings.text(UiTextFlyTogether.GUEST_FOLLOW_DONE) }
                            }
                            busy = false
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("fly-route-follow"),
                ) { Text(strings.text(UiTextFlyTogether.INBOX_FOLLOW)) }
            }
            resultText?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = TripventorySemanticColors.success, modifier = Modifier.testTag("fly-route-result"))
            }
            TextButton(onClick = onDone, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(strings.text(UiTextFlyTogether.GUEST_OPEN_FLIGHTS))
            }
        }
    }
}
