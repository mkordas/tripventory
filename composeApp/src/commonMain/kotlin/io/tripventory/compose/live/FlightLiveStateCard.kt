package io.tripventory.compose.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.AirportLocalTimeReading
import io.tripventory.compose.airportLocalTime
import io.tripventory.compose.FlightApi
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.FlightLiveStateRequestDto
import io.tripventory.shared.api.FlightLiveStateResponseDto
import io.tripventory.shared.api.SharingCirclesResponseDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.shared.livemoments.LiveFlightState
import io.tripventory.shared.livemoments.LiveFlightWindow
import io.tripventory.shared.livemoments.LiveFlightWindowInput
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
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
internal fun flightLiveWindowActions(
    flight: SavedFlightOption,
    now: Instant,
    departureAirportZone: String? = null,
    airportClock: (Instant, String?) -> AirportLocalTimeReading? = ::airportLocalTime,
): FlightLiveWindowActions {
    // Untimed DTOs intentionally carry no clock/zone. The catalogue airport zone is
    // enough for a local-day eligibility check, and mirrors the server's fallback.
    // Only the local date at `now` is needed. The existing browser bridge supplies
    // the real offset at that instant (including DST) even without a Wasm IANA database.
    val zone = if (flight.timePrecision == "DATE_ONLY") {
        listOf(flight.departureZone, departureAirportZone).firstNotNullOfOrNull { candidate ->
            candidate?.takeIf(String::isNotBlank)?.let { name ->
                airportClock(now, name)?.utcOffset?.let { offset ->
                    runCatching { TimeZone.of(offset) }.getOrNull()?.id
                }
            }
        }
    } else null
    val input = LiveFlightWindowInput(
        status = flight.status,
        timePrecision = flight.timePrecision,
        scheduledDeparture = flight.scheduledDepartureInstant?.let { runCatching { Instant.parse(it) }.getOrNull() },
        scheduledArrival = flight.scheduledArrivalInstant?.let { runCatching { Instant.parse(it) }.getOrNull() },
        scheduledDepartureDate = flight.scheduledDepartureLocal?.substringBefore('T')
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        departureTimeZoneId = zone,
    )
    return FlightLiveWindowActions(
        showDeparted = LiveFlightWindow.isDepartedAllowed(input, now),
        showLanded = LiveFlightWindow.isLandedAllowed(input, now),
    )
}

/** Recipient eligibility is per action, never a union that implies the wrong circle will receive it. */
internal fun activeFlightCircles(
    response: SharingCirclesResponseDto,
    state: LiveFlightState,
    now: Instant,
): List<String> = activeCirclesForKinds(response, setOf(when (state) {
    LiveFlightState.DEPARTED -> LiveConsentKind.UPCOMING
    LiveFlightState.LANDED -> LiveConsentKind.FLIGHTS
}), now)

internal fun flightLiveFailureKey(state: LiveFlightState, response: FlightLiveStateResponseDto): String? = when {
    response.moment?.suppressionReason == "CLOCK_SKEW" -> UiTextLiveCapture.CLOCK_SKEW
    state == LiveFlightState.LANDED && response.flightStatus != "COMPLETED" -> UiTextLiveCapture.FLIGHT_LANDING_NOT_RECORDED
    else -> null
}

/**
 * Live flight actions (`Departed` and `I've landed`) shown on the user's own flight detail inside the contract windows
 * (TV-1060). Sends zero coordinates and no client-supplied origin.
 */
