package io.tripventory.compose.imports

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.key
import io.tripventory.compose.imports.boardingpass.BoardingPassImportSection
import io.tripventory.compose.imports.boardingpass.BoardingPassLogin
import io.tripventory.compose.imports.boardingpass.LocalBoardingPassLogin
import io.tripventory.compose.imports.ocr.BoardingPassAdapter
import io.tripventory.compose.imports.ocr.productionBoardingPassAdapter
import io.tripventory.compose.csvPageWindow
import io.tripventory.compose.isDateOnlyCsvRow
import io.tripventory.compose.UiTextVisitEdit
import kotlinx.coroutines.isActive
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CsvFlightImportCard
import io.tripventory.compose.CsvRowFilter
import io.tripventory.compose.FlightApi
import io.tripventory.compose.FlightRouteGraphicBlock
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextImportCleanup
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.filterCsvRows
import io.tripventory.compose.isReviewableRow
import io.tripventory.compose.localizedCsvStatus
import io.tripventory.compose.rememberOfflineReadCache
import io.tripventory.compose.rememberOpenTextFile
import io.tripventory.compose.summarizeCsvPreview
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvReviewRequestDto
import io.tripventory.shared.api.CsvRowDecisionDto
import io.tripventory.shared.api.IcsCommitRequestDto
import io.tripventory.shared.api.IcsPassengerConfirmRequestDto
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.compose.telemetry.FlightImportFunnelSession
import io.tripventory.shared.telemetry.FunnelTelemetryController
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.serializer

enum class FlightImportSourceTab { CSV, ICS }

private sealed interface IcsRetryAction {
    data class Preview(val text: String) : IcsRetryAction
    data class Review(val batchId: String, val decisions: List<CsvRowDecisionDto>, val failureKey: String) : IcsRetryAction
    data class Confirm(val batchId: String, val checked: Boolean, val passengerName: String?) : IcsRetryAction
    data class Commit(val attempt: IcsCommitAttempt) : IcsRetryAction
}

