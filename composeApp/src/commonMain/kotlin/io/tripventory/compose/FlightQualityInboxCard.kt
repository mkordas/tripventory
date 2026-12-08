package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.FlightQualityInboxResponseDto
import io.tripventory.shared.api.FlightQualityIssueDto
import io.tripventory.shared.domain.FlightQualityIssueStatus
import io.tripventory.shared.domain.FlightQualityRuleId
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlightQualityInboxCard(
    api: FlightApi,
    refreshKey: Int,
    strings: UiStrings,
    onOpenFlight: (String) -> Unit,
    onFlightChanged: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var statusFilter by remember(api) { mutableStateOf(FlightQualityIssueStatus.OPEN.name) }
    var ruleFilter by remember(api) { mutableStateOf<String?>(null) }
    var inbox by remember(api) { mutableStateOf<FlightQualityInboxResponseDto?>(null) }
    var expanded by remember(api) { mutableStateOf(false) }
    var hasInitializedExpand by remember(api) { mutableStateOf(false) }
    var busyIssueId by remember(api) { mutableStateOf<String?>(null) }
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
                if (!hasInitializedExpand) {
                    hasInitializedExpand = true
                    if (it.openCount > 0) expanded = true
                }
            }
            .onFailure {
                if (inbox != null) errorMessage = strings.text(UiText.QUALITY_INBOX_LOAD_FAILED)
            }
    }

    LaunchedEffect(api, refreshKey, statusFilter, ruleFilter) { reload() }

    val data = inbox ?: return
    if (data.openCount == 0 && data.resolvedCount == 0 && data.dismissedCount == 0 && !expanded) return

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().testTag("flight-quality-inbox-card")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        strings.text(UiText.QUALITY_INBOX_TITLE),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        strings.text(UiText.QUALITY_INBOX_OPEN_COUNT, data.openCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("quality-inbox-toggle")
                ) {
                    Text(if (expanded) strings.text(UiText.ACTUAL_DETAILS_CLOSE) else strings.text(UiText.ACTUAL_DETAILS_OPEN))
                }
            }

            if (expanded) {
                Text(
                    strings.text(UiText.QUALITY_INBOX_SUBTITLE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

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

                notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                errorMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

                if (data.issues.isEmpty()) {
                    Text(
                        strings.text(UiText.QUALITY_INBOX_EMPTY),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    data.issues.forEach { issue ->
                        QualityIssueRow(
                            issue = issue,
                            busy = busyIssueId == issue.id,
                            strings = strings,
                            onOpenFlight = onOpenFlight,
                            onResolve = { applyProposal ->
                                busyIssueId = issue.id
                                errorMessage = null
                                scope.launch {
                                    runCatching { api.resolveFlightQualityIssue(issue.id, applyProposal) }
                                        .onSuccess {
                                            notice = strings.text(UiText.QUALITY_INBOX_RESOLVED_NOTICE)
                                            reload()
                                            if (applyProposal && issue.proposedCorrection != null) onFlightChanged()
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QualityIssueRow(
    issue: FlightQualityIssueDto,
    busy: Boolean,
    strings: UiStrings,
    onOpenFlight: (String) -> Unit,
    onResolve: (applyProposal: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onReopen: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().testTag("quality-issue-${issue.id}")
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    FlightQualityInboxLogic.localizedRuleLabel(strings, issue.ruleId),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (issue.severity == "HIGH") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
                Text(
                    issue.ruleId,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                FlightQualityInboxLogic.issueHeadline(strings, issue),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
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
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        FlightQualityInboxLogic.localizedProposal(strings, proposal),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (issue.status == FlightQualityIssueStatus.OPEN.name) {
                    if (issue.proposedCorrection != null) {
                        Button(
                            onClick = { onResolve(true) },
                            enabled = !busy,
                            modifier = Modifier.testTag("quality-confirm-${issue.id}")
                        ) { Text(strings.text(UiText.QUALITY_INBOX_CONFIRM_RESOLVE)) }
                    }
                    OutlinedButton(
                        onClick = { onResolve(false) },
                        enabled = !busy,
                        modifier = Modifier.testTag("quality-resolve-${issue.id}")
                    ) { Text(strings.text(UiText.QUALITY_INBOX_MARK_RESOLVED)) }
                    TextButton(
                        onClick = onDismiss,
                        enabled = !busy,
                        modifier = Modifier.testTag("quality-dismiss-${issue.id}")
                    ) { Text(strings.text(UiText.QUALITY_INBOX_DISMISS)) }
                } else if (issue.status == FlightQualityIssueStatus.DISMISSED.name) {
                    OutlinedButton(
                        onClick = onReopen,
                        enabled = !busy,
                        modifier = Modifier.testTag("quality-reopen-${issue.id}")
                    ) { Text(strings.text(UiText.QUALITY_INBOX_REOPEN)) }
                }
                issue.flightId?.let { flightId ->
                    TextButton(onClick = { onOpenFlight(flightId) }) {
                        Text(strings.text(UiText.QUALITY_INBOX_OPEN_FLIGHT))
                    }
                }
            }
        }
    }
}
