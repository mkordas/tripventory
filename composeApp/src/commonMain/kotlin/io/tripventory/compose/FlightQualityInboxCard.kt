package io.tripventory.compose

import io.tripventory.compose.common.userFacingError
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.FlightQualityInboxResponseDto
import io.tripventory.shared.api.FlightQualityIssueDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.EvaluatedFlightQualityIssue
import io.tripventory.shared.domain.FlightQualityIssueStatus
import io.tripventory.shared.domain.FlightQualityRuleId
import io.tripventory.shared.offline.airports.AirportRarity
import kotlinx.coroutines.launch

/**
 * Returns the rarer [RarityTier] of a flight's endpoints only when at least one airport is
 * [AirportRarity.UNCOMMON] or rarer; common/unknown airports return null so rarity colors and glow
 * stay reserved exclusively for genuinely rare/mythic destinations.
 */
internal fun rarestFlightRarityTier(
    origin: AirportSnapshotEntryDto?,
    destination: AirportSnapshotEntryDto?
): RarityTier? {
    val best = listOfNotNull(origin?.let(AirportRarity::of), destination?.let(AirportRarity::of))
        .minByOrNull { it.ordinal }
    return best?.takeIf { it != AirportRarity.COMMON }?.tier
}

/**
 * Graphic representation of a flight matching the Flights page (`FlightListItem`), enhanced with
 * airport rarity badges and authentic rarity card framing when importing uncommon..mythic airports.
 */
