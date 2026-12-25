package io.tripventory.compose.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.airportLocalTime
import io.tripventory.compose.platformTimeZoneId
import io.tripventory.shared.DeviceTimeZone
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.HereNowRequestDto
import io.tripventory.shared.api.SharingCirclesResponseDto
import io.tripventory.shared.livemoments.LiveConsentKind
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Only active attractions and visible cities (national capitals + Top Cities 250) support "I'm here now" (TV-1060).
 */
internal fun isHereNowEligiblePlace(entity: EntityDetailDto): Boolean =
    entity.lifecycleStatus == "ACTIVE" &&
        (entity.entityType == "ATTRACTION" || (entity.entityType == "CITY" && entity.visibleCity))

/** Active non-expired circle names holding any of [kinds] live-sharing consent at [now]. */
internal fun activeCirclesForKinds(
    response: SharingCirclesResponseDto,
    kinds: Set<LiveConsentKind>,
    now: Instant,
): List<String> {
    if (kinds.isEmpty()) return emptyList()
    return response.circles
        .filter { circle ->
            circle.consents.any { consent ->
                consent.kind in kinds &&
                    runCatching { Instant.parse(consent.grantedAt) }.getOrNull()?.let { it <= now } == true &&
                    runCatching { Instant.parse(consent.expiresAt) }.getOrNull()?.let { it > now } == true
            }
        }
        .map { it.name }
}

/** Active non-expired circle names holding `PLACES` live-sharing consent at [now]. */
internal fun activePlacesCircles(response: SharingCirclesResponseDto, now: Instant): List<String> =
    activeCirclesForKinds(response, setOf(LiveConsentKind.PLACES), now)

/** Use the existing browser clock bridge for valid zones that Kotlin cannot resolve on Wasm. */
internal fun liveCaptureDeviceZone(candidate: String?, now: Instant): String {
    val zone = DeviceTimeZone.normalize(candidate.orEmpty().ifBlank { "UTC" })
    return if (runCatching { airportLocalTime(now, zone) }.getOrNull() != null) zone else "UTC"
}

/** Only the currently composed detail keeps a clock; no network or background tracking. */
@Composable
internal fun rememberLiveCaptureNow(): Instant {
    val now by produceState(Clock.System.now()) {
        while (true) {
            value = Clock.System.now()
            delay(1_000L)
        }
    }
    return now
}

/** Static high-contrast live beacon indicator (reduced-motion safe). */
@Composable
internal fun LiveBeaconDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(14.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
    }
}

/**
 * Place-detail live check-in control (`I'm here now` when a circle holds active `PLACES` consent; otherwise
 * `Set up live sharing` opening Settings). Sends zero coordinates and no client-supplied origin.
 */
@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun PlaceHereNowBar(
    entity: EntityDetailDto,
    api: TravelDataApi,
    reloadKey: Int,
    onCaptured: () -> Unit,
    onOpenLiveSharingSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (!isHereNowEligiblePlace(entity)) return

    val strings = LocalUiStrings.current
    val snackbar = LocalLiveMomentSnackbar.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val fontScale = LocalDensity.current.fontScale

    val now = rememberLiveCaptureNow()
    var circlesLoaded by remember(entity.id, api, reloadKey) { mutableStateOf(false) }
    var circlesResponse by remember(entity.id, api, reloadKey) { mutableStateOf<SharingCirclesResponseDto?>(null) }
    val placesCircles = circlesResponse?.let { activePlacesCircles(it, now) }.orEmpty()
    var busy by remember(entity.id) { mutableStateOf(false) }
    var statusMessage by remember(entity.id) { mutableStateOf<String?>(null) }
    var errorMessage by remember(entity.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(entity.id, api, reloadKey) {
        circlesResponse = cancellableRunCatching { api.sharingCircles() }.getOrNull()
        circlesLoaded = true
    }

    if (!circlesLoaded) return

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (placesCircles.isNotEmpty()) {
            val triggerHereNow = {
                val observedAt = Clock.System.now()
                if (!busy && circlesResponse?.let { activePlacesCircles(it, observedAt).isNotEmpty() } == true) {
                    focus.clearFocus(force = true)
                    busy = true
                    statusMessage = null
                    errorMessage = null
                    val request = HereNowRequestDto(
                        placeId = entity.id,
                        observedAt = observedAt.toString(),
                        deviceZone = liveCaptureDeviceZone(runCatching { platformTimeZoneId() }.getOrNull(), observedAt),
                        clientMutationId = Uuid.random().toString(),
                    )
                    scope.launch {
                        cancellableRunCatching { api.recordHereNow(request) }
                            .onSuccess { response ->
                                onCaptured()
                                val moment = response.moment
                                if (moment.status == "RECORDED" && moment.momentId != null) {
                                    snackbar?.showShared(moment.momentId!!, moment.sharedWithCircles, LiveUndoKind.PLACE)
                                } else if (moment.suppressionReason == "DUPLICATE") {
                                    statusMessage = strings.text(UiTextLiveCapture.HERE_NOW_ALREADY_SHARED)
                                } else {
                                    statusMessage = strings.text(UiTextLiveCapture.HERE_NOW_SAVED_PRIVATE)
                                }
                            }
                            .onFailure { error ->
                                errorMessage = (error as? ApiCallException)?.message?.takeIf(String::isNotBlank)
                                    ?: strings.text(UiTextLiveCapture.ACTION_FAILED)
                            }
                        busy = false
                    }
                }
            }

            val circleSummary: @Composable (Modifier) -> Unit = { summaryModifier ->
                Row(
                    modifier = summaryModifier,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiveBeaconDot(TripventorySemanticColors.success)
                    Text(
                        text = strings.text(UiTextLiveCapture.HERE_NOW_CIRCLES, placesCircles.joinToString(", ")),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                        modifier = Modifier.testTag("entity-here-now-circles"),
                    )
                }
            }

            val hereNowButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                FilledTonalButton(
                    enabled = !busy,
                    onClick = triggerHereNow,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = buttonModifier.heightIn(min = 48.dp).testTag("entity-here-now"),
                ) {
                    Icon(TripventoryIcons.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = strings.text(UiTextLiveCapture.HERE_NOW),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)),
                modifier = Modifier.fillMaxWidth().testTag("entity-live-capture-bar"),
            ) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val stacked = maxWidth < 280.dp || fontScale > 1.35f
                    if (stacked) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            circleSummary(Modifier.fillMaxWidth())
                            hereNowButton(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            circleSummary(Modifier.weight(1f))
                            hereNowButton(Modifier)
                        }
                    }
                }
            }
        } else if (onOpenLiveSharingSettings != null) {
            OutlinedButton(
                onClick = {
                    focus.clearFocus(force = true)
                    onOpenLiveSharingSettings()
                },
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("entity-setup-live-sharing"),
            ) {
                Icon(StatIcons.Groups, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = strings.text(UiTextLiveCapture.SETUP_SHARING),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("entity-here-now-status"),
            )
        }
        errorMessage?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("entity-here-now-error"),
            )
        }
    }
}
