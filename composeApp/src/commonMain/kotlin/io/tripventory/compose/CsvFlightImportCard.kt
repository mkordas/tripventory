package io.tripventory.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvReviewRequestDto
import io.tripventory.shared.api.CsvRowDecisionDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.imports.ImportHeading
import io.tripventory.compose.imports.ImportMethods
import io.tripventory.compose.imports.CsvFormatHelp
import io.tripventory.compose.imports.ImportFlightLink
import io.tripventory.compose.imports.ImportPageControls
import io.tripventory.compose.imports.ImportSourceKind
import io.tripventory.compose.imports.ImportCommitRecovery
import io.tripventory.compose.imports.canCommitCurrentImport
import io.tripventory.compose.imports.isCurrentImportBatch
import io.tripventory.compose.imports.rememberImportPage
import io.tripventory.compose.imports.withOriginal
import io.tripventory.compose.telemetry.FlightImportFunnelSession
import io.tripventory.shared.telemetry.FunnelTelemetryController
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.serializer

private sealed interface CsvRetryAction {
    data class Preview(val text: String, val fromRoute: Boolean) : CsvRetryAction
    data class Review(val batchId: String, val decisions: List<CsvRowDecisionDto>, val failureKey: String) : CsvRetryAction
    data class ResetReview(val batchId: String) : CsvRetryAction
    data class Commit(val batchId: String) : CsvRetryAction
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun CsvFlightImportCard(
    api: TravelDataApi,
    accountNamespace: String,
    flightApi: FlightApi? = null,
    airports: Map<String, AirportSnapshotEntryDto> = emptyMap(),
    onOpenFlight: ((String) -> Unit)? = null,
    onFlightChanged: (() -> Unit)? = null,
    discoveryNavigation: DiscoveryNavigation? = null,
    pendingImport: io.tripventory.compose.imports.PendingImportText? = null,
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
    var csvText by remember(accountNamespace) { mutableStateOf("") }
    var draftRevision by remember(accountNamespace) { mutableStateOf(0L) }
    var preview by remember(accountNamespace) { mutableStateOf<CsvImportPreviewDto?>(null) }
    var busy by remember(accountNamespace) { mutableStateOf(false) }
    var message by remember(accountNamespace) { mutableStateOf<String?>(null) }
    var importError by remember(accountNamespace) { mutableStateOf<UserFacingError?>(null) }
    var retryAction by remember(accountNamespace) { mutableStateOf<CsvRetryAction?>(null) }
    var filter by remember(accountNamespace) { mutableStateOf(CsvRowFilter.ALL) }
    var page by remember(accountNamespace) { mutableStateOf(0) }
    // Pages replace each other, so after a page change scroll to the list top or, after a jump/keyboard turn, to the focused row.
    val listTop = remember { BringIntoViewRequester() }
    val focusedRowPosition = remember { BringIntoViewRequester() }
    var pageScrollRequests by remember { mutableStateOf(0) }
    var rowScrollRequests by remember { mutableStateOf(0) }
    var selectedRows by remember(accountNamespace) { mutableStateOf<Set<Int>>(emptySet()) }
    var focusedRow by remember(accountNamespace) { mutableStateOf<Int?>(null) }
    var expandedRawRows by remember(accountNamespace) { mutableStateOf<Set<Int>>(emptySet()) }
    var showQualityInbox by remember(accountNamespace) { mutableStateOf(false) }
    var qualityInboxRefreshKey by remember(accountNamespace) { mutableStateOf(0) }
    var openQualityCount by remember(accountNamespace) { mutableStateOf(0) }
    var discoveryPromptCount by remember(accountNamespace) { mutableStateOf(0) }
    var worldReveal by remember(accountNamespace) { mutableStateOf<io.tripventory.shared.api.ImportRevealDto?>(null) }
    var showWorldReveal by remember(accountNamespace) { mutableStateOf(false) }

    // Only refresh the count: the compact banner lets the user open the review dialog, so an import never
    // throws a modal over the page (and unrelated older findings are not forced on the user).
    fun refreshQualityCount() {
        val fApi = flightApi ?: return
        qualityInboxRefreshKey++
        scope.launch {
            runCatching { fApi.flightQualityInbox(status = io.tripventory.shared.domain.FlightQualityIssueStatus.OPEN.name) }
                .onSuccess { openQualityCount = it.openCount }
            runCatching { fApi.discoveryPrompts() }
                .onSuccess { discoveryPromptCount = it.prompts.size }
        }
    }

    LaunchedEffect(flightApi) { refreshQualityCount() }

    LaunchedEffect(strings.language.code) {
        message = null
        importError = null
    }

    var revision by remember { mutableStateOf(0) }
    var reloadBatch by remember { mutableStateOf<String?>(null) }

    fun applyPreviewUpdate(updated: CsvImportPreviewDto, statusMessage: String? = null) {
        revision++
        reloadBatch = null
        if (preview?.batchId != updated.batchId) {
            expandedRawRows = emptySet()
            worldReveal = null
        }
        if (updated.status == "COMMITTED" || filterCsvRows(updated.rows, filter).isEmpty()) filter = CsvRowFilter.ALL
        preview = updated
        readCache.save(OfflineReadCache.KEY_CSV_IMPORT_BATCH_ID, String.serializer(), updated.batchId)
        val validSelectable = updated.rows.filter { isReviewableRow(it, updated.status) }.map { it.rowNumber }.toSet()
        selectedRows = selectedRows.intersect(validSelectable)
        importError = null
        retryAction = null
        if (statusMessage != null) message = statusMessage
    }

    fun reload(batchId: String) {
        if (busy || (recovery.pending != null && recovery.pending?.batchId != batchId)) return
        val recovering = recovery.pending?.takeIf { it.kind == ImportSourceKind.CSV }?.batchId == batchId
        val sourceRevision = draftRevision
        val sourcePending = latestPendingImport
        busy = true
        scope.launch {
            val result = cancellableRunCatching {
                val current = api.getFlightCsvPreview(batchId)
                currentCoroutineContext().ensureActive()
                require(current.batchId == batchId)
                if (recovering) require(recovery.finish(ImportSourceKind.CSV, batchId, current))
                current
            }
            currentCoroutineContext().ensureActive()
            busy = false
            // Never replace an edited or newly picked draft with a late cached read.
            if (!recovering && (sourceRevision != draftRevision || sourcePending != latestPendingImport ||
                (preview == null && csvText.isNotBlank()))) return@launch
            result
                .onSuccess {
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
        val unresolved = recovery.pending?.takeIf { it.kind == ImportSourceKind.CSV }
        if (unresolved != null) {
            reload(unresolved.batchId)
            return@LaunchedEffect
        }
        if (preview != null || pendingImport != null) return@LaunchedEffect
        readCache.load(OfflineReadCache.KEY_CSV_IMPORT_BATCH_ID, String.serializer())
            ?.takeIf(String::isNotBlank)?.let(::reload)
    }

    fun submitCsvPreview(text: String = csvText, fromRoute: Boolean = false, retry: Boolean = false) {
        if (busy || recovery.pending != null || (!fromRoute && text != csvText)) return
        val sourceRevision = draftRevision
        reloadBatch = null
        preview = null
        worldReveal = null
        focus.clearFocus(force = true)
        funnelSession.start(retry)
        busy = true
        message = null
        importError = null
        retryAction = null
        scope.launch {
            val result = cancellableRunCatching { api.previewFlightCsv(text) }
            if (sourceRevision != draftRevision || latestPendingImport?.let { it.text != text } == true) {
                // A late successful preview is no more current than a late failure.
                // Do not bind it, restore it from cache, or hide the edited form.
                funnelSession.forget()
                busy = false
                return@launch
            }
            result.onSuccess {
                    funnelSession.bindPreview(it)
                    filter = CsvRowFilter.ALL
                    page = 0
                    selectedRows = emptySet()
                    focusedRow = it.rows.firstOrNull()?.rowNumber
                    val nonEmpty = it.rows.isNotEmpty()
                    val nothingNew = nonEmpty && it.rows.all { row -> row.state == "DUPLICATE" }
                    applyPreviewUpdate(
                        it,
                        when {
                            it.reused -> strings.text(UiTextImportCleanup.REUSED_PREVIEW)
                            nothingNew -> strings.text(UiTextImportCleanup.ALL_ALREADY_IMPORTED)
                            else -> strings.text(UiTextWorld.PREVIEW_CREATED)
                        }
                    )
                    refreshQualityCount()
                }
                .onFailure {
                    if (fromRoute || text == csvText) {
                        importError = userFacingError(it, strings.text(UiTextWorld.PREVIEW_FAILED))
                        retryAction = CsvRetryAction.Preview(text, fromRoute)
                    }
                }
            busy = false
        }
    }

    LaunchedEffect(pendingImport, busy) {
        // Keep a newly picked file queued until the current batch operation has finished.
        if (busy || recovery.pending != null) return@LaunchedEffect
        val pending = pendingImport ?: return@LaunchedEffect
        draftRevision++
        csvText = pending.text
        onPendingImportConsumed()
        submitCsvPreview(pending.text)
    }

    fun submitReview(batchId: String, decisions: List<CsvRowDecisionDto>, failureKey: String) {
        if (decisions.isEmpty() || busy || recovery.pending != null || !isCurrentImportBatch(preview, batchId)) return
        busy = true
        importError = null
        retryAction = null
        scope.launch {
            cancellableRunCatching { api.reviewFlightCsv(batchId, CsvReviewRequestDto(decisions)) }
                .onSuccess {
                    selectedRows = emptySet()
                    applyPreviewUpdate(it)
                }
                .onFailure {
                    importError = userFacingError(it, strings.text(failureKey))
                    retryAction = CsvRetryAction.Review(batchId, decisions, failureKey)
                }
            busy = false
        }
    }

    fun submitResetReview(batchId: String) {
        if (busy || recovery.pending != null || !isCurrentImportBatch(preview, batchId)) return
        busy = true
        importError = null
        retryAction = null
        scope.launch {
            cancellableRunCatching { api.resetFlightCsvReview(batchId) }
                .onSuccess {
                    selectedRows = emptySet()
                    applyPreviewUpdate(it, strings.text(UiTextAviation.CSV_RESET_REVIEW_DONE))
                }
                .onFailure {
                    importError = userFacingError(it, strings.text(UiTextAviation.CSV_RESET_REVIEW_FAILED))
                    retryAction = CsvRetryAction.ResetReview(batchId)
                }
            busy = false
        }
    }

    fun submitCommit(batchId: String) {
        if (recovery.pending != null || !canCommitCurrentImport(preview, busy, batchId)) return
        busy = true
        importError = null
        retryAction = null
        scope.launch {
            cancellableRunCatching {
                recovery.execute(ImportSourceKind.CSV, batchId) { api.commitFlightCsv(batchId) }
            }
                .onSuccess { committed ->
                    currentCoroutineContext().ensureActive()
                    funnelSession.commitResult(committed)
                    applyPreviewUpdate(committed, strings.text(UiTextAviation.IMPORT_COMMITTED))
                    onFlightChanged?.invoke()
                    refreshQualityCount()
                    if (committed.rows.any { it.state == "COMMITTED" }) {
                        cancellableRunCatching { api.importReveal(committed.batchId) }.getOrNull()?.let { reveal ->
                            if (committed.rows.none { it.state == "COMMITTED" && isDateOnlyCsvRow(it) }) return@let
                            worldReveal = reveal
                            showWorldReveal = true
                        }
                    }
                }
                .onFailure {
                    funnelSession.commitAmbiguous()
                    importError = userFacingError(it, strings.text(UiTextAviation.IMPORT_FAILED))
                    retryAction = CsvRetryAction.Commit(batchId)
                }
            busy = false
        }
    }

    if (showWorldReveal && worldReveal != null) {
        io.tripventory.compose.imports.WorldRevealModal(
            reveal = worldReveal!!,
            onDismiss = { showWorldReveal = false }
        )
    }

    if (showQualityInbox && flightApi != null) {
        FlightQualityInboxDialog(
            api = flightApi,
            refreshKey = qualityInboxRefreshKey,
            strings = strings,
            airports = airports,
            onDismissDialog = { showQualityInbox = false },
            onOpenFlight = onOpenFlight,
            onFlightChanged = onFlightChanged,
            onOpenCountChanged = { openQualityCount = it },
            onDiscoveryCountChanged = { discoveryPromptCount = it },
            travelApi = api,
            // Leaving for another screen closes the inbox; the prompt stays until it is answered or accepted.
            discoveryNavigation = discoveryNavigation?.let { nav ->
                DiscoveryNavigation(
                    addFlight = { showQualityInbox = false; nav.addFlight() },
                    addPastTrip = { showQualityInbox = false; nav.addPastTrip() },
                    addAirportTrip = { stops -> showQualityInbox = false; nav.addAirportTrip(stops) },
                    openEntity = { showQualityInbox = false; nav.openEntity(it) }
                )
            }
        )
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (preview != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(UiTextAviation.IMPORT_FLIGHTS), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        funnelSession.dismiss()
                        reloadBatch = null
                        preview = null
                        csvText = ""
                        selectedRows = emptySet()
                        focusedRow = null
                        filter = CsvRowFilter.ALL
                        page = 0
                        message = null
                        importError = null
                        retryAction = null
                        worldReveal = null
                        showWorldReveal = false
                        readCache.save(OfflineReadCache.KEY_CSV_IMPORT_BATCH_ID, String.serializer(), "")
                    },
                    enabled = !busy && recovery.pending == null,
                    modifier = Modifier.testTag("flight-csv-new")
                ) { Text(strings.text(UiTextAviation.CSV_NEW_IMPORT)) }
            }
        }
        val previewRetry = retryAction as? CsvRetryAction.Preview
        val csvPreviewRetry = previewRetry?.takeUnless { it.fromRoute }
        val routePreviewRetry = previewRetry?.takeIf { it.fromRoute }
        if (preview?.rows.isNullOrEmpty() && recovery.pending == null) {
            ImportMethods(paste = {
                ImportHeading(StatIcons.Copy, strings.text(UiTextImportCleanup.PASTE_CSV))
                Text(strings.text(UiTextImportCleanup.CSV_LIMIT), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = csvText,
                    onValueChange = { text ->
                        if (csvText != text) {
                            csvText = text
                            draftRevision++
                            if (retryAction is CsvRetryAction.Preview) {
                                retryAction = null
                                importError = null
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("flight-csv-input"),
                    label = { Text(strings.text(UiTextAviation.CSV_CONTENT)) },
                    placeholder = { Text("flight_number,origin_iata,destination_iata,...") },
                    shape = MaterialTheme.shapes.small,
                    minLines = 3,
                    maxLines = 8
                )
                Button(
                    onClick = { submitCsvPreview() },
                    enabled = !busy && csvText.isNotBlank(),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("flight-csv-preview")
                ) { Text(if (busy) strings.text(UiText.WORKING) else strings.text(UiTextWorld.PREVIEW_CSV)) }
                if (csvPreviewRetry != null) {
                    importError?.let { error ->
                        RetryState(
                            error = error,
                            actionTag = "flight-csv-retry",
                            quiet = true,
                            onRetry = { submitCsvPreview(csvPreviewRetry.text, retry = true) },
                        )
                    }
                }

                CsvFormatHelp()
            }, route = {
                io.tripventory.compose.imports.RouteChainPasteSection(
                    accountNamespace = accountNamespace,
                    enabled = !busy && recovery.pending == null,
                    onAddFlight = discoveryNavigation?.addFlight,
                    onReview = { csv -> submitCsvPreview(csv, fromRoute = true) },
                    onDraftChanged = {
                        draftRevision++
                        if (retryAction is CsvRetryAction.Preview) {
                            retryAction = null
                            importError = null
                        }
                    },
                    retryContent = run {
                        val error = importError
                        if (routePreviewRetry != null && error != null) {
                            val slot: @Composable () -> Unit = {
                                RetryState(
                                    error = error,
                                    actionTag = "flight-csv-retry",
                                    quiet = true,
                                    onRetry = { submitCsvPreview(routePreviewRetry.text, fromRoute = true, retry = true) },
                                )
                            }
                            slot
                        } else null
                    }
                )
            })
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (flightApi != null) {
                FlightQualityCompactBanner(
                    openCount = openQualityCount + discoveryPromptCount,
                    strings = strings,
                    onReview = {
                        qualityInboxRefreshKey++
                        showQualityInbox = true
                    }
                )
            }

            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            if (worldReveal != null) {
                OutlinedButton(
                    onClick = { showWorldReveal = true },
                    modifier = Modifier.testTag("flight-csv-open-reveal")
                ) { Text(strings.text(UiTextImportCleanup.WORLD_REVEAL_VIEW_BUTTON)) }
            }
            if (busy) {
                LoadingState(tag = "flight-csv-loading")
            }
            importError?.takeIf { previewRetry == null || !preview?.rows.isNullOrEmpty() }?.let { error ->
                val pendingRetry = retryAction
                if (pendingRetry != null) {
                    RetryState(
                        error = error,
                        actionTag = "flight-csv-retry",
                        quiet = pendingRetry is CsvRetryAction.Preview,
                        onRetry = {
                            when (pendingRetry) {
                                is CsvRetryAction.Preview -> submitCsvPreview(pendingRetry.text, fromRoute = pendingRetry.fromRoute, retry = true)
                                is CsvRetryAction.Review -> submitReview(pendingRetry.batchId, pendingRetry.decisions, pendingRetry.failureKey)
                                is CsvRetryAction.ResetReview -> submitResetReview(pendingRetry.batchId)
                                is CsvRetryAction.Commit -> reload(pendingRetry.batchId)
                            }
                        }
                    )
                } else {
                    Text(error.message, color = MaterialTheme.colorScheme.error)
                }
            }

            val refreshId = recovery.pending?.takeIf { it.kind == ImportSourceKind.CSV }?.batchId ?: reloadBatch ?: preview?.batchId?.takeIf { retryAction is CsvRetryAction.Commit }
            if (refreshId != null) {
                TextButton(onClick = { reload(refreshId) }, enabled = !busy, modifier = Modifier.testTag("flight-csv-reload")) {
                    Text(strings.text(UiTextVisitEdit.RELOAD))
                }
            }

            preview?.let { current ->
                LaunchedEffect(current.batchId, current.rows, busy) {
                    if (!busy) funnelSession.previewRendered(current)
                }
                val summary = remember(current) { summarizeCsvPreview(current) }
                val filteredRows = remember(current.rows, filter) { filterCsvRows(current.rows, filter) }
                val pageWindow = remember(filteredRows, page) { csvPageWindow(filteredRows, page) }
                val details = rememberImportPage(api, ImportSourceKind.CSV, current, pageWindow, filter, revision)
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
                LaunchedEffect(pageScrollRequests) {
                    if (pageScrollRequests == 0) return@LaunchedEffect
                    withFrameNanos { }
                    listTop.bringIntoView()
                }
                LaunchedEffect(rowScrollRequests) {
                    if (rowScrollRequests == 0) return@LaunchedEffect
                    withFrameNanos { }
                    focusedRowPosition.bringIntoView()
                }
                val visibleRows = pageWindow.rows.map { details.getValue(it.rowNumber).withOriginal(it) }

                Text(
                    strings.text(UiTextImportCleanup.IMPORT_SCHEMA_LABEL, io.tripventory.compose.imports.displaySourceSchema(current.sourceSchema)),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                io.tripventory.compose.imports.ImportOutcomeSummary(io.tripventory.compose.imports.importOutcomeOf(current.rows))
                if (summary.dateOnly > 0) {
                    Text(
                        strings.text(UiTextCsvLayouts.DATE_ONLY_COUNT, summary.dateOnly),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("flight-csv-date-only-count")
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = filter == CsvRowFilter.ALL,
                        onClick = { filter = CsvRowFilter.ALL; page = 0 },
                        label = { Text(strings.text(UiTextAviation.CSV_FILTER_ALL, summary.total)) },
                        modifier = Modifier.testTag("flight-csv-filter-all")
                    )
                    if (summary.needsReview > 0) {
                        FilterChip(
                            selected = filter == CsvRowFilter.NEEDS_REVIEW,
                            onClick = { filter = CsvRowFilter.NEEDS_REVIEW; page = 0 },
                            label = { Text(strings.text(UiTextAviation.CSV_FILTER_REVIEW, summary.needsReview)) },
                            modifier = Modifier.testTag("flight-csv-filter-review")
                        )
                    }
                    if (summary.ready > 0) {
                        FilterChip(
                            selected = filter == CsvRowFilter.READY,
                            onClick = { filter = CsvRowFilter.READY; page = 0 },
                            label = { Text(strings.text(UiTextAviation.CSV_FILTER_READY, summary.ready)) },
                            modifier = Modifier.testTag("flight-csv-filter-ready")
                        )
                    }
                    val issueCount = summary.duplicates + summary.invalid
                    if (issueCount > 0) {
                        FilterChip(
                            selected = filter == CsvRowFilter.ISSUES,
                            onClick = { filter = CsvRowFilter.ISSUES; page = 0 },
                            label = { Text(strings.text(UiTextAviation.CSV_FILTER_ISSUES, issueCount)) },
                            modifier = Modifier.testTag("flight-csv-filter-issues")
                        )
                    }
                    val doneCount = summary.skipped + summary.committed
                    if (doneCount > 0) {
                        FilterChip(
                            selected = filter == CsvRowFilter.DONE,
                            onClick = { filter = CsvRowFilter.DONE; page = 0 },
                            label = { Text(strings.text(UiTextAviation.CSV_FILTER_DONE, doneCount)) },
                            modifier = Modifier.testTag("flight-csv-filter-done")
                        )
                    }
                }

                if (current.status != "COMMITTED" && (summary.needsReview > 0 || summary.reviewedPending > 0 || selectedRows.isNotEmpty())) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (selectedRows.isNotEmpty()) {
                            val keepSelected = buildBatchReviewDecisions(current.rows, selectedRows, keep = true, batchStatus = current.status)
                            val skipSelected = buildBatchReviewDecisions(current.rows, selectedRows, keep = false, batchStatus = current.status)
                            OutlinedButton(
                                onClick = { submitReview(current.batchId, keepSelected, UiTextAviation.CSV_BATCH_REVIEW_FAILED) },
                                enabled = !busy && recovery.pending == null && keepSelected.isNotEmpty(),
                                modifier = Modifier.testTag("flight-csv-keep-selected")
                            ) { Text(strings.text(UiTextAviation.CSV_BATCH_KEEP_SELECTED, keepSelected.size)) }
                            OutlinedButton(
                                onClick = { submitReview(current.batchId, skipSelected, UiTextAviation.CSV_BATCH_REVIEW_FAILED) },
                                enabled = !busy && recovery.pending == null && skipSelected.isNotEmpty(),
                                modifier = Modifier.testTag("flight-csv-skip-selected")
                            ) { Text(strings.text(UiTextAviation.CSV_BATCH_SKIP_SELECTED, skipSelected.size)) }
                        } else if (summary.needsReview > 0) {
                            val keepAll = buildBatchReviewDecisions(current.rows, emptySet(), keep = true, batchStatus = current.status)
                            val skipAll = buildBatchReviewDecisions(current.rows, emptySet(), keep = false, batchStatus = current.status)
                            OutlinedButton(
                                onClick = { submitReview(current.batchId, keepAll, UiTextAviation.CSV_BATCH_REVIEW_FAILED) },
                                enabled = !busy && recovery.pending == null,
                                modifier = Modifier.testTag("flight-csv-keep-all")
                            ) { Text(strings.text(UiTextAviation.CSV_BATCH_KEEP_ALL, keepAll.size)) }
                            OutlinedButton(
                                onClick = { submitReview(current.batchId, skipAll, UiTextAviation.CSV_BATCH_REVIEW_FAILED) },
                                enabled = !busy && recovery.pending == null,
                                modifier = Modifier.testTag("flight-csv-skip-all")
                            ) { Text(strings.text(UiTextAviation.CSV_BATCH_SKIP_ALL, skipAll.size)) }
                        }
                        if (summary.reviewedPending > 0) {
                            TextButton(
                                onClick = { submitResetReview(current.batchId) },
                                enabled = !busy && recovery.pending == null,
                                modifier = Modifier.testTag("flight-csv-reset-review")
                            ) { Text(strings.text(UiTextAviation.CSV_RESET_REVIEW)) }
                        }
                    }
                    Text(
                        strings.text(UiTextAviation.CSV_KEYBOARD_HINT),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewRequester(listTop)
                        .focusable()
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            val action = when (event.key) {
                                Key.DirectionDown, Key.J -> CsvKeyboardAction.MOVE_NEXT
                                Key.DirectionUp, Key.K -> CsvKeyboardAction.MOVE_PREV
                                Key.Spacebar, Key.X -> CsvKeyboardAction.TOGGLE_SELECT
                                Key.Enter, Key.Y -> CsvKeyboardAction.KEEP_FOCUSED
                                Key.Backspace, Key.Delete, Key.S -> CsvKeyboardAction.SKIP_FOCUSED
                                else -> null
                            } ?: return@onPreviewKeyEvent false
                            val turn = csvKeyboardPageTurn(action, filteredRows, pageWindow, focusedRow)
                            if (turn != null) {
                                page = turn.page
                                focusedRow = turn.focusedRowNumber
                                selectedRows = emptySet()
                                rowScrollRequests++
                                return@onPreviewKeyEvent true
                            }
                            val result = applyCsvKeyboardAction(action, visibleRows, focusedRow, selectedRows, current.status)
                            focusedRow = result.focusedRowNumber
                            selectedRows = result.selectedRowNumbers
                            result.decisionToSubmit?.let { decision ->
                                val failKey = if (decision.keep) UiText.KEEP_ROW_FAILED else UiTextWorld.SKIP_ROW_FAILED
                                submitReview(current.batchId, listOf(decision), failKey)
                            }
                            true
                        }
                ) {
                    visibleRows.forEach { row ->
                        val reviewable = isReviewableRow(row, current.status)
                        val isFocused = focusedRow == row.rowNumber
                        val rawExpanded = row.rowNumber in expandedRawRows
                        val rowHeader = strings.text(
                            UiText.ROW,
                            row.rowNumber,
                            row.flightNumber ?: strings.text(UiText.NO_FLIGHT_NUMBER),
                            localizedCsvStatus(strings, row.state)
                        )
                        val issueDescriptions = row.issues.map { UiStrings.csvIssue(strings, it) }
                        val dateOnlyLabel = if (isDateOnlyCsvRow(row)) strings.text(UiTextImportCleanup.IMPORT_DATE_ONLY_BADGE) else null
                        val a11yDescription = (listOfNotNull(rowHeader, dateOnlyLabel) + issueDescriptions).joinToString(". ")
                        val hasParsedRoute = !row.originIata.isNullOrBlank() && !row.destinationIata.isNullOrBlank()
                        val originAirport = row.originIata?.let { airports[it] }
                        val destinationAirport = row.destinationIata?.let { airports[it] }
                        val rarityTier = if (hasParsedRoute && row.state != "INVALID") {
                            rarestFlightRarityTier(originAirport, destinationAirport)
                        } else null
                        val rarityAccent = rarityTier?.accent()

                        val cardModifier = Modifier
                            .fillMaxWidth()
                            .let { base ->
                                if (rarityTier != null) base.padding(4.dp).rarityGlow(rarityTier, breathing = rarityTier == RarityTier.MYTHIC)
                                else base
                            }
                            .let { base -> if (isFocused) base.bringIntoViewRequester(focusedRowPosition) else base }
                            .onFocusChanged { if (it.isFocused) focusedRow = row.rowNumber }
                            .focusable()
                            .semantics { contentDescription = a11yDescription }
                            .testTag("flight-csv-row-${row.rowNumber}")

                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (rarityAccent != null) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            border = when {
                                isFocused -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                                rarityAccent != null -> BorderStroke(1.5.dp, rarityAccent.copy(alpha = 0.55f))
                                else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            },
                            modifier = cardModifier
                        ) {
                            val innerModifier = Modifier
                                .fillMaxWidth()
                                .let { base ->
                                    if (rarityAccent != null) base.background(Brush.verticalGradient(listOf(rarityAccent.copy(alpha = 0.14f), rarityAccent.copy(alpha = 0f))))
                                    else base
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)

                            Column(innerModifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (hasParsedRoute) {
                                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (reviewable) {
                                            Checkbox(
                                                checked = row.rowNumber in selectedRows,
                                                onCheckedChange = { checked ->
                                                    focusedRow = row.rowNumber
                                                    selectedRows = if (checked) selectedRows + row.rowNumber else selectedRows - row.rowNumber
                                                },
                                                modifier = Modifier.testTag("flight-csv-select-${row.rowNumber}")
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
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
                                                        Surface(
                                                            shape = RoundedCornerShape(50),
                                                            color = MaterialTheme.colorScheme.surfaceContainerHighest
                                                        ) {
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
                                        }
                                    }
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (reviewable) {
                                            Checkbox(
                                                checked = row.rowNumber in selectedRows,
                                                onCheckedChange = { checked ->
                                                    focusedRow = row.rowNumber
                                                    selectedRows = if (checked) selectedRows + row.rowNumber else selectedRows - row.rowNumber
                                                },
                                                modifier = Modifier.testTag("flight-csv-select-${row.rowNumber}")
                                            )
                                        }
                                        Text(rowHeader, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    }
                                }

                                AnimatedVisibility(visible = rawExpanded) {
                                    Text(
                                        row.originalRow,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                row.issues.forEach { issue ->
                                    Text(
                                        UiStrings.csvIssue(strings, issue),
                                        color = if (isInformationalCsvIssue(issue.code)) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    if (issue.relatedRowNumbers.isNotEmpty()) {
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            issue.relatedRowNumbers.forEach { related ->
                                                AssistChip(
                                                    onClick = {
                                                        val jumped = jumpToCsvRow(current.rows, related, filter, pageWindow.page)
                                                        if (jumped.page != pageWindow.page || jumped.filter != filter) selectedRows = emptySet()
                                                        filter = jumped.filter
                                                        page = jumped.page
                                                        rowScrollRequests++
                                                        focusedRow = jumped.focusedRowNumber
                                                    },
                                                    label = { Text(strings.text(UiTextAviation.CSV_JUMP_TO_ROW, related)) },
                                                    modifier = Modifier.testTag("flight-csv-jump-${row.rowNumber}-to-$related")
                                                )
                                            }
                                        }
                                    }
                                }

                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ImportFlightLink(details[row.rowNumber], onOpenFlight)
                                    if (reviewable) {
                                        if (row.state != "READY") {
                                            TextButton(
                                                onClick = {
                                                    focusedRow = row.rowNumber
                                                    submitReview(current.batchId, listOf(CsvRowDecisionDto(row.rowNumber, true)), UiText.KEEP_ROW_FAILED)
                                                },
                                                enabled = !busy && recovery.pending == null,
                                                modifier = Modifier.testTag("flight-csv-keep-${row.rowNumber}")
                                            ) { Text(strings.text(UiText.KEEP_ROW)) }
                                        }
                                        if (row.state != "SKIPPED") {
                                            TextButton(
                                                onClick = {
                                                    focusedRow = row.rowNumber
                                                    submitReview(current.batchId, listOf(CsvRowDecisionDto(row.rowNumber, false)), UiTextWorld.SKIP_ROW_FAILED)
                                                },
                                                enabled = !busy && recovery.pending == null,
                                                modifier = Modifier.testTag("flight-csv-skip-${row.rowNumber}")
                                            ) { Text(strings.text(UiTextWorld.SKIP_ROW)) }
                                        }
                                    }
                                    if (row.state == "INVALID" && current.status != "COMMITTED") {
                                        TextButton(
                                            onClick = {
                                                focusedRow = row.rowNumber
                                                submitReview(current.batchId, listOf(CsvRowDecisionDto(row.rowNumber, false)), UiTextWorld.SKIP_ROW_FAILED)
                                            },
                                            enabled = !busy && recovery.pending == null,
                                            modifier = Modifier.testTag("flight-csv-remove-${row.rowNumber}")
                                        ) { Text(strings.text(UiTextImportCleanup.REMOVE_FROM_IMPORT)) }
                                    }
                                    TextButton(
                                        onClick = {
                                            expandedRawRows = if (rawExpanded) expandedRawRows - row.rowNumber else expandedRawRows + row.rowNumber
                                        },
                                        modifier = Modifier.testTag("flight-csv-raw-toggle-${row.rowNumber}")
                                    ) {
                                        Text(strings.text(if (rawExpanded) UiTextAviation.CSV_HIDE_RAW else UiTextAviation.CSV_SHOW_RAW))
                                    }
                                }
                            }
                        }
                    }
                }

                ImportPageControls(pageWindow, "csv") {
                    page = it
                    focusedRow = null
                    selectedRows = emptySet()
                    pageScrollRequests++
                }

                if (current.status != "COMMITTED") Button(
                    onClick = { submitCommit(current.batchId) },
                    enabled = recovery.pending == null && canCommitCurrentImport(current, busy, current.batchId),
                    modifier = Modifier.fillMaxWidth().testTag("flight-csv-commit")
                ) { Text(strings.text(UiTextAviation.IMPORT_REVIEWED, summary.ready)) }
            }
        }
    }
}
