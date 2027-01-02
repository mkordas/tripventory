package io.tripventory.compose.explore

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.deals.CalendarStatus
import kotlinx.coroutines.launch

internal expect val calendarCallbackSupported: Boolean
internal expect fun listenCalendar(state: String, receive: (String) -> Unit): () -> Unit

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CalendarConsent(api: TravelDataApi,status: CalendarStatus,refresh: (CalendarStatus) -> Unit) {
    val strings = LocalUiStrings.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(false) }
    var shared by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var calendars by remember { mutableStateOf(emptyMap<String,String>()) }
    var selected by remember { mutableStateOf(emptyMap<String,String>()) }
    var version by remember { mutableStateOf("") }
    suspend fun loadChoices() {
        val choices = api.calendars()
        calendars = choices.getValue("options")
        selected = choices.getValue("modes")
        version = choices.getValue("version").getValue("id")
    }
    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy=true
        scope.launch {
            error=cancellableRunCatching { block() }.isFailure
            busy=false
        }
    }
    DisposableEffect(pending,api) {
        val state = pending
        val stop = state?.let {
            listenCalendar(it) { code ->
                pending=null
                perform {
                    check(code.isNotBlank())
                    selected=emptyMap()
                    calendars=emptyMap()
                    api.calendarFinish(state,code)
                    refresh(api.calendarStatus())
                    loadChoices()
                }
            }
        }
        onDispose { stop?.invoke() }
    }
    Text(strings.text("deals.time.private"))
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FilterChip(list,{ list=!list; if (!list) shared=false },{ Text(strings.text("deals.time.list")) })
        if (list) FilterChip(shared,{ shared=!shared },{ Text(strings.text("deals.time.shared")) })
    }
    Button({
        perform {
            val url=api.calendarBegin(list,shared)
            require(url.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"))
            pending=url.substringAfter("&state=").substringBefore('&').also { require(it.length==43) }
            uri.openUri(url)
        }
    },enabled=!busy && calendarCallbackSupported) { Text(strings.text("deals.time.google")) }
    if (error) Text(strings.text("deals.error"))
    if (status.connected) {
        if (!status.fresh && status.selected) Text(strings.text("deals.time.stale"))
        if (status.checked!=null) Text(strings.dateTime(status.checked.orEmpty()) + " UTC")
        if (calendars.isEmpty() || error) TextButton({ perform { loadChoices() } }, androidx.compose.ui.Modifier.testTag("deals-calendar-list")) {
            Text(strings.text("deals.time.list"))
        }
        for ((key,name) in calendars) {
            Text(name)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                for (mode in listOf("BLOCK","FLEXIBLE","IGNORE")) FilterChip((selected[key]?:"IGNORE")==mode,
                    { selected=selected+(key to mode) },{ Text(strings.text("deals.time."+mode.lowercase()+"Mode")) })
            }
        }
        if (calendars.isNotEmpty()) Button({
            perform {
                api.selectCalendars(selected.filterValues { it!="IGNORE" },version)
                calendars=emptyMap()
                api.calendarRefresh()
                refresh(api.calendarStatus())
            }
        },enabled=!busy && version.isNotBlank()) { Text(strings.text("sightach.save")) }
        TextButton({ perform { api.calendarRefresh(); refresh(api.calendarStatus()) } }) { Text(strings.text("common.state.retry")) }
        TextButton({ perform {
            api.calendarDisconnect()
            calendars=emptyMap()
            selected=emptyMap()
            refresh(CalendarStatus())
        } }) { Text(strings.text("deals.time.disconnect")) }
    }
}
