package io.tripventory.compose.explore

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateField
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.shared.deals.*
import kotlinx.coroutines.launch
import kotlinx.datetime.*
import kotlin.time.Clock

@Composable
internal fun workHolidays(market: String?): Holidays {
    val result = remember(market) { mutableStateOf(Holidays()) }
    LaunchedEffect(market) {
        if (market != null && market.take(2).matches(Regex("[A-Z]{2}"))) {
            suspend fun load(file: String) = readBundledResourceBytes("files/workdays/$file.tsv").decodeToString()
            result.value = cancellableRunCatching {
                Holidays.read(market,load(market.take(2)),load("official"))
            }.getOrDefault(Holidays())
        }
    }
    return result.value
}

@Composable
internal fun PersonalAvailability(api: TravelDataApi) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var preferences by remember(api) { mutableStateOf<DealPreferences?>(null) }
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var zone by remember { mutableStateOf(io.tripventory.compose.platformTimeZoneId()) }
    TextButton({
        busy = true
        scope.launch {
            cancellableRunCatching { checkNotNull(api.getTravellerSettings()) }.onSuccess {
                preferences = it.dealPreferences
                zone = it.homeTimeZoneId ?: zone
                editing = true
                error = false
            }.onFailure { error = true }
            busy = false
        }
    },enabled=!busy && !editing) { Text(strings.text("deals.time.block")) }
    if (error) Text(strings.text("deals.saveError"))
    if (editing && !busy) preferences?.let { prior ->
        AvailabilityEditor(prior.availability,zone,{ editing=false }) { value ->
            busy = true
            scope.launch {
                error = cancellableRunCatching { api.saveDeals(prior.copy(availability=value)) }.isFailure
                editing = false
                busy = false
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AvailabilityEditor(initial: Availability?, home: String, close: () -> Unit, save: (Availability) -> Unit) {
    val strings = LocalUiStrings.current
    var value by remember { mutableStateOf(initial ?: Availability()) }
    var date by remember { mutableStateOf("") }
    var custom by remember { mutableStateOf(false) }
    var frequency by remember { mutableStateOf(Repeat.ONCE) }
    var through by remember { mutableStateOf("") }
    var until by remember { mutableStateOf("") }
    var allDay by remember { mutableStateOf(true) }
    var soft by remember { mutableStateOf(false) }
    var begin by remember { mutableStateOf(840) }
    var finish by remember { mutableStateOf(1080) }
    var extraWork by remember { mutableStateOf("") }
    var dayOff by remember { mutableStateOf("") }
    var zoneText by remember { mutableStateOf(initial?.schedule?.zoneId ?: home) }
    val selectedZone = remember(zoneText) { runCatching { DealZone(zoneText) }.getOrNull() }
    val zone = selectedZone ?: DealZone("UTC")
    val today = remember(zone) { zone.local(Clock.System.now()).date }
    val current = value.schedule
    val holidays = workHolidays(current?.market)
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(strings.text("deals.time.alternate") + " · " + zone.id,modifier=Modifier.testTag("deals-fortnight"),style=MaterialTheme.typography.titleMedium)
        TextButton({ custom=!custom }) { Text(strings.text(if (custom) "deals.time.alternate" else "deals.time.block")) }
        StepDateField(date,{ date=it },strings.text(if (custom) "road.date_from" else "deals.time.friday"),
            "deal-friday",allowFuture=true)
        val anchor = runCatching { LocalDate.parse(date) }.getOrNull()
        if (custom || current!=null || selectedZone==null || zoneText!=home) {
            OutlinedTextField(zoneText,{ zoneText=it.trim().take(96) },singleLine=true,
                label={ Text(strings.text("deals.time.zone")) },isError=selectedZone==null)
        }
        if (custom) {
            FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                Repeat.entries.forEach { option ->
                    FilterChip(frequency==option,{ frequency=option },{ Text(strings.text("deals.time."+option.name.lowercase())) })
                }
                FilterChip(allDay,{ allDay=!allDay },{ Text(strings.text("deals.time.allDay")) })
                FilterChip(soft,{ soft=!soft },{ Text(strings.text("deals.time.flexibleMode")) })
            }
            StepDateField(through,{ through=it },strings.text("road.date_to"),"deal-through",allowFuture=true)
            if (!allDay) {
                ScheduleTime("deal-start","road.gpx_start",begin) { begin=it }
                ScheduleTime("deal-end","road.gpx_end",finish) { finish=it }
            }
            if (frequency!=Repeat.ONCE)
                StepDateField(until,{ until=it },strings.text("checkin.step_end"),"deal-until",allowFuture=true)
        }
        val candidate = anchor?.let { first ->
            if (!custom) return@let if (first.dayOfWeek==DayOfWeek.FRIDAY) TimeRule(date,zone.id) else null
            val last = runCatching { LocalDate.parse(through) }.getOrDefault(first)
            TimeRule(date,zone.id,if (allDay) 0 else begin,first.daysUntil(last)+(if (allDay) 1 else 0),
                if (allDay) 0 else finish,frequency,until.takeIf { it.isNotBlank() && frequency!=Repeat.ONCE },
                flexible=soft).takeIf { it.valid() }
        }
        if (date.isNotEmpty() && candidate == null)
            Text(strings.text(if (custom) "deals.time.stale" else "deals.time.friday"),color=MaterialTheme.colorScheme.error)
        for ((i,rule) in (value.rules + listOfNotNull(candidate)).withIndex()) {
            val tz = DealZone(rule.zoneId)
            val from = maxOf(tz.local(Clock.System.now()).date,LocalDate.parse(rule.anchor))
            val preview = remember(rule,from) { rule.occurrences(from,from.plus(2,DateTimeUnit.YEAR)).take(3).toList() }
            for (busy in preview) {
                val start = tz.local(busy.start)
                val end = tz.local(busy.end)
                Text(strings.dateTime(start.toString()) + " – " + strings.dateTime(end.toString()))
                if (i < value.rules.size) {
                    val changed = rule.withSkipped(start.date)
                    TextButton({
                        if (changed!=null) value=value.copy(rules=value.rules.mapIndexed { n,r -> if (i==n) changed else r })
                    }, enabled=changed!=null) { Text(strings.text("story.review.skip")) }
                    if (rule.repeat!=Repeat.ONCE) TextButton({
                        val last = start.date.minus(1,DateTimeUnit.DAY)
                        value=value.copy(rules=value.rules.mapIndexedNotNull { n,r ->
                            when {
                                n!=i -> r
                                last < LocalDate.parse(r.anchor) -> null
                                else -> r.copy(until=last.toString(),skip=r.skip.filter { it<=last.toString() }.toSet())
                            }
                        })
                    }) { Text(strings.text("deals.time.truncate")) }
                }
            }
            for (exception in rule.skip.sorted()) TextButton({
                value=value.copy(rules=value.rules.mapIndexed { n,r -> if (i==n) rule.copy(skip=rule.skip-exception) else r })
            }) { Text(strings.text("sightach.undo")+" · "+strings.date(exception)) }
            if (i < value.rules.size) TextButton({
                value=value.copy(rules=value.rules.filterIndexed { n,_ -> i!=n })
            }) { Text(strings.text("common.remove") + " · " + rule.anchor) }
        }
        FilterChip(current != null,{ value=value.copy(schedule=if (current==null) Schedule(zone.id) else null) },
            { Text(strings.text("deals.time.work") + " · " + zone.id) })
        if (current != null) {
            ScheduleTime("work-start","road.gpx_start",current.start) { value=value.copy(schedule=current.copy(start=it)) }
            ScheduleTime("work-end","road.gpx_end",current.end) { value=value.copy(schedule=current.copy(end=it)) }
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                for (n in 1..7) FilterChip(n in current.weekdays,{
                    val days = if (n in current.weekdays) current.weekdays-n else current.weekdays+n
                    value=value.copy(schedule=current.copy(weekdays=days))
                },{ Text(strings.text("weekday."+listOf("mon","tue","wed","thu","fri","sat","sun")[n-1])) })
            }
            ScheduleMarket(current) { value=value.copy(schedule=it) }
            Text(strings.text("deals.time.leave"))
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                for (days in listOf(null,0,1,2,3,5,7,10,14)) FilterChip(current.maxLeaveDays==days,{
                    value=value.copy(schedule=current.copy(maxLeaveDays=days))
                },{ Text(days?.toString() ?: "∞") })
            }
            FilterChip(current.remoteWork,{ value=value.copy(schedule=current.copy(remoteWork=!current.remoteWork)) },
                { Text(strings.text("deals.time.remote")) })
            if (current.remoteWork) MinutesControl("destination",current.destinationBuffer) {
                value=value.copy(schedule=current.copy(destinationBuffer=it))
            }
            val upcoming = (holidays.official + holidays.projected).filter { it >= today.toString() }.sorted().take(3)
            for (day in upcoming) FilterChip(day in current.off,{
                value=value.copy(schedule=current.copy(off=if (day in current.off) current.off-day else current.off+day))
            },{ Text(strings.date(day) + if (day in holidays.official) "" else " · " + strings.text("deals.time.maybe")) })
            StepDateField(dayOff,{ dayOff=it },strings.text("deals.time.off"),"deal-off",allowFuture=true)
            StepDateField(extraWork,{ extraWork=it },strings.text("deals.time.workDay"),"deal-workday",allowFuture=true)
            for (day in current.working.sorted()) TextButton({
                value=value.copy(schedule=current.copy(working=current.working-day))
            }) { Text(strings.text("common.remove")+" · "+strings.text("deals.time.workDay")+" · "+strings.date(day)) }
            for (day in current.off.sorted()) TextButton({
                value=value.copy(schedule=current.copy(off=current.off-day))
            }) { Text(strings.text("common.remove")+" · "+strings.date(day)) }
        }
        var transfers by remember { mutableStateOf(false) }
        TextButton({ transfers=!transfers },Modifier.testTag("deals-transfers")) { Text(strings.text("deals.time.transfer")) }
        if (transfers) JourneySettings(value) { value=it }
        val next = value.copy(rules=(value.rules + listOfNotNull(candidate)).distinct(),
            schedule=current?.copy(zoneId=zone.id,off=(current.off+dayOff)-""-extraWork,working=(current.working+extraWork)-""-dayOff))
        FlowRow {
            Button({ save(next) },enabled=selectedZone!=null && next.valid() && (dayOff.isBlank() || dayOff!=extraWork) && (date.isEmpty() || candidate!=null),
                modifier=Modifier.testTag("deals-time-save")) { Text(strings.text("sightach.save")) }
            TextButton(close) { Text(strings.text("common.cancel")) }
        }
    }
}