@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun FlightLiveStateCard(
    flight: SavedFlightOption,
    api: FlightApi,
    strings: UiStrings,
    onFlightUpdated: () -> Unit,
    modifier: Modifier = Modifier,
    travelApi: TravelDataApi? = null,
    departureAirportZone: String? = null,
) {
    val now = rememberLiveCaptureNow()
    val actions = flightLiveWindowActions(flight, now, departureAirportZone)

    val snackbar = LocalLiveMomentSnackbar.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val fontScale = LocalDensity.current.fontScale

    var busy by remember(flight.id) { mutableStateOf(false) }
    var statusMessage by remember(flight.id) { mutableStateOf<String?>(null) }
    var errorMessage by remember(flight.id) { mutableStateOf<String?>(null) }
    var circlesResponse by remember(flight.id, travelApi) { mutableStateOf<SharingCirclesResponseDto?>(null) }

    if (!actions.visible && !busy && statusMessage == null && errorMessage == null) return

    LaunchedEffect(flight.id, travelApi, actions.visible) {
        if (travelApi != null && actions.visible) {
            circlesResponse = cancellableRunCatching { travelApi.sharingCircles() }.getOrNull()
        }
    }

    fun trigger(state: LiveFlightState) {
        val observedAt = Clock.System.now()
        val currentActions = flightLiveWindowActions(flight, observedAt, departureAirportZone)
        if (busy || (state == LiveFlightState.DEPARTED && !currentActions.showDeparted) ||
            (state == LiveFlightState.LANDED && !currentActions.showLanded)) return
        focus.clearFocus(force = true)
        busy = true
        statusMessage = null
        errorMessage = null
        val request = FlightLiveStateRequestDto(
            state = state.name,
            observedAt = observedAt.toString(),
            clientMutationId = Uuid.random().toString(),
        )
        scope.launch {
            cancellableRunCatching { api.recordFlightLiveState(flight.id, request) }
                .onSuccess { response ->
                    if (response.completedFlight) onFlightUpdated()
                    val moment = response.moment
                    val failureKey = flightLiveFailureKey(state, response)
                    if (failureKey != null) {
                        errorMessage = strings.text(failureKey)
                    } else if (moment?.status == "RECORDED" && moment.momentId != null) {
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

    val departedButton: @Composable (Modifier) -> Unit = { buttonModifier ->
        FilledTonalButton(
            enabled = !busy,
            onClick = { trigger(LiveFlightState.DEPARTED) },
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = buttonModifier.heightIn(min = 48.dp).testTag("flight-live-departed"),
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

    val landedButton: @Composable (Modifier) -> Unit = { buttonModifier ->
        if (flight.status == "PLANNED") {
            Button(
                enabled = !busy,
                onClick = { trigger(LiveFlightState.LANDED) },
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = buttonModifier.heightIn(min = 48.dp).testTag("flight-live-landed"),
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
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                    contentColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = buttonModifier.heightIn(min = 48.dp).testTag("flight-live-landed"),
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

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.34f)),
        modifier = modifier.fillMaxWidth().testTag("flight-live-state-card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiveBeaconDot(TripventorySemanticColors.success)
                    Text(
                        text = strings.text(UiTextLiveCapture.FLIGHT_SECTION_TITLE),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                circlesResponse?.let { response ->
                    Column(Modifier.padding(start = 22.dp).testTag("flight-live-circles"),
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (state in LiveFlightState.entries) {
                            if (state == LiveFlightState.DEPARTED && !actions.showDeparted ||
                                state == LiveFlightState.LANDED && !actions.showLanded) continue
                            val action = strings.text(if (state == LiveFlightState.DEPARTED)
                                UiTextLiveCapture.FLIGHT_DEPARTED else UiTextLiveCapture.FLIGHT_LANDED)
                            val circles = activeFlightCircles(response, state, now)
                            val recipients = if (circles.isEmpty()) strings.text(UiTextLiveCapture.NO_ACTIVE_RECIPIENTS)
                                else strings.text(UiTextLiveCapture.FLIGHT_CIRCLES, circles.joinToString(", "))
                            Text(
                                text = "$action · $recipients",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("flight-live-${state.name.lowercase()}-circles"),
                            )
                        }
                    }
                }
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stacked = maxWidth < 260.dp || fontScale > 1.35f
                val wideDesktop = maxWidth >= 520.dp && fontScale <= 1.35f
                if (actions.showDeparted && actions.showLanded) {
                    if (stacked) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            departedButton(Modifier.fillMaxWidth())
                            landedButton(Modifier.fillMaxWidth())
                        }
                    } else if (wideDesktop) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            departedButton(Modifier.widthIn(min = 168.dp))
                            landedButton(Modifier.widthIn(min = 168.dp))
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            departedButton(Modifier.weight(1f))
                            landedButton(Modifier.weight(1f))
                        }
                    }
                } else {
                    val singleModifier = if (wideDesktop) Modifier.widthIn(min = 180.dp) else Modifier.fillMaxWidth()
                    if (actions.showDeparted) departedButton(singleModifier)
                    if (actions.showLanded) landedButton(singleModifier)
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
