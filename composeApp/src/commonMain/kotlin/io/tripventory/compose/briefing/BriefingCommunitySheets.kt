package io.tripventory.compose.briefing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.BaggageCheckAggregateDto
import io.tripventory.shared.api.BaggageForumSignalDto
import io.tripventory.shared.api.BriefingModerationItemDto
import io.tripventory.shared.api.UserLoungeAccessDto
import io.tripventory.shared.api.WifiQualityAggregateDto
import io.tripventory.shared.domain.briefing.WifiUsabilityEvaluator
import io.tripventory.shared.domain.briefing.WifiUsabilityRating

private val AmberAccent = Color(0xFFF5B041)

@Composable
fun LoungeAccessManagerSheet(
    entries: List<UserLoungeAccessDto>,
    onAddAccess: (program: String, alias: String, visitsLimit: Int?) -> Unit,
    onDeleteAccess: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var alias by remember { mutableStateOf("") }
    var selectedProgram by remember { mutableStateOf("PRIORITY_PASS") }
    Surface(modifier = modifier.fillMaxWidth().testTag("lounge-access-manager"), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("My lounge access", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("Stored privately per account. Never add card numbers, QR codes, or logins.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            entries.forEach { card ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("${card.alias} · ${card.program}", style = MaterialTheme.typography.bodyMedium)
                        val limitText = when (card.visitsLimit) {
                            null -> "Limit unknown"
                            -1 -> "Unlimited"
                            else -> "${card.visitsUsed}/${card.visitsLimit} used"
                        }
                        Text(limitText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    card.id?.let { id ->
                        TextButton(onClick = { onDeleteAccess(id) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove") }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            OutlinedTextField(value = alias, onValueChange = { alias = it }, label = { Text("Card alias") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("PRIORITY_PASS", "LOUNGE_KEY", "DRAGON_PASS", "REVOLUT_ULTRA").forEach { p ->
                    TextButton(onClick = { selectedProgram = p }, modifier = Modifier.heightIn(min = 48.dp).semantics { selected = selectedProgram == p }) {
                        Text(p.replace("_", " "), fontWeight = if (selectedProgram == p) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
            Button(
                onClick = {
                    if (alias.isNotBlank()) {
                        onAddAccess(selectedProgram, alias.trim(), null)
                        alias = ""
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Add access") }
        }
    }
}

@Composable
fun BaggageCheckSheet(
    iata: String,
    operatingAirline: String,
    aggregate: BaggageCheckAggregateDto?,
    forumSignals: List<BaggageForumSignalDto>,
    onSubmitQuickNoChecks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var forumTab by remember { mutableStateOf(false) }
    Surface(modifier = modifier.fillMaxWidth().testTag("baggage-check-sheet"), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("$iata · $operatingAirline · Departures", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { forumTab = false }, modifier = Modifier.heightIn(min = 48.dp).semantics { selected = !forumTab }) {
                    Text("Community (${aggregate?.windowDays ?: 90}d)", fontWeight = if (!forumTab) FontWeight.Bold else FontWeight.Normal)
                }
                TextButton(onClick = { forumTab = true }, modifier = Modifier.heightIn(min = 48.dp).semantics { selected = forumTab }) {
                    Text("Forum reports (${forumSignals.size})", fontWeight = if (forumTab) FontWeight.Bold else FontWeight.Normal)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (!forumTab) {
                if (aggregate == null || !aggregate.publishable) {
                    Text("Insufficient community sample (minimum 5 unique travellers required). Official airline limits still apply.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text("Sizer checked: ${aggregate.dimensionYes} Yes / ${aggregate.dimensionNo} No / ${aggregate.dimensionUnknown} Unknown", style = MaterialTheme.typography.bodyMedium)
                    Text("Weight checked: ${aggregate.weightYes} Yes / ${aggregate.weightNo} No / ${aggregate.weightUnknown} Unknown", style = MaterialTheme.typography.bodyMedium)
                    Text("Unique travellers: ${aggregate.uniquePersons} · Departures: ${aggregate.uniqueDepartures}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Voluntary survey share — not a guarantee of skipping checks.", style = MaterialTheme.typography.bodySmall, color = AmberAccent)
                }
                TextButton(onClick = onSubmitQuickNoChecks, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("How was your bag checked? Tap if neither measured nor weighed")
                }
            } else {
                if (forumSignals.isEmpty()) {
                    Text("No verified forum summaries recorded for this pair yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    forumSignals.forEach { sig ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${sig.operatingAirline} · ${sig.stage} · ${sig.period.orEmpty()}", style = MaterialTheme.typography.labelLarge)
                            Text(sig.summaryEn ?: "See linked public thread.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WifiUsabilitySheet(
    networkLabel: String,
    exactSsid: String?,
    aggregate: WifiQualityAggregateDto?,
    onCopySsid: (String) -> Unit,
    onPasteSpeedtestLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var linkDraft by remember { mutableStateOf("") }
    val dl = aggregate?.ownerPinnedReport?.downloadMbps ?: aggregate?.medianDownloadMbps
    val ul = aggregate?.ownerPinnedReport?.uploadMbps ?: aggregate?.medianUploadMbps
    val ping = aggregate?.ownerPinnedReport?.pingIdleMs ?: aggregate?.medianPingIdleMs
    val lDown = aggregate?.ownerPinnedReport?.latencyDownMs ?: aggregate?.medianLatencyDownMs
    val lUp = aggregate?.ownerPinnedReport?.latencyUpMs ?: aggregate?.medianLatencyUpMs
    val jitter = aggregate?.ownerPinnedReport?.jitterMs ?: aggregate?.medianJitterMs
    val eval = WifiUsabilityEvaluator.evaluate(dl, ul, ping, lDown, lUp, jitter, null)

    Surface(modifier = modifier.fillMaxWidth().testTag("wifi-usability-sheet"), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(exactSsid ?: networkLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (exactSsid != null) {
                    TextButton(onClick = { onCopySsid(exactSsid) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Copy SSID") }
                }
            }
            if (aggregate?.ownerPinnedReport != null) {
                Text("Owner verified · ${aggregate.ownerPinnedReport!!.verifiedOn.take(10)}", style = MaterialTheme.typography.labelSmall, color = AmberAccent)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                UsabilityPill("Web", eval.web)
                UsabilityPill("HD", eval.streamingHd)
                UsabilityPill("4K", eval.streaming4k)
                UsabilityPill("Calls", eval.videoCallsIdle)
                UsabilityPill("Games (load)", eval.gamingUnderLoad)
                UsabilityPill("Upload", eval.uploadMedia)
            }
            if (eval.loadLatencyWarning) {
                Text("High latency under load detected — interactive calls/gaming may lag during uploads.", style = MaterialTheme.typography.bodySmall, color = AmberAccent)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            OutlinedTextField(
                value = linkDraft,
                onValueChange = { linkDraft = it },
                label = { Text("Paste Speedtest link") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Button(
                onClick = {
                    if (linkDraft.isNotBlank()) {
                        onPasteSpeedtestLink(linkDraft.trim())
                        linkDraft = ""
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Inspect link") }
        }
    }
}

@Composable
private fun UsabilityPill(label: String, rating: WifiUsabilityRating) {
    val text = when (rating) {
        WifiUsabilityRating.GOOD -> "Good"
        WifiUsabilityRating.LIMITED -> "Limited"
        WifiUsabilityRating.POOR -> "Poor"
        WifiUsabilityRating.INSUFFICIENT_DATA -> "—"
    }
    Text("$label: $text", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun BriefingModerationPanel(
    items: List<BriefingModerationItemDto>,
    onAction: (BriefingModerationItemDto, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier.fillMaxWidth().testTag("briefing-moderation-queue"), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Owner Moderation Queue (${items.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            items.forEach { item ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${item.airportIata} · ${item.kind} · ${item.status}", style = MaterialTheme.typography.labelLarge)
                        Text("${item.summary} (v${item.version})", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row {
                        TextButton(onClick = { onAction(item, "APPROVE") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Approve") }
                        TextButton(onClick = { onAction(item, "RETRACT") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Retract") }
                    }
                }
            }
        }
    }
}
