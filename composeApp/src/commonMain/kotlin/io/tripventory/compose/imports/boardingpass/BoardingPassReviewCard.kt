package io.tripventory.compose.imports.boardingpass

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.StepDateField
import io.tripventory.compose.StepYearField
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextDiscovery
import io.tripventory.compose.UiTextImportCleanup
import io.tripventory.compose.explore.parseIsoDate
import io.tripventory.compose.imports.ImportHeading
import io.tripventory.compose.offline.UiTextOffline
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.bcbp.PassengerHint
import kotlinx.datetime.LocalDate

@Composable
internal fun BoardingPassReviewCard(
    review: PassReview,
    airports: Map<String, AirportSnapshotEntryDto>,
    today: LocalDate,
    enabled: Boolean,
    onChange: ((PassReview) -> PassReview) -> Unit,
    onContinue: () -> Unit,
    onDiscard: () -> Unit,
) = BoxWithConstraints(Modifier.fillMaxWidth().testTag("boarding-pass-review")) {
    val strings = LocalUiStrings.current
    val scaled = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
    val columns = when { scaled >= 600.dp -> 3; scaled >= 280.dp -> 2; else -> 1 }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.semantics(mergeDescendants = true) { heading(); liveRegion = LiveRegionMode.Polite }) {
                ImportHeading(StatIcons.FlightTakeoff, strings.text(BoardingPassText.REVIEW_TITLE))
            }
            Note(strings.text(BoardingPassText.REVIEW_HINT))
        }
        review.legs.indices.forEach { index ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PassLegEditor(review, index, airports, today, columns, onChange)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (review.passenger) {
                PassengerHint.MATCH -> Note(strings.text(BoardingPassText.NAME_MATCH), "boarding-pass-name")
                PassengerHint.OTHER_NAME -> Warning(strings.text(BoardingPassText.NAME_OTHER), "boarding-pass-name")
                PassengerHint.NO_NAME, PassengerHint.UNKNOWN -> Note(strings.text(BoardingPassText.NAME_UNKNOWN), "boarding-pass-name")
            }
            Tick(strings.text(BoardingPassText.PASSENGER), review.passengerConfirmed, true, "boarding-pass-passenger") { mine ->
                onChange { it.copy(passengerConfirmed = mine) }
            }
        }
        if (review.legs.size > 1) Note(strings.text(BoardingPassText.UNTICKED))
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Note(strings.text(BoardingPassText.CONTINUE_HINT))
            val next: @Composable (Modifier) -> Unit = { modifier ->
                Button(
                    onContinue, modifier.heightIn(min = 48.dp).testTag("boarding-pass-continue"),
                    enabled = enabled && review.canContinue(today), shape = MaterialTheme.shapes.small,
                ) { Text(strings.text(BoardingPassText.CONTINUE), textAlign = TextAlign.Center) }
            }
            val discard: @Composable (Modifier) -> Unit = { modifier ->
                OutlinedButton(
                    onDiscard, modifier.heightIn(min = 48.dp).testTag("boarding-pass-discard"), shape = MaterialTheme.shapes.small,
                ) { Text(strings.text(UiTextOffline.DISCARD), textAlign = TextAlign.Center) }
            }
            if (columns == 3) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                next(Modifier)
                discard(Modifier)
            } else {
                next(Modifier.fillMaxWidth())
                discard(Modifier.fillMaxWidth())
            }
        }
    }
}

private val UNFINISHED = setOf(PassProblem.READINGS_DIFFER, PassProblem.ROUTE_MISSING, PassProblem.DATE_MISSING)

private enum class PassEdit { ORIGIN, DESTINATION, FLIGHT }

