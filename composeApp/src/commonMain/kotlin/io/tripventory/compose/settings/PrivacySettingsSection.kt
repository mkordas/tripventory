package io.tripventory.compose.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import io.tripventory.compose.wrapped.sharedSnapshotLink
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextPrivacy
import io.tripventory.compose.platformCopyText
import io.tripventory.compose.platformWebBaseUrl
import io.tripventory.shared.api.CreateRedactedSnapshotRequestDto
import io.tripventory.shared.api.CreatedRedactedSnapshotDto
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacyScopeSettingDto
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.api.PrivacyVisibilityDto
import io.tripventory.shared.api.UpdatePrivacyScopeRequestDto
import kotlinx.coroutines.launch

/**
 * Settings section for TV-271: fail-closed `ONLY_ME` granular visibility scopes and
 * revocable redacted snapshot share links (pre-aggregated summary figures only).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivacySettingsSection(
    api: TravelDataApi,
    modifier: Modifier = Modifier,
    showSectionTitle: Boolean = true,
    onShareSnapshotCreated: () -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()

    var settings by remember { mutableStateOf<PrivacySettingsResponseDto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var newlyCreated by remember { mutableStateOf<CreatedRedactedSnapshotDto?>(null) }
    var linkCopied by remember(newlyCreated) { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            loading = true
            errorMessage = null
            runCatching { api.getPrivacySettings() }
                .onSuccess { settings = it }
                .onFailure { errorMessage = strings.text(UiTextPrivacy.LOAD_FAILED) }
            loading = false
        }
    }

    LaunchedEffect(api) { reload() }

    Column(
        modifier = modifier.fillMaxWidth().testTag("privacy-settings-section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showSectionTitle) {
            Text(
                text = strings.text(UiTextPrivacy.SECTION_TITLE),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
        Text(
            text = strings.text(UiTextPrivacy.SECTION_INTRO),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
            modifier = Modifier.testTag("privacy-default-badge")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = strings.text(UiTextPrivacy.DEFAULT_BADGE),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        if (loading && settings == null) {
            Text(
                text = strings.text(UiTextPrivacy.LOADING),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        errorMessage?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("privacy-error")
            )
        }

        val current = settings
        if (current != null) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    current.scopes.forEachIndexed { index, scopeSetting ->
                        PrivacyScopeRow(
                            setting = scopeSetting,
                            enabled = !busy,
                            onToggle = { enableShareLinks ->
                                if (busy) return@PrivacyScopeRow
                                busy = true
                                errorMessage = null
                                val target = if (enableShareLinks) {
                                    PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT
                                } else {
                                    PrivacyVisibilityDto.ONLY_ME
                                }
                                scope.launch {
                                    runCatching {
                                        api.updatePrivacyScope(
                                            scopeSetting.scope,
                                            UpdatePrivacyScopeRequestDto(visibility = target)
                                        )
                                    }.onSuccess { updated ->
                                        settings = updated
                                        if (target == PrivacyVisibilityDto.ONLY_ME && newlyCreated?.snapshot?.scope == scopeSetting.scope) {
                                            newlyCreated = null
                                        }
                                    }.onFailure {
                                        errorMessage = strings.text(UiTextPrivacy.UPDATE_FAILED)
                                    }
                                    busy = false
                                }
                            }
                        )
                        if (index < current.scopes.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        }
                    }
                }
            }

            // D23: both share-link buttons use the same shape and stay single-line (stacked on narrow screens, side-by-side on wide).
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackActions = maxWidth < 460.dp
                val buttonShape = MaterialTheme.shapes.small
                val wrappedAction: @Composable (Modifier) -> Unit = { buttonModifier ->
                    OutlinedButton(
                        onClick = {
                            if (busy) return@OutlinedButton
                            busy = true
                            errorMessage = null
                            scope.launch {
                                runCatching {
                                    api.createRedactedSnapshot(
                                        CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.WRAPPED_SUMMARY)
                                    )
                                }.onSuccess { created ->
                                    newlyCreated = created
                                    onShareSnapshotCreated()
                                    runCatching { api.getPrivacySettings() }.onSuccess { settings = it }
                                }.onFailure {
                                    errorMessage = strings.text(UiTextPrivacy.CREATE_LINK_FAILED)
                                }
                                busy = false
                            }
                        },
                        enabled = !busy,
                        shape = buttonShape,
                        modifier = buttonModifier.heightIn(min = 48.dp).testTag("privacy-create-wrapped-link")
                    ) {
                        Text(
                            text = if (busy) strings.text(UiTextPrivacy.CREATING_LINK)
                            else strings.text(UiTextPrivacy.CREATE_WRAPPED_LINK),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val trophyAction: @Composable (Modifier) -> Unit = { buttonModifier ->
                    OutlinedButton(
                        onClick = {
                            if (busy) return@OutlinedButton
                            busy = true
                            errorMessage = null
                            scope.launch {
                                runCatching {
                                    api.createRedactedSnapshot(
                                        CreateRedactedSnapshotRequestDto(scope = PrivacyScopeDto.TROPHY_CABINET)
                                    )
                                }.onSuccess { created ->
                                    newlyCreated = created
                                    onShareSnapshotCreated()
                                    runCatching { api.getPrivacySettings() }.onSuccess { settings = it }
                                }.onFailure {
                                    errorMessage = strings.text(UiTextPrivacy.CREATE_LINK_FAILED)
                                }
                                busy = false
                            }
                        },
                        enabled = !busy,
                        shape = buttonShape,
                        modifier = buttonModifier.heightIn(min = 48.dp).testTag("privacy-create-trophy-link")
                    ) {
                        Text(
                            text = if (busy) strings.text(UiTextPrivacy.CREATING_LINK)
                            else strings.text(UiTextPrivacy.CREATE_TROPHY_LINK),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (stackActions) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        wrappedAction(Modifier.fillMaxWidth())
                        trophyAction(Modifier.fillMaxWidth())
                    }
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        wrappedAction(Modifier)
                        trophyAction(Modifier)
                    }
                }
            }

            newlyCreated?.let { created ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth().testTag("privacy-created-link-card")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = strings.text(UiTextPrivacy.NEW_LINK_READY),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        // TV-376: on the web the link opens the read-only card page; elsewhere only the API path exists.
                        val webLink = sharedSnapshotLink(platformWebBaseUrl(), created.shareToken)
                        Text(
                            text = webLink ?: created.sharePath,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("privacy-created-link-path")
                        )
                        if (webLink != null) {
                            OutlinedButton(
                                onClick = { linkCopied = platformCopyText(webLink) },
                                modifier = Modifier.testTag("privacy-copy-link")
                            ) { Text(strings.text(if (linkCopied) UiTextPrivacy.LINK_COPIED else UiTextPrivacy.COPY_LINK)) }
                        }
                        Text(
                            text = strings.text(UiTextPrivacy.NEW_LINK_HINT),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            Text(
                text = strings.text(UiTextPrivacy.ACTIVE_LINKS_TITLE),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )

            if (current.activeSnapshots.isEmpty()) {
                Text(
                    text = strings.text(UiTextPrivacy.NO_ACTIVE_LINKS),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("privacy-no-active-links")
                )
            } else {
                current.activeSnapshots.forEach { snapshot ->
                    Row(
                        modifier = Modifier.fillMaxWidth().testTag("privacy-snapshot-${snapshot.id}"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = snapshot.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${scopeLabel(snapshot.scope)} · ${snapshot.tokenPrefix}…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = {
                                if (busy) return@TextButton
                                busy = true
                                errorMessage = null
                                scope.launch {
                                    runCatching { api.revokeRedactedSnapshot(snapshot.id) }
                                        .onSuccess {
                                            if (newlyCreated?.snapshot?.id == snapshot.id) {
                                                newlyCreated = null
                                            }
                                            runCatching { api.getPrivacySettings() }.onSuccess { settings = it }
                                        }
                                        .onFailure {
                                            errorMessage = strings.text(UiTextPrivacy.REVOKE_FAILED)
                                        }
                                    busy = false
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.testTag("privacy-revoke-${snapshot.id}")
                        ) {
                            Text(strings.text(UiTextPrivacy.REVOKE_ACTION))
                        }
                    }
                }
            }
        }
        val autopilot = io.tripventory.compose.autopilot.LocalAutopilotController.current
        if (autopilot != null) {
            androidx.compose.runtime.LaunchedEffect(autopilot) { autopilot.ensureLoaded() }
            io.tripventory.compose.autopilot.AutopilotSettingsSection(
                strings = strings,
                prefs = autopilot.prefs,
                suppressedCount = autopilot.suppressedCount,
                incognitoPreset = autopilot.incognitoPreset,
                availablePacks = autopilot.availablePacks,
                installedPacks = autopilot.installedPacks,
                privacyZones = autopilot.privacyZones,
                lastError = autopilot.lastError,
                onUpdatePrefs = autopilot::updatePreferences,
                onIncognito = autopilot::activateIncognito,
                onClearIncognito = autopilot::clearIncognito,
                onAddPrivacyZone = autopilot::addPrivacyZone,
                onRemovePrivacyZone = autopilot::removePrivacyZone,
                onInstallPack = { autopilot.installOfflinePack(it) },
                onRollbackPack = autopilot::rollbackOfflinePack,
                onRemovePack = autopilot::removeOfflinePack,
                onResetSuppressions = autopilot::resetSuppressions,
                onRevokeAll = autopilot::revokeAll
            )
        }
    }
}

@Composable
private fun PrivacyScopeRow(
    setting: PrivacyScopeSettingDto,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val strings = LocalUiStrings.current
    val isShareEnabled = setting.visibility == PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("privacy-scope-${setting.scope.name.lowercase()}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = scopeLabel(setting.scope),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = when {
                    !setting.shareLinkEligible -> strings.text(UiTextPrivacy.LOCKED_ONLY_ME)
                    isShareEnabled -> strings.text(UiTextPrivacy.VISIBILITY_SHARE_LINK)
                    else -> strings.text(UiTextPrivacy.VISIBILITY_ONLY_ME)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (setting.shareLinkEligible) {
            Switch(
                checked = isShareEnabled,
                onCheckedChange = onToggle,
                enabled = enabled,
                modifier = Modifier.testTag("privacy-switch-${setting.scope.name.lowercase()}")
            )
        } else {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(end = 6.dp).size(18.dp)
            )
        }
    }
}

@Composable
private fun scopeLabel(scope: PrivacyScopeDto): String {
    val strings = LocalUiStrings.current
    return when (scope) {
        PrivacyScopeDto.WRAPPED_SUMMARY -> strings.text(UiTextPrivacy.SCOPE_WRAPPED)
        PrivacyScopeDto.TROPHY_CABINET -> strings.text(UiTextPrivacy.SCOPE_TROPHY)
        PrivacyScopeDto.PROFILE_SUMMARY -> strings.text(UiTextPrivacy.SCOPE_PROFILE)
        PrivacyScopeDto.FLIGHTS_AND_ROUTES -> strings.text(UiTextPrivacy.SCOPE_FLIGHTS)
        PrivacyScopeDto.TRIPS_AND_TRACKS -> strings.text(UiTextPrivacy.SCOPE_TRIPS)
    }
}
