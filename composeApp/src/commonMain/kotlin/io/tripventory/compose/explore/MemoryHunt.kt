package io.tripventory.compose.explore

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.CreateVisitRequestDto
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
    api: TravelDataApi, entityId: String, destination: String, today: LocalDate, reloadKey: Int,
    onOpenEntity: (String) -> Unit, onChanged: () -> Unit
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var open by remember(entityId) { mutableStateOf(false) }
    var items by remember(entityId) { mutableStateOf<List<MemoryHuntItemDto>>(emptyList()) }
    var cursor by remember(entityId) { mutableStateOf<String?>(null) }
    var loading by remember(entityId) { mutableStateOf(false) }
    var failedFirst by remember(entityId) { mutableStateOf<Boolean?>(null) }
    var loadedOnce by remember(entityId) { mutableStateOf(false) }
    var skipped by remember(entityId) { mutableStateOf(setOf<String>()) }
    var confirmed by remember(entityId) { mutableStateOf(setOf<String>()) }
    var marking by remember(entityId) { mutableStateOf<EntityDetailDto?>(null) }
    var detailLoading by remember(entityId) { mutableStateOf<String?>(null) }
    var detailFailed by remember(entityId) { mutableStateOf<String?>(null) }
    var saving by remember(entityId) { mutableStateOf(false) }
    var saveFailed by remember(entityId) { mutableStateOf<String?>(null) }
    var notice by remember(entityId) { mutableStateOf<String?>(null) }
    var pageJob by remember(entityId) { mutableStateOf<Job?>(null) }
    var detailJob by remember(entityId) { mutableStateOf<Job?>(null) }
    var generation by remember(entityId) { mutableStateOf(0) }

    fun loadPage(first: Boolean) {
        if (!first && loading) return
        val requestedCursor = if (first) null else cursor
        pageJob?.cancel()
        generation++
        val requested = generation
        loading = true
        failedFirst = null
        pageJob = scope.launch {
            try {
                val page = api.memoryHunt(entityId, requestedCursor)
                if (requested == generation) {
                    items = ((if (first) emptyList() else items) + page.items)
                        .distinctBy { it.geoEntityId }.filter { it.geoEntityId !in confirmed }
                    cursor = page.nextCursor
                    loadedOnce = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requested == generation) failedFirst = first
            } finally {
                if (requested == generation) loading = false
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
                        confirmed = confirmed + id
                        items = items.filterNot { it.geoEntityId == id }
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
        val shown = items.filter { it.geoEntityId !in skipped && it.geoEntityId !in confirmed }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("memory-hunt-list")) {
            shown.forEach { item -> key(item.geoEntityId) {
                val id = item.geoEntityId
                val tier = RarityTier.entries.firstOrNull { it.name == item.rarityTier }
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                            PlaceArt(artKey = item.artKey, category = CollectibleCategory.fromPlaceCode(item.categoryCode), state = InkState.GHOST, size = 56.dp, rarity = tier)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.testTag("memory-hunt-name").clickable(enabled = !saving, role = Role.Button) { onOpenEntity(id) })
                                val labels = (listOfNotNull(item.categoryCode) + item.categoryCodes).distinct().map { code ->
                                    val labelKey = UiTextEntity.CATEGORY_PREFIX + code.lowercase()
                                    strings.text(labelKey).takeIf { it != labelKey } ?: code.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
                                } + item.sets.map { oneAwaySetName(it, strings) }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    labels.distinct().forEach { label ->
                                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                            Text(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp).testTag("memory-hunt-category"))
                                        }
                                    }
                                }
                                if (tier != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RarityBadge(tier)
                                    item.tp?.let { Text(strings.text(UiTextEntity.TP, it), style = MaterialTheme.typography.labelMedium) }
                                }
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ActionPill(text = strings.text(UiTextEntity.HUNT_MARK), icon = StatIcons.Check, filled = true,
                                enabled = !saving && detailLoading == null && marking?.id != id,
                                modifier = Modifier.testTag("memory-hunt-mark-$id"), onClick = { focus.clearFocus(force = true); loadDetail(id) })
                            TextButton(enabled = !saving, onClick = {
                                focus.clearFocus(force = true)
                                if (detailLoading == id) { detailLoading = null; detailJob?.cancel() }
                                if (marking?.id == id) marking = null
                                if (detailFailed == id) detailFailed = null
                                skipped = skipped + id
                            }, modifier = Modifier.testTag("memory-hunt-skip-$id")) { Text(strings.text(UiTextEntity.HUNT_SKIP)) }
                        }
                        if (detailLoading == id) Text(strings.text(UiTextEntity.HUNT_LOADING), style = MaterialTheme.typography.bodySmall)
                        if (detailFailed == id) {
                            Text(strings.text(UiTextEntity.CHECKIN_FAILED), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { loadDetail(id) }, enabled = !saving) { Text(strings.text(UiTextEntity.HUNT_RETRY)) }
                        }
                        val target = marking
                        if (target != null && target.id == id) HumanCheckInSheet(
                            entity = target, today = today, busy = saving, failedMessage = saveFailed,
                            onDismiss = { if (!saving) marking = null },
                            onConfirm = { dates, countryIds ->
                                if (!saving) {
                                    saving = true
                                    saveFailed = null
                                    scope.launch {
                                        try {
                                            api.createVisit(CreateVisitRequestDto(id, dates.precision, dates.startsOn, dates.endsOn,
                                                countryGeoEntityIds = countryIds.takeIf { it.isNotEmpty() }, firstVisitOnly = true))
                                            generation++
                                            pageJob?.cancel()
                                            loading = false
                                            confirmed = confirmed + id
                                            items = items.filterNot { it.geoEntityId == id }
                                            marking = null
                                            notice = strings.text(UiTextEntity.HUNT_SAVED, target.name)
                                            onChanged()
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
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
            loading -> Text(strings.text(UiTextEntity.HUNT_LOADING), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("memory-hunt-loading"))
            failedFirst != null -> {
                Text(strings.text(UiTextEntity.HUNT_FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("memory-hunt-failed"))
                TextButton(onClick = { loadPage(first = failedFirst == true) }, enabled = !saving, modifier = Modifier.testTag("memory-hunt-retry")) { Text(strings.text(UiTextEntity.HUNT_RETRY)) }
            }
            shown.isEmpty() && cursor == null && loadedOnce -> {
                if (skipped.isEmpty()) Text(strings.text(UiTextEntity.HUNT_EMPTY), modifier = Modifier.testTag("memory-hunt-empty"))
                else TextButton(onClick = { skipped = emptySet(); loadPage(first = true) }, modifier = Modifier.testTag("memory-hunt-show-skipped")) { Text(strings.text(UiTextEntity.HUNT_RETRY)) }
            }
        }
        if (cursor != null && !loading && failedFirst == null) TextButton(enabled = !saving, onClick = { loadPage(first = false) }, modifier = Modifier.testTag("memory-hunt-more")) {
            Text(strings.text(UiTextEntity.HUNT_MORE))
        }
        TextButton(enabled = !saving, onClick = {
            focus.clearFocus(force = true)
            generation++; pageJob?.cancel(); detailLoading = null; detailJob?.cancel()
            loading = false; detailFailed = null; marking = null
            skipped = emptySet(); confirmed = emptySet(); items = emptyList(); cursor = null; loadedOnce = false; notice = null; open = false
        }, modifier = Modifier.testTag("memory-hunt-close")) {
            Text(strings.text(UiTextEntity.HUNT_CLOSE))
        }
    }
}
