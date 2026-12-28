package io.tripventory.compose.timeline

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.*
import io.tripventory.compose.explore.WhenPick
import io.tripventory.shared.api.*
import io.tripventory.shared.domain.PrivateMemoryPolicy
import io.tripventory.shared.offline.PrivateMemorySession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal fun PrivateMemoryContentDto.memoryPick(): WhenPick {
    val parts = startsOn?.split('-').orEmpty().map(String::toInt)
    return WhenPick(year = parts.getOrNull(0), month = parts.getOrNull(1), day = parts.getOrNull(2),
        endDay = endsOn?.let { LocalDate.parse(it) })
}

internal fun WhenPick.memoryContent(text: String, list: String, now: LocalDate): PrivateMemoryContentDto {
    val dayValue = if (today) now else start
    val precision = when {
        dayValue != null && endDay != null -> "DATE_RANGE"
        dayValue != null -> "EXACT_DAY"
        month != null -> "MONTH"
        year != null -> "YEAR"
        else -> "UNKNOWN"
    }
    val partial = year?.toString()?.padStart(4, '0')?.let { y ->
        if (month == null) y else "$y-${month.toString().padStart(2, '0')}"
    }
    return PrivateMemoryContentDto(text, list.takeUnless(String::isBlank), precision,
        dayValue?.toString() ?: partial, endDay?.toString())
}

internal fun memoryDateAt(epochMillis: Long, zone: String): LocalDate? =
    platformDateInZone(epochMillis, zone)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

internal fun validMemoryDate(pick: WhenPick, original: WhenPick, today: LocalDate?): Boolean {
    if (pick.today) return today != null
    if (today == null) return pick == original
    val year = pick.year ?: return pick.month == null && pick.day == null && pick.endDay == null
    if (year > today.year) return false
    if (year == today.year && (pick.month ?: 1) > today.monthNumber) return false
    return (pick.start?.let { it <= today } ?: (pick.day == null)) &&
        (pick.endDay?.let { it <= today } ?: true)
}

internal fun validMemoryUnlockDate(unlock: String, originalUnlock: String?, zone: String?, epochMillis: Long): Boolean {
    if (unlock.isEmpty()) return zone == null
    if (zone == null) return false
    val date = runCatching { LocalDate.parse(unlock) }.getOrNull() ?: return false
    if (unlock == originalUnlock) return true
    val today = memoryDateAt(epochMillis, zone) ?: return false
    return date > today
}

/** A sent draft may only be revealed again after a fresh same-owner version check. */
internal data class PendingMemorySave(val id: String, val request: SavePrivateMemoryDto) {
    override fun toString() = "PendingMemorySave(redacted)"

    fun confirmed(entries: List<PrivateMemoryDto>): Boolean {
        val current = entries.filter { it.id == id }.singleOrNull() ?: return false
        // Sealed content cannot be compared; do not claim a matching write without evidence.
        return current.version == request.expectedVersion + 1 && !current.locked &&
            current.content == request.content && current.unlockOn == request.unlockOn && current.unlockZone == request.unlockZone
    }

    fun recover(entries: List<PrivateMemoryDto>): PrivateMemoryDto? {
        val matches = entries.filter { it.id == id }
        if (matches.size > 1) return null
        val current = matches.singleOrNull()
        if (request.expectedVersion == 0L) {
            if (current != null) return null
        } else if (current == null || current.locked || current.content == null ||
            current.version != request.expectedVersion) return null
        return PrivateMemoryDto(id, request.expectedVersion, false, request.content, request.unlockOn, request.unlockZone)
    }
}