@Composable
private fun ScheduleTime(tag: String,label: String,minutes: Int,onChange: (Int) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val time = LocalTime(minutes/60,minutes%60).toString().take(5)
    io.tripventory.compose.FlightLocalTimePicker(LocalUiStrings.current.text(label),null,tag,"$tag-choose",
        time,choosing,{ choosing=it }) {
        val parsed=LocalTime.parse(it)
        onChange(parsed.hour*60+parsed.minute)
    }
}

@Composable
private fun MinutesControl(label: String, minutes: Int, update: (Int) -> Unit) {
    val title = LocalUiStrings.current.text("deals.time.$label")
    Row(Modifier.fillMaxWidth(), verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f))
        TextButton({ update((minutes-10).coerceAtLeast(0)) },enabled=minutes>0) { Text("−10") }
        Text("$minutes min")
        TextButton({ update((minutes+10).coerceAtMost(720)) },enabled=minutes<720) { Text("+10") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JourneySettings(value: Availability, update: (Availability) -> Unit) {
    val strings = LocalUiStrings.current
    var airport by remember { mutableStateOf<String?>(null) }
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for (code in pilotOrigins) FilterChip(airport==code, {
            airport=code.takeUnless { airport==code }
        }, { Text(strings.text("deals.time.transfer")+" · "+code) })
    }
    airport?.let { code ->
        val transfer = value.transfers[code] ?: Availability().transfers.getValue(code)
        fun change(t: Transfer) = update(value.copy(transfers=value.transfers+(code to t)))
        MinutesControl("ride",transfer.ride) { change(transfer.copy(ride=it)) }
        MinutesControl("checkIn",transfer.checkIn) { change(transfer.copy(checkIn=it)) }
        MinutesControl("exit",transfer.exit) { change(transfer.copy(exit=it)) }
        MinutesControl("back",transfer.back) { change(transfer.copy(back=it)) }
    }
    Text(strings.text("deals.time.onward"))
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for (hours in listOf(0,24,48,72,168)) FilterChip(value.onwardHours==hours,
            { update(value.copy(onwardHours=hours)) },{ Text("$hours h") })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleMarket(current: Schedule, update: (Schedule) -> Unit) {
    val strings = LocalUiStrings.current
    var open by remember { mutableStateOf(false) }
    TextButton({ open=!open }) {
        Text(strings.text("deals.time.market")+" · "+(current.market ?: "—"))
    }
    if (!open) return
    val options by produceState<List<String>?>(null) {
        value = cancellableRunCatching {
            readBundledResourceBytes("files/workdays/markets.tsv").decodeToString().lines().filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }
    val markets = options ?: return
    if (markets.isEmpty()) { Text(strings.text("deals.error")); return }
    var query by remember { mutableStateOf(current.market?.take(2).orEmpty()) }
    OutlinedTextField(query,{ query=it.take(36) },singleLine=true,
        label={ Text(strings.text("deals.time.market")) })
    val found = markets.filter { it.contains(query.trim(),ignoreCase=true) }
    var count by remember(query) { mutableStateOf(12) }
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for (market in found.take(count)) FilterChip(current.market==market,{
            update(current.copy(market=market.takeUnless { current.market==it }))
            open=false
        },{ Text(market.replace('_',' ')) })
        if (found.size>count) TextButton({ count+=12 }) { Text("+ ${found.size-count}") }
        if (found.isEmpty()) Text(strings.text("deals.none"))
    }
}
