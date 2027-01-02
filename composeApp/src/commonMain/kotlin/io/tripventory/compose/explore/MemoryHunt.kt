package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.art.InkState
import io.tripventory.compose.explore.ExplorePlaceArt as PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.domain.CheckInDates
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.MemoryHuntItemDto
import io.tripventory.shared.domain.RarityTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/** User-invoked, read-only discovery until an explicit, atomic first-visit confirmation. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MemoryHuntSection(
    api: TravelDataApi, accountNamespace: String, entityId: String, destination: String, today: LocalDate, memory: SetBrowseMemory,
    onOpenEntity: (String) -> Unit, onChanged: () -> Unit, onShowOnMap: (Set<String>) -> Unit
) {
    val strings = LocalUiStrings.current
    val inkInMoment = LocalInkInMoment.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    // Open and skipped survive opening a place and coming back; the list itself is fetched again (no cached membership).
    val restored = remember(entityId) { memory.hunt(entityId) }
    var open by remember(entityId) { mutableStateOf(restored != null) }
    var state by remember(entityId) { mutableStateOf(MemoryHuntState(skipped = restored?.skipped.orEmpty())) }
    var marking by remember(entityId) { mutableStateOf<EntityDetailDto?>(null) }
    var detailLoading by remember(entityId) { mutableStateOf<String?>(null) }
    var detailFailed by remember(entityId) { mutableStateOf<String?>(null) }
    var saving by remember(entityId) { mutableStateOf(false) }
    var saveFailed by remember(entityId) { mutableStateOf<String?>(null) }
    var notice by remember(entityId) { mutableStateOf<String?>(null) }
    var pageJob by remember(entityId) { mutableStateOf<Job?>(null) }
    var detailJob by remember(entityId) { mutableStateOf<Job?>(null) }

    fun loadPage(first: Boolean) {
        val next = state.begin(first)
        if (!state.started(next)) return
        val requestedCursor = if (first) null else state.cursor
        val requested = next.request
        state = next
        pageJob?.cancel()
        pageJob = scope.launch {
            try {
                state = state.accept(requested, first, api.memoryHunt(entityId, requestedCursor))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state = state.fail(requested, first)
            }
        }
    }

    fun loadDetail(id: String) {
        if (saving || detailLoading != null) return
        detailJob?.cancel()
        marking = null
        detailLoading = id
        detailFailed = null
        saveFailed = null
        notice = null
        detailJob = scope.launch {
            try {
                val target = api.entityDetail(id)
                if (detailLoading == id) {
                    if (target == null) detailFailed = id
                    else if (target.visited) {
                        state = state.confirm(id)
                        onChanged()
                    } else marking = target
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (detailLoading == id) detailFailed = id
            } finally {
                if (detailLoading == id) detailLoading = null
            }
        }
    }

    // Reopening or coming back fetches page one again; saving a place never does (the list keeps its loaded pages).
    LaunchedEffect(open) { if (open) loadPage(first = true) }
    LaunchedEffect(open, state.skipped) { memory.putHunt(entityId, if (open) HuntNavigation(state.skipped) else null) }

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
        val shown = state.visible
        if (shown.isNotEmpty()) {
            io.tripventory.compose.explore.lens.HuntShowOnMapButton(
                onClick = { onShowOnMap(shown.map { it.geoEntityId }.toSet()) },
                tag = "memory-hunt-show-map",
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("memory-hunt-list")) {
            shown.forEachIndexed { index, item -> key(item.geoEntityId) {
                val id = item.geoEntityId
                val tier = RarityTier.entries.firstOrNull { it.name == item.rarityTier }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (index % 2 == 0) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val information: @Composable () -> Unit = {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    PlaceArt(artKey = item.artKey, category = CollectibleCategory.fromPlaceCode(item.categoryCode), state = InkState.GHOST, size = 60.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().clickable(enabled = !saving, role = Role.Button) { onOpenEntity(id) }
                                                .testTag("memory-hunt-name"),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f))
                                            androidx.compose.material3.Icon(
                                                androidx.compose.material.icons.Icons.Filled.KeyboardArrowRight,
                                                contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        // Collection memberships, additional categories and points remain on the entity card.
                                        // The hunt is a quick recognition task, not a catalogue specification sheet.
                                        val category = (item.categoryCode ?: item.categoryCodes.firstOrNull())?.let { code ->
                                            val labelKey = UiTextEntity.CATEGORY_PREFIX + code.lowercase()
                                            attractionCategoryLabel(code, item.artKey, strings)
                                                ?: strings.text(labelKey).takeIf { it != labelKey }
                                                ?: code.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                                        }
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            category?.let {
                                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.testTag("memory-hunt-category"))
                                            }
                                            if (tier != null) RarityBadge(tier)
                                        }
                                    }
                                }
                            }
                            val actions: @Composable () -> Unit = {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ActionPill(text = strings.text(UiTextEntity.HUNT_MARK), icon = StatIcons.Check, filled = true,
                                        enabled = !saving && detailLoading == null && marking?.id != id,
                                        modifier = Modifier.testTag("memory-hunt-mark-$id"), onClick = { focus.clearFocus(force = true); loadDetail(id) })
                                    TextButton(enabled = !saving, onClick = {
                                        focus.clearFocus(force = true)
                                        if (detailLoading == id) { detailLoading = null; detailJob?.cancel() }
                                        if (marking?.id == id) marking = null
                                        if (detailFailed == id) detailFailed = null
                                        state = state.skip(id)
                                    }, modifier = Modifier.testTag("memory-hunt-skip-$id")) { Text(strings.text(UiTextEntity.HUNT_SKIP)) }
                                }
                            }
                            if (maxWidth >= 640.dp) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) { information() }
                                    actions()
                                }
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    information()
                                    actions()
                                }
                            }
                        }
                        if (detailLoading == id) Text(strings.text(UiTextEntity.HUNT_LOADING), style = MaterialTheme.typography.bodySmall)
                        if (detailFailed == id) {
                            Text(strings.text(UiTextEntity.CHECKIN_FAILED), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { loadDetail(id) }, enabled = !saving) { Text(strings.text(UiTextEntity.HUNT_RETRY)) }
                        }
                        val target = marking
                        if (target != null && target.id == id) HumanCheckInSheet(
                            api = api, accountNamespace = accountNamespace, entity = target, today = today, busy = saving, failedMessage = saveFailed,
                            onDismiss = { if (!saving) marking = null },
                            onConfirm = { confirmedTarget, dates, countryIds ->
                                if (!saving) {
                                    saving = true
                                    saveFailed = null
                                    scope.launch {
                                        try {
                                            val visit = api.createVisit(CreateVisitRequestDto(confirmedTarget.id, dates.precision, dates.startsOn, dates.endsOn,
                                                countryGeoEntityIds = countryIds.takeIf { it.isNotEmpty() }, firstVisitOnly = true))
                                            enqueueInkInMoment(
                                                controller = inkInMoment,
                                                entityType = confirmedTarget.entityType,
                                                placeId = confirmedTarget.id,
                                                placeName = confirmedTarget.name,
                                                artKey = confirmedTarget.artKey,
                                                categoryCode = confirmedTarget.categoryCode,
                                                visit = visit,
                                                dates = CheckInDates(dates.precision, dates.startsOn, dates.endsOn),
                                                wasVisited = false,
                                                afterUndo = {
                                                    state = state.copy(confirmed = state.confirmed - id)
                                                    notice = null
                                                    if (open) loadPage(first = true)
                                                    onChanged()
                                                },
                                                undatedLabel = strings.text(UiTextEntity.CHECKIN_UNDATED),
                                                todayLabel = strings.text(UiTextEntity.CHECKIN_TODAY),
                                                monthName = strings::shortMonthName,
                                            )
                                            state = state.confirm(id)
                                            marking = null
                                            notice = strings.text(UiTextEntity.HUNT_SAVED, confirmedTarget.name)
                                            onChanged()
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (error: ApiCallException) {
                                            if (error.statusCode == 409) {
                                                // The place already has a different live visit: nothing was changed, and the user is told so.
                                                state = state.confirm(id)
                                                marking = null
                                                notice = strings.text(UiTextEntity.HUNT_ALREADY, confirmedTarget.name)
                                                onChanged()
                                            } else saveFailed = strings.text(UiTextEntity.CHECKIN_FAILED)
                                        } catch (_: Exception) {
                                            saveFailed = strings.text(UiTextEntity.CHECKIN_FAILED)
                                        } finally {
                                            saving = false
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            } }
        }
        when {
            state.loading -> Text(strings.text(UiTextEntity.HUNT_LOADING), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("memory-hunt-loading"))
            state.failedFirst != null -> {
                Text(strings.text(UiTextEntity.HUNT_FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("memory-hunt-failed"))
                TextButton(onClick = { loadPage(first = state.failedFirst == true) }, enabled = !saving, modifier = Modifier.testTag("memory-hunt-retry")) { Text(strings.text(UiTextEntity.HUNT_RETRY)) }
            }
            state.empty == HuntEmpty.NOTHING_LEFT -> Text(strings.text(UiTextEntity.HUNT_EMPTY), modifier = Modifier.testTag("memory-hunt-empty"))
            state.empty == HuntEmpty.ALL_SKIPPED -> TextButton(onClick = { state = state.showSkipped() }, modifier = Modifier.testTag("memory-hunt-show-skipped")) {
                Text(strings.text(UiTextEntity.HUNT_SHOW_SKIPPED))
            }
        }
        if (state.canLoadMore) TextButton(enabled = !saving, onClick = { loadPage(first = false) }, modifier = Modifier.testTag("memory-hunt-more")) {
            Text(strings.text(UiTextEntity.HUNT_MORE))
        }
        TextButton(enabled = !saving, onClick = {
            focus.clearFocus(force = true)
            pageJob?.cancel(); detailLoading = null; detailJob?.cancel()
            detailFailed = null; marking = null; notice = null
            state = state.close(); open = false
        }, modifier = Modifier.testTag("memory-hunt-close")) {
            Text(strings.text(UiTextEntity.HUNT_CLOSE))
        }
    }
}
