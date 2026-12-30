package io.tripventory.compose.autopilot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAutopilot
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.autopilot.IncognitoPreset
import io.tripventory.shared.autopilot.InstalledPackRecord
import io.tripventory.shared.autopilot.OfflineRegionPackManifest
import io.tripventory.shared.autopilot.PackInstallState

/**
 * Settings section for Autopilot privacy, TV-824 disclosure, Travel Mode duration,
 * Incognito presets, persisted SHA-256 verified Offline Regional Packs (zero CARTO tiles),
 * suppressed places reset, Watch companion status, and emergency revocation (AP02, AP15, AP16, AP18).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutopilotSettingsSection(
    strings: UiStrings,
    prefs: AutopilotPreferencesDto,
    suppressedCount: Int,
    incognitoPreset: IncognitoPreset?,
    availablePacks: List<OfflineRegionPackManifest>,
    installedPacks: List<InstalledPackRecord>,
    lastError: String? = null,
    onUpdatePrefs: (AutopilotPreferencesDto) -> Unit,
    onIncognito: (IncognitoPreset) -> Unit,
    onClearIncognito: () -> Unit = {},
    onInstallPack: (String) -> Unit = {},
    onRollbackPack: (String) -> Unit = {},
    onRemovePack: (String) -> Unit = {},
    onResetSuppressions: () -> Unit,
    onRevokeAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val installedById = installedPacks.associateBy { it.manifest.packId }
    Surface(
        modifier = modifier.fillMaxWidth().testTag("autopilot-settings-section"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = strings.text(UiTextAutopilot.TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = strings.text(UiTextAutopilot.CONSENT_INTRO),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (lastError != null) {
                Text(
                    text = lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("autopilot-settings-error")
                )
            }
            PrefSwitchRow(strings.text(UiTextAutopilot.CONSENT_ON_DEVICE), prefs.onDeviceOnly, "autopilot-pref-on-device") {
                onUpdatePrefs(prefs.copy(onDeviceOnly = it, cloudTrackSync = if (it) false else prefs.cloudTrackSync))
            }
            PrefSwitchRow(strings.text(UiTextAutopilot.CONSENT_SYNC), prefs.cloudTrackSync && !prefs.onDeviceOnly, "autopilot-pref-cloud-sync") {
                onUpdatePrefs(prefs.copy(onDeviceOnly = !it, cloudTrackSync = it))
            }
            PrefSwitchRow(strings.text(UiTextAutopilot.CONSENT_ALERTS), prefs.smartAlerts, "autopilot-pref-alerts") {
                onUpdatePrefs(prefs.copy(smartAlerts = it))
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = strings.text(UiTextAutopilot.PRIVACY_INCOGNITO),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                IncognitoPreset.entries.forEach { preset ->
                    val selected = incognitoPreset == preset
                    FilterChip(
                        selected = selected,
                        onClick = { if (selected) onClearIncognito() else onIncognito(preset) },
                        label = { Text(preset.label) },
                        modifier = Modifier.testTag("autopilot-incognito-${preset.name.lowercase()}")
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = strings.text(UiTextAutopilot.OFFLINE_PACKS_TITLE),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = strings.text(UiTextAutopilot.OFFLINE_CARTO_NOTICE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            availablePacks.forEach { pack ->
                val record = installedById[pack.packId]
                val isInstalled = record?.state == PackInstallState.INSTALLED
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = if (isInstalled) BorderStroke(1.dp, TripventorySemanticColors.hub.copy(alpha = 0.45f)) else null,
                    modifier = Modifier.fillMaxWidth().testTag("autopilot-pack-row-${pack.packId}")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(pack.regionLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "${pack.placeCount} places · ${pack.airportCount} airports · ${(pack.sizeBytes / 1024L).coerceAtLeast(1L)} KB · ${if (isInstalled) "Installed" else "Available"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isInstalled) TripventorySemanticColors.hub else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!isInstalled) {
                                OutlinedButton(
                                    onClick = { onInstallPack(pack.packId) },
                                    modifier = Modifier.testTag("autopilot-pack-install-${pack.packId}")
                                ) { Text("Install") }
                            } else {
                                if (record.previousVersion != null) {
                                    TextButton(
                                        onClick = { onRollbackPack(pack.packId) },
                                        modifier = Modifier.testTag("autopilot-pack-rollback-${pack.packId}")
                                    ) { Text("Rollback") }
                                }
                                TextButton(
                                    onClick = { onRemovePack(pack.packId) },
                                    modifier = Modifier.testTag("autopilot-pack-remove-${pack.packId}")
                                ) { Text("Remove") }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = strings.text(UiTextAutopilot.WATCH_STATUS),
                style = MaterialTheme.typography.bodySmall,
                color = TripventorySemanticColors.achievement
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onResetSuppressions, modifier = Modifier.testTag("autopilot-reset-suppressions")) {
                    Text("${strings.text(UiTextAutopilot.SUPPRESSIONS_RESET)} ($suppressedCount)")
                }
                OutlinedButton(
                    onClick = onRevokeAll,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("autopilot-revoke-all")
                ) {
                    Text(strings.text(UiTextAutopilot.TURN_OFF))
                }
            }
        }
    }
}

@Composable
private fun PrefSwitchRow(label: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}
