package io.tripventory.compose

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import kotlin.time.Instant

/** Converts UTC-midnight picker milliseconds to an ISO date without platform-specific APIs. */
internal fun isoDateFromEpochMillis(epochMillis: Long): String {
    val days = (if (epochMillis < 0 && epochMillis % 86_400_000L != 0L) {
        epochMillis / 86_400_000L - 1
    } else {
        epochMillis / 86_400_000L
    }).toInt()
    val z = days + 719468
    val era = if (z >= 0) z / 146097 else (z - 146096) / 146097
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    var y = yoe + era * 400
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = doy - (153 * mp + 2) / 5 + 1
    val m = mp + if (mp < 10) 3 else -9
    y += if (m <= 2) 1 else 0
    return y.toString().padStart(4, '0') + "-" +
        m.toString().padStart(2, '0') + "-" +
        d.toString().padStart(2, '0')
}

internal fun epochMillisFromIsoDate(value: String): Long? {
    if (!Regex("""\d{4}-\d{2}-\d{2}""").matches(value)) return null
    if (value.take(4).toInt() !in 1900..2100) return null
    return runCatching { Instant.parse("${value}T00:00:00Z").toEpochMilliseconds() }.getOrNull()
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun DatePickerField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    var open by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        trailingIcon = {
            IconButton(onClick = { open = true }) {
                Icon(Icons.Default.DateRange, contentDescription = label)
            }
        }
    )
    if (open) {
        val selectedMillis = epochMillisFromIsoDate(value)
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = selectedMillis,
            initialDisplayedMonthMillis = selectedMillis
        )
        androidx.compose.foundation.text.selection.DisableSelection { DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        val selectedDate = isoDateFromEpochMillis(it)
                        if (selectedDate != value) onValueChange(selectedDate)
                    }
                    open = false
                }) { Text(strings.text(UiText.COMMON_OK)) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(strings.text(UiText.COMMON_CANCEL)) } }
        ) {
            DatePicker(state = pickerState)
        } }
    }
}
