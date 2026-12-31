package io.tripventory.compose.autopilot

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAutopilot
import io.tripventory.shared.autopilot.AutopilotConsentMatrix
import io.tripventory.shared.autopilot.AutopilotProfile

/**
 * Visible Trips launch card for Tripventory Autopilot (AP02).
 * Default OFF, shows benefit preview BEFORE asking permissions, inline granular consents (zero Dialogs!).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutopilotHubCard(
    strings: UiStrings,
    isWebPlatform: Boolean,
    isActive: Boolean,
    isPaused: Boolean,
    selectedProfile: AutopilotProfile,
    consents: AutopilotConsentMatrix,
    onSelectProfile: (AutopilotProfile) -> Unit,
    onSaveConsents: (AutopilotConsentMatrix) -> Unit,
    onOpenLiveTrip: () -> Unit,
    onTogglePause: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focus = LocalFocusManager.current
    var showConsentForm by remember { mutableStateOf(false) }
    var draftConsent by remember(consents) { mutableStateOf(consents) }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("autopilot-hub-card"),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = 1.dp,
            color = if (isActive) TripventorySemanticColors.hub.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(10.dp).background(
                        when {
                            isActive && !isPaused -> TripventorySemanticColors.hub
                            isPaused -> TripventorySemanticColors.warning
                            else -> MaterialTheme.colorScheme.outline
                        },
                        CircleShape
                    )
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.text(UiTextAutopilot.TITLE),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = strings.text(UiTextAutopilot.TAGLINE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = when {
                        isActive && !isPaused -> TripventorySemanticColors.successContainer
                        isPaused -> TripventorySemanticColors.warningContainer
                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                ) {
                    Text(
                        text = when {
                            isActive && !isPaused -> strings.text(UiTextAutopilot.STATUS_LIVE)
                            isPaused -> strings.text(UiTextAutopilot.STATUS_PAUSED)
                            else -> strings.text(UiTextAutopilot.STATUS_OFF)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            isActive && !isPaused -> TripventorySemanticColors.onSuccessContainer
                            isPaused -> TripventorySemanticColors.onWarningContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if (isWebPlatform) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Text(
                        text = strings.text(UiTextAutopilot.WEB_NOTICE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp).testTag("autopilot-web-notice")
                    )
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AutopilotProfile.entries.forEach { prof ->
                    val label = when (prof) {
                        AutopilotProfile.SMART -> strings.text(UiTextAutopilot.PROFILE_SMART)
                        AutopilotProfile.PRECISION -> strings.text(UiTextAutopilot.PROFILE_PRECISION)
                        AutopilotProfile.BATTERY_SAVER -> strings.text(UiTextAutopilot.PROFILE_BATTERY)
                    }
                    FilterChip(
                        selected = selectedProfile == prof,
                        onClick = { onSelectProfile(prof) },
                        label = { Text(label) },
                        modifier = Modifier.testTag("autopilot-profile-${prof.name.lowercase()}")
                    )
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isActive && !isPaused) {
                    Button(
                        onClick = { showConsentForm = !showConsentForm },
                        colors = ButtonDefaults.buttonColors(containerColor = TripventorySemanticColors.hub, contentColor = TripventorySemanticColors.onSuccess),
                        modifier = Modifier.testTag("autopilot-start-btn")
                    ) {
                        Text(strings.text(UiTextAutopilot.START))
                    }
                    OutlinedButton(onClick = onOpenLiveTrip, modifier = Modifier.testTag("autopilot-open-atlas-btn")) {
                        Text(strings.text(UiTextAutopilot.DISCOVERIES_TITLE))
                    }
                } else {
                    Button(onClick = onOpenLiveTrip, modifier = Modifier.testTag("autopilot-open-live-btn")) {
                        Text(strings.text(UiTextAutopilot.STATUS_LIVE))
                    }
                    // Never show active "Pause" and "Resume" simultaneously (PR #1239 + AP02 invariant).
                    OutlinedButton(onClick = onTogglePause, modifier = Modifier.testTag("autopilot-pause-resume-btn")) {
                        Text(if (isPaused) strings.text(UiTextAutopilot.RESUME) else strings.text(UiTextAutopilot.PAUSE))
                    }
                    TextButton(onClick = onFinish, modifier = Modifier.testTag("autopilot-finish-btn")) {
                        Text(strings.text(UiTextAutopilot.FINISH))
                    }
                }
            }

            AnimatedVisibility(visible = showConsentForm) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
                        .padding(14.dp)
                        .testTag("autopilot-consent-inline"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = strings.text(UiTextAutopilot.CONSENT_INTRO),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ConsentCheckRow(
                        label = strings.text(UiTextAutopilot.CONSENT_FOREGROUND),
                        checked = draftConsent.foregroundAutoVisits,
                        tag = "autopilot-consent-foreground"
                    ) {
                        draftConsent = draftConsent.copy(foregroundAutoVisits = it)
                    }
                    ConsentCheckRow(strings.text(UiTextAutopilot.CONSENT_TRAVEL_MODE), draftConsent.backgroundTravelMode) {
                        draftConsent = draftConsent.copy(backgroundTravelMode = it)
                    }
                    ConsentCheckRow(strings.text(UiTextAutopilot.CONSENT_TRACK), draftConsent.exactTrackRecording) {
                        draftConsent = draftConsent.copy(exactTrackRecording = it, landingDetection = it && draftConsent.landingDetection)
                    }
                    if (draftConsent.exactTrackRecording) {
                        ConsentCheckRow(strings.text(UiTextAutopilot.FLIGHT_DETECT), draftConsent.landingDetection) {
                            draftConsent = draftConsent.copy(landingDetection = it)
                        }
                    }
                    ConsentCheckRow(strings.text(UiTextAutopilot.CONSENT_SYNC), draftConsent.cloudTrackSync) {
                        draftConsent = draftConsent.copy(cloudTrackSync = it)
                    }
                    ConsentCheckRow(strings.text(UiTextAutopilot.CONSENT_ALERTS), draftConsent.smartAlerts) {
                        draftConsent = draftConsent.copy(smartAlerts = it)
                    }
                    ConsentCheckRow(strings.text(UiTextAutopilot.CONSENT_SHARE), draftConsent.liveSharing) {
                        draftConsent = draftConsent.copy(liveSharing = it)
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                focus.clearFocus(force = true)
                                onSaveConsents(draftConsent)
                                showConsentForm = false
                            },
                            modifier = Modifier.testTag("autopilot-save-consents-btn")
                        ) {
                            Text(strings.text(UiTextAutopilot.CONSENT_ENABLE))
                        }
                        TextButton(onClick = {
                            focus.clearFocus(force = true)
                            showConsentForm = false
                        }) {
                            Text(strings.text(io.tripventory.compose.UiText.COMMON_CANCEL))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsentCheckRow(
    label: String,
    checked: Boolean,
    tag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .let { if (tag != null) it.testTag(tag) else it }
            .clickable { onCheckedChange(!checked) }
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Overview shortcut to the active Autopilot journey with 1-tap Pause (AP02, AP19). */
@Composable
fun ActiveAutopilotBanner(
    strings: UiStrings,
    tripTitle: String,
    distanceKm: Double,
    discoveryCount: Int,
    paused: Boolean,
    onOpen: () -> Unit,
    onTogglePause: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth().testTag("overview-autopilot-banner"),
        shape = RoundedCornerShape(16.dp),
        color = TripventorySemanticColors.successContainer.copy(alpha = if (paused) 0.5f else 0.9f),
        border = BorderStroke(1.dp, TripventorySemanticColors.hub.copy(alpha = 0.4f)),
        onClick = onOpen
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(Modifier.size(8.dp).background(if (paused) TripventorySemanticColors.warning else TripventorySemanticColors.hub, CircleShape))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${if (paused) strings.text(UiTextAutopilot.STATUS_PAUSED) else strings.text(UiTextAutopilot.STATUS_LIVE)} · $tripTitle",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${((distanceKm * 10).toInt() / 10.0)} km · $discoveryCount",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(onClick = onTogglePause, modifier = Modifier.testTag("overview-autopilot-pause")) {
                Text(if (paused) strings.text(UiTextAutopilot.RESUME) else strings.text(UiTextAutopilot.PAUSE))
            }
        }
    }
}
