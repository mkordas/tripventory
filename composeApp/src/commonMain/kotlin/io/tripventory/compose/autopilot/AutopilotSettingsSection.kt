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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import io.tripventory.shared.autopilot.LocalPrivacyZone
import io.tripventory.shared.autopilot.OfflineRegionPackManifest
import io.tripventory.shared.autopilot.PackInstallState

/**
 * Settings section for Autopilot privacy, TV-824 disclosure, Travel Mode duration,
 * Incognito presets, user-defined local Privacy Zones, persisted SHA-256 verified
 * Offline Regional Packs (zero CARTO tiles), suppressed places reset, Watch companion status,
 * and emergency revocation (AP02, AP15, AP16, AP18).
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
    privacyZones: List<LocalPrivacyZone> = emptyList(),
    lastError: String? = null,
    onUpdatePrefs: (AutopilotPreferencesDto) -> Unit,
    onIncognito: (IncognitoPreset) -> Unit,
    onClearIncognito: () -> Unit = {},
    onAddPrivacyZone: (label: String, lat: Double, lon: Double, radiusMeters: Double) -> Unit = { _, _, _, _ -> },
    onRemovePrivacyZone: (String) -> Unit = {},
    onInstallPack: (String) -> Unit = {},
    onRollbackPack: (String) -> Unit = {},
    onRemovePack: (String) -> Unit = {},
    onResetSuppressions: () -> Unit,
    onRevokeAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val installedById = installedPacks.associateBy { it.manifest.packId }
    var zoneLabel by remember { mutableStateOf("") }
    var zoneLat by remember { mutableStateOf("") }
    var zoneLon by remember { mutableStateOf("") }
    var zoneRadius by remember { mutableStateOf("250") }
    var zoneError by remember { mutableStateOf<String?>(null) }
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
            val continuous = prefs.flightSplitPolicy == "SINGLE_JOURNEY_UNTIL_RETURN"
            PrefSwitchRow(strings.text(UiTextAutopilot.FLIGHT_CONTINUOUS), continuous, "autopilot-flight-continuous") {
                onUpdatePrefs(prefs.copy(
                    flightSplitPolicy = if (it) "SINGLE_JOURNEY_UNTIL_RETURN" else "ASK_WHEN_AMBIGUOUS",
                    autoFinishOnFlight = false, autoStartAfterFlight = false
                ))
            }
            if (!continuous) {
                PrefSwitchRow(strings.text(UiTextAutopilot.FLIGHT_FINISH), prefs.autoFinishOnFlight, "autopilot-flight-finish") {
                    onUpdatePrefs(prefs.copy(autoFinishOnFlight = it,
                        flightSplitPolicy = if (it) "NEW_TRIP_AFTER_DESTINATION_FLIGHT" else "ASK_WHEN_AMBIGUOUS"))
                }
                PrefSwitchRow(strings.text(UiTextAutopilot.FLIGHT_RESTART), prefs.autoStartAfterFlight, "autopilot-flight-restart") {
                    onUpdatePrefs(prefs.copy(autoStartAfterFlight = it))
                }
            }
            Text(
                text = strings.text(UiTextAutopilot.FLIGHT_POLICY_NOTE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("autopilot-flight-policy-note")
            )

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
                text = strings.text(UiTextAutopilot.PRIVACY_ZONES_TITLE),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = strings.text(UiTextAutopilot.ZONE_DESC),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            privacyZones.forEach { zone ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().testTag("autopilot-zone-row-${zone.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(zone.localLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text("${zone.radiusMeters.toInt()} m", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(
                            onClick = { onRemovePrivacyZone(zone.id) },
                            modifier = Modifier.testTag("autopilot-zone-remove-${zone.id}")
                        ) { Text(strings.text(UiTextAutopilot.ACTION_REMOVE), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = zoneLabel,
                    onValueChange = { zoneLabel = it; zoneError = null },
                    label = { Text("Label") },
                    singleLine = true,
                    modifier = Modifier.testTag("autopilot-zone-label-input")
                )
                OutlinedTextField(
                    value = zoneLat,
                    onValueChange = { zoneLat = it; zoneError = null },
                    label = { Text("Lat") },
                    singleLine = true,
                    modifier = Modifier.testTag("autopilot-zone-lat-input")
                )
                OutlinedTextField(
                    value = zoneLon,
                    onValueChange = { zoneLon = it; zoneError = null },
                    label = { Text("Lon") },
                    singleLine = true,
                    modifier = Modifier.testTag("autopilot-zone-lon-input")
                )
                OutlinedTextField(
                    value = zoneRadius,
                    onValueChange = { zoneRadius = it; zoneError = null },
                    label = { Text("Radius (m)") },
                    singleLine = true,
                    modifier = Modifier.testTag("autopilot-zone-radius-input")
                )
            }
            zoneError?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error) }
            OutlinedButton(
                onClick = {
                    val lat = zoneLat.trim().toDoubleOrNull()
                    val lon = zoneLon.trim().toDoubleOrNull()
                    val rad = zoneRadius.trim().toDoubleOrNull() ?: 250.0
                    if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0 || rad <= 0.0) {
                        zoneError = "Enter valid latitude (-90..90), longitude (-180..180), and radius."
                    } else {
                        onAddPrivacyZone(zoneLabel.ifBlank { "Custom zone" }, lat, lon, rad)
                        zoneLabel = ""; zoneLat = ""; zoneLon = ""; zoneRadius = "250"; zoneError = null
                    }
                },
                modifier = Modifier.testTag("autopilot-zone-add-btn")
            ) { Text(strings.text(UiTextAutopilot.ZONE_ADD)) }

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
                            val stateLabel = if (isInstalled) strings.text(UiTextAutopilot.PACK_INSTALLED) else strings.text(UiTextAutopilot.PACK_AVAILABLE)
                            Text(
                                "${pack.placeCount} places · ${pack.airportCount} airports · ${(pack.sizeBytes / 1024L).coerceAtLeast(1L)} KB · $stateLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isInstalled) TripventorySemanticColors.hub else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!isInstalled) {
                                OutlinedButton(
                                    onClick = { onInstallPack(pack.packId) },
                                    modifier = Modifier.testTag("autopilot-pack-install-${pack.packId}")
                                ) { Text(strings.text(UiTextAutopilot.ACTION_INSTALL)) }
                            } else {
                                if (record.previousVersion != null) {
                                    TextButton(
                                        onClick = { onRollbackPack(pack.packId) },
                                        modifier = Modifier.testTag("autopilot-pack-rollback-${pack.packId}")
                                    ) { Text(strings.text(UiTextAutopilot.ACTION_ROLLBACK)) }
                                }
                                TextButton(
                                    onClick = { onRemovePack(pack.packId) },
                                    modifier = Modifier.testTag("autopilot-pack-remove-${pack.packId}")
                                ) { Text(strings.text(UiTextAutopilot.ACTION_REMOVE)) }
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
