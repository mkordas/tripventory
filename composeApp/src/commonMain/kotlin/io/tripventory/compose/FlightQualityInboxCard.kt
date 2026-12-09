package io.tripventory.compose

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.FlightQualityInboxResponseDto
import io.tripventory.shared.api.FlightQualityIssueDto
import io.tripventory.shared.domain.EvaluatedFlightQualityIssue
import io.tripventory.shared.domain.FlightQualityIssueStatus
import io.tripventory.shared.domain.FlightQualityRuleId
import io.tripventory.shared.domain.FlightQualitySeverity
import kotlinx.coroutines.launch

/** Compact, glowing banner shown during CSV import when open quality issues await review (TV-040). */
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
        val accent = MaterialTheme.colorScheme.primary
        val breath = rememberInfiniteTransition(label = "quality-banner-breath").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "quality-banner-glow"
        )
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.5.dp, accent.copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .drawBehind {
                    val pulse = 0.55f + 0.45f * breath.value
                    drawGlow(accent, 0.36f * pulse, 18.dp.toPx(), (8f + 5f * pulse).dp.toPx())
                }
                .testTag("flight-csv-open-quality-inbox")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.14f), accent.copy(alpha = 0f))))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f))
                ) {
                    Icon(
                        imageVector = TripventoryIcons.Flight,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp).rotate(45f)
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        strings.text(UiText.QUALITY_INBOX_TITLE),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        strings.text(UiText.QUALITY_INBOX_OPEN_COUNT, openCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilledTonalButton(onClick = onReview) {
                    Text(strings.text(UiText.QUALITY_INBOX_REVIEW))
                }
            }
        }
    }
}

/** Compact, animated offline warning card shared with manual flight capture (TV-040). */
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
        val accent = MaterialTheme.colorScheme.error
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.5.dp, accent.copy(alpha = 0.5f)),
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind { drawGlow(accent, 0.22f, 18.dp.toPx(), 10.dp.toPx()) }
                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                .testTag("manual-flight-quality-warnings")
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.12f), accent.copy(alpha = 0f))))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    strings.text(UiText.QUALITY_INBOX_MANUAL_WARNING_TITLE),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = accent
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
                                .background(
                                    if (warning.severity == FlightQualitySeverity.HIGH) accent
                                    else MaterialTheme.colorScheme.primary
                                )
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

