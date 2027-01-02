package io.tripventory.compose.countryprofile

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepDateField
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MobileAllowanceFields(state: MobileState, today: LocalDate, key: String, day: LocalDate) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    StepDateField(day.toString(), {
        val next = runCatching { LocalDate.parse(it) }.getOrNull()
        if (next != day) {
            state.firstReady = false
            state.resetFollowing(0)
            state.arrival = next
        }
    },
        strings.text("cp.net.start"), "cp-mobile-start", allowFuture = true, todayOverride = today)
    val line = state.line
    var edit by remember(line) { mutableStateOf(state.through.isNotEmpty()) }
    TextButton(onClick = { focus.clearFocus(force = true); edit = !edit }, modifier = Modifier.testTag("cp-mobile-pack")) {
        Text(strings.text("cp.net.allowance"))
    }
    if (edit) {
        StepDateField(state.through, {
            state.through = it
            state.validFrom = today
            state.destination = key
            if (it.isEmpty()) {
                state.remaining = ""
                state.measured = null
            }
        }, strings.text("cp.net.until"), "cp-mobile-until", allowFuture = true, todayOverride = today)
        if (state.through.isNotEmpty()) {
            OutlinedTextField(state.remaining, { raw ->
                if (raw.length <= 5 && raw.all { it in '0'..'9' }) {
                    state.remaining = raw
                    state.measured = today.takeIf { raw.isNotEmpty() }
                }
            }, label = { Text(strings.text("cp.net.left")) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("cp-mobile-balance"))
            state.measured?.let { Text(strings.date(it.toString()), style = MaterialTheme.typography.labelSmall) }
        }
    }
    Text(strings.text("cp.net.days"))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(1, 3, 5, 7, 10, 15, 30, state.days).distinct().sorted().forEach { n ->
            FilterChip(state.days == n, {
                if (state.days != n) {
                    state.firstReady = false
                    state.resetFollowing(0)
                    state.days = n
                }
            }, label = { Text(n.toString()) })
        }
    }
    Text(strings.text("cp.net.usage"))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(1, 3, 5, 10, 20).forEach { gb ->
            FilterChip(state.planned == gb, {
                if (state.planned != gb) state.firstReady = false
                state.planned = gb
            }, label = { Text("$gb GB") },
                modifier = Modifier.testTag("cp-mobile-gb-$gb"))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MobileDevice(state: MobileState) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    Text(strings.text("cp.net.device"))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(true to "yes", false to "no", null to "unsure").forEach { (answer, key) ->
            FilterChip(state.esim == answer, { focus.clearFocus(force = true); state.esim = answer },
                label = { Text(strings.text("cp.net.$key")) }, modifier = Modifier.testTag("cp-mobile-esim-$key"))
        }
    }
}
