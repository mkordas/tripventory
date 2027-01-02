package io.tripventory.compose.briefing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.UserLoungeAccessDto
import io.tripventory.shared.api.UserLoungeVisitDto
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal sealed interface LoungeChange {
    suspend fun apply(api: TravelDataApi)
    data class Create(val request: UserLoungeAccessDto) : LoungeChange {
        override suspend fun apply(api: TravelDataApi) { api.createLoungeAccess(request) }
    }
    data class Update(val request: UserLoungeAccessDto) : LoungeChange {
        override suspend fun apply(api: TravelDataApi) { api.updateLoungeAccess(request) }
    }
    data class Archive(val id: String) : LoungeChange {
        override suspend fun apply(api: TravelDataApi) = api.archiveLoungeAccess(id)
    }
    data class Undo(val id: String) : LoungeChange {
        override suspend fun apply(api: TravelDataApi) = api.undoLoungeVisit(id)
    }
}

internal val LocalLoungeLoginGeneration = compositionLocalOf<GoogleLoginGeneration?> { null }

private data class LoungeSnapshot(val access: List<UserLoungeAccessDto>, val visits: List<UserLoungeVisitDto>)
private val loungePrograms = listOf("PRIORITY_PASS", "LOUNGE_KEY", "DRAGON_PASS", "REVOLUT_ULTRA", "AIRLINE_STATUS", "CABIN_CLASS", "CUSTOM")

