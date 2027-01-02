package io.tripventory.compose.briefing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import io.tripventory.shared.api.BaggageCheckReportRequestDto
import io.tripventory.shared.api.LinkedBaggageReceiptDto
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** No estimated day, future/unconfirmed/cancelled flight or coarse historical date becomes a report. */
internal fun baggageDepartureDate(flight: SavedFlightOption): String? {
    if (flight.status !in setOf("COMPLETED","DIVERTED") || flight.timePrecision !in setOf("EXACT_INSTANT","DATE_ONLY")) return null
    return (flight.actualDepartureLocal ?: flight.scheduledDepartureLocal)?.substringBefore('T')?.let {
        runCatching { LocalDate.parse(it).toString() }.getOrNull()
    }
}

@OptIn(ExperimentalUuidApi::class,ExperimentalLayoutApi::class)
@Composable
internal fun BaggageReportEntrySlot(
    unboundApi: TravelDataApi, accountNamespace: String, flight: SavedFlightOption,
    airportId: String?, iata: String?, canRead: () -> Boolean,
) {
    val date = baggageDepartureDate(flight)
    val generation = LocalLoungeLoginGeneration.current
    val latestRead by rememberUpdatedState(canRead)
    if (!latestRead() || OfflineMode.disconnected.value) return
    key(unboundApi,accountNamespace,generation,flight.id,flight.rowVersion,airportId) {
        val api = remember(unboundApi,accountNamespace,generation) { unboundApi.forLoungeAccount(accountNamespace,generation) }
        if (api != null) {
            val scope = rememberCoroutineScope(); val strings = LocalUiStrings.current
            var mounted by remember { mutableStateOf(true) }
            DisposableEffect(Unit) { onDispose { mounted=false } }
            fun current() = mounted && latestRead() && !OfflineMode.disconnected.value
            var opened by remember { mutableStateOf(false) }
            var busy by remember { mutableStateOf(false) }
            var enabled by remember { mutableStateOf<Boolean?>(null) }
            var loaded by remember { mutableStateOf(false) }
            var issue by remember { mutableStateOf<String?>(null) }
            var receipt by remember { mutableStateOf<LinkedBaggageReceiptDto?>(null) }
            var pending by remember { mutableStateOf<BaggageCheckReportRequestDto?>(null) }
            val suggestedOperator = (flight.operatingCarrierCode ?: flight.routeOperatorCode)?.trim()?.uppercase()?.takeIf{it.matches(Regex("[A-Z0-9]{2,3}"))}
            var airline by remember { mutableStateOf(suggestedOperator.orEmpty()) }
            var stage by remember { mutableStateOf("UNKNOWN") }
            var bag by remember { mutableStateOf("PERSONAL_ITEM") }
            var dimension by remember { mutableStateOf("UNKNOWN") }
            var weight by remember { mutableStateOf("UNKNOWN") }
            var confirmed by remember { mutableStateOf(false) }
            fun verified(r: LinkedBaggageReceiptDto) = r.flightId==flight.id && runCatching{Uuid.parse(r.id)}.isSuccess
            suspend fun refresh():Boolean {
                val result = cancellableRunCatching { api.linkedBaggageReceipt(flight.id) }
                currentCoroutineContext().ensureActive()
                if (!current()) return false
                val rows=result.getOrNull()?.takeIf{it.size<=1 && it.all(::verified)}
                if (rows==null) { loaded=false; issue="briefing.lounge.read_failed"; return false }
                loaded=true; receipt=rows.singleOrNull(); return true
            }
            fun load() {
                if (!current() || busy) return
                opened=true; busy=true; issue=null
                scope.launch {
                    try {
                        val flags=cancellableRunCatching{api.briefingFlags()}
                        currentCoroutineContext().ensureActive()
                        if (!current()) return@launch
                        enabled=flags.getOrNull()?.baggageStats
                        if (!refresh() || enabled==null) issue="briefing.lounge.read_failed"
                    } finally {busy=false}
                }
            }
            fun send(request:BaggageCheckReportRequestDto) {
                if (!current() || busy || !loaded || enabled!=true || airportId==null || iata==null || date==null || receipt!=null || (pending!=null && pending!=request)) return
                pending=request; busy=true; issue=null
                scope.launch {
                    try {
                        val result=cancellableRunCatching{api.submitLinkedBaggage(request)}
                        currentCoroutineContext().ensureActive()
                        if (!current()) return@launch
                        val value=result.getOrNull()?.takeIf{verified(it)&&it.airportId==airportId && it.localDepartureDate==date && it.operatingAirline==request.operatingAirline}
                        if(value!=null){receipt=value;pending=null}
                        else {
                            val code=(result.exceptionOrNull() as? ApiCallException)?.statusCode
                            val fetched=refresh()
                            if (fetched && receipt!=null) pending=null
                            else if(fetched && code in listOf(400,403,404,409,422)){pending=null;issue="briefing.baggage.rejected"}
                            else issue="briefing.lounge.retry_same"
                        }
                    } finally {busy=false}
                }
            }
            fun withdraw(r:LinkedBaggageReceiptDto) {
                if(!current()||busy||r.withdrawnByUser)return
                busy=true;issue=null
                scope.launch {
                    try {
                        val result=cancellableRunCatching{api.retractLinkedBaggage(r.id)}
                        currentCoroutineContext().ensureActive()
                        if (!current()) return@launch
                        if(result.isSuccess) receipt=r.copy(retracted=true,withdrawnByUser=true) else issue="briefing.lounge.retry_same"
                    }finally{busy=false}
                }
            }
            if(!opened){
                TextButton(onClick=::load,modifier=Modifier.heightIn(min=48.dp).testTag("baggage-report-open")){Text(strings.text(if(date==null) "briefing.baggage.my_report" else "briefing.baggage.report"))}
            } else {
                Surface(Modifier.fillMaxWidth().testTag("baggage-report-form"),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainer){
                    Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text(strings.text(if(date==null) "briefing.baggage.my_report" else "briefing.baggage.report"),style=MaterialTheme.typography.titleSmall)
                        Text("${iata ?: flight.originIata.orEmpty()} · ${date?.let(strings::date) ?: strings.text("airport.unknown")} · ${flight.flightNumber}",style=MaterialTheme.typography.bodyMedium)
                        issue?.let{Text(strings.text(it),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
                        if(busy)Text(strings.text("briefing.lounge.loading"),style=MaterialTheme.typography.bodySmall)
                        val saved=receipt
                        when{
                            saved!=null->{
                                Text(strings.text(if(saved.withdrawnByUser) "briefing.baggage.withdrawn" else if(saved.retracted || saved.moderationStatus !in setOf(null,"APPROVED")) "briefing.baggage.withheld" else "briefing.baggage.saved"),style=MaterialTheme.typography.bodyMedium)
                                if(saved.linkedFlightVersion!=flight.rowVersion || saved.airportId!=airportId)
                                    Text(strings.text("briefing.baggage.old_version"),style=MaterialTheme.typography.bodySmall)
                                Text("${saved.airportIata.orEmpty()} · ${strings.date(saved.localDepartureDate)} · ${saved.operatingAirline} · ${strings.text("briefing.baggage.dimension")}: ${strings.text("briefing.baggage.${saved.dimensionChecked.lowercase()}")} · ${strings.text("briefing.baggage.weight")}: ${strings.text("briefing.baggage.${saved.weightChecked.lowercase()}")}",style=MaterialTheme.typography.bodySmall)
                                if(!saved.withdrawnByUser)TextButton(onClick={withdraw(saved)},enabled=!busy,modifier=Modifier.heightIn(min=48.dp).testTag("baggage-report-withdraw")){Text(strings.text("briefing.baggage.withdraw"))}
                            }
                            !loaded||enabled==null->if(!busy)TextButton(onClick=::load,modifier=Modifier.heightIn(min=48.dp)){Text(strings.text("briefing.lounge.retry"))}
                            date==null->Text(strings.text("briefing.baggage.no_report"),style=MaterialTheme.typography.bodySmall)
                            enabled==false||airportId==null||iata==null->Text(strings.text("briefing.baggage.disabled"),style=MaterialTheme.typography.bodySmall)
                            else->{
                                Text(strings.text("briefing.baggage.explain"),style=MaterialTheme.typography.bodySmall)
                                val edit=pending==null&&!busy
                                OutlinedTextField(airline,{airline=it.uppercase().filter{c->c in 'A'..'Z'||c in '0'..'9'}.take(3)},label={Text(strings.text("briefing.baggage.operator"))},
                                    enabled=edit,singleLine=true,modifier=Modifier.fillMaxWidth().testTag("baggage-report-airline"))
                                @Composable fun choices(label:String,values:List<String>,selected:String,tag:String,change:(String)->Unit){
                                    Text(strings.text(label),style=MaterialTheme.typography.labelLarge)
                                    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                        values.forEach{v->FilterChip(selected=v==selected,onClick={change(v)},enabled=edit,
                                            label={Text(strings.text("briefing.baggage.${v.lowercase()}"))},modifier=Modifier.heightIn(min=48.dp).testTag("$tag-${v.lowercase()}"))}
                                    }
                                }
                                choices("briefing.baggage.bag_type",listOf("PERSONAL_ITEM","CABIN_BAG"),bag,"baggage-report-bag"){bag=it}
                                choices("briefing.baggage.stage",listOf("CHECK_IN","GATE","BOTH","UNKNOWN"),stage,"baggage-report-stage"){stage=it}
                                choices("briefing.baggage.dimension",listOf("YES","NO","UNKNOWN"),dimension,"baggage-report-size"){dimension=it}
                                choices("briefing.baggage.weight",listOf("YES","NO","UNKNOWN"),weight,"baggage-report-weight"){weight=it}
                                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(confirmed,{confirmed=it},enabled=edit,modifier=Modifier.testTag("baggage-report-consent"));Text(strings.text("briefing.baggage.confirm"),modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)}
                                val retry=pending
                                if(retry!=null)Button(onClick={if(loaded)send(retry)else load()},enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("baggage-report-retry")){Text(strings.text("briefing.lounge.retry"))}
                                else Button(onClick={ send(BaggageCheckReportRequestDto(requireNotNull(iata),airline,requireNotNull(date),flight.id,stage=stage,bagType=bag,dimensionChecked=dimension,weightChecked=weight,
                                    clientMutationId=Uuid.random().toString(),expectedAirportId=airportId,expectedFlightVersion=flight.rowVersion)) },enabled=!busy&&confirmed&&airline.matches(Regex("[A-Z0-9]{2,3}"))&&(dimension!="UNKNOWN"||weight!="UNKNOWN"),
                                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("baggage-report-submit")){Text(strings.text("briefing.baggage.submit"))}
                            }
                        }
                    }
                }
            }
        }
    }
}
