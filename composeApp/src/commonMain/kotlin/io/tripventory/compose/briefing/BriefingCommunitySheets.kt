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
import io.tripventory.shared.api.WifiQualityAggregateDto
import io.tripventory.shared.domain.briefing.WifiUsabilityEvaluator
import io.tripventory.shared.domain.briefing.WifiUsabilityRating

private val AmberAccent = Color(0xFFF5B041)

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BriefingModerationPanel(
    items: List<BriefingModerationItemDto>,
    onAction: (BriefingModerationItemDto, String) -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
) {
    val strings = io.tripventory.compose.LocalUiStrings.current
    Surface(modifier = modifier.fillMaxWidth().testTag("briefing-moderation-queue"), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text("briefing.moderation.title"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (items.isEmpty()) Text(strings.text("briefing.moderation.empty"),style=MaterialTheme.typography.bodySmall)
            items.forEach { item ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("${item.airportIata} · ${strings.text(if(item.kind=="BAGGAGE_REPORT") "briefing.baggage.title" else "briefing.wifi.title")}",style=MaterialTheme.typography.titleSmall)
                Text(item.subjectKey,style=MaterialTheme.typography.bodySmall)
                item.evidence?.let { evidence ->
                    if(item.kind=="BAGGAGE_REPORT") {
                        fun answer(value:String?)=value?.lowercase()?.takeIf{it in setOf("yes","no","unknown","personal_item","cabin_bag","check_in","gate","both")}
                            ?.let{strings.text("briefing.baggage.$it")} ?: strings.text("airport.unknown")
                        Text("${answer(evidence.bagType)} · ${answer(evidence.stage)}",style=MaterialTheme.typography.bodySmall)
                        Text("${strings.text("briefing.baggage.dimension")}: ${answer(evidence.dimensionChecked)} · ${strings.text("briefing.baggage.weight")}: ${answer(evidence.weightChecked)}",style=MaterialTheme.typography.bodySmall)
                    } else {
                        fun value(n:Double?)=n?.let{strings.decimal(it,1)}?:strings.text("airport.unknown")
                        Text(strings.text("briefing.wifi.owner_measurement",value(evidence.downloadMbps),value(evidence.uploadMbps)),style=MaterialTheme.typography.bodySmall)
                        evidence.pingIdleMs?.let{Text("${strings.text("briefing.report.ping")}: ${value(it)}", style=MaterialTheme.typography.bodySmall)}
                        if(evidence.hasExternalResult)Text(strings.text("briefing.moderation.source_attached"),style=MaterialTheme.typography.labelSmall)
                    }
                }
                Text(strings.text(if(item.withdrawnByUser) "briefing.moderation.withdrawn" else "briefing.moderation.status.${item.status.lowercase()}"),
                    style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if (!item.withdrawnByUser) {
                    val actions = when(item.status) {
                        "PENDING" -> listOf("APPROVE","REJECT","DUPLICATE")
                        "APPROVED" -> listOf("REJECT","DUPLICATE","RETRACT")
                        "REJECTED","DUPLICATE","RETRACTED" -> listOf("RESTORE")
                        else -> emptyList()
                    }
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        actions.forEach { action -> TextButton(onClick={onAction(item,action)},enabled=!busy,
                            modifier=Modifier.heightIn(min=48.dp).testTag("briefing-moderate-${item.id}-${action.lowercase()}")) {
                                Text(strings.text("briefing.moderation.action.${action.lowercase()}"))
                            }
                        }
                    }
                }
            }
        }
    }
}
