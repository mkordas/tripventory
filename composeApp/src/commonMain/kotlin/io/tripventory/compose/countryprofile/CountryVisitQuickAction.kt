package io.tripventory.compose.countryprofile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.VisitDraft
import io.tripventory.compose.ManualVisitResult
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.newUuid
import io.tripventory.compose.saveManualVisit
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.compose.LocalPlaceQuickActions
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.StepWhenField
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextCountryProfile
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.rememberToday
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import io.tripventory.shared.countryprofile.CountryProfileDto
import io.tripventory.shared.domain.CheckInDates
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.launch

/**
 * Compact action strip + inline visit composer on Country Profile.
 * Uses tap-only [StepWhenField] inline (never inside a Dialog) and respects opt-in manual country marking.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryProfileVisitBar(
    profile: CountryProfileDto,
    api: TravelDataApi,
    readCache: OfflineReadCache?,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    currentInk: () -> InkState?,
    onCommitted: suspend (VisitEpisodeDto, CheckInDates, InkState?) -> Unit,
    onQueued: suspend () -> Unit,
    manualAllowed: Boolean,
    onManualAllowedChanged: (Boolean) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val quickActions = LocalPlaceQuickActions.current
    val scheme = MaterialTheme.colorScheme
    val emerald = TripventorySemanticColors.success
    val onEmerald = TripventorySemanticColors.onSuccessContainer

    val today = rememberToday()
    val composerFocus = remember { BringIntoViewRequester() }
    LaunchedEffect(expanded) {
        if (expanded) {
            withFrameNanos { }
            composerFocus.bringIntoView()
        }
    }
    var visitPick by remember(accountNamespace, profile.geoEntityId) { mutableStateOf(WhenPick()) }
    var busy by remember(accountNamespace, profile.geoEntityId) { mutableStateOf(false) }
    var statusMessage by remember(accountNamespace, profile.geoEntityId) { mutableStateOf<Pair<Boolean, String>?>(null) }
    val parsedDate = CheckInDates.resolve(visitPick.toCheckInWhen(), today)

    val intent = remember(accountNamespace, profile.geoEntityId) { VisitDraft() }
    var repeatGroup by remember(accountNamespace, profile.geoEntityId) { mutableStateOf(newUuid()) }

    fun saveVisit() {
        if (busy) return
        val dateSpec = parsedDate ?: return
        val dates = CheckInDates(dateSpec.precision, dateSpec.startsOn, dateSpec.endsOn)
        val priorInk = currentInk()
        busy = true
        statusMessage = null
        val request = CreateVisitRequestDto(
            geoEntityId = profile.geoEntityId,
            precision = dates.precision,
            startsOn = dates.startsOn,
            endsOn = dates.endsOn,
            stayGroupId = repeatGroup.takeIf { profile.visited },
        )
        val intentId = intent.operationFor(request, offlineOutbox::newClientMutationId)
        scope.launch {
            try {
                val outcome = saveManualVisit(request, offlineOutbox,
                    queueOnly = OfflineMode.disconnected.value, operationId = intentId,
                    create = { visit, id -> api.createVisitIdempotent(visit, id, accountNamespace) })
                when (outcome) {
                    is ManualVisitResult.Saved, ManualVisitResult.Queued -> {
                        focus.clearFocus(force = true)
                        visitPick = WhenPick()
                        onExpandedChange(false)
                        intent.finishSubmission()
                        repeatGroup = newUuid()
                        if (outcome is ManualVisitResult.Saved) {
                            onCommitted(outcome.visit, dates, priorInk)
                        } else {
                            onQueued()
                        }
                    }
                    ManualVisitResult.StorageFailed -> statusMessage = false to strings.text(UiTextWorld.VISIT_OFFLINE_FAILED)
                    is ManualVisitResult.Rejected -> statusMessage = false to strings.text(UiTextCountryProfile.VISIT_SAVE_FAILED)
                }
            } finally {
                busy = false
            }
        }
    }

    fun enableManualAndSave() {
        if (busy || parsedDate == null) return
        busy = true
        statusMessage = null
        scope.launch {
            // Consent changes only this setting, never a cached or stale category selection.
            val request = UpdateCountryCategoryPreferencesDto(allowManualCountryMarking = true)
            cancellableRunCatching { api.updateCountryCategoryPreferences(request) }
                .onSuccess { updated ->
                    cancellableRunCatching { readCache?.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), updated) }
                    onManualAllowedChanged(updated.allowManualCountryMarking)
                    if (updated.allowManualCountryMarking) {
                        busy = false
                        saveVisit()
                        return@launch
                    }
                    statusMessage = false to strings.text(UiTextCountryProfile.VISIT_SAVE_FAILED)
                    busy = false
                }
                .onFailure {
                    statusMessage = false to strings.text(UiTextCountryProfile.VISIT_SAVE_FAILED)
                    busy = false
                }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().bringIntoViewRequester(composerFocus),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().testTag("cp-visit-bar"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            QuickBarPill(
                icon = if (expanded) Icons.Filled.Close else Icons.Filled.Add,
                label = strings.text(
                    if (profile.visited) UiTextCountryProfile.VISIT_ADD_ANOTHER else UiTextCountryProfile.VISIT_ADD
                ),
                container = if (profile.visited) scheme.surfaceContainerHighest else emerald.copy(alpha = 0.16f),
                content = if (profile.visited) scheme.onSurface else onEmerald,
                border = if (profile.visited) scheme.outlineVariant.copy(alpha = 0.7f) else emerald.copy(alpha = 0.45f),
                testTag = "cp-add-visit-toggle",
                onClick = {
                    focus.clearFocus(force = true)
                    statusMessage = null
                    if (!busy) onExpandedChange(!expanded)
                },
            )
            if (quickActions != null) {
                QuickBarPill(
                    icon = StatIcons.FlightTakeoff,
                    label = strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_FLIGHT),
                    container = scheme.primary.copy(alpha = 0.12f),
                    content = Color(0xFFCBD6FF),
                    border = scheme.primary.copy(alpha = 0.34f),
                    testTag = "cp-add-flight",
                    onClick = {
                        focus.clearFocus(force = true)
                        quickActions.onAddFlight()
                    },
                )
                QuickBarPill(
                    icon = StatIcons.Explore,
                    label = strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_TRIP),
                    container = scheme.surfaceContainer,
                    content = scheme.onSurface,
                    border = scheme.outlineVariant.copy(alpha = 0.65f),
                    testTag = "cp-add-trip",
                    onClick = {
                        focus.clearFocus(force = true)
                        quickActions.onAddTrip()
                    },
                )
            }
        }

        statusMessage?.let { (ok, text) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.testTag("cp-visit-status"),
            ) {
                if (ok) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = emerald, modifier = Modifier.size(16.dp))
                }
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (ok) onEmerald else scheme.error,
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = scheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, emerald.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().testTag("cp-visit-composer"),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${strings.text(UiTextCountryProfile.VISIT_QUICK_TITLE)} · ${profile.name}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                focus.clearFocus(force = true)
                                onExpandedChange(false)
                            },
                            enabled = !busy,
                            modifier = Modifier.size(40.dp).testTag("cp-visit-close"),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = strings.text(UiText.COMMON_CANCEL))
                        }
                    }

                    StepWhenField(
                        pick = visitPick,
                        onPick = { visitPick = it },
                        label = strings.text(UiTextEntity.CHECKIN_WHEN),
                        tag = "cp-visit-when",
                        modifier = Modifier.fillMaxWidth(),
                        showEnd = false,
                        enabled = !busy,
                    )
                    if (parsedDate == null) {
                        Text(
                            text = strings.text(UiTextWorld.COUNTRY_VISIT_DATE_INVALID),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.error,
                        )
                    }
                    if (!manualAllowed) {
                        Text(
                            text = strings.text(UiTextWorld.OVERVIEW_COUNTRY_RECORD_TIP),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                enabled = !busy && parsedDate != null,
                                onClick = ::enableManualAndSave,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = emerald,
                                    contentColor = TripventorySemanticColors.onSuccess,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier.heightIn(min = 44.dp).testTag("cp-visit-enable-manual"),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(
                                    strings.text(UiTextCountryProfile.VISIT_MANUAL_ENABLE),
                                    modifier = Modifier.padding(start = 6.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                            if (quickActions != null) {
                                OutlinedButton(
                                    onClick = {
                                        focus.clearFocus(force = true)
                                        quickActions.onAddFlight()
                                    },
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) {
                                    Text(strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_FLIGHT))
                                }
                                OutlinedButton(
                                    onClick = {
                                        focus.clearFocus(force = true)
                                        quickActions.onAddTrip()
                                    },
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) {
                                    Text(strings.text(UiTextWorld.OVERVIEW_COUNTRY_ADD_TRIP))
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = {
                                    focus.clearFocus(force = true)
                                    onExpandedChange(false)
                                },
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) {
                                Text(strings.text(UiText.COMMON_CANCEL))
                            }
                            Button(
                                enabled = !busy && parsedDate != null,
                                onClick = ::saveVisit,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = emerald,
                                    contentColor = TripventorySemanticColors.onSuccess,
                                ),
                                modifier = Modifier.heightIn(min = 44.dp).testTag("cp-visit-save"),
                            ) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(
                                    strings.text(
                                        if (profile.visited) UiTextCountryProfile.VISIT_ADD_ANOTHER else UiTextCountryProfile.VISIT_ADD
                                    ),
                                    modifier = Modifier.padding(start = 6.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun QuickBarPill(
    icon: ImageVector,
    label: String,
    container: Color,
    content: Color,
    border: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = container,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = content,
                maxLines = 1,
            )
        }
    }
}
