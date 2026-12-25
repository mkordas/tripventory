package io.tripventory.compose.telemetry

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.shared.telemetry.FunnelCapability
import io.tripventory.shared.telemetry.FunnelConsentState

/**
 * Settings -> Privacy control for anonymous aggregate product funnel metrics (TV-716 / TV-717).
 * Default OFF, equally easy opt-in and withdrawal, transparent disclosure of data, limits, and retention.
 */
@Composable
internal fun FunnelConsentSettingsCard(
    consentState: FunnelConsentState,
    capability: FunnelCapability,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val toggleLabel = strings.text(UiTextTelemetry.TOGGLE_LABEL)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier.fillMaxWidth().testTag("privacy-telemetry-card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = strings.text(UiTextTelemetry.SECTION_TITLE),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = toggleLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = strings.text(
                            if (consentState.isOptedIn) UiTextTelemetry.STATUS_ON else UiTextTelemetry.STATUS_OFF,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("privacy-telemetry-status"),
                    )
                }
                Switch(
                    checked = consentState.isOptedIn,
                    onCheckedChange = onToggle,
                    modifier = Modifier
                        .semantics { contentDescription = toggleLabel }
                        .testTag("privacy-telemetry-switch"),
                )
            }
            if (!capability.enabled) {
                Text(
                    text = strings.text(UiTextTelemetry.INACTIVE_NOTE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("privacy-telemetry-inactive-note"),
                )
            }
            Text(
                text = strings.text(UiTextTelemetry.DESCRIPTION),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = strings.text(UiTextTelemetry.DETAILS_LIMITS),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("privacy-telemetry-retention"),
            )
            Text(
                text = strings.text(UiTextTelemetry.DETAILS_TRANSPORT_CONTROL),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("privacy-telemetry-transport-control"),
            )
            if (consentState.storageUnavailable) {
                Text(
                    text = strings.text(UiTextTelemetry.STORAGE_UNAVAILABLE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("privacy-telemetry-storage-unavailable"),
                )
                OutlinedButton(onClick = { onToggle(false) }, modifier = Modifier.testTag("privacy-telemetry-retry-off")) {
                    Text(strings.text(UiText.STATE_RETRY))
                }
            }
        }
    }
}

/**
 * Optional, dismissible first-run consent choice shown before the first eligible onboarding event (TV-716 section 2).
 * Only rendered when client capability is enabled and local consent is undecided.
 * Decline/dismiss proceeds identically with zero consent or decline event emitted.
 */
@Composable
internal fun FunnelOnboardingConsentCard(
    onAllow: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth().testTag("onboarding-telemetry-consent"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = strings.text(UiTextTelemetry.PROMPT_TITLE),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = strings.text(UiTextTelemetry.PROMPT_BODY),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = strings.text(UiTextTelemetry.DETAILS_LIMITS),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = strings.text(UiTextTelemetry.DETAILS_TRANSPORT_CONTROL),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDecline,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("onboarding-telemetry-decline"),
                ) {
                    Text(strings.text(UiTextTelemetry.PROMPT_DECLINE))
                }
                Button(
                    onClick = onAllow,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("onboarding-telemetry-allow"),
                ) {
                    Text(strings.text(UiTextTelemetry.PROMPT_ALLOW))
                }
            }
        }
    }
}
