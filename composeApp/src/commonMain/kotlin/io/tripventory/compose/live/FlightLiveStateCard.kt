package io.tripventory.compose.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.FlightApi
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.FlightLiveStateRequestDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.livemoments.LiveFlightState
import io.tripventory.shared.livemoments.LiveFlightWindow
import io.tripventory.shared.livemoments.LiveFlightWindowInput
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal data class FlightLiveWindowActions(
    val showDeparted: Boolean,
    val showLanded: Boolean,
) {
    val visible: Boolean get() = showDeparted || showLanded
}

/** Evaluates live-action visibility for [flight] using the shared canonical [LiveFlightWindow]. */
internal fun flightLiveWindowActions(flight: SavedFlightOption, now: Instant): FlightLiveWindowActions {
    val input = LiveFlightWindowInput(
        status = flight.status,
        timePrecision = flight.timePrecision,
        scheduledDeparture = flight.scheduledDepartureInstant?.let { runCatching { Instant.parse(it) }.getOrNull() },
        scheduledArrival = flight.scheduledArrivalInstant?.let { runCatching { Instant.parse(it) }.getOrNull() },
        scheduledDepartureDate = flight.scheduledDepartureLocal?.substringBefore('T')
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        departureTimeZoneId = flight.departureZone,
    )
    return FlightLiveWindowActions(
        showDeparted = LiveFlightWindow.isDepartedAllowed(input, now),
        showLanded = LiveFlightWindow.isLandedAllowed(input, now),
    )
}

/**
 * Live flight actions (`Departed` and `I've landed`) shown on the user's own flight detail inside the contract windows
 * (TV-1060). Sends zero coordinates and no client-supplied origin.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalUuidApi::class)
@Composable
internal fun FlightLiveStateCard(
    flight: SavedFlightOption,
    api: FlightApi,
    strings: UiStrings,
    onFlightUpdated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val actions = flightLiveWindowActions(flight, Clock.System.now())
    if (!actions.visible) return

    val snackbar = LocalLiveMomentSnackbar.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    var busy by remember(flight.id) { mutableStateOf(false) }
    var statusMessage by remember(flight.id) { mutableStateOf<String?>(null) }
    var errorMessage by remember(flight.id) { mutableStateOf<String?>(null) }

    fun trigger(state: LiveFlightState) {
        if (busy) return
        focus.clearFocus(force = true)
        busy = true
        statusMessage = null
        errorMessage = null
        val request = FlightLiveStateRequestDto(
            state = state.name,
            observedAt = Clock.System.now().toString(),
            clientMutationId = Uuid.random().toString(),
        )
        scope.launch {
            cancellableRunCatching { api.recordFlightLiveState(flight.id, request) }
                .onSuccess { response ->
                    if (response.completedFlight) onFlightUpdated()
                    val moment = response.moment
                    if (moment?.status == "RECORDED" && moment.momentId != null) {
                        snackbar?.showShared(moment.momentId!!, moment.sharedWithCircles, LiveUndoKind.FLIGHT)
                    } else {
                        statusMessage = strings.text(
                            if (state == LiveFlightState.LANDED) UiTextLiveCapture.FLIGHT_LANDED_RECORDED
                            else UiTextLiveCapture.FLIGHT_DEPARTED_NOTED,
                        )
                    }
                }
                .onFailure { error ->
                    errorMessage = (error as? ApiCallException)?.message?.takeIf(String::isNotBlank)
                        ?: strings.text(UiTextLiveCapture.ACTION_FAILED)
                }
            busy = false
        }
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)),
        modifier = modifier.fillMaxWidth().testTag("flight-live-state-card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(TripventorySemanticColors.success),
                )
                Text(
                    text = strings.text(UiTextLiveCapture.FLIGHT_SECTION_TITLE),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (actions.showDeparted) {
                    FilledTonalButton(
                        enabled = !busy,
                        onClick = { trigger(LiveFlightState.DEPARTED) },
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("flight-live-departed"),
                    ) {
                        Icon(StatIcons.FlightTakeoff, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = strings.text(UiTextLiveCapture.FLIGHT_DEPARTED),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (actions.showLanded) {
                    if (flight.status == "PLANNED") {
                        Button(
                            enabled = !busy,
                            onClick = { trigger(LiveFlightState.LANDED) },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("flight-live-landed"),
                        ) {
                            Icon(StatIcons.FlightLand, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = strings.text(UiTextLiveCapture.FLIGHT_LANDED),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else {
                        FilledTonalButton(
                            enabled = !busy,
                            onClick = { trigger(LiveFlightState.LANDED) },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                contentColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("flight-live-landed"),
                        ) {
                            Icon(StatIcons.FlightLand, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = strings.text(UiTextLiveCapture.FLIGHT_LANDED),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("flight-live-state-status"),
                )
            }
            errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("flight-live-state-error"),
                )
            }
        }
    }
}