@Composable
private fun PassLegEditor(
    review: PassReview,
    index: Int,
    airports: Map<String, AirportSnapshotEntryDto>,
    today: LocalDate,
    columns: Int,
    onChange: ((PassReview) -> PassReview) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val leg = review.legs[index]
    val problems = leg.problems(today)
    val tag = "boarding-pass-leg-$index"
    var editing by remember { mutableStateOf<PassEdit?>(null) }
    fun edit(change: (PassLeg) -> PassLeg) = onChange { it.edit(index, change) }
    fun toggle(field: PassEdit) { focus.clearFocus(force = true); editing = field.takeIf { it != editing } }
    fun place(code: String?): String? = airports[code]?.let { it.cityName ?: it.name }
    fun unknown(code: String?): Boolean = code != null && airports.isNotEmpty() && code !in airports

    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (review.legs.size > 1) Text(
            strings.text(BoardingPassText.LEG, index + 1, review.legs.size), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
        )
        val from: @Composable (Modifier) -> Unit = { modifier ->
            FieldTile(strings.text(UiTextDiscovery.PROPOSAL_FROM), leg.origin, "$tag-from", modifier, editing == PassEdit.ORIGIN,
                place(leg.origin.value), unknown(leg.origin.value)) { toggle(PassEdit.ORIGIN) }
        }
        val to: @Composable (Modifier) -> Unit = { modifier ->
            FieldTile(strings.text(UiTextDiscovery.PROPOSAL_TO), leg.destination, "$tag-to", modifier, editing == PassEdit.DESTINATION,
                place(leg.destination.value), unknown(leg.destination.value)) { toggle(PassEdit.DESTINATION) }
        }
        val number: @Composable (Modifier) -> Unit = { modifier ->
            FieldTile(strings.text(UiTextDiscovery.PROPOSAL_FLIGHT_NUMBER), leg.flight, "$tag-flight", modifier, editing == PassEdit.FLIGHT) {
                toggle(PassEdit.FLIGHT)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (columns > 1) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                from(Modifier.weight(1f).fillMaxHeight())
                to(Modifier.weight(1f).fillMaxHeight())
                if (columns == 3) number(Modifier.weight(1f).fillMaxHeight())
            } else {
                from(Modifier.fillMaxWidth())
                to(Modifier.fillMaxWidth())
            }
            if (columns < 3) number(Modifier.fillMaxWidth())
        }
        FieldEditor(strings.text(UiTextDiscovery.PROPOSAL_FROM), leg.origin, "$tag-from", editing == PassEdit.ORIGIN, 3, { it in 'A'..'Z' },
            { editing = null }) { value -> edit { it.copy(origin = it.origin.set(value?.takeIf { code -> code.length == 3 })) } }
        FieldEditor(strings.text(UiTextDiscovery.PROPOSAL_TO), leg.destination, "$tag-to", editing == PassEdit.DESTINATION, 3, { it in 'A'..'Z' },
            { editing = null }) { value -> edit { it.copy(destination = it.destination.set(value?.takeIf { code -> code.length == 3 })) } }
        if (PassProblem.SAME_AIRPORT in problems) Problem(strings.text(UiTextAviation.MF_P_SAME), "$tag-same")
        FieldEditor(strings.text(UiTextDiscovery.PROPOSAL_FLIGHT_NUMBER), leg.flight, "$tag-flight", editing == PassEdit.FLIGHT, 7,
            { it in 'A'..'Z' || it in '0'..'9' }, { editing = null }) { value -> edit { it.copy(flight = it.flight.set(value)) } }
        if (PassProblem.NUMBER_INVALID in problems) Problem(strings.text(UiTextImportCleanup.INVALID_FLIGHT_NUMBER), "$tag-number")

        PassDate(review, index, problems, today, columns == 3, tag, ::edit)
        // Explains the manual route without a button: leaving this screen would discard the other flights.
        if (PassProblem.DATE_IN_FUTURE in problems) Problem(strings.text(UiTextImportCleanup.FUTURE_DATE_ONLY), "$tag-future")
        review.duplicateOf(index)?.let { Warning(strings.text(BoardingPassText.DUPLICATE, it + 1), "$tag-duplicate") }
        Column {
            val flownText = strings.text(BoardingPassText.FLOWN)
            val spoken = if (review.legs.size > 1) "${strings.text(BoardingPassText.LEG, index + 1, review.legs.size)}: $flownText" else flownText
            Tick(flownText, leg.flown, problems.isEmpty(), "$tag-flown", spoken) { flown ->
                onChange { it.setFlown(index, flown, today) }
            }
            if (problems.any { it in UNFINISHED }) Note(strings.text(BoardingPassText.INCOMPLETE))
        }
    }
}

