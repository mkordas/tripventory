package io.tripventory.compose.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.deals.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DealRadarSection(api: TravelDataApi) {
    val access by produceState(false, api) {
        value = cancellableRunCatching { api.radarAccess() }.getOrDefault(false)
    }
    if (!access) return
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var page by remember(api) { mutableStateOf<RadarPage?>(null) }
    var draft by remember(api) { mutableStateOf<RadarPolicy?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var offset by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var edit by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<RadarPolicy?>(null) }
    var showPrompt by remember { mutableStateOf(false) }
    fun run(command: RadarCommand) {
        if (busy) return
        busy = true
        error = false
        scope.launch {
            cancellableRunCatching { api.radar(command) }.onSuccess {
                page = it
                offset = command.offset
                if (command.action == "PREVIEW") preview = command.policy
                else { draft = it.policy; preview = null }
            }.onFailure { error = true }.also { busy = false }
        }
    }
    TextButton(onClick = { if (page == null) run(RadarCommand()) else page = null },
        enabled = !busy,modifier = Modifier.testTag("deals-admin")) { Text(strings.text("deals.radar")) }
    if (busy) LinearProgressIndicator()
    if (error) TextButton({ run(RadarCommand()) }) { Text(strings.text("deals.saveError")) }
    val data = page ?: return
    val policy = draft ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text("deals.disabled"),style=MaterialTheme.typography.titleMedium)
            Text(data.sources.joinToString(" · "))
            Text(strings.text("deals.credits",data.used ?: "—",data.reserved ?: "—",data.reset ?: "—"))
            val balance = data.remaining
            if (balance == null) Text(strings.text("deals.balance")) else Text("API.SH · $balance / 1000")
            data.hints.forEach { hint ->
                Text("${hint.origin} – ${hint.target} · ${hint.provider} · ${hint.date ?: "—"}")
                Text("${hint.minor / 100}.${(hint.minor % 100).toString().padStart(2,'0')} ${hint.currency}" +
                    (if (hint.club) " · WDC" else "") + " · ${strings.dateTime(hint.expires)} UTC")
            }
            TextButton({ edit = !edit }) { Text(strings.text("deals.policy",data.policy.version)) }
            if (edit) {
                FilterChip(policy.paused,{ draft=policy.copy(paused=!policy.paused) },{ Text(strings.text("deals.pause")) })
                FilterChip(policy.observeOnly,{ draft=policy.copy(observeOnly=!policy.observeOnly) },
                    { Text(strings.text("deals.observe")) })
                Text(strings.text("deals.paused"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    data.sources.forEach { source ->
                        val blocked = source in policy.disabled
                        FilterChip(blocked, {
                            draft = policy.copy(disabled = if (blocked) policy.disabled - source else policy.disabled + source)
                        }, { Text(source) })
                    }
                }
                Text("API.SH · ${policy.cap}/1000")
                Slider(policy.cap.toFloat(),{ draft=policy.copy(cap=it.toInt(),verification=minOf(it.toInt(),policy.verification)) },
                    valueRange=0f..1000f)
                Text(strings.text("deals.verify",policy.verification))
                if (policy.cap > 0) Slider(policy.verification.toFloat(), {
                    draft=policy.copy(verification=it.toInt())
                },valueRange=0f..policy.cap.toFloat())
                policy.limits.forEach { (region,limit) ->
                    Text(region.replace('_',' '))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (isReturn in listOf(false,true)) {
                            val minor = if (isReturn) limit.rt else limit.ow
                            var raw by remember(data.policy.version,region,isReturn) { mutableStateOf((minor / 100).toString()) }
                            OutlinedTextField(raw, { input ->
                                if (input.length <= 6 && input.all { it in '0'..'9' }) {
                                    raw=input
                                    val amount = (input.toLongOrNull() ?: 0) * 100
                                    val updated = if (isReturn) limit.copy(rt=amount) else limit.copy(ow=amount)
                                    draft=policy.copy(limits=policy.limits + (region to updated))
                                }
                            }, modifier=Modifier.weight(1f),singleLine=true,label={ Text(if (isReturn) "RT · PLN" else "OW · PLN") })
                        }
                    }
                }
                TextButton({ run(RadarCommand("PREVIEW",policy=policy)) }, enabled=!busy) { Text(strings.text("deals.preview")) }
                if (preview == policy) {
                    Text(strings.text("deals.affected",data.affected))
                    Button({ run(RadarCommand("SAVE",policy=policy)) }, enabled=!busy) { Text(strings.text("sightach.save")) }
                }
                FlowRow {
                    data.versions.filterNot { it == policy.version }.forEach { version ->
                        TextButton({ run(RadarCommand("RESTORE",policy=policy,restore=version)) },enabled=!busy) {
                            Text(strings.text("sightach.undo") + " · v$version")
                        }
                    }
                }
            }
            TextButton({ showPrompt = !showPrompt }) { Text("Gemini · v${data.policy.version}") }
            if (showPrompt) SelectionContainer { Text(data.prompt) }
            OutlinedTextField(query,{ query=it.take(40) },label={ Text("IATA") },singleLine=true)
            TextButton({ run(RadarCommand(query=query)) }, enabled=!busy) { Text(strings.text("explore.filters")) }
            if (data.rows.isEmpty()) Text(strings.text("deals.none"))
            for (row in data.rows) {
                HorizontalDivider()
                Text("${row.origin} – ${row.destination} · ${strings.date(row.date)}",style=MaterialTheme.typography.titleMedium)
                Text("${DealFx.PLN.format(row.minor,strings.language.code != "en")} · ${row.fare} · ${row.state}")
                Text(strings.text(if (row.match) "deals.meets" else "deals.above"))
                Text("${row.source} · ${strings.dateTime(row.observed)} UTC")
                FlowRow {
                    for (state in listOf("VERIFY","PAUSED","REJECTED","EXPIRED","WITHDRAWN","PUBLISHED")) {
                        TextButton({ run(RadarCommand(state,offset,query,id=row.id,revision=row.revision)) },
                            enabled=!busy && (state != "PUBLISHED" || !data.policy.paused && !data.policy.observeOnly)) {
                            Text(strings.text(if (state == "VERIFY") "deals.check" else "deals." + state.lowercase()))
                        }
                    }
                }
            }
            Row {
                if (offset > 0) TextButton({ run(RadarCommand(offset=offset-25,query=query)) }) { Text("< ${offset/25}") }
                if (data.next) TextButton({ run(RadarCommand(offset=offset+25,query=query)) }) { Text("${offset/25+2} >") }
            }
        }
    }
}