@Composable
internal fun FlightRouteGraphicBlock(
    flightNumber: String,
    originIata: String,
    destinationIata: String,
    departureLocal: String?,
    arrivalLocal: String?,
    airports: Map<String, AirportSnapshotEntryDto>,
    strings: UiStrings,
    statusBadge: @Composable () -> Unit
) {
    val originAirport = airports[originIata]
    val destinationAirport = airports[destinationIata]
    val originCity = originAirport?.let { it.cityName?.takeIf(String::isNotBlank) ?: it.name }.orEmpty()
    val destinationCity = destinationAirport?.let { it.cityName?.takeIf(String::isNotBlank) ?: it.name }.orEmpty()
    val dateHeader = flightDateHeader(strings, departureLocal)
    val depTime = timeOf(departureLocal)
    val arrTime = timeOf(arrivalLocal)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (dateHeader.isNotBlank()) {
            Text(dateHeader, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(flightNumber, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            statusBadge()
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(originIata, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Row(Modifier.weight(1f).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
                Icon(
                    TripventoryIcons.Flight,
                    contentDescription = null,
                    modifier = Modifier.padding(horizontal = 4.dp).size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
            }
            Text(destinationIata, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        if (originAirport != null || destinationAirport != null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    AirportRarityBadge(originAirport)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    AirportRarityBadge(destinationAirport)
                }
            }
        }
        if (originCity.isNotBlank() || destinationCity.isNotBlank()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    originCity,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    destinationCity,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (depTime.isNotBlank() || arrTime.isNotBlank()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(depTime, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(arrTime, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Compact neutral banner shown during CSV import when open items await flight data check (TV-040). */
@Composable
fun FlightQualityCompactBanner(
    openCount: Int,
    strings: UiStrings,
    onReview: () -> Unit
) {
    AnimatedVisibility(
        visible = openCount > 0,
        enter = fadeIn(tween(220)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
        exit = fadeOut(tween(180)) + shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow))
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("flight-csv-open-quality-inbox")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Icon(
                        imageVector = TripventoryIcons.Flight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp).rotate(45f)
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        strings.text(UiTextAviation.QUALITY_INBOX_TITLE),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        strings.text(UiTextAviation.QUALITY_INBOX_OPEN_COUNT, openCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalButton(onClick = onReview) {
                    Text(strings.text(UiTextAviation.QUALITY_INBOX_REVIEW))
                }
            }
        }
    }
}

/** Compact neutral offline warning card shared with manual flight capture (TV-040). */
@Composable
fun ManualFlightQualityWarningsBanner(
    warnings: List<EvaluatedFlightQualityIssue>,
    strings: UiStrings
) {
    AnimatedVisibility(
        visible = warnings.isNotEmpty(),
        enter = fadeIn(tween(200)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
        exit = fadeOut(tween(160)) + shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow))
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                .testTag("manual-flight-quality-warnings")
        ) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    strings.text(UiTextAviation.QUALITY_INBOX_MANUAL_WARNING_TITLE),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                warnings.forEach { warning ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                FlightQualityInboxLogic.localizedRuleLabel(strings, warning.ruleId.name),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                FlightQualityInboxLogic.localizedDetail(strings, warning.detailCode, warning.detailArgs),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Modal popup opened during CSV import to review, confirm, or dismiss flight data check items (TV-040). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlightQualityInboxDialog(
    api: FlightApi,
    refreshKey: Int,
    strings: UiStrings,
    airports: Map<String, AirportSnapshotEntryDto> = emptyMap(),
    onDismissDialog: () -> Unit,
    onOpenFlight: ((String) -> Unit)? = null,
    onFlightChanged: (() -> Unit)? = null,
    onOpenCountChanged: ((Int) -> Unit)? = null,
    onDiscoveryCountChanged: ((Int) -> Unit)? = null,
    travelApi: TravelDataApi? = null,
    discoveryNavigation: DiscoveryNavigation? = null
) {
    val scope = rememberCoroutineScope()
    var statusFilter by remember(api) { mutableStateOf(FlightQualityIssueStatus.OPEN.name) }
    var ruleFilter by remember(api) { mutableStateOf<String?>(null) }
    var inbox by remember(api) { mutableStateOf<FlightQualityInboxResponseDto?>(null) }
    var busyIssueId by remember(api) { mutableStateOf<String?>(null) }
    var batchBusy by remember(api) { mutableStateOf(false) }
    var notice by remember(api) { mutableStateOf<String?>(null) }
    var errorMessage by remember(api) { mutableStateOf<String?>(null) }

    LaunchedEffect(strings.language.code) {
        notice = null
        errorMessage = null
    }

    suspend fun reload() {
        runCatching { api.flightQualityInbox(status = statusFilter, ruleId = ruleFilter) }
            .onSuccess {
                inbox = it
                errorMessage = null
                onOpenCountChanged?.invoke(it.openCount)
            }
            .onFailure {
                errorMessage = strings.text(UiTextAviation.QUALITY_INBOX_LOAD_FAILED)
            }
    }

    LaunchedEffect(api, refreshKey, statusFilter, ruleFilter) { reload() }

    val data = inbox ?: FlightQualityInboxResponseDto()
    val confirmableOpenIssues = remember(data.issues, statusFilter) {
        if (statusFilter == FlightQualityIssueStatus.OPEN.name) {
            data.issues.filter {
                it.status == FlightQualityIssueStatus.OPEN.name &&
                    it.proposedCorrection?.summaryCode.let { code -> code == "CONFIRM_AS_COMPLETED" || code == "CONFIRM_AS_PLANNED" }
            }
        } else {
            emptyList()
        }
    }

    // Wrap AlertDialog in DisableSelection so Texts inside the dialog layer do not register with App's outer SelectionContainer on Wasm.
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismissDialog,
            modifier = Modifier.testTag("flight-quality-inbox-dialog"),
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            strings.text(UiTextAviation.QUALITY_INBOX_TITLE),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            strings.text(UiTextAviation.QUALITY_INBOX_OPEN_COUNT, data.openCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (confirmableOpenIssues.size >= 2) {
                        FilledTonalButton(
                            onClick = {
                                if (batchBusy || busyIssueId != null) return@FilledTonalButton
                                batchBusy = true
                                errorMessage = null
                                scope.launch {
                                    var appliedAny = false
                                    for (issue in confirmableOpenIssues) {
                                        val failure = runCatching { api.resolveFlightQualityIssue(issue.id, applyProposedCorrection = true) }
                                            .onSuccess { appliedAny = true }
                                            .exceptionOrNull()
                                        if (failure != null) {
                                            errorMessage = userFacingError(failure, strings.text(UiText.GENERIC_ERROR)).message
                                            break
                                        }
                                    }
                                    if (appliedAny) {
                                        notice = strings.text(UiTextAviation.QUALITY_INBOX_RESOLVED_NOTICE)
                                        onFlightChanged?.invoke()
                                    }
                                    reload()
                                    batchBusy = false
                                }
                            },
                            enabled = !batchBusy && busyIssueId == null,
                            modifier = Modifier.testTag("quality-inbox-confirm-all")
                        ) {
                            Text(strings.text(UiTextAviation.QUALITY_INBOX_CONFIRM_ALL, confirmableOpenIssues.size))
                        }
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                        .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        strings.text(UiTextAviation.QUALITY_INBOX_SUBTITLE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    AnimatedVisibility(visible = batchBusy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = statusFilter == FlightQualityIssueStatus.OPEN.name,
                            onClick = { statusFilter = FlightQualityIssueStatus.OPEN.name; notice = null },
                            label = { Text(strings.text(UiTextAviation.QUALITY_INBOX_FILTER_OPEN, data.openCount)) },
                            modifier = Modifier.testTag("quality-inbox-status-open")
                        )
                        FilterChip(
                            selected = statusFilter == FlightQualityIssueStatus.RESOLVED.name,
                            onClick = { statusFilter = FlightQualityIssueStatus.RESOLVED.name; notice = null },
                            label = { Text(strings.text(UiTextAviation.QUALITY_INBOX_FILTER_RESOLVED, data.resolvedCount)) },
                            modifier = Modifier.testTag("quality-inbox-status-resolved")
                        )
                        FilterChip(
                            selected = statusFilter == FlightQualityIssueStatus.DISMISSED.name,
                            onClick = { statusFilter = FlightQualityIssueStatus.DISMISSED.name; notice = null },
                            label = { Text(strings.text(UiTextAviation.QUALITY_INBOX_FILTER_DISMISSED, data.dismissedCount)) },
                            modifier = Modifier.testTag("quality-inbox-status-dismissed")
                        )
                    }

                    val rulesWithOpen = FlightQualityRuleId.entries.count { (data.countsByRule[it.name] ?: 0) > 0 }
                    if (statusFilter == FlightQualityIssueStatus.OPEN.name && (rulesWithOpen >= 2 || ruleFilter != null)) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = ruleFilter == null,
                            onClick = { ruleFilter = null },
                            label = { Text(strings.text(UiTextAviation.QUALITY_INBOX_FILTER_ALL_RULES)) }
                        )
                        FlightQualityRuleId.entries.forEach { rule ->
                            val count = data.countsByRule[rule.name] ?: 0
                            if (count == 0 && ruleFilter != rule.name) return@forEach
                            FilterChip(
                                selected = ruleFilter == rule.name,
                                onClick = { ruleFilter = if (ruleFilter == rule.name) null else rule.name },
                                label = { Text("${FlightQualityInboxLogic.localizedRuleLabel(strings, rule.name)} ($count)") }
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = notice != null,
                        enter = fadeIn(tween(180)) + expandVertically(),
                        exit = fadeOut(tween(150)) + shrinkVertically()
                    ) {
                        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                    }
                    AnimatedVisibility(
                        visible = errorMessage != null,
                        enter = fadeIn(tween(180)) + expandVertically(),
                        exit = fadeOut(tween(150)) + shrinkVertically()
                    ) {
                        errorMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    }

                    if (statusFilter == FlightQualityIssueStatus.OPEN.name && ruleFilter == null) {
                        DiscoveryPromptsSection(
                            api = api,
                            refreshKey = refreshKey,
                            strings = strings,
                            airports = airports,
                            travelApi = travelApi,
                            navigation = discoveryNavigation,
                            onOpenFlight = onOpenFlight,
                            onFlightChanged = onFlightChanged,
                            onMessage = { notice = it },
                            onError = { errorMessage = it },
                            onCountChanged = { onDiscoveryCountChanged?.invoke(it) }
                        )
                    }

                    if (statusFilter == FlightQualityIssueStatus.OPEN.name && ruleFilter == null) {
                        io.tripventory.compose.imports.PasteTravelTextCard(
                            api = api,
                            strings = strings,
                            onAdded = { onFlightChanged?.invoke() },
                            onMessage = { notice = it },
                            onError = { errorMessage = it }
                        )
                    }

                    AnimatedContent(
                        targetState = data.issues.isEmpty(),
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                        label = "quality-inbox-body"
                    ) { isEmpty ->
                        if (isEmpty) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (statusFilter == FlightQualityIssueStatus.OPEN.name && data.openCount == 0) {
                                        "✓ ${strings.text(UiTextAviation.QUALITY_INBOX_ALL_CLEAR)}"
                                    } else {
                                        strings.text(UiTextAviation.QUALITY_INBOX_EMPTY)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                data.issues.forEach { issue ->
                                    QualityIssueRow(
                                        issue = issue,
                                        airports = airports,
                                        busy = batchBusy || busyIssueId == issue.id,
                                        strings = strings,
                                        onOpenFlight = onOpenFlight?.let { open ->
                                            { flightId ->
                                                onDismissDialog()
                                                open(flightId)
                                            }
                                        },
                                        onConfirmProposal = {
                                            busyIssueId = issue.id
                                            errorMessage = null
                                            scope.launch {
                                                runCatching { api.resolveFlightQualityIssue(issue.id, applyProposedCorrection = true) }
                                                    .onSuccess {
                                                        notice = strings.text(UiTextAviation.QUALITY_INBOX_RESOLVED_NOTICE)
                                                        reload()
                                                        onFlightChanged?.invoke()
                                                    }
                                                    .onFailure { errorMessage = userFacingError(it, strings.text(UiText.GENERIC_ERROR)).message; reload() }
                                                busyIssueId = null
                                            }
                                        },
                                        onRemove = {
                                            busyIssueId = issue.id
                                            errorMessage = null
                                            scope.launch {
                                                val result = if (issue.flightId != null) {
                                                    runCatching { api.removeFlight(issue.flightId!!) }
                                                } else {
                                                    runCatching { api.resolveFlightQualityIssue(issue.id, applyProposedCorrection = false) }
                                                }
                                                result
                                                    .onSuccess {
                                                        notice = strings.text(UiTextImportCleanup.REMOVED_NOTICE)
                                                        if (issue.flightId != null) onFlightChanged?.invoke()
                                                    }
                                                    .onFailure { errorMessage = userFacingError(it, strings.text(UiText.GENERIC_ERROR)).message }
                                                reload()
                                                busyIssueId = null
                                            }
                                        },
                                        onDismiss = {
                                            busyIssueId = issue.id
                                            errorMessage = null
                                            scope.launch {
                                                runCatching { api.dismissFlightQualityIssue(issue.id) }
                                                    .onSuccess {
                                                        notice = strings.text(UiTextAviation.QUALITY_INBOX_DISMISSED_NOTICE)
                                                        reload()
                                                    }
                                                    .onFailure { errorMessage = userFacingError(it, strings.text(UiText.GENERIC_ERROR)).message; reload() }
                                                busyIssueId = null
                                            }
                                        },
                                        onReopen = {
                                            busyIssueId = issue.id
                                            errorMessage = null
                                            scope.launch {
                                                runCatching { api.reopenFlightQualityIssue(issue.id) }
                                                    .onSuccess {
                                                        notice = strings.text(UiTextAviation.QUALITY_INBOX_REOPENED_NOTICE)
                                                        reload()
                                                    }
                                                    .onFailure { errorMessage = userFacingError(it, strings.text(UiText.GENERIC_ERROR)).message; reload() }
                                                busyIssueId = null
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = onDismissDialog,
                    modifier = Modifier.testTag("quality-inbox-close")
                ) {
                    Text(strings.text(UiTextAviation.ACTUAL_DETAILS_CLOSE))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QualityIssueRow(
    issue: FlightQualityIssueDto,
    airports: Map<String, AirportSnapshotEntryDto>,
    busy: Boolean,
    strings: UiStrings,
    onOpenFlight: ((String) -> Unit)?,
    onConfirmProposal: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
    onReopen: () -> Unit
) {
    val originAirport = issue.originIata?.let { airports[it] }
    val destinationAirport = issue.destinationIata?.let { airports[it] }
    // Rarity border/gradient/glow appear ONLY when this flight actually involves an uncommon..mythic airport.
    val rarityTier = rarestFlightRarityTier(originAirport, destinationAirport)
    val rarityAccent = rarityTier?.accent()

    val cardModifier = Modifier
        .fillMaxWidth()
        .let { base ->
            if (rarityTier != null) base.padding(4.dp).rarityGlow(rarityTier, breathing = rarityTier == RarityTier.MYTHIC)
            else base
        }
        .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
        .testTag("quality-issue-${issue.id}")

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (rarityAccent != null) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (rarityAccent != null) 1.5.dp else 1.dp,
            color = rarityAccent?.copy(alpha = 0.55f) ?: MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = cardModifier
    ) {
        val contentModifier = Modifier
            .fillMaxWidth()
            .let { base ->
                if (rarityAccent != null) base.background(Brush.verticalGradient(listOf(rarityAccent.copy(alpha = 0.14f), rarityAccent.copy(alpha = 0f))))
                else base
            }
            .padding(14.dp)

        Column(contentModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!issue.originIata.isNullOrBlank() && !issue.destinationIata.isNullOrBlank()) {
                FlightRouteGraphicBlock(
                    flightNumber = issue.flightNumber ?: strings.text(UiText.NO_FLIGHT_NUMBER),
                    originIata = issue.originIata!!,
                    destinationIata = issue.destinationIata!!,
                    departureLocal = issue.departureLocal,
                    arrivalLocal = null,
                    airports = airports,
                    strings = strings,
                    statusBadge = {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest
                        ) {
                            Text(
                                FlightQualityInboxLogic.localizedRuleLabel(strings, issue.ruleId),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        FlightQualityInboxLogic.issueHeadline(strings, issue),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Text(
                            FlightQualityInboxLogic.localizedRuleLabel(strings, issue.ruleId),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            Text(
                FlightQualityInboxLogic.localizedDetail(strings, issue),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            issue.dismissReason?.takeIf(String::isNotBlank)?.let { reason ->
                Text(
                    reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            issue.proposedCorrection?.let { proposal ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        FlightQualityInboxLogic.localizedProposal(strings, proposal),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (issue.status) {
                    FlightQualityIssueStatus.OPEN.name -> {
                        if (issue.proposedCorrection != null) {
                            Button(
                                onClick = onConfirmProposal,
                                enabled = !busy,
                                modifier = Modifier.testTag("quality-confirm-${issue.id}")
                            ) { Text(strings.text(UiTextAviation.QUALITY_INBOX_CONFIRM_RESOLVE)) }
                        } else if (onOpenFlight != null && issue.flightId != null) {
                            FilledTonalButton(
                                onClick = { onOpenFlight(issue.flightId!!) },
                                enabled = !busy
                            ) { Text(strings.text(UiTextAviation.QUALITY_INBOX_OPEN_FLIGHT)) }
                        }
                        TextButton(
                            onClick = onRemove,
                            enabled = !busy,
                            modifier = Modifier.testTag("quality-remove-${issue.id}")
                        ) {
                            Text(
                                strings.text(
                                    if (issue.flightId != null) UiTextImportCleanup.REMOVE_FLIGHT else UiTextImportCleanup.REMOVE_FROM_IMPORT
                                )
                            )
                        }
                        TextButton(
                            onClick = onDismiss,
                            enabled = !busy,
                            modifier = Modifier.testTag("quality-dismiss-${issue.id}")
                        ) { Text(strings.text(UiTextAviation.QUALITY_INBOX_DISMISS)) }
                        if (issue.proposedCorrection != null && onOpenFlight != null && issue.flightId != null) {
                            TextButton(onClick = { onOpenFlight(issue.flightId!!) }) {
                                Text(strings.text(UiTextAviation.QUALITY_INBOX_OPEN_FLIGHT))
                            }
                        }
                    }
                    FlightQualityIssueStatus.DISMISSED.name -> {
                        OutlinedButton(
                            onClick = onReopen,
                            enabled = !busy,
                            modifier = Modifier.testTag("quality-reopen-${issue.id}")
                        ) { Text(strings.text(UiTextAviation.QUALITY_INBOX_REOPEN)) }
                        if (onOpenFlight != null && issue.flightId != null) {
                            TextButton(onClick = { onOpenFlight(issue.flightId!!) }) {
                                Text(strings.text(UiTextAviation.QUALITY_INBOX_OPEN_FLIGHT))
                            }
                        }
                    }
                    else -> {
                        if (onOpenFlight != null && issue.flightId != null) {
                            TextButton(onClick = { onOpenFlight(issue.flightId!!) }) {
                                Text(strings.text(UiTextAviation.QUALITY_INBOX_OPEN_FLIGHT))
                            }
                        }
                    }
                }
            }
        }
    }
}