/** Modal popup opened during CSV import to review, confirm, or dismiss flight data quality issues (TV-040). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlightQualityInboxDialog(
    api: FlightApi,
    refreshKey: Int,
    strings: UiStrings,
    onDismissDialog: () -> Unit,
    onOpenFlight: ((String) -> Unit)? = null,
    onFlightChanged: (() -> Unit)? = null,
    onOpenCountChanged: ((Int) -> Unit)? = null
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
                errorMessage = strings.text(UiText.QUALITY_INBOX_LOAD_FAILED)
            }
    }

    LaunchedEffect(api, refreshKey, statusFilter, ruleFilter) { reload() }

    val data = inbox ?: FlightQualityInboxResponseDto()
    val confirmableOpenIssues = remember(data.issues, statusFilter) {
        if (statusFilter == FlightQualityIssueStatus.OPEN.name) {
            data.issues.filter { it.status == FlightQualityIssueStatus.OPEN.name && it.proposedCorrection != null }
        } else {
            emptyList()
        }
    }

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
                        strings.text(UiText.QUALITY_INBOX_TITLE),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        strings.text(UiText.QUALITY_INBOX_OPEN_COUNT, data.openCount),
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
                                    runCatching { api.resolveFlightQualityIssue(issue.id, applyProposedCorrection = true) }
                                        .onSuccess { appliedAny = true }
                                        .onFailure { errorMessage = it.message ?: strings.text(UiText.GENERIC_ERROR) }
                                }
                                if (appliedAny) {
                                    notice = strings.text(UiText.QUALITY_INBOX_RESOLVED_NOTICE)
                                    onFlightChanged?.invoke()
                                }
                                reload()
                                batchBusy = false
                            }
                        },
                        enabled = !batchBusy && busyIssueId == null,
                        modifier = Modifier.testTag("quality-inbox-confirm-all")
                    ) {
                        Text(strings.text(UiText.QUALITY_INBOX_CONFIRM_ALL, confirmableOpenIssues.size))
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
                    strings.text(UiText.QUALITY_INBOX_SUBTITLE),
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
                        label = { Text(strings.text(UiText.QUALITY_INBOX_FILTER_OPEN, data.openCount)) },
                        modifier = Modifier.testTag("quality-inbox-status-open")
                    )
                    FilterChip(
                        selected = statusFilter == FlightQualityIssueStatus.RESOLVED.name,
                        onClick = { statusFilter = FlightQualityIssueStatus.RESOLVED.name; notice = null },
                        label = { Text(strings.text(UiText.QUALITY_INBOX_FILTER_RESOLVED, data.resolvedCount)) },
                        modifier = Modifier.testTag("quality-inbox-status-resolved")
                    )
                    FilterChip(
                        selected = statusFilter == FlightQualityIssueStatus.DISMISSED.name,
                        onClick = { statusFilter = FlightQualityIssueStatus.DISMISSED.name; notice = null },
                        label = { Text(strings.text(UiText.QUALITY_INBOX_FILTER_DISMISSED, data.dismissedCount)) },
                        modifier = Modifier.testTag("quality-inbox-status-dismissed")
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = ruleFilter == null,
                        onClick = { ruleFilter = null },
                        label = { Text(strings.text(UiText.QUALITY_INBOX_FILTER_ALL_RULES)) }
                    )
                    FlightQualityRuleId.entries.forEach { rule ->
                        val count = data.countsByRule[rule.name] ?: 0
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

                AnimatedContent(
                    targetState = data.issues.isEmpty(),
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                    label = "quality-inbox-body"
                ) { isEmpty ->
                    if (isEmpty) {
                        val okAccent = MaterialTheme.colorScheme.primary
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.5.dp, okAccent.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (statusFilter == FlightQualityIssueStatus.OPEN.name && data.openCount == 0) {
                                    "✓ ${strings.text(UiText.QUALITY_INBOX_ALL_CLEAR)}"
                                } else {
                                    strings.text(UiText.QUALITY_INBOX_EMPTY)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Brush.verticalGradient(listOf(okAccent.copy(alpha = 0.14f), okAccent.copy(alpha = 0f))))
                                    .padding(14.dp)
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
                                                    notice = strings.text(UiText.QUALITY_INBOX_RESOLVED_NOTICE)
                                                    reload()
                                                    onFlightChanged?.invoke()
                                                }
                                                .onFailure { errorMessage = it.message ?: strings.text(UiText.GENERIC_ERROR) }
                                            busyIssueId = null
                                        }
                                    },
                                    onDismiss = {
                                        busyIssueId = issue.id
                                        errorMessage = null
                                        scope.launch {
                                            runCatching { api.dismissFlightQualityIssue(issue.id) }
                                                .onSuccess {
                                                    notice = strings.text(UiText.QUALITY_INBOX_DISMISSED_NOTICE)
                                                    reload()
                                                }
                                                .onFailure { errorMessage = it.message ?: strings.text(UiText.GENERIC_ERROR) }
                                            busyIssueId = null
                                        }
                                    },
                                    onReopen = {
                                        busyIssueId = issue.id
                                        errorMessage = null
                                        scope.launch {
                                            runCatching { api.reopenFlightQualityIssue(issue.id) }
                                                .onSuccess {
                                                    notice = strings.text(UiText.QUALITY_INBOX_REOPENED_NOTICE)
                                                    reload()
                                                }
                                                .onFailure { errorMessage = it.message ?: strings.text(UiText.GENERIC_ERROR) }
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
                Text(strings.text(UiText.ACTUAL_DETAILS_CLOSE))
            }
        }
    )
}

@Composable
private fun CompactFlightRouteStrip(
    flightNumber: String?,
    originIata: String?,
    destinationIata: String?,
    departureLabel: String?,
    accent: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        if (!originIata.isNullOrBlank() || !destinationIata.isNullOrBlank()) {
            Text(
                originIata?.takeIf(String::isNotBlank) ?: "?",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Box(Modifier.width(16.dp).height(1.5.dp).background(accent.copy(alpha = 0.45f)))
            Icon(
                imageVector = TripventoryIcons.Flight,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp).rotate(90f)
            )
            Box(Modifier.width(16.dp).height(1.5.dp).background(accent.copy(alpha = 0.45f)))
            Text(
                destinationIata?.takeIf(String::isNotBlank) ?: "?",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
        val meta = listOfNotNull(flightNumber?.takeIf(String::isNotBlank), departureLabel?.takeIf(String::isNotBlank))
            .joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(
                meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QualityIssueRow(
    issue: FlightQualityIssueDto,
    busy: Boolean,
    strings: UiStrings,
    onOpenFlight: ((String) -> Unit)?,
    onConfirmProposal: () -> Unit,
    onDismiss: () -> Unit,
    onReopen: () -> Unit
) {
    val isHigh = issue.severity == "HIGH"
    val accent = if (isHigh) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.25.dp, accent.copy(alpha = 0.42f)),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .testTag("quality-issue-${issue.id}")
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.11f), accent.copy(alpha = 0f))))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = accent.copy(alpha = 0.15f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
            ) {
                Text(
                    FlightQualityInboxLogic.localizedRuleLabel(strings, issue.ruleId),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            if (!issue.originIata.isNullOrBlank() || !issue.destinationIata.isNullOrBlank()) {
                CompactFlightRouteStrip(
                    flightNumber = issue.flightNumber,
                    originIata = issue.originIata,
                    destinationIata = issue.destinationIata,
                    departureLabel = issue.departureLocal?.let(strings::dateTime),
                    accent = accent
                )
            } else {
                Text(
                    FlightQualityInboxLogic.issueHeadline(strings, issue),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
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
                            ) { Text(strings.text(UiText.QUALITY_INBOX_CONFIRM_RESOLVE)) }
                        } else if (onOpenFlight != null && issue.flightId != null) {
                            FilledTonalButton(
                                onClick = { onOpenFlight(issue.flightId!!) },
                                enabled = !busy
                            ) { Text(strings.text(UiText.QUALITY_INBOX_OPEN_FLIGHT)) }
                        }
                        TextButton(
                            onClick = onDismiss,
                            enabled = !busy,
                            modifier = Modifier.testTag("quality-dismiss-${issue.id}")
                        ) { Text(strings.text(UiText.QUALITY_INBOX_DISMISS)) }
                        if (issue.proposedCorrection != null && onOpenFlight != null && issue.flightId != null) {
                            TextButton(onClick = { onOpenFlight(issue.flightId!!) }) {
                                Text(strings.text(UiText.QUALITY_INBOX_OPEN_FLIGHT))
                            }
                        }
                    }
                    FlightQualityIssueStatus.DISMISSED.name -> {
                        OutlinedButton(
                            onClick = onReopen,
                            enabled = !busy,
                            modifier = Modifier.testTag("quality-reopen-${issue.id}")
                        ) { Text(strings.text(UiText.QUALITY_INBOX_REOPEN)) }
                        if (onOpenFlight != null && issue.flightId != null) {
                            TextButton(onClick = { onOpenFlight(issue.flightId!!) }) {
                                Text(strings.text(UiText.QUALITY_INBOX_OPEN_FLIGHT))
                            }
                        }
                    }
                    else -> {
                        if (onOpenFlight != null && issue.flightId != null) {
                            TextButton(onClick = { onOpenFlight(issue.flightId!!) }) {
                                Text(strings.text(UiText.QUALITY_INBOX_OPEN_FLIGHT))
                            }
                        }
                    }
                }
            }
        }
    }
}
