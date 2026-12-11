package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import kotlinx.coroutines.launch

/**
 * Edit sheet for one visit (TV-216). Precision (incl. "Not sure when"), dates, notes and an optional country side for
 * border sights. A stale `row_version` (HTTP 409) shows a reload prompt; `UNKNOWN` never sends dates.
 */
@Composable
internal fun VisitEditSheet(
    api: TravelDataApi,
    entry: VisitTimelineEntryDto,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    /** Render in the page instead of a dialog (the Entity Card reloads after saving, which breaks Compose Web's dialog focus restore). */
    inline: Boolean = false
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val episodeId = VisitEditLogic.episodeId(entry) ?: return
    var episode by remember { mutableStateOf<VisitEpisodeDto?>(null) }
    var precision by remember { mutableStateOf(entry.precision) }
    var startsOn by remember { mutableStateOf(entry.startsOn.orEmpty()) }
    var endsOn by remember { mutableStateOf(entry.endsOn.orEmpty()) }
    var notes by remember { mutableStateOf(entry.notes.orEmpty()) }
    var countryQuery by remember { mutableStateOf("") }
    var countryResults by remember { mutableStateOf(emptyList<PlaceDto>()) }
    var country by remember { mutableStateOf<PlaceDto?>(null) }
    var stale by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    suspend fun load() {
        busy = true
        runCatching { api.listVisits().firstOrNull { it.id == episodeId } }
            .onSuccess { fresh ->
                if (fresh == null) error = strings.text(UiTextVisitEdit.FAILED) else {
                    episode = fresh
                    precision = fresh.precision; startsOn = fresh.startsOn.orEmpty(); endsOn = fresh.endsOn.orEmpty(); notes = fresh.notes.orEmpty()
                    stale = false; error = null
                }
            }
            .onFailure { error = strings.text(UiTextVisitEdit.FAILED) }
        busy = false
    }
    LaunchedEffect(episodeId) { load() }

    val scrollState = rememberScrollState()
    val titleContent: @Composable () -> Unit = { Text("${strings.text(UiTextVisitEdit.TITLE)} · ${entry.placeName}") }
    val bodyContent: @Composable () -> Unit = {
        // Inline in an already scrolling page there is nothing to scroll here (a nested vertical scroll would be measured unbounded).
        Column(if (inline) Modifier else Modifier.verticalScroll(scrollState), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (episode == null && error == null) Text(strings.text(UiTextVisitEdit.LOADING))
            Text(strings.text(UiTextWorld.DATE_PRECISION), fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                VisitEditLogic.precisions.forEach { option ->
                    val label = if (option == "UNKNOWN") strings.text(UiTextVisitEdit.NOT_SURE) else localizedDatePrecision(strings, option)
                    val tag = Modifier.testTag("visit-edit-precision-$option")
                    if (precision == option) Button(onClick = { precision = option }, modifier = tag) { Text(label) }
                    else OutlinedButton(onClick = { precision = option }, modifier = tag) { Text(label) }
                }
            }
            if (precision == "UNKNOWN") {
                Text(strings.text(UiTextVisitEdit.UNKNOWN_HINT), style = MaterialTheme.typography.bodySmall)
            } else {
                DatePickerField(startsOn, { startsOn = it }, strings.text(UiText.START_DATE), Modifier.testTag("visit-edit-start-date"))
                if (precision == "DATE_RANGE") {
                    DatePickerField(endsOn, { endsOn = it }, strings.text(UiText.END_DATE), Modifier.testTag("visit-edit-end-date"))
                }
            }
            OutlinedTextField(
                notes, { notes = it.take(2000) }, label = { Text(strings.text(UiTextVisitEdit.NOTES)) },
                modifier = Modifier.fillMaxWidth().testTag("visit-edit-notes")
            )
            Text(strings.text(UiTextVisitEdit.COUNTRY_SIDE), fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextVisitEdit.COUNTRY_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                countryQuery,
                { value ->
                    countryQuery = value; country = null
                    if (value.trim().length >= 2) scope.launch {
                        runCatching { api.searchPlaces(value.trim(), "TERRITORIAL_UNIT") }.onSuccess { countryResults = it }
                    } else countryResults = emptyList()
                },
                singleLine = true, label = { Text(strings.text(UiText.SEARCH_PLACE)) },
                modifier = Modifier.fillMaxWidth().testTag("visit-edit-country-search")
            )
            countryResults.take(5).forEach { place ->
                TextButton(onClick = { country = place; countryQuery = place.name; countryResults = emptyList() }) { Text(place.name) }
            }
            country?.let { Text(strings.text(UiText.SELECTED, it.name), color = MaterialTheme.colorScheme.primary) }
            if (episode == null && error != null) {
                OutlinedButton(onClick = { scope.launch { load() } }, modifier = Modifier.testTag("visit-edit-retry")) { Text(strings.text(UiTextVisitEdit.RELOAD)) }
            }
            if (stale) {
                Text(strings.text(UiTextVisitEdit.STALE), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("visit-edit-stale"))
                OutlinedButton(onClick = { scope.launch { load() } }, modifier = Modifier.testTag("visit-edit-reload")) { Text(strings.text(UiTextVisitEdit.RELOAD)) }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("visit-edit-error")) }
        }
    }
    val confirmContent: @Composable () -> Unit = {
        val current = episode
        val request = current?.let { VisitEditLogic.buildRequest(it.rowVersion, precision, startsOn, endsOn, notes, country?.geoEntityId) }
        Button(
            onClick = {
                val body = request ?: return@Button
                busy = true; error = null
                scope.launch {
                    runCatching { api.updateVisit(episodeId, body) }
                        .onSuccess { onSaved() }
                        .onFailure { failure ->
                            if (VisitEditLogic.isStale(failure)) stale = true else error = strings.text(UiTextVisitEdit.FAILED)
                        }
                    busy = false
                }
            },
            enabled = !busy && !stale && request != null,
            modifier = Modifier.testTag("visit-edit-save")
        ) { Text(if (busy) strings.text(UiText.SAVING) else strings.text(UiTextVisitEdit.SAVE)) }
    }
    val dismissContent: @Composable () -> Unit = {
        TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.testTag("visit-edit-cancel")) { Text(strings.text(UiText.COMMON_CANCEL)) }
    }

    if (inline) {
        Card(Modifier.fillMaxWidth().testTag("visit-edit-sheet")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProvideTextStyle(MaterialTheme.typography.titleMedium) { titleContent() }
                bodyContent()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    confirmContent()
                    dismissContent()
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = { if (!busy) onDismiss() },
            modifier = Modifier.testTag("visit-edit-sheet"),
            title = titleContent, text = bodyContent, confirmButton = confirmContent, dismissButton = dismissContent
        )
    }
}

/** Shown right after a delete; *Undo* restores the visit's activity from Trash. */
@Composable
internal fun VisitUndoRow(strings: UiStrings, placeName: String, onUndo: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.fillMaxWidth().testTag("visit-undo-row")
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${strings.text(UiTextVisitEdit.DELETED)} · $placeName", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onUndo, modifier = Modifier.testTag("visit-undo-delete")) {
                Text(strings.text(UiText.UNDO), color = MaterialTheme.colorScheme.inversePrimary, fontWeight = FontWeight.Bold)
            }
        }
    }
}