/** The owner's private lounge cards and visit history. No card numbers, credentials or payment data. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalUuidApi::class)
@Composable
internal fun LoungeAccessSettings(unboundApi: TravelDataApi, accountNamespace: String, modifier: Modifier = Modifier) {
    val generation = LocalLoungeLoginGeneration.current
    key(unboundApi, accountNamespace, generation) {
        val strings = LocalUiStrings.current
        val api = remember(unboundApi, accountNamespace, generation) { unboundApi.forLoungeAccount(accountNamespace, generation) }
        if (api == null) {
            Text(strings.text("briefing.lounge.read_failed"))
        } else {
            val disconnected by OfflineMode.disconnected.collectAsState()
            val scope = rememberCoroutineScope()
            var expanded by remember { mutableStateOf(false) }
            var snapshot by remember { mutableStateOf<LoungeSnapshot?>(null) }
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            var pending by remember { mutableStateOf<LoungeChange?>(null) }
            var pendingNotFound by remember { mutableStateOf(false) }
            var confirmedChange by remember { mutableStateOf<LoungeChange?>(null) }
            var editing by remember { mutableStateOf<UserLoungeAccessDto?>(null) }
            var replacing by remember { mutableStateOf<UserLoungeAccessDto?>(null) }
            var alias by remember { mutableStateOf("") }
            var program by remember { mutableStateOf(loungePrograms.first()) }
            var limit by remember { mutableStateOf("") }
            var used by remember { mutableStateOf("0") }

            suspend fun refresh(): Boolean {
                val result = cancellableRunCatching {
                    val access = api.loungeAccess(includeArchived = true)
                    val visits = api.loungeVisits(includeUndone = true)
                    LoungeSnapshot(access, visits)
                }
                currentCoroutineContext().ensureActive()
                if (OfflineMode.disconnected.value || result.isFailure) {
                    snapshot = null
                    error = "briefing.lounge.read_failed"
                    return false
                }
                snapshot = result.getOrThrow()
                error = null
                return true
            }

            fun clearForm() {
                editing = null
                replacing = null
                alias = ""
                program = loungePrograms.first()
                limit = ""
                used = "0"
            }

            fun apply(change: LoungeChange) {
                if (busy || snapshot == null || OfflineMode.disconnected.value || (pending != null && pending != change)) return
                pending = change
                pendingNotFound = false
                confirmedChange = null
                busy = true
                scope.launch {
                    try {
                        // Same visible intent keeps its UUID. Across restart, server uniqueness and explicit archived re-add
                        // prevent an ambiguous create from creating a second card or resurrecting a removed one.
                        val result = cancellableRunCatching { change.apply(api) }
                        currentCoroutineContext().ensureActive()
                        val status = (result.exceptionOrNull() as? ApiCallException)?.statusCode
                        pendingNotFound = status == 404
                        val authorizationFailed = status == 401 || status == 403 || status == 404
                        val loaded = if (authorizationFailed) {
                            snapshot = null
                            false
                        } else refresh()
                        val current = snapshot
                        val matched = if (change is LoungeChange.Update && loaded) {
                            val intent = change.request
                            current?.access?.any { row ->
                                row.id == intent.id && !row.archived && (row.version ?: 0) > (intent.version ?: Int.MAX_VALUE) &&
                                    row.alias == intent.alias && row.program == intent.program &&
                                    row.visitsLimit == intent.visitsLimit
                            } == true
                        } else false
                        val resolved = result.isSuccess || matched || (loaded && status != null && status in setOf(400, 409, 422))
                        if (resolved) {
                            pending = null
                            pendingNotFound = false
                            clearForm()
                        }
                        if (result.isFailure && !matched) {
                            error = if (status == 409 && pending == null) "briefing.lounge.duplicate_or_changed"
                                else if (pending == null) "briefing.lounge.rejected" else "briefing.lounge.retry_same"
                        } else if (!loaded) {
                            error = "briefing.lounge.saved_reload"
                        }
                    } finally {
                        busy = false
                    }
                }
            }

            LaunchedEffect(expanded, disconnected) {
                if (!expanded || disconnected) {
                    snapshot = null
                    confirmedChange = null
                    if (disconnected) clearForm()
                } else if (!busy) {
                    busy = true
                    try { refresh() } finally { busy = false }
                }
            }

            Card(modifier = modifier.fillMaxWidth().testTag("lounge-access-manager"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(strings.text("briefing.lounge.title"), style = MaterialTheme.typography.titleMedium)
                    Text(strings.text("briefing.lounge.private"), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!expanded) {
                        TextButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("lounge-open")) {
                            Text(strings.text("briefing.lounge.manage"))
                        }
                    } else if (disconnected) {
                        Text(strings.text("briefing.lounge.offline"), modifier = Modifier.testTag("lounge-offline"))
                    } else {
                        error?.let { Text(strings.text(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("lounge-error")) }
                        if (busy) Text(strings.text("briefing.lounge.loading"))
                        val retry = pending
                        val data = snapshot
                        if (retry != null && data != null) {
                            TextButton(onClick = { apply(retry) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("lounge-retry-write")) {
                                Text(strings.text("briefing.lounge.retry"))
                            }
                            if (pendingNotFound) {
                                // Only after a new successful authenticated read may the user dismiss a definite not-found.
                                TextButton(onClick = { pending = null; pendingNotFound = false; clearForm(); error = null },
                                    enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(strings.text("briefing.lounge.cancel"))
                                }
                            }
                            // Do not allow a second, different write while its predecessor's outcome is uncertain.
                        } else if (data == null) {
                            TextButton(onClick = {
                                if (!busy) {
                                    busy = true
                                    scope.launch { try { refresh() } finally { busy = false } }
                                }
                            }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text("briefing.lounge.retry")) }
                        } else {
                            val active = data.access.filterNot { it.archived }
                            if (active.isEmpty()) Text(strings.text("briefing.lounge.empty"))
                            active.forEach { card ->
                                Column(Modifier.fillMaxWidth().testTag("lounge-card-${card.id}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(card.alias, style = MaterialTheme.typography.titleSmall)
                                    Text(if (card.program in loungePrograms) strings.text("briefing.lounge.program.${card.program.lowercase()}") else card.program, style = MaterialTheme.typography.bodySmall)
                                    Text(when (card.visitsLimit) {
                                        null -> strings.text("briefing.lounge.unknown_limit", card.visitsUsed)
                                        -1 -> strings.text("briefing.lounge.unlimited", card.visitsUsed)
                                        else -> strings.text("briefing.lounge.used", card.visitsUsed, card.visitsLimit)
                                    })
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(onClick = {
                                            confirmedChange = null; replacing = null; editing = card; alias = card.alias; program = card.program
                                            limit = card.visitsLimit?.toString().orEmpty(); used = card.visitsUsed.toString()
                                        }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text("briefing.lounge.edit")) }
                                        card.id?.let { id ->
                                            TextButton(onClick = { confirmedChange = LoungeChange.Archive(id) }, enabled = !busy,
                                                modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text("briefing.lounge.archive")) }
                                        }
                                    }
                                }
                            }
                            val archived = data.access.filter { it.archived && !it.replaced }
                            if (archived.isNotEmpty()) {
                                Text(strings.text("briefing.lounge.archived"), style = MaterialTheme.typography.titleSmall)
                                archived.forEach { card ->
                                    Text(card.alias, style = MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick = {
                                        confirmedChange = null
                                        editing = null
                                        replacing = card
                                        alias = card.alias
                                        program = card.program
                                        limit = card.visitsLimit?.toString().orEmpty()
                                        used = "0"
                                    }, enabled = !busy && card.id != null && card.version != null,
                                        modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text("briefing.lounge.readd")) }
                                }
                            }
                            Text(strings.text("briefing.lounge.history"), style = MaterialTheme.typography.titleSmall)
                            val visits = data.visits.filterNot { it.undone }
                            if (visits.isEmpty()) Text(strings.text("briefing.lounge.no_visits"))
                            visits.forEach { visit ->
                                Text("${visit.airportIata} · ${visit.visitedAt.take(10)} · ${data.access.find { it.id == visit.accessId }?.alias.orEmpty()}")
                                visit.id?.let { id ->
                                    TextButton(onClick = { confirmedChange = LoungeChange.Undo(id) }, enabled = !busy,
                                        modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text("briefing.lounge.undo")) }
                                }
                            }
                            confirmedChange?.let { change ->
                                Text(strings.text(if (change is LoungeChange.Archive) "briefing.lounge.confirm_archive" else "briefing.lounge.confirm_undo"))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { apply(change) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text("briefing.lounge.confirm")) }
                                    TextButton(onClick = { confirmedChange = null }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text("briefing.lounge.cancel")) }
                                }
                            }
                            Text(strings.text(if (replacing != null) "briefing.lounge.readd" else if (editing == null) "briefing.lounge.add" else "briefing.lounge.edit"), style = MaterialTheme.typography.titleSmall)
                            OutlinedTextField(alias, { alias = it.take(120) }, label = { Text(strings.text("briefing.lounge.alias")) },
                                modifier = Modifier.fillMaxWidth().testTag("lounge-alias"), enabled = !busy, singleLine = true)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                loungePrograms.forEach { candidate ->
                                    FilterChip(selected = program == candidate, onClick = { program = candidate }, enabled = !busy,
                                        label = { Text(strings.text("briefing.lounge.program.${candidate.lowercase()}")) },
                                        modifier = Modifier.heightIn(min = 48.dp))
                                }
                            }
                            OutlinedTextField(limit, { limit = it.take(9) }, label = { Text(strings.text("briefing.lounge.limit")) },
                                modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
                            if (editing == null) {
                                OutlinedTextField(used, { used = it.take(9) }, label = { Text(strings.text("briefing.lounge.initial_used")) },
                                    modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
                            }
                            val parsedLimit = limit.toIntOrNull()
                            val parsedUsed = used.toIntOrNull()
                            val valid = confirmedChange == null && alias.isNotBlank() && (limit.isBlank() || parsedLimit != null && parsedLimit >= -1) &&
                                parsedUsed != null && parsedUsed >= 0
                            Button(onClick = {
                                val current = editing
                                val request = current?.copy(alias = alias.trim(), program = program, visitsLimit = parsedLimit)
                                    ?: UserLoungeAccessDto(id = Uuid.random().toString(), program = program, alias = alias.trim(),
                                        visitsLimit = parsedLimit, visitsUsed = requireNotNull(parsedUsed),
                                        replacesArchivedId = replacing?.id, replacesArchivedVersion = replacing?.version)
                                apply(if (current == null) LoungeChange.Create(request) else LoungeChange.Update(request))
                            }, enabled = valid && !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("lounge-save")) {
                                Text(strings.text("briefing.lounge.save"))
                            }
                            if (editing != null || replacing != null) TextButton(onClick = { clearForm() }, enabled = !busy,
                                modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.text("briefing.lounge.cancel")) }
                        }
                    }
                }
            }
        }
    }
}
