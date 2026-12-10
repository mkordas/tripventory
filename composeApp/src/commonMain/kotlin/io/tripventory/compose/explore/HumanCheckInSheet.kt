package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextEntity
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.domain.CheckInDates
import io.tripventory.shared.domain.CheckInWhen
import kotlinx.datetime.LocalDate

internal enum class CheckInKind { TODAY, EXACT, RANGE, MONTH, YEAR, UNDATED }

/** Parses a user-typed ISO date; null when it is not a real calendar date. */
internal fun parseIsoDate(text: String): LocalDate? = runCatching { LocalDate.parse(text.trim()) }.getOrNull()

/** Turns the sheet's fields into a pure [CheckInWhen]; null when a field is not filled in with real numbers or dates. */
internal fun buildCheckInWhen(kind: CheckInKind, date: String, end: String, month: String, year: String): CheckInWhen? = when (kind) {
    CheckInKind.TODAY -> CheckInWhen.Today
    CheckInKind.EXACT -> parseIsoDate(date)?.let(CheckInWhen::ExactDate)
    CheckInKind.RANGE -> parseIsoDate(date)?.let { start -> parseIsoDate(end)?.let { CheckInWhen.Range(start, it) } }
    CheckInKind.MONTH -> year.trim().toIntOrNull()?.let { y -> month.trim().toIntOrNull()?.let { CheckInWhen.Month(y, it) } }
    CheckInKind.YEAR -> year.trim().toIntOrNull()?.let(CheckInWhen::Year)
    CheckInKind.UNDATED -> CheckInWhen.Undated
}

/**
 * 1-tap *Mark Visited* sheet: Today is the default and one tap away; the other choices open date fields.
 * It previews what the check-in also collects (cascade, Tier B, never written as rows) and, for a transboundary place,
 * asks which country it was in. Nothing is guessed: an undated visit stays undated (Tier E).
 */
@Composable
internal fun HumanCheckInSheet(
    entity: EntityDetailDto,
    today: LocalDate,
    busy: Boolean,
    failedMessage: String?,
    onDismiss: () -> Unit,
    onConfirm: (dates: CheckInDates, countryId: String?) -> Unit
) {
    val strings = LocalUiStrings.current
    var kind by remember { mutableStateOf(CheckInKind.TODAY) }
    var date by remember { mutableStateOf("") }
    var end by remember { mutableStateOf("") }
    var month by remember { mutableStateOf("") }
    var year by remember { mutableStateOf("") }
    var side by remember { mutableStateOf<String?>(null) }
    var invalid by remember { mutableStateOf(false) }
    val needsSide = entity.countrySides.size > 1
    val newParents = entity.cascade.filter { !it.alreadyCollected }

    fun submit() {
        val choice = buildCheckInWhen(kind, date, end, month, year)
        val resolved = choice?.let { CheckInDates.resolve(it, today) }
        if (resolved == null || (needsSide && side == null)) { invalid = resolved == null; return }
        invalid = false
        onConfirm(resolved, side)
    }

    // Rendered in the page, not in a Dialog: a separate dialog root made Compose Web throw
    // 'layouts are not part of the same hierarchy' when focus returned to the page after saving.
    Card(Modifier.fillMaxWidth().testTag("checkin-sheet")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextEntity.CHECKIN_TITLE, entity.name), style = MaterialTheme.typography.titleMedium)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val labels = listOf(
                    CheckInKind.TODAY to UiTextEntity.CHECKIN_TODAY, CheckInKind.EXACT to UiTextEntity.CHECKIN_EXACT,
                    CheckInKind.RANGE to UiTextEntity.CHECKIN_RANGE, CheckInKind.MONTH to UiTextEntity.CHECKIN_MONTH,
                    CheckInKind.YEAR to UiTextEntity.CHECKIN_YEAR, CheckInKind.UNDATED to UiTextEntity.CHECKIN_UNDATED
                )
                labels.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (option, key) ->
                            FilterChip(
                                selected = kind == option, onClick = { kind = option; invalid = false },
                                label = { Text(strings.text(key)) },
                                modifier = Modifier.testTag("checkin-kind-${option.name.lowercase()}")
                            )
                        }
                    }
                }
                if (kind == CheckInKind.EXACT || kind == CheckInKind.RANGE) {
                    OutlinedTextField(
                        value = date, onValueChange = { date = it; invalid = false }, singleLine = true,
                        label = { Text(strings.text(if (kind == CheckInKind.RANGE) UiTextEntity.CHECKIN_START_LABEL else UiTextEntity.CHECKIN_DATE_LABEL)) },
                        modifier = Modifier.fillMaxWidth().testTag("checkin-date")
                    )
                }
                if (kind == CheckInKind.RANGE) {
                    OutlinedTextField(
                        value = end, onValueChange = { end = it; invalid = false }, singleLine = true,
                        label = { Text(strings.text(UiTextEntity.CHECKIN_END_LABEL)) },
                        modifier = Modifier.fillMaxWidth().testTag("checkin-end")
                    )
                }
                if (kind == CheckInKind.MONTH) {
                    OutlinedTextField(
                        value = month, onValueChange = { month = it; invalid = false }, singleLine = true,
                        label = { Text(strings.text(UiTextEntity.CHECKIN_MONTH_LABEL)) },
                        modifier = Modifier.fillMaxWidth().testTag("checkin-month")
                    )
                }
                if (kind == CheckInKind.MONTH || kind == CheckInKind.YEAR) {
                    OutlinedTextField(
                        value = year, onValueChange = { year = it; invalid = false }, singleLine = true,
                        label = { Text(strings.text(UiTextEntity.CHECKIN_YEAR_LABEL)) },
                        modifier = Modifier.fillMaxWidth().testTag("checkin-year")
                    )
                }
                if (needsSide) {
                    Text(strings.text(UiTextEntity.CHECKIN_SIDE_TITLE), style = MaterialTheme.typography.titleSmall)
                    entity.countrySides.forEach { country ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("checkin-side-${country.id}")) {
                            RadioButton(selected = side == country.id, onClick = { side = country.id })
                            Text(country.name)
                        }
                    }
                }
                if (newParents.isNotEmpty()) {
                    Text(
                        strings.text(UiTextEntity.CHECKIN_ALSO_COLLECTS, newParents.joinToString(" · ") { it.name }),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp).testTag("checkin-cascade")
                    )
                }
                if (invalid) Text(strings.text(UiTextEntity.CHECKIN_INVALID), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("checkin-invalid"))
                failedMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("checkin-failed")) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = ::submit, enabled = !busy && (!needsSide || side != null), modifier = Modifier.testTag("checkin-confirm")) {
                    Text(strings.text(UiTextEntity.CHECKIN_CONFIRM))
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("checkin-cancel")) { Text(strings.text(UiTextEntity.CHECKIN_CANCEL)) }
            }
        }
    }
}
