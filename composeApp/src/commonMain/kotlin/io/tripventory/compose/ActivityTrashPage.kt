package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.TrashedActivityDto
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** Trash (`#/trash`): deleted activities from the last 30 days, each with the day it was deleted, the days left and *Restore*. */
@Composable
internal fun ActivityTrashPage(
    api: TravelDataApi,
    strings: UiStrings,
    onBack: () -> Unit,
    onRestored: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val backFocusRequester = remember { FocusRequester() }
    val firstRestoreFocusRequester = remember { FocusRequester() }
    var items by remember { mutableStateOf<List<TrashedActivityDto>?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var restoring by remember { mutableStateOf(false) }
    var focusedRestoreId by remember { mutableStateOf<String?>(null) }
    var backFocused by remember { mutableStateOf(false) }

    suspend fun load() {
        cancellableRunCatching { api.listTrash() }
            .onSuccess { items = it; loadFailed = false }
            .onFailure { if (items == null) loadFailed = true }
    }
    // Entering a new screen must leave keyboard users inside its focus order.
    // Do this once, not again when the list refreshes or a row disappears.
    LaunchedEffect(backFocusRequester) { backFocusRequester.requestFocus() }
    LaunchedEffect(api) { load() }

    Column(Modifier.fillMaxWidth().testTag("trash-page"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Layout(modifier = if (backFocused) Modifier.testTag("trash-back-focus-ready") else Modifier, content = {
            TextButton(
                onClick = onBack,
                modifier = Modifier.testTag("trash-back")
                    .focusRequester(backFocusRequester)
                    .focusProperties {
                        if (!restoring && !items.isNullOrEmpty()) next = firstRestoreFocusRequester
                    }
                    .onFocusChanged { backFocused = it.isFocused },
            ) { Text(strings.text(UiTextTrash.BACK)) }
            Text(
                text = strings.text(UiTextTrash.TITLE),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("trash-heading").semantics { heading() },
            )
        }) { measurables, constraints ->
            // Measure each child at full width; squeezing the title into the leftover space
            // can split a single translated word before a flow layout decides to wrap.
            val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
            val back = measurables[0].measure(childConstraints)
            val title = measurables[1].measure(childConstraints)
            val horizontalGap = 12.dp.roundToPx()
            val verticalGap = 8.dp.roundToPx()
            val rowWidth = back.width + horizontalGap + title.width
            val fitsInRow = rowWidth <= constraints.maxWidth
            val width = if (fitsInRow) rowWidth else maxOf(back.width, title.width)
            val height = if (fitsInRow) maxOf(back.height, title.height) else back.height + verticalGap + title.height
            layout(width.coerceAtLeast(constraints.minWidth), height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
                if (fitsInRow) {
                    back.placeRelative(0, (height - back.height) / 2)
                    title.placeRelative(back.width + horizontalGap, (height - title.height) / 2)
                } else {
                    back.placeRelative(0, 0)
                    title.placeRelative(0, back.height + verticalGap)
                }
            }
        }
        notice?.let {
            Text(it, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("trash-notice").semantics { liveRegion = LiveRegionMode.Polite })
        }
        val list = items
        when {
            loadFailed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(UiTextTrash.LOAD_FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("trash-load-failed"))
                TextButton(onClick = { scope.launch { loadFailed = false; load() } }) { Text(strings.text(UiTextTrash.RETRY)) }
            }
            list == null -> Text(strings.text(UiTextTrash.LOADING))
            list.isEmpty() -> Text(strings.text(UiTextTrash.EMPTY), modifier = Modifier.testTag("trash-empty"))
            else -> list.forEach { item ->
                key(item.activityId) {
                    TrashRow(
                        item, strings, busy = restoring,
                        restoreFocusRequester = firstRestoreFocusRequester.takeIf { list.first().activityId == item.activityId },
                        restoreFocused = focusedRestoreId == item.activityId,
                        onRestoreFocusChanged = { focused ->
                            if (focused) focusedRestoreId = item.activityId
                            else if (focusedRestoreId == item.activityId) focusedRestoreId = null
                        },
                    ) {
                        if (restoring) return@TrashRow
                        // A focused Restore button is about to be disabled. Move its focus first,
                        // while the keyboard still has a target; leave other focus untouched.
                        if (focusedRestoreId == item.activityId) backFocusRequester.requestFocus()
                        restoring = true
                        scope.launch {
                            try {
                                cancellableRunCatching { api.restoreActivity(item.activityId) }
                                    .onSuccess {
                                        if (focusedRestoreId == item.activityId) focus.clearFocus(force = true)
                                        items = items?.filterNot { it.activityId == item.activityId }
                                        notice = strings.text(UiTextTrash.RESTORED)
                                        onRestored()
                                        load()
                                    }
                                    .onFailure { error ->
                                        notice = when {
                                            ActivityTrashLogic.isExpired(error) -> {
                                                // The server already confirmed this row is gone. Do not leave an
                                                // impossible action visible while waiting for another network read.
                                                if (focusedRestoreId == item.activityId) focus.clearFocus(force = true)
                                                items = items?.filterNot { it.activityId == item.activityId }
                                                strings.text(UiTextTrash.RESTORE_EXPIRED)
                                            }
                                            else -> ActivityTrashLogic.conflictMessage(error) ?: strings.text(UiTextTrash.RESTORE_FAILED)
                                        }
                                    }
                            } finally {
                                restoring = false
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrashRow(
    item: TrashedActivityDto,
    strings: UiStrings,
    busy: Boolean,
    restoreFocusRequester: FocusRequester?,
    restoreFocused: Boolean,
    onRestoreFocusChanged: (Boolean) -> Unit,
    onRestore: () -> Unit,
) {
    val daysLeft = ActivityTrashLogic.daysLeft(item.purgeAfter, Clock.System.now())
    val day = ActivityTrashLogic.deletedDay(item.deletedAt)?.let(strings::date)
    val flight = item.flightSummary.takeIf { item.activityType == "FLIGHT" }
    val route = flight?.let { summary -> summary.originCode?.let { origin -> summary.destinationCode?.let { "$origin → $it" } } }
    val type = strings.text(ActivityTrashLogic.typeKey(item.activityType))
    val heading = route ?: flight?.flightNumber ?: type
    val restore = strings.text(UiTextTrash.RESTORE)
    val departureDate = flight?.departureDay?.let(strings::date)
    val flightContext = listOfNotNull(route, flight?.flightNumber, departureDate).joinToString(" · ")
    val details = listOfNotNull(
        type.takeIf { heading != type },
        flight?.flightNumber?.takeIf { it != heading },
        departureDate,
    ).joinToString(" · ")
    Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().testTag("trash-row")) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                .then(if (restoreFocused) Modifier.testTag("trash-restore-${item.activityType.lowercase()}-focus-ready") else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(heading, fontWeight = FontWeight.SemiBold)
                if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall)
                day?.let { Text(strings.text(UiTextTrash.DELETED_ON, it), style = MaterialTheme.typography.bodySmall) }
                daysLeft?.let {
                    Text(
                        if (it <= 1) strings.text(UiTextTrash.LAST_DAY) else strings.text(UiTextTrash.DAYS_LEFT, it),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Button(
                onClick = onRestore, enabled = !busy,
                modifier = Modifier.testTag("trash-restore")
                    .then(if (flightContext.isNotEmpty()) Modifier.semantics {
                        contentDescription = "$restore: $flightContext"
                    } else Modifier)
                    .then(restoreFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier)
                    .onFocusChanged { onRestoreFocusChanged(it.isFocused) },
            ) { Text(restore) }
        }
    }
}