/**
 * Unified flight import hub (`TV-253`): switches between multi-format CSV imports
 * (Tripventory, myFlightradar24, OpenFlights, Flighty, App in the Air) and RFC-5545 `.ics` calendar imports
 * with mandatory passenger-identity confirmation before commit.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlightImportHubScreen(
    api: TravelDataApi,
    accountNamespace: String,
    flightApi: FlightApi? = null,
    airports: Map<String, AirportSnapshotEntryDto> = emptyMap(),
    onOpenFlight: ((String) -> Unit)? = null,
    onFlightChanged: (() -> Unit)? = null,
    discoveryNavigation: io.tripventory.compose.DiscoveryNavigation? = null,
    funnelTelemetry: FunnelTelemetryController? = null,
) {
    val login = LocalBoardingPassLogin.current
    val adapter = productionBoardingPassAdapter
    val guardedApi = remember(api, login, adapter) {
        if (adapter != null && login != null && login.isCurrent()) api.forBoardingPassLogin(login.generation)
        else null
    }
    // No real reader or live-login-bound API means no scanner. The ordinary import
    // path is unchanged while the reader is unapproved.
    FlightImportHub(guardedApi ?: api, accountNamespace, flightApi, airports, onOpenFlight, onFlightChanged,
        discoveryNavigation, funnelTelemetry, adapter.takeIf { guardedApi != null }, login.takeIf { guardedApi != null })
}

/** Everything below belongs to one signed-in account and is dropped when it changes. Tests supply [boardingPassAdapter]. */
@Composable
internal fun FlightImportHub(
    api: TravelDataApi,
    accountNamespace: String,
    flightApi: FlightApi?,
    airports: Map<String, AirportSnapshotEntryDto>,
    onOpenFlight: ((String) -> Unit)?,
    onFlightChanged: (() -> Unit)?,
    discoveryNavigation: io.tripventory.compose.DiscoveryNavigation?,
    funnelTelemetry: FunnelTelemetryController?,
    boardingPassAdapter: BoardingPassAdapter?,
    boardingPassLogin: BoardingPassLogin?,
) = key(accountNamespace, api, boardingPassLogin) {
    val lifetime = rememberCoroutineScope()
    val strings = LocalUiStrings.current
    val readCache = rememberOfflineReadCache(accountNamespace)
    val recovery = remember(readCache) { ImportCommitRecovery(readCache) }
    var activeTab by remember(accountNamespace) {
        mutableStateOf(if (recovery.pending?.kind == ImportSourceKind.ICS) FlightImportSourceTab.ICS else FlightImportSourceTab.CSV)
    }

    var pendingImport by remember(accountNamespace) { mutableStateOf<PendingImportText?>(null) }
    var pickError by remember(accountNamespace) { mutableStateOf<String?>(null) }
    val pickFile = rememberOpenTextFile(
        acceptExtensions = listOf("csv", "txt", "ics"),
        maxBytes = MAX_IMPORT_BYTES_BEFORE_DECODE,
        maxChars = MAX_IMPORT_TEXT_CHARS
    ) { picked ->
        if (!lifetime.isActive || picked == null || recovery.pending != null) return@rememberOpenTextFile
        if (picked.tooLarge || isOversizedImport(picked.content)) {
            pickError = strings.text(UiTextImportCleanup.IMPORT_FILE_TOO_LARGE)
            return@rememberOpenTextFile
        }
        pickError = null
        val kind = routeImportText(picked.content)
        activeTab = if (kind == ImportSourceKind.ICS) FlightImportSourceTab.ICS else FlightImportSourceTab.CSV
        pendingImport = PendingImportText(kind, picked.content)
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
        ImportSources(activeTab, recovery.pending == null) { activeTab = it }
        ImportFileBanner(activeTab == FlightImportSourceTab.CSV, pickFile, recovery.pending == null)
        pickError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        BoardingPassImportSection(
            adapter = boardingPassAdapter,
            airports = airports,
            enabled = recovery.pending == null,
            login = boardingPassLogin,
            onReview = { csv ->
                activeTab = FlightImportSourceTab.CSV
                pendingImport = PendingImportText(ImportSourceKind.CSV, csv)
            },
            onAddFlight = discoveryNavigation?.addFlight,
        )

        when (activeTab) {
            FlightImportSourceTab.CSV -> CsvFlightImportCard(
                api = api,
                accountNamespace = accountNamespace,
                flightApi = flightApi,
                airports = airports,
                onOpenFlight = onOpenFlight,
                onFlightChanged = onFlightChanged,
                discoveryNavigation = discoveryNavigation,
                pendingImport = pendingImport?.takeIf { it.kind == ImportSourceKind.CSV },
                onPendingImportConsumed = { pendingImport = null },
                recovery = recovery,
                funnelTelemetry = funnelTelemetry
            )
            FlightImportSourceTab.ICS -> IcsFlightImportCard(
                onOpenFlight = onOpenFlight,
                api = api,
                accountNamespace = accountNamespace,
                airports = airports,
                onFlightChanged = onFlightChanged,
                pendingImport = pendingImport?.takeIf { it.kind == ImportSourceKind.ICS },
                onPendingImportConsumed = { pendingImport = null },
                recovery = recovery,
                funnelTelemetry = funnelTelemetry
            )

        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IcsFlightImportCard(
    onOpenFlight: ((String) -> Unit)?,
    api: TravelDataApi,
    accountNamespace: String,
    airports: Map<String, AirportSnapshotEntryDto>,
    onFlightChanged: (() -> Unit)?,
    pendingImport: PendingImportText? = null,
    onPendingImportConsumed: () -> Unit = {},
    recovery: ImportCommitRecovery,
    funnelTelemetry: FunnelTelemetryController? = null,
) {
    val strings = LocalUiStrings.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val readCache = rememberOfflineReadCache(accountNamespace)
    val funnelSession = remember(accountNamespace, funnelTelemetry) { FlightImportFunnelSession(funnelTelemetry) }
    DisposableEffect(funnelSession) { onDispose { funnelSession.forget() } }

    val latestPendingImport by rememberUpdatedState(pendingImport)
    var icsText by remember(accountNamespace) { mutableStateOf("") }
    var draftRevision by remember(accountNamespace) { mutableStateOf(0L) }
    var preview by remember(accountNamespace) { mutableStateOf<CsvImportPreviewDto?>(null) }
    var busy by remember(accountNamespace) { mutableStateOf(false) }
    var message by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var importError by remember(accountNamespace) { mutableStateOf<UserFacingError?>(null) }
    var retryAction by remember(accountNamespace) { mutableStateOf<IcsRetryAction?>(null) }
    var filter by remember(accountNamespace) { mutableStateOf(CsvRowFilter.ALL) }
    var expandedRawRows by remember(accountNamespace) { mutableStateOf<Set<Int>>(emptySet()) }
    var passengerApproval by remember(accountNamespace) { mutableStateOf<IcsPassengerApproval?>(null) }
    var passengerName by remember(accountNamespace) { mutableStateOf("") }
    var worldReveal by remember(accountNamespace) { mutableStateOf<io.tripventory.shared.api.ImportRevealDto?>(null) }
    var showWorldReveal by remember(accountNamespace) { mutableStateOf(false) }

    fun hasPassengerApproval() = passengerApproval?.matches(preview, passengerName) == true

    var revision by remember { mutableStateOf(0) }
    var reloadBatch by remember { mutableStateOf<String?>(null) }

    fun applyPreviewUpdate(updated: CsvImportPreviewDto, statusMessage: String? = null) {
        if (preview?.batchId != updated.batchId && passengerName.isBlank()) {
            passengerName = updated.passengerConfirmedName
                ?: updated.rows.firstNotNullOfOrNull { it.passengerHint }.orEmpty()
        }
        revision++
        reloadBatch = null
        if (preview?.batchId != updated.batchId) {
            expandedRawRows = emptySet()
            worldReveal = null
        }
        if (updated.status == "COMMITTED" || filterCsvRows(updated.rows, filter).isEmpty()) filter = CsvRowFilter.ALL
        preview = updated
        passengerApproval = passengerApproval?.takeIf { it.matches(updated, passengerName) }
        readCache.save(OfflineReadCache.KEY_ICS_IMPORT_BATCH_ID, String.serializer(), updated.batchId)
        importError = null
        retryAction = null
        if (statusMessage != null) message = statusMessage
    }

    fun reload(batchId: String) {
        if (busy || (recovery.pending != null && recovery.pending?.batchId != batchId)) return
        val recovering = recovery.pending?.takeIf { it.kind == ImportSourceKind.ICS }?.batchId == batchId
        val sourceRevision = draftRevision
        val sourcePending = latestPendingImport
        busy = true
        scope.launch {
            val result = cancellableRunCatching {
                val current = api.getFlightIcsPreview(batchId)
                currentCoroutineContext().ensureActive()
                require(current.batchId == batchId)
                if (recovering) require(recovery.finish(ImportSourceKind.ICS, batchId, current))
                current
            }
            currentCoroutineContext().ensureActive()
            busy = false
            // Never replace an edited or newly picked draft with a late cached read.
            if (!recovering && (sourceRevision != draftRevision || sourcePending != latestPendingImport ||
                (preview == null && icsText.isNotBlank()))) return@launch
            result
                .onSuccess {
                    if (recovering && it.status != "COMMITTED") passengerApproval = null
                    applyPreviewUpdate(it, strings.text(UiTextAviation.CSV_RESUMED_BATCH))
                    if (it.rows.any { row -> row.state == "COMMITTED" }) onFlightChanged?.invoke()
                }
                .onFailure {
                    reloadBatch = batchId
                    importError = userFacingError(it, strings.text(UiTextWorld.PREVIEW_FAILED))
                }
        }
    }

    LaunchedEffect(api, accountNamespace) {
        val unresolved = recovery.pending?.takeIf { it.kind == ImportSourceKind.ICS }
        if (unresolved != null) {
            reload(unresolved.batchId)
            return@LaunchedEffect
        }
        if (preview != null || pendingImport != null) return@LaunchedEffect
        readCache.load(OfflineReadCache.KEY_ICS_IMPORT_BATCH_ID, String.serializer())
            ?.takeIf(String::isNotBlank)?.let(::reload)
    }

    fun submitIcsPreview(text: String = icsText, retry: Boolean = false) {
        if (busy || recovery.pending != null || text != icsText) return
        val sourceRevision = draftRevision
        reloadBatch = null
        preview = null
        worldReveal = null
        focus.clearFocus(force = true)
        funnelSession.start(retry)
        passengerApproval = null
        busy = true; message = null; importError = null; retryAction = null
        scope.launch {
            val result = cancellableRunCatching { api.previewFlightIcs(text) }
            if (sourceRevision != draftRevision || text != icsText || latestPendingImport?.let { it.text != text } == true) {
                // This reply belongs to an edited-away payload, not the current passenger review.
                funnelSession.forget()
                busy = false
                return@launch
            }
            result.onSuccess {
                    funnelSession.bindPreview(it)
                    filter = CsvRowFilter.ALL
                    passengerName = it.passengerConfirmedName
                        ?: it.rows.firstNotNullOfOrNull { row -> row.passengerHint }.orEmpty()
                    val nothingNew = it.rows.isNotEmpty() && it.rows.all { row -> row.state == "DUPLICATE" }
                    applyPreviewUpdate(
                        it,
                        when {
                            it.reused -> strings.text(UiTextImportCleanup.REUSED_PREVIEW)
                            nothingNew -> strings.text(UiTextImportCleanup.ALL_ALREADY_IMPORTED)
                            else -> strings.text(UiTextWorld.PREVIEW_CREATED)
                        }
                    )
                }
                .onFailure {
                    if (text == icsText) {
                        importError = userFacingError(it, strings.text(UiTextImportCleanup.IMPORT_ICS_PREVIEW_FAILED))
                        retryAction = IcsRetryAction.Preview(text)
                    }
                }
            busy = false
        }
    }

    LaunchedEffect(pendingImport, busy) {
        if (busy || recovery.pending != null) return@LaunchedEffect
        val pending = pendingImport ?: return@LaunchedEffect
        draftRevision++
        icsText = pending.text
        onPendingImportConsumed()
        submitIcsPreview(pending.text)
    }

    fun submitReview(batchId: String, decisions: List<CsvRowDecisionDto>, failureKey: String) {
        if (decisions.isEmpty() || busy || recovery.pending != null || !isCurrentImportBatch(preview, batchId)) return
        busy = true; importError = null; retryAction = null
        scope.launch {
            cancellableRunCatching { api.reviewFlightIcs(batchId, CsvReviewRequestDto(decisions)) }
                .onSuccess { applyPreviewUpdate(it) }
                .onFailure {
                    importError = userFacingError(it, strings.text(failureKey))
                    retryAction = IcsRetryAction.Review(batchId, decisions, failureKey)
                }
            busy = false
        }
    }

    fun submitPassengerConfirmation(batchId: String, checked: Boolean, confirmedPassengerName: String?) {
        if (busy || recovery.pending != null || !isCurrentImportBatch(preview, batchId) ||
            confirmedPassengerName != passengerName.trim().takeIf(String::isNotEmpty)) return
        passengerApproval = null
        busy = true; importError = null; retryAction = null
        scope.launch {
            cancellableRunCatching {
                api.confirmFlightIcsPassenger(
                    batchId,
                    IcsPassengerConfirmRequestDto(checked, confirmedPassengerName)
                )
            }.onSuccess {
                passengerApproval = IcsPassengerApproval.acknowledge(it, batchId, checked, confirmedPassengerName)
                applyPreviewUpdate(it)
            }.onFailure {
                importError = userFacingError(it, strings.text(UiText.GENERIC_ERROR))
                retryAction = IcsRetryAction.Confirm(batchId, checked, confirmedPassengerName)
            }
            busy = false
        }
    }

    fun commitAttempt(batchId: String) = IcsCommitAttempt(
        batchId,
        IcsCommitRequestDto(hasPassengerApproval(), passengerName.trim().takeIf(String::isNotEmpty)),
    )

    fun submitCommit(attempt: IcsCommitAttempt) {
        if (recovery.pending != null || !attempt.canSubmit(preview, busy, hasPassengerApproval(), passengerName)) return
        busy = true; importError = null; retryAction = null
        scope.launch {
            cancellableRunCatching {
                recovery.execute(ImportSourceKind.ICS, attempt.batchId) { attempt.send(api::commitFlightIcs) }
            }.onSuccess { committed ->
                currentCoroutineContext().ensureActive()
                funnelSession.commitResult(committed)
                applyPreviewUpdate(committed, strings.text(UiTextAviation.IMPORT_COMMITTED))
                onFlightChanged?.invoke()
                if (committed.rows.any { it.state == "COMMITTED" }) {
                    cancellableRunCatching { api.importReveal(committed.batchId) }.getOrNull()?.let { reveal ->
                        if (committed.rows.none { it.state == "COMMITTED" && isDateOnlyCsvRow(it) }) return@let
                        worldReveal = reveal
                        showWorldReveal = true
                    }
                }
            }.onFailure {
                passengerApproval = null
                funnelSession.commitAmbiguous()
                importError = userFacingError(it, strings.text(UiTextAviation.IMPORT_FAILED))
                retryAction = IcsRetryAction.Commit(attempt)
            }
            busy = false
        }
    }

    if (showWorldReveal && worldReveal != null) {
        WorldRevealModal(
            reveal = worldReveal!!,
            onDismiss = { showWorldReveal = false }
        )
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (preview != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(UiTextImportCleanup.IMPORT_TAB_ICS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        funnelSession.dismiss()
                        reloadBatch = null
                        preview = null; icsText = ""; message = null; importError = null; retryAction = null
                        passengerApproval = null; passengerName = ""; filter = CsvRowFilter.ALL
                        worldReveal = null; showWorldReveal = false
                        readCache.save(OfflineReadCache.KEY_ICS_IMPORT_BATCH_ID, String.serializer(), "")
                    },
                    enabled = !busy && recovery.pending == null,
                    modifier = Modifier.testTag("flight-ics-new")
                ) { Text(strings.text(UiTextAviation.CSV_NEW_IMPORT)) }
            }
        }
        if (preview?.rows.isNullOrEmpty() && recovery.pending == null) {
            ImportPanel(Modifier.fillMaxWidth()) {
                ImportHeading(io.tripventory.compose.StatIcons.Copy, strings.text(UiTextImportCleanup.PASTE_ICS))
                OutlinedTextField(
                    value = icsText,
                    onValueChange = { text ->
                        if (icsText != text) {
                            icsText = text
                            draftRevision++
                            if (retryAction is IcsRetryAction.Preview) {
                                retryAction = null
                                importError = null
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("flight-ics-input"),
                    label = { Text(strings.text(UiTextImportCleanup.IMPORT_ICS_CONTENT)) },
                    placeholder = { Text("BEGIN:VCALENDAR\nBEGIN:VEVENT\n...") },
                    shape = MaterialTheme.shapes.small,
                    minLines = 3,
                    maxLines = 8
                )
                Button(
                    onClick = { submitIcsPreview() },
                    enabled = !busy && icsText.isNotBlank(),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("flight-ics-preview")
                ) { Text(if (busy) strings.text(UiText.WORKING) else strings.text(UiTextImportCleanup.IMPORT_ICS_PREVIEW)) }
            }
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            if (worldReveal != null) {
                OutlinedButton(
                    onClick = { showWorldReveal = true },
                    modifier = Modifier.testTag("flight-ics-open-reveal")
                ) { Text(strings.text(UiTextImportCleanup.WORLD_REVEAL_VIEW_BUTTON)) }
            }
            if (busy) {
                LoadingState(tag = "flight-ics-loading")
            }
            importError?.let { error ->
                val pendingRetry = retryAction?.takeIf { action ->
                    when (action) {
                        is IcsRetryAction.Preview -> !busy
                        is IcsRetryAction.Review -> !busy && isCurrentImportBatch(preview, action.batchId)
                        is IcsRetryAction.Confirm -> !busy && isCurrentImportBatch(preview, action.batchId) &&
                            action.passengerName == passengerName.trim().takeIf(String::isNotEmpty)
                        is IcsRetryAction.Commit -> !busy && recovery.pending?.batchId == action.attempt.batchId
                    }
                }
                if (pendingRetry != null) {
                    RetryState(
                        error = error,
                        actionTag = "flight-ics-retry",
                        quiet = pendingRetry is IcsRetryAction.Preview,
                        onRetry = {
                            when (pendingRetry) {
                                is IcsRetryAction.Preview -> submitIcsPreview(pendingRetry.text, retry = true)
                                is IcsRetryAction.Review -> submitReview(pendingRetry.batchId, pendingRetry.decisions, pendingRetry.failureKey)
                                is IcsRetryAction.Confirm -> submitPassengerConfirmation(
                                    pendingRetry.batchId,
                                    pendingRetry.checked,
                                    pendingRetry.passengerName
                                )
                                is IcsRetryAction.Commit -> reload(pendingRetry.attempt.batchId)
                            }
                        }
                    )
                } else {
                    Text(error.message, color = MaterialTheme.colorScheme.error)
                }
            }

            val refreshId = recovery.pending?.takeIf { it.kind == ImportSourceKind.ICS }?.batchId ?: reloadBatch ?: preview?.batchId?.takeIf { retryAction is IcsRetryAction.Commit }
            if (refreshId != null) {
                TextButton(onClick = { reload(refreshId) }, enabled = !busy, modifier = Modifier.testTag("flight-ics-reload")) {
                    Text(strings.text(UiTextVisitEdit.RELOAD))
                }
            }

            preview?.let { current ->
                LaunchedEffect(current.batchId, current.rows, busy) {
                    if (!busy) funnelSession.previewRendered(current)
                }
                val summary = remember(current) { summarizeCsvPreview(current) }
                var page by remember(current.batchId, filter) { mutableStateOf(0) }
                val filteredRows = remember(current.rows, filter) { filterCsvRows(current.rows, filter) }
                val pageWindow = remember(filteredRows, page) { csvPageWindow(filteredRows, page) }
                val details = rememberImportPage(api, ImportSourceKind.ICS, current, pageWindow, filter, revision)
                if (details == null) {
                    Text(strings.text(UiText.WORKING))
                    return@let
                }
                if (details.isEmpty() && pageWindow.rows.isNotEmpty()) {
                    Text(strings.text(UiTextWorld.PREVIEW_FAILED), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { reload(current.batchId) }, enabled = !busy) {
                        Text(strings.text(UiTextVisitEdit.RELOAD))
                    }
                    return@let
                }
                val visibleRows = pageWindow.rows.map { details.getValue(it.rowNumber).withOriginal(it) }

                ImportOutcomeSummary(importOutcomeOf(current.rows))

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = filter == CsvRowFilter.ALL,
                        onClick = { filter = CsvRowFilter.ALL },
                        label = { Text(strings.text(UiTextAviation.CSV_FILTER_ALL, summary.total)) }
                    )
                    if (summary.needsReview > 0) {
                        FilterChip(
                            selected = filter == CsvRowFilter.NEEDS_REVIEW,
                            onClick = { filter = CsvRowFilter.NEEDS_REVIEW },
                            label = { Text(strings.text(UiTextAviation.CSV_FILTER_REVIEW, summary.needsReview)) }
                        )
                    }
                    if (summary.ready > 0) {
                        FilterChip(
                            selected = filter == CsvRowFilter.READY,
                            onClick = { filter = CsvRowFilter.READY },
                            label = { Text(strings.text(UiTextAviation.CSV_FILTER_READY, summary.ready)) }
                        )
                    }
                    val issueCount = summary.duplicates + summary.invalid
                    if (issueCount > 0) {
                        FilterChip(
                            selected = filter == CsvRowFilter.ISSUES,
                            onClick = { filter = CsvRowFilter.ISSUES },
                            label = { Text(strings.text(UiTextAviation.CSV_FILTER_ISSUES, issueCount)) }
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    visibleRows.forEach { row ->
                        val reviewable = isReviewableRow(row, current.status)
                        val rawExpanded = row.rowNumber in expandedRawRows
                        val hasParsedRoute = !row.originIata.isNullOrBlank() && !row.destinationIata.isNullOrBlank()
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth().testTag("flight-ics-row-${row.rowNumber}")
                        ) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (hasParsedRoute) {
                                    FlightRouteGraphicBlock(
                                        flightNumber = row.flightNumber ?: strings.text(UiText.NO_FLIGHT_NUMBER),
                                        originIata = row.originIata!!,
                                        destinationIata = row.destinationIata!!,
                                        departureLocal = row.departureLocal,
                                        arrivalLocal = row.arrivalLocal,
                                        airports = airports,
                                        strings = strings,
                                        statusBadge = {
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                if (row.timePrecision == "DATE_ONLY") {
                                                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer) {
                                                        Text(
                                                            strings.text(UiTextImportCleanup.IMPORT_DATE_ONLY_BADGE),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                        )
                                                    }
                                                }
                                                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                                                    Text(
                                                        "#${row.rowNumber} · ${localizedCsvStatus(strings, row.state)}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                                    )
                                                }
                                            }
                                        }
                                    )
                                } else {
                                    Text(
                                        strings.text(UiText.ROW, row.rowNumber, row.flightNumber ?: strings.text(UiText.NO_FLIGHT_NUMBER), localizedCsvStatus(strings, row.state)),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                row.passengerHint?.let { hint ->
                                    Text(
                                        strings.text(UiTextImportCleanup.IMPORT_ICS_PASSENGER_HINT, hint),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                AnimatedVisibility(visible = rawExpanded) {
                                    Text(row.originalRow, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }

                                row.issues.forEach { issue ->
                                    Text(
                                        UiStrings.csvIssue(strings, issue),
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }

                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ImportFlightLink(details[row.rowNumber], onOpenFlight)
                                    if (reviewable) {
                                        if (row.state != "READY") {
                                            TextButton(
                                                onClick = { submitReview(current.batchId, listOf(CsvRowDecisionDto(row.rowNumber, true)), UiText.KEEP_ROW_FAILED) },
                                                enabled = !busy && recovery.pending == null
                                            ) { Text(strings.text(UiText.KEEP_ROW)) }
                                        }
                                        if (row.state != "SKIPPED") {
                                            TextButton(
                                                onClick = { submitReview(current.batchId, listOf(CsvRowDecisionDto(row.rowNumber, false)), UiTextWorld.SKIP_ROW_FAILED) },
                                                enabled = !busy && recovery.pending == null
                                            ) { Text(strings.text(UiTextWorld.SKIP_ROW)) }
                                        }
                                    }
                                    if (row.state == "INVALID" && current.status != "COMMITTED") {
                                        TextButton(
                                            onClick = { submitReview(current.batchId, listOf(CsvRowDecisionDto(row.rowNumber, false)), UiTextWorld.SKIP_ROW_FAILED) },
                                            enabled = !busy && recovery.pending == null
                                        ) { Text(strings.text(UiTextImportCleanup.REMOVE_FROM_IMPORT)) }
                                    }
                                    TextButton(
                                        onClick = { expandedRawRows = if (rawExpanded) expandedRawRows - row.rowNumber else expandedRawRows + row.rowNumber }
                                    ) { Text(strings.text(if (rawExpanded) UiTextAviation.CSV_HIDE_RAW else UiTextAviation.CSV_SHOW_RAW)) }
                                }
                            }
                        }
                    }
                }

                ImportPageControls(pageWindow, "ics") { page = it }

                if (current.requiresPassengerConfirmation && current.status != "COMMITTED") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(strings.text(UiTextImportCleanup.IMPORT_ICS_PASSENGER_TITLE), fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(
                                value = passengerName,
                                onValueChange = {
                                    if (passengerName.trim() != it.trim()) {
                                        passengerApproval = null
                                        if (retryAction is IcsRetryAction.Commit || retryAction is IcsRetryAction.Confirm) {
                                            retryAction = null
                                            importError = null
                                        }
                                    }
                                    passengerName = it
                                },
                                enabled = !busy && recovery.pending == null,
                                label = { Text(strings.text(UiTextImportCleanup.IMPORT_ICS_PASSENGER_NAME)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("flight-ics-passenger-name")
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Checkbox(
                                    checked = hasPassengerApproval(),
                                    onCheckedChange = { checked ->
                                        submitPassengerConfirmation(
                                            current.batchId,
                                            checked,
                                            passengerName.trim().takeIf(String::isNotEmpty)
                                        )
                                    },
                                    enabled = !busy && recovery.pending == null,
                                    modifier = Modifier.testTag("flight-ics-passenger-confirm")
                                )
                                Text(strings.text(UiTextImportCleanup.IMPORT_ICS_PASSENGER_CHECKBOX), style = MaterialTheme.typography.bodyMedium)
                            }
                            if (!hasPassengerApproval()) {
                                Text(
                                    strings.text(UiTextImportCleanup.IMPORT_ICS_PASSENGER_REQUIRED),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                val attempt = commitAttempt(current.batchId)
                if (current.status != "COMMITTED") Button(
                    onClick = { submitCommit(attempt) },
                    enabled = recovery.pending == null && attempt.canSubmit(current, busy, hasPassengerApproval(), passengerName),
                    modifier = Modifier.fillMaxWidth().testTag("flight-ics-commit")
                ) { Text(strings.text(UiTextAviation.IMPORT_REVIEWED, summary.ready)) }
            }
        }
    }
}

internal fun displaySourceSchema(schema: String): String = when (schema.uppercase()) {
    "MYFLIGHTRADAR24" -> "myFlightradar24"
    "OPENFLIGHTS" -> "OpenFlights"
    "FLIGHTY" -> "Flighty"
    "APP_IN_THE_AIR" -> "App in the Air"
    "ICS" -> "Calendar (.ics)"
    else -> "Tripventory"
}

internal fun canCommitImport(
    busy: Boolean,
    readyRows: Int,
    status: String,
    requiresPassengerConfirmation: Boolean,
    passengerConfirmed: Boolean
): Boolean = !busy && readyRows > 0 && status != "COMMITTED" &&
    (!requiresPassengerConfirmation || passengerConfirmed)