/** The pass prints a day of the year only. The year is always asked for and never guessed. */
@Composable
private fun PassDate(
    review: PassReview, index: Int, problems: List<PassProblem>, today: LocalDate, wide: Boolean, tag: String,
    edit: ((PassLeg) -> PassLeg) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val leg = review.legs[index]
    val day = leg.ordinal.value
    val yearField: @Composable (Modifier) -> Unit = { modifier ->
        StepYearField(
            leg.year?.toString().orEmpty(), { value -> edit { it.copy(year = value.toIntOrNull()) } },
            strings.text(BoardingPassText.YEAR), "$tag-year", modifier,
        )
    }
    val dateField: @Composable (Modifier) -> Unit = { modifier ->
        StepDateField(
            leg.pickedDate?.toString().orEmpty(),
            { value -> edit { it.copy(pickedDate = parseIsoDate(value), year = null) } },
            strings.text(if (day == null) UiTextDiscovery.PROPOSAL_DATE else BoardingPassText.OTHER_DATE), "$tag-date", modifier,
        )
    }
    if (leg.pickedDate == null) {
        if (leg.ordinal.conflict) {
            Warning(strings.text(BoardingPassText.CONFLICT), "$tag-day-conflict")
            Readings(leg.ordinal, "$tag-day", { strings.text(BoardingPassText.DAY, it) }) { value -> edit { it.copy(ordinal = it.ordinal.set(value)) } }
        }
        if (day != null) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(strings.text(BoardingPassText.NO_YEAR, day), style = MaterialTheme.typography.bodyMedium)
                leg.ordinal.chosen?.let { Source(it.source) }
            }
        }
    }
    // One place per layout: moving the date field would close its picker while a date is being changed.
    val asksYear = leg.pickedDate == null && day != null
    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (asksYear) yearField(Modifier.weight(1f))
        dateField(Modifier.weight(1f))
        if (!asksYear) Spacer(Modifier.weight(1f))
    } else if (asksYear) yearField(Modifier)
    if (leg.pickedDate == null) {
        if (PassProblem.DAY_NOT_IN_YEAR in problems) Problem(strings.text(BoardingPassText.DAY_INVALID, day, leg.year), "$tag-day-invalid")
        leg.date?.let { Text(strings.date(it.toString()), Modifier.testTag("$tag-date-resolved"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        review.suggestedDate(index, today)?.let { suggestion ->
            Column {
                Note(strings.text(BoardingPassText.SUGGESTED))
                TextButton({
                    focus.clearFocus(force = true)
                    edit { it.copy(year = suggestion.year) }
                }, Modifier.heightIn(min = 48.dp).testTag("$tag-suggested")) {
                    Text(strings.text(BoardingPassText.USE_DATE, strings.date(suggestion.toString())))
                }
            }
        }
        if (day == null && !leg.ordinal.conflict && leg.ordinal.readings.isEmpty()) Note(strings.text(BoardingPassText.NOT_ON_PASS))
    }
    if (!wide) dateField(Modifier)
    if (leg.pickedDate != null) Source(PassSource.USER)
    if (review.datedBeforePrevious(index)) Warning(strings.text(BoardingPassText.ORDER), "$tag-order")
}

@Composable
private fun FieldTile(
    label: String, field: PassField<String>, tag: String, modifier: Modifier, open: Boolean, place: String? = null, unknownPlace: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick, modifier.testTag(tag).semantics { role = Role.Button }, shape = MaterialTheme.shapes.medium,
        color = if (open) colors.secondaryContainer else colors.surfaceContainerHigh,
    ) {
        Column(Modifier.heightIn(min = 48.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                // A description here would replace the tile's spoken text with the word alone.
                Icon(Icons.Default.Edit, null, Modifier.size(16.dp), colors.primary)
            }
            Text(field.value ?: if (field.conflict) "?" else "–", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            place?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (unknownPlace) Warning(LocalUiStrings.current.text(BoardingPassText.UNKNOWN_AIRPORT), "$tag-unknown")
            field.chosen?.let { Source(it.source) }
            if (field.readings.isEmpty() && field.chosen == null)
                Text(LocalUiStrings.current.text(BoardingPassText.NOT_ON_PASS), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}

/** Disagreeing readings stay open until one is chosen; otherwise the field opens on request. */
@Composable
private fun FieldEditor(
    label: String, field: PassField<String>, tag: String, open: Boolean, maxLength: Int, allowed: (Char) -> Boolean,
    onClose: () -> Unit, onValue: (String?) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    if (field.conflict) Warning("$label · ${strings.text(BoardingPassText.CONFLICT)}", "$tag-conflict")
    if (field.conflict || (open && field.readings.size > 1)) Readings(field, tag, { it }) { onValue(it); onClose() }
    if (!open) return
    var draft by remember { mutableStateOf(field.value.orEmpty()) }
    OutlinedTextField(
        draft, { raw ->
            val next = raw.uppercase().filter(allowed).take(maxLength)
            if (next != draft) { draft = next; onValue(next.ifEmpty { null }) }
        },
        Modifier.fillMaxWidth().testTag("$tag-input"), label = { Text(label) }, singleLine = true, shape = MaterialTheme.shapes.small,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
    )
    TextButton({ focus.clearFocus(force = true); onClose() }, Modifier.heightIn(min = 48.dp).testTag("$tag-done")) {
        Text(strings.text(UiText.COMMON_OK))
    }
}

@Composable
private fun <T : Any> Readings(field: PassField<T>, tag: String, show: (T) -> String, onChoose: (T) -> Unit) {
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        field.readings.forEach { reading ->
            val selected = field.chosen == reading
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("$tag-${reading.source.name.lowercase()}").clip(MaterialTheme.shapes.small)
                    .selectable(selected, role = Role.RadioButton) { focus.clearFocus(force = true); onChoose(reading.value) }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected, onClick = null)
                Column(Modifier.weight(1f)) {
                    Text(show(reading.value), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Source(reading.source)
                }
            }
        }
    }
}

@Composable
private fun Tick(label: String, checked: Boolean, enabled: Boolean, tag: String, spoken: String = label, onChecked: (Boolean) -> Unit) {
    val focus = LocalFocusManager.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).clip(MaterialTheme.shapes.small)
            .toggleable(checked, enabled, Role.Checkbox) { focus.clearFocus(force = true); onChecked(it) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(
            label, Modifier.weight(1f).semantics { contentDescription = spoken }, style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Source(source: PassSource) {
    val key = when (source) {
        PassSource.BARCODE -> BoardingPassText.FROM_BARCODE
        PassSource.PRINTED -> BoardingPassText.FROM_TEXT
        PassSource.BOTH -> BoardingPassText.FROM_BOTH
        PassSource.USER -> BoardingPassText.FROM_USER
    }
    Text(LocalUiStrings.current.text(key), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Note(text: String, tag: String? = null) = Message(text, MaterialTheme.colorScheme.onSurfaceVariant, tag, announce = false)

@Composable
private fun Warning(text: String, tag: String) = Message(text, TripventorySemanticColors.warning, tag, announce = false)

@Composable
private fun Problem(text: String, tag: String) = Message(text, MaterialTheme.colorScheme.error, tag, announce = true)

@Composable
private fun Message(text: String, color: Color, tag: String?, announce: Boolean) {
    val tagged = if (tag == null) Modifier else Modifier.testTag(tag)
    Text(text, if (announce) tagged.semantics { liveRegion = LiveRegionMode.Polite } else tagged, color = color, style = MaterialTheme.typography.bodySmall)
}
