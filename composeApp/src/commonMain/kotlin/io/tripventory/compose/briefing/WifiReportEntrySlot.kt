package io.tripventory.compose.briefing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.WifiNetworkDto
import io.tripventory.shared.api.WifiReportReceiptDto
import io.tripventory.shared.api.WifiSpeedReportRequestDto
import io.tripventory.shared.domain.briefing.SpeedtestUrlParser
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Optional source ID only: the link is parsed locally; no external calls or automatic import. */
internal fun wifiManualMetrics(download: String, upload: String, ping: String, link: String): Pair<List<Double?>, SpeedtestUrlParser.ParsedResult?>? {
    val raw = listOf(download, upload, ping)
    val values = raw.map { text ->
        val clean = text.trim().replace(',', '.')
        if (clean.isEmpty()) null else {
            if (!clean.matches(Regex("[0-9]{1,6}(\\.[0-9]{1,2})?"))) return null
            clean.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        }
    }
    if (values.all { it == null }) return null
    val parsed = if (link.isBlank()) null else {
        // An optional pasted share message may contain one link only. Reject a partial
        // numeric prefix in an unrelated URL, or any extra competing result link.
        val validLink = Regex("https://www\\.speedtest\\.net/(?:my-result|result)/a/[0-9]{1,64}(?=\\s|$)")
        val unique = validLink.findAll(link.take(1000)).map { it.value }.toList().singleOrNull() ?: return null
        if (link.contains("https://",ignoreCase=true) && Regex("https://",RegexOption.IGNORE_CASE).findAll(link).count()!=1) return null
        SpeedtestUrlParser.parseFromSharedText(unique).singleOrNull() ?: return null
    }
    return values to parsed
}

