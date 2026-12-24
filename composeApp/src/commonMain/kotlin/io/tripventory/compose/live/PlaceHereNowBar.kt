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
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.platformTimeZoneId
import io.tripventory.shared.DeviceTimeZone
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.HereNowRequestDto
import io.tripventory.shared.api.SharingCirclesResponseDto
import io.tripventory.shared.livemoments.LiveConsentKind
import kotlinx.coroutines.launch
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

/** Active non-expired circle names holding `PLACES` live-sharing consent at [now]. */
internal fun activePlacesCircles(response: SharingCirclesResponseDto, now: Instant): List<String> =
    response.circles
        .filter { circle ->
            circle.consents.any { consent ->
                consent.kind == LiveConsentKind.PLACES &&
                    runCatching { Instant.parse(consent.expiresAt) }.getOrNull()?.let { it > now } == true
            }
        }
        .map { it.name }

/**
 * Place-detail live check-in control (`I'm here now` when a circle holds active `PLACES` consent; otherwise
 * `Set up live sharing` opening Settings). Sends zero coordinates and no client-supplied origin.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalUuidApi::class)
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

    var circlesLoaded by remember(entity.id) { mutableStateOf(false) }
    var placesCircles by remember(entity.id) { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember(entity.id) { mutableStateOf(false) }
    var statusMessage by remember(entity.id) { mutableStateOf<String?>(null) }
    var errorMessage by remember(entity.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(entity.id, api, reloadKey) {
        val loaded = cancellableRunCatching { api.sharingCircles() }.getOrNull()
        placesCircles = loaded?.let { activePlacesCircles(it, Clock.System.now()) }.orEmpty()
        circlesLoaded = true
    }

    if (!circlesLoaded) return

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (placesCircles.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                modifier = Modifier.fillMaxWidth().testTag("entity-live-capture-bar"),
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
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
                            text = strings.text(UiTextLiveCapture.HERE_NOW_CIRCLES, placesCircles.joinToString(", ")),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("entity-here-now-circles"),
                        )
                    }
                    FilledTonalButton(
                        enabled = !busy,
                        onClick = {
                            if (busy) return@FilledTonalButton
                            focus.clearFocus(force = true)
                            busy = true
                            statusMessage = null
                            errorMessage = null
                            val request = HereNowRequestDto(
                                placeId = entity.id,
                                observedAt = Clock.System.now().toString(),
                                deviceZone = DeviceTimeZone.normalize(
                                    runCatching { platformTimeZoneId() }.getOrDefault("UTC").ifBlank { "UTC" },
                                ),
                                clientMutationId = Uuid.random().toString(),
                            )
                            scope.launch {
                                cancellableRunCatching { api.recordHereNow(request) }
                                    .onSuccess { response ->
                                        onCaptured()
                                        val moment = response.moment
                                        if (moment.status == "RECORDED" && moment.momentId != null) {
                                            val circles = moment.sharedWithCircles.ifEmpty { placesCircles }
                                            snackbar?.showShared(moment.momentId!!, circles, LiveUndoKind.PLACE)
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
                        },
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            contentColor = MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("entity-here-now"),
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
        } else if (onOpenLiveSharingSettings != null) {
            OutlinedButton(
                onClick = {
                    focus.clearFocus(force = true)
                    onOpenLiveSharingSettings()
                },
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
    }
}
