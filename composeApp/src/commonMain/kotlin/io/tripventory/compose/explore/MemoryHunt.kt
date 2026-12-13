package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextEntity
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.MemoryHuntItemDto
import io.tripventory.shared.api.UpdateVisitRequestDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/**
 * Memory Hunt (TV-353), invoked by the user on the card of a collected country or city: unmarked places of that destination,
 * best catalogue rank first. Tapping *Mark visited* opens the normal check-in inline (the user picks date and country side);
 * *Skip* only hides the row for this screen visit. Opening or skipping never writes anything, so a reload simply lists the place again.
 */
@Composable
internal fun MemoryHuntSection(api: TravelDataApi, entityId: String, destination: String, today: LocalDate, reloadKey: Int, onChanged: () -> Unit) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var open by remember(entityId) { mutableStateOf(false) }
    var items by remember(entityId) { mutableStateOf<List<MemoryHuntItemDto>>(emptyList()) }
    var cursor by remember(entityId) { mutableStateOf<String?>(null) }
    var loading by remember(entityId) { mutableStateOf(false) }
    var failed by remember(entityId) { mutableStateOf(false) }
    var loadedOnce by remember(entityId) { mutableStateOf(false) }
    val skipped = remember(entityId) { mutableStateOf(setOf<String>()) }
    var marking by remember(entityId) { mutableStateOf<EntityDetailDto?>(null) }
    var saving by remember(entityId) { mutableStateOf(false) }
    var saveFailed by remember(entityId) { mutableStateOf<String?>(null) }
    var notice by remember(entityId) { mutableStateOf<String?>(null) }
    // A visit created before its country-side update failed: a retry only repeats the update, never a second visit.
    var pendingVisit by remember(entityId) { mutableStateOf<io.tripventory.shared.api.VisitEpisodeDto?>(null) }
    var generation by remember(entityId) { mutableStateOf(0) }

    fun loadPage(first: Boolean) {
        if (!first && loading) return
        // A fresh first page supersedes any request still in flight: its (now stale) result is discarded below.
        if (first) generation++
        val requested = generation
        scope.launch {
            loading = true; failed = false
            try {
                val page = api.memoryHunt(entityId, if (first) null else cursor)
                if (requested == generation) {
                    val known = if (first) emptySet() else items.map { it.geoEntityId }.toSet()
                    items = (if (first) emptyList() else items) + page.items.filter { it.geoEntityId !in known }
                    cursor = page.nextCursor; loadedOnce = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requested == generation) failed = true
            }
            if (requested == generation) loading = false
        }
    }

    LaunchedEffect(open, reloadKey) { if (open) loadPage(first = true) }

    EntitySection(strings.text(UiTextEntity.HUNT_TITLE, destination)) {
        if (!open) {
            ActionPill(
                text = strings.text(UiTextEntity.HUNT_START), icon = StatIcons.Place, filled = false,
                modifier = Modifier.testTag("memory-hunt-start"), onClick = { focus.clearFocus(force = true); open = true }
            )
            return@EntitySection
        }
        Text(strings.text(UiTextEntity.HUNT_INTRO, destination), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        notice?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("memory-hunt-notice")) }
        val shown = items.filter { it.geoEntityId !in skipped.value }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("memory-hunt-list")) {
            shown.forEach { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).testTag("memory-hunt-name"))
                    TextButton(
                        enabled = !saving && marking?.id != item.geoEntityId,
                        onClick = {
                            focus.clearFocus(force = true); notice = null; saveFailed = null; pendingVisit = null
                            scope.launch {
                                try {
                                    marking = api.entityDetail(item.geoEntityId)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    saveFailed = strings.text(UiTextEntity.CHECKIN_FAILED)
                                }
                            }
                        },
                        modifier = Modifier.testTag("memory-hunt-mark-${item.geoEntityId}")
                    ) { Text(strings.text(UiTextEntity.HUNT_MARK)) }
                    TextButton(
                        onClick = { focus.clearFocus(force = true); skipped.value = skipped.value + item.geoEntityId; if (marking?.id == item.geoEntityId) marking = null },
                        modifier = Modifier.testTag("memory-hunt-skip-${item.geoEntityId}")
                    ) { Text(strings.text(UiTextEntity.HUNT_SKIP)) }
                }
                val target = marking
                if (target != null && target.id == item.geoEntityId) HumanCheckInSheet(
                    entity = target, today = today, busy = saving, failedMessage = saveFailed,
                    onDismiss = { marking = null },
                    onConfirm = { dates, countryIds ->
                        scope.launch {
                            saving = true; saveFailed = null
                            try {
                                val created = pendingVisit?.takeIf { it.geoEntityId == target.id }
                                    ?: api.createVisit(CreateVisitRequestDto(target.id, dates.precision, dates.startsOn, dates.endsOn)).also { pendingVisit = it }
                                if (countryIds.isNotEmpty()) api.updateVisit(
                                    created.id, UpdateVisitRequestDto(created.rowVersion, created.precision, created.startsOn, created.endsOn, countryGeoEntityIds = countryIds)
                                )
                                items = items.filter { it.geoEntityId != target.id }
                                pendingVisit = null; marking = null; notice = strings.text(UiTextEntity.HUNT_SAVED, target.name); onChanged()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                saveFailed = (error as? ApiCallException)?.message?.takeIf { it.isNotBlank() } ?: strings.text(UiTextEntity.CHECKIN_FAILED)
                            }
                            saving = false
                        }
                    }
                )
            }
        }
        when {
            loading -> Text(strings.text(UiTextEntity.HUNT_LOADING), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("memory-hunt-loading"))
            failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(UiTextEntity.HUNT_FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("memory-hunt-failed"))
                TextButton(onClick = { loadPage(first = !loadedOnce) }, modifier = Modifier.testTag("memory-hunt-retry")) { Text(strings.text(UiTextEntity.HUNT_RETRY)) }
            }
            shown.isEmpty() && cursor == null && loadedOnce -> Text(strings.text(UiTextEntity.HUNT_EMPTY), modifier = Modifier.testTag("memory-hunt-empty"))
        }
        if (cursor != null && !loading && !failed) TextButton(onClick = { loadPage(first = false) }, modifier = Modifier.testTag("memory-hunt-more")) {
            Text(strings.text(UiTextEntity.HUNT_MORE))
        }
        TextButton(onClick = { focus.clearFocus(force = true); marking = null; open = false }, modifier = Modifier.testTag("memory-hunt-close")) {
            Text(strings.text(UiTextEntity.HUNT_CLOSE))
        }
    }
}