@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun WifiReportEntrySlot(
    unboundApi: TravelDataApi, accountNamespace: String, airportId: String, iata: String,
    network: WifiNetworkDto, canRead: () -> Boolean,
) {
    val generation = LocalLoungeLoginGeneration.current
    val latestRead by rememberUpdatedState(canRead)
    if (network.networkId.isBlank() || !latestRead() || OfflineMode.disconnected.value) return
    key(unboundApi, accountNamespace, generation, airportId, network.networkId) {
        val api = remember(unboundApi,accountNamespace,generation) { unboundApi.forLoungeAccount(accountNamespace,generation) }
        if (api != null) {
            val strings = LocalUiStrings.current
            val scope = rememberCoroutineScope()
            var mounted by remember { mutableStateOf(true) }
            DisposableEffect(Unit) { onDispose { mounted = false } }
            fun current() = mounted && latestRead() && !OfflineMode.disconnected.value
            var open by remember { mutableStateOf(false) }
            var enabled by remember { mutableStateOf<Boolean?>(null) }
            var busy by remember { mutableStateOf(false) }
            var issue by remember { mutableStateOf<String?>(null) }
            var down by remember { mutableStateOf("") }
            var up by remember { mutableStateOf("") }
            var ping by remember { mutableStateOf("") }
            var link by remember { mutableStateOf("") }
            var confirmed by remember { mutableStateOf(false) }
            var pending by remember { mutableStateOf<WifiSpeedReportRequestDto?>(null) }
            var receipt by remember { mutableStateOf<WifiReportReceiptDto?>(null) }
            var history by remember { mutableStateOf<List<WifiReportReceiptDto>?>(null) }
            var more by remember { mutableStateOf(false) }
            fun verified(value: WifiReportReceiptDto) = value.airportId == airportId && value.networkId == network.networkId &&
                runCatching { Uuid.parse(value.id) }.isSuccess
            suspend fun refresh(before: String? = null): Boolean {
                val result = cancellableRunCatching { api.wifiReportReceipts(airportId,network.networkId,before) }
                currentCoroutineContext().ensureActive()
                if (!current()) return false
                val rows = result.getOrNull()?.takeIf { it.size <= 50 && it.all(::verified) && it.map { r->r.id }.distinct().size==it.size }
                if (rows == null) { issue = "briefing.lounge.read_failed"; return false }
                history = if (before == null) rows else (history.orEmpty()+rows).distinctBy { it.id }
                more = rows.size == 50
                return true
            }
            fun load() {
                if (!current() || busy) return
                open = true; busy = true; issue = null
                scope.launch {
                    try {
                        val flags = cancellableRunCatching { api.briefingFlags() }
                        currentCoroutineContext().ensureActive()
                        if (!current()) return@launch
                        enabled = flags.getOrNull()?.wifiReports
                        // Withdrawal must remain possible when flag discovery is temporarily unavailable.
                        val loaded = refresh()
                        if (enabled == null || !loaded) issue = "briefing.lounge.read_failed"
                    } finally { busy = false }
                }
            }
            fun send(request: WifiSpeedReportRequestDto) {
                if (!current() || busy || enabled != true || history == null || (pending != null && pending != request)) return
                pending = request; busy = true; issue = null
                scope.launch {
                    try {
                        val result = cancellableRunCatching { api.submitWifiReport(request) }
                        currentCoroutineContext().ensureActive()
                        if (!current()) return@launch
                        val value = result.getOrNull()?.takeIf(::verified)
                        if (value != null) {
                            receipt = value; pending = null
                            // Retain server confirmation even if the subsequent history read fails.
                            history = (listOf(value)+history.orEmpty()).distinctBy { it.id }
                            refresh()
                        }
                        else {
                            val code = (result.exceptionOrNull() as? ApiCallException)?.statusCode
                            if (code in listOf(400,403,404,409,422)) { pending = null; issue = "briefing.report.rejected" }
                            else issue = "briefing.lounge.retry_same"
                        }
                    } finally { busy = false }
                }
            }
            fun retract(saved: WifiReportReceiptDto) {
                if (!current() || busy || saved.withdrawnByUser) return
                busy = true; issue = null
                scope.launch {
                    try {
                        val result = cancellableRunCatching { api.retractWifiReport(saved.id) }
                        currentCoroutineContext().ensureActive()
                        if (!current()) return@launch
                        if (result.isSuccess) {
                            if (receipt?.id == saved.id) receipt = saved.copy(retracted = true,withdrawnByUser=true)
                            // 204 confirms this owned receipt. Keep the current history page so
                            // withdrawing an older measurement does not jump back to newest.
                            history = history?.map { if (it.id==saved.id) it.copy(retracted=true,withdrawnByUser=true) else it }
                        } else issue = "briefing.lounge.retry_same"
                    } finally { busy = false }
                }
            }
            if (!open) {
                TextButton(onClick=::load, enabled=!busy, modifier=Modifier.heightIn(min=48.dp).testTag("wifi-report-open-${network.networkId}")) {
                    Text(strings.text("briefing.report.wifi"))
                }
            } else {
                Surface(Modifier.fillMaxWidth().testTag("wifi-report-form-${network.networkId}"),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(strings.text("briefing.report.wifi"), style=MaterialTheme.typography.titleSmall)
                        issue?.let { Text(strings.text(it),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall) }
                        if (busy) Text(strings.text("briefing.lounge.loading"),style=MaterialTheme.typography.bodySmall)
                        val saved = receipt
                        if (!history.isNullOrEmpty()) {
                            Text(strings.text("briefing.report.history"),style=MaterialTheme.typography.titleSmall)
                            history.orEmpty().forEach { old ->
                                val date = old.measuredAt?.let { strings.dateTime(it)+" UTC" } ?: strings.text("airport.unknown")
                                fun value(n:Double?) = n?.let { strings.decimal(it,1) } ?: strings.text("airport.unknown")
                                Text("$date · ${strings.text("briefing.wifi.owner_measurement",value(old.downloadMbps),value(old.uploadMbps))}",style=MaterialTheme.typography.bodySmall)
                                if (old.withdrawnByUser) Text(strings.text("briefing.report.withdrawn"),style=MaterialTheme.typography.labelSmall)
                                else {
                                    if (old.retracted || old.moderationStatus !in setOf(null,"APPROVED")) Text(strings.text("briefing.report.withheld"),style=MaterialTheme.typography.labelSmall)
                                    TextButton(onClick={retract(old)},enabled=!busy,modifier=Modifier.heightIn(min=48.dp).testTag("wifi-report-withdraw-${old.id}")) { Text(strings.text("briefing.report.withdraw")) }
                                }
                            }
                            if (more) TextButton(onClick={
                                val before = history?.lastOrNull()?.id ?: return@TextButton
                                if (busy || !current()) return@TextButton
                                busy=true; scope.launch { try { refresh(before) } finally { busy=false } }
                            },enabled=!busy,modifier=Modifier.heightIn(min=48.dp).testTag("wifi-report-more")) { Text(strings.text("briefing.report.more")) }
                        }
                        when {
                            saved != null -> {
                                Text(strings.text(if(saved.withdrawnByUser) "briefing.report.withdrawn" else if(saved.retracted || saved.moderationStatus !in setOf(null,"APPROVED")) "briefing.report.withheld" else "briefing.report.saved"),style=MaterialTheme.typography.bodyMedium)
                            }
                            enabled == null || history == null -> if (!busy) TextButton(onClick=::load,modifier=Modifier.heightIn(min=48.dp)) { Text(strings.text("briefing.lounge.retry")) }
                            enabled == false -> Text(strings.text("briefing.report.disabled"),style=MaterialTheme.typography.bodySmall)
                            else -> {
                                Text(strings.text("briefing.report.manual_explain"),style=MaterialTheme.typography.bodySmall)
                                val edit = pending == null && !busy
                                @Composable fun field(value: String, change: (String)->Unit, label: String, tag: String, max: Int=16) {
                                    OutlinedTextField(value, {change(it.take(max))}, enabled=edit, singleLine=true,
                                        label={Text(strings.text(label))},modifier=Modifier.fillMaxWidth().testTag(tag))
                                }
                                field(down,{down=it},"briefing.report.download","wifi-report-download")
                                field(up,{up=it},"briefing.report.upload","wifi-report-upload")
                                field(ping,{ping=it},"briefing.report.ping","wifi-report-ping")
                                field(link,{link=it},"briefing.report.link","wifi-report-link",1000)
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Checkbox(checked=confirmed,onCheckedChange={confirmed=it},enabled=edit,modifier=Modifier.testTag("wifi-report-consent"))
                                    Text(strings.text("briefing.report.confirm_wifi"),style=MaterialTheme.typography.bodySmall,modifier=Modifier.weight(1f))
                                }
                                val metrics = wifiManualMetrics(down,up,ping,link)
                                val retry = pending
                                if (retry != null) Button(onClick={send(retry)},enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("wifi-report-retry")) { Text(strings.text("briefing.lounge.retry")) }
                                else Button(onClick={
                                    val (values,external) = metrics ?: return@Button
                                    val request = WifiSpeedReportRequestDto(iata,network.networkId,downloadMbps=values[0],uploadMbps=values[1],pingIdleMs=values[2],
                                        externalProvider=external?.provider,externalPlatform=external?.platform,externalResultId=external?.resultId,
                                        manualOverride=true,measuredAt=Clock.System.now().toString(),clientMutationId=Uuid.random().toString(),expectedAirportId=airportId)
                                    send(request)
                                },enabled=confirmed && metrics != null && !busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("wifi-report-submit")) { Text(strings.text("briefing.report.submit")) }
                            }
                        }
                    }
                }
            }
        }
    }
}