// The route keys this composition by account cache and API. Never save drafts or projections to disk.
@Composable
internal fun PrivateMemories(api: KtorLogbookApi, onInUse: (Boolean) -> Unit) {
    val s = LocalUiStrings.current
    val session = remember { PrivateMemorySession() }
    val scope = rememberCoroutineScope()
    var owner by remember { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf(emptyList<PrivateMemoryDto>()) }
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<PrivateMemoryDto?>(null) }
    var pending by remember { mutableStateOf<PendingMemorySave?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    DisposableEffect(session) { onDispose { session.clear() } }

    fun sync(draft: PendingMemorySave? = null, write: (suspend () -> Unit)? = null) {
        if (busy) return
        // A known disconnect is not an uncertain write: retain the editor and
        // do not enter busy, queue a request, or clear its visible draft.
        if (OfflineMode.disconnected.value) {
            failed = true
            return
        }
        if (draft != null) pending = draft
        busy = true
        failed = false
        deleting = null
        scope.launch {
            try {
                if (write != null) {
                    // A lost response may have sealed or deleted an entry. Drop stale projections first.
                    session.clear()
                    entries = emptyList()
                    edit = null
                    write()
                    currentCoroutineContext().ensureActive()
                    pending = null
                }
                val result = api.memories()
                currentCoroutineContext().ensureActive()
                val id = owner ?: result.userId
                if (!session.refresh(id) { result }) throw ApiCallException(403, "Private memory account unavailable")
                owner = id
                entries = session.offline(id)
                pending?.let { saved ->
                    // Explicit Retry only reads. Never automatically repeat a mutation.
                    edit = saved.recover(entries)
                    failed = edit == null && !saved.confirmed(entries)
                    pending = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (error is ApiCallException && error.statusCode in listOf(401, 403)) {
                    session.clear()
                    pending = null
                }
                entries = owner?.let(session::offline).orEmpty()
                failed = true
                edit = null
            } finally {
                busy = false
            }
        }
    }

    // Closing either panel disposes the editor and its session-owned write.
    // Require explicit save, cancellation or discard first.
    val inUse = busy || edit != null || pending != null
    androidx.compose.runtime.SideEffect { onInUse(inUse) }
    FilledTonalButton(onClick = {
        open = !open
        if (open) sync() else { edit = null; pending = null; deleting = null; session.clear(); entries = emptyList() }
    }, enabled = !inUse, modifier = Modifier.fillMaxWidth().testTag("memory-toggle")) {
        Text(s.text(UiTextWorld.MEMORIES))
        Spacer(Modifier.width(8.dp))
        TripChevron(open)
    }
    if (!open) return
    Card(Modifier.fillMaxWidth().testTag("memory-panel")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(s.text(UiTextWorld.MEMORY_PRIVACY), style = MaterialTheme.typography.bodyMedium)
            if (busy) Text(s.text(UiText.STATE_LOADING))
            if (failed) Text(s.text(UiTextWorld.MEMORY_ERROR), color = MaterialTheme.colorScheme.error)
            val draft = edit
            if (draft != null && !busy) {
                MemoryEditor(draft, { edit = null }) { request ->
                    sync(PendingMemorySave(draft.id, request)) { api.saveMemory(draft.id, request) }
                }
            } else if (!busy) {
                if (!failed && entries.isEmpty()) Text(s.text(UiTextWorld.MEMORY_EMPTY))
                if (!failed) Button(onClick = {
                    deleting = null
                    edit = PrivateMemoryDto(Uuid.random().toString(), 0, false, PrivateMemoryContentDto(""))
                }, modifier = Modifier.testTag("memory-new")) { Text(s.text(UiTextWorld.MEMORY_NEW)) }
                TextButton(onClick = { sync() }, modifier = Modifier.testTag("memory-refresh")) {
                    Text(s.text(if (failed) UiText.STATE_RETRY else UiTextWorld.MEMORY_REFRESH))
                }
                if (pending != null) TextButton(onClick = { pending = null }, modifier = Modifier.testTag("memory-discard-draft")) {
                    Text(s.text(UiText.COMMON_CANCEL))
                }
                entries.forEach { entry ->
                    HorizontalDivider()
                    entry.unlockOn?.let {
                        Text(s.text(if (entry.locked) UiTextWorld.MEMORY_LOCKED else UiTextWorld.MEMORY_OPENED,
                            it, entry.unlockZone.orEmpty()), style = MaterialTheme.typography.titleSmall)
                    }
                    entry.content?.let { content ->
                        content.listName?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                        content.startsOn?.let { Text(listOfNotNull(it, content.endsOn).joinToString(" – ")) }
                        Text(content.text, Modifier.testTag("memory-text"))
                    }
                    if (!failed) {
                        val confirm = deleting == entry.id
                        if (confirm) Text(s.text(UiTextWorld.MEMORY_CONFIRM))
                        Row {
                            if (confirm) TextButton({ deleting = null }) { Text(s.text(UiText.COMMON_CANCEL)) }
                            else if (!entry.locked) TextButton({ deleting = null; edit = entry }, Modifier.testTag("memory-edit")) {
                                Text(s.text(UiText.EDIT))
                            }
                            TextButton({
                                if (confirm) sync { api.deleteMemory(entry.id, entry.version) } else deleting = entry.id
                            }, Modifier.testTag(if (confirm) "memory-confirm" else "memory-delete")) {
                                Text(s.text(UiTextVisitEdit.DELETE), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryEditor(entry: PrivateMemoryDto, cancel: () -> Unit, save: (SavePrivateMemoryDto) -> Unit) {
    val s = LocalUiStrings.current
    val initial = requireNotNull(entry.content)
    var text by remember { mutableStateOf(initial.text) }
    var list by remember { mutableStateOf(initial.listName.orEmpty()) }
    val originalPick = remember { initial.memoryPick() }
    var pick by remember { mutableStateOf(originalPick) }
    var unlock by remember { mutableStateOf(entry.unlockOn.orEmpty()) }
    val fallbackToday = rememberToday()
    val deviceZone = remember { platformTimeZoneId() }
    var nowMillis by remember { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
    LaunchedEffect(deviceZone) {
        while (true) {
            delay(60_000)
            nowMillis = Clock.System.now().toEpochMilliseconds()
        }
    }
    val localToday = memoryDateAt(nowMillis, deviceZone)
    val content = pick.memoryContent(text, list, localToday ?: fallbackToday)
    val zone = when (unlock) {
        "" -> null
        entry.unlockOn -> entry.unlockZone
        else -> deviceZone
    }
    val valid = validMemoryDate(pick, originalPick, localToday) && validMemoryUnlockDate(unlock, entry.unlockOn, zone, nowMillis)
    OutlinedTextField(text, { if (it.length <= 16384) text = it }, Modifier.fillMaxWidth().testTag("memory-note"),
        label = { Text(s.text(UiTextWorld.MEMORY_NOTE)) }, minLines = 3)
    OutlinedTextField(list, { if (it.length <= 120) list = it }, Modifier.fillMaxWidth().testTag("memory-list"),
        label = { Text(s.text(UiTextWorld.MEMORY_LIST)) }, singleLine = true)
    StepWhenField(pick, { pick = it }, s.text(UiTextWorld.MEMORY_DATE), "memory-date",
        enabled = localToday != null, todayOverride = localToday)
    StepDateField(unlock, { unlock = it }, s.text(UiTextWorld.MEMORY_UNLOCK), "memory-unlock", allowFuture = true,
        todayOverride = localToday, enabled = localToday != null, showToday = false)
    Text(s.text(UiTextWorld.MEMORY_HINT, (zone ?: deviceZone).replace('_', ' ')),
        color = if (valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
    Row {
        Button({
            // A form can remain open through local midnight; recheck before sending.
            val clickedAt = Clock.System.now().toEpochMilliseconds()
            nowMillis = clickedAt
            val clickedToday = memoryDateAt(clickedAt, deviceZone)
            if (validMemoryDate(pick, originalPick, clickedToday) && validMemoryUnlockDate(unlock, entry.unlockOn, zone, clickedAt)) {
                val current = pick.memoryContent(text, list, clickedToday ?: fallbackToday)
                if (PrivateMemoryPolicy.validContent(current)) save(SavePrivateMemoryDto(entry.version, current, unlock.ifEmpty { null }, zone))
            }
        }, Modifier.testTag("memory-save"), enabled = valid && PrivateMemoryPolicy.validContent(content)) {
            Text(s.text(UiTextSightAchievements.SAVE))
        }
        TextButton(cancel) { Text(s.text(UiText.COMMON_CANCEL)) }
    }
}
