package io.tripventory.compose.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightApi
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StepWhenField
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextCountryHistory
import io.tripventory.compose.UiTextDiscovery
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextImportCleanup
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.fromVisit
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import io.tripventory.shared.api.ConfirmCountryHistoryRequestDto
import io.tripventory.shared.api.CountryHistoryEntryDto
import io.tripventory.shared.api.CountryHistoryProposalDto
import io.tripventory.shared.api.CountryHistoryResultDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.EditCountryHistoryRequestDto
import io.tripventory.shared.api.StageCountryHistoryRequestDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import kotlinx.coroutines.launch

internal data class CountryWhen(
    val precision: String,
    val startsOn: String?,
    val endsOn: String?
)

internal fun parseCountryNames(text: String): List<String> =
    text.lines().map(String::trim).filter(String::isNotEmpty)

internal fun countryWhen(pick: WhenPick): CountryWhen {
    val year = pick.year ?: return CountryWhen("UNKNOWN", null, null)
    val month = pick.month ?: return CountryWhen("YEAR", "$year-01-01", "$year-12-31")
    val start = pick.start
    if (start == null) {
        val first = LocalDate(year, month, 1)
        val last = first.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1))
        return CountryWhen("MONTH", first.toString(), last.toString())
    }
    val end = pick.endDay?.takeIf { it > start }
    val date = start.toString()
    return if (end == null) CountryWhen("EXACT_DAY", date, date) else CountryWhen("DATE_RANGE", date, end.toString())
}

private fun countryEntry(name: String, whenPick: WhenPick): CountryHistoryEntryDto {
    val whenValue = countryWhen(whenPick)
    return CountryHistoryEntryDto(
        name = name,
        precision = whenValue.precision,
        startsOn = whenValue.startsOn,
        endsOn = whenValue.endsOn
    )
}

private fun CountryHistoryProposalDto.pick(): WhenPick = WhenPick.fromVisit(precision, startsOn, endsOn)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CountryHistoryImportCard(
    api: TravelDataApi,
    flightApi: FlightApi,
    onCountryChanged: () -> Unit = {}
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var progress by remember(api) { mutableStateOf<CountryProgressDto?>(null) }
    var pending by remember(api) { mutableStateOf<List<CountryHistoryProposalDto>>(emptyList()) }
    var results by remember(api) {
        mutableStateOf<List<Pair<CountryHistoryEntryDto, CountryHistoryResultDto>>>(emptyList())
    }
    var selected by remember(api) { mutableStateOf<Set<String>>(emptySet()) }
    val editPicks = remember(api) { mutableStateMapOf<String, WhenPick>() }
    var text by remember(api) { mutableStateOf("") }
    var whenPick by remember(api) { mutableStateOf(WhenPick()) }
    var loading by remember(api) { mutableStateOf(true) }
    var pendingLoadFailed by remember(api) { mutableStateOf(false) }
    var staging by remember(api) { mutableStateOf(false) }
    var editingId by remember(api) { mutableStateOf<String?>(null) }
    var confirming by remember(api) { mutableStateOf(false) }
    var dismissingId by remember(api) { mutableStateOf<String?>(null) }
    var preferencesBusy by remember(api) { mutableStateOf(false) }
    var message by remember(api) { mutableStateOf<String?>(null) }
    var error by remember(api) { mutableStateOf<String?>(null) }

    fun busy(): Boolean =
        loading || staging || editingId != null || confirming || dismissingId != null || preferencesBusy

    // All reads and writes run in the same exclusive operation. In particular,
    // a refresh cannot restore a snapshot older than a completed edit.
    suspend fun refreshPending() {
        cancellableRunCatching { flightApi.countryHistoryProposals() }
            .onSuccess { refreshed ->
                val before = pending.associateBy { it.id }
                val after = refreshed.associateBy { it.id }
                editPicks.keys.filter { id -> after[id] == null || before[id] != after[id] }
                    .forEach { editPicks.remove(it) }
                pending = refreshed
                selected = selected.intersect(after.keys)
                pendingLoadFailed = false
            }
            .onFailure {
                pendingLoadFailed = true
                error = strings.text(UiTextCountryHistory.PENDING_FAILED)
            }
    }

    suspend fun load() {
        error = null
        progress = cancellableRunCatching { api.countriesProgress() }.getOrNull()
        if (progress == null) error = strings.text(UiTextWorld.COUNTRY_PREFERENCES_FAILED)
        refreshPending()
        loading = false
    }

    LaunchedEffect(api, flightApi) { load() }

    val names = remember(text) { parseCountryNames(text) }
    val manualAllowed = progress?.allowManualCountryMarking == true
    val canStage = !busy() && manualAllowed && names.isNotEmpty() && names.size <= MAX_COUNTRY_HISTORY_ENTRIES

    fun setManualMarking(checked: Boolean) {
        if (busy()) return
        val current = progress ?: return
        val included = current.categoryProgress.filter { it.included }.map { it.code }
        preferencesBusy = true
        scope.launch {
            cancellableRunCatching {
                api.updateCountryCategoryPreferences(
                    UpdateCountryCategoryPreferencesDto(includedCategoryCodes = included.toList(), allowManualCountryMarking = checked)
                )
            }.onSuccess {
                progress = it
                message = null
                error = null
                onCountryChanged()
            }.onFailure {
                error = strings.text(UiTextWorld.COUNTRY_PREFERENCES_FAILED)
            }
            preferencesBusy = false
        }
    }

    fun stage(entries: List<CountryHistoryEntryDto>, pickedIndex: Int? = null) {
        if (busy() || progress?.allowManualCountryMarking != true) return
        staging = true
        error = null
        scope.launch {
            cancellableRunCatching { flightApi.stageCountryHistory(StageCountryHistoryRequestDto(entries)) }
                .onSuccess { response ->
                    if (pickedIndex != null) {
                        val row = results.getOrNull(pickedIndex)
                        val updated = response.results.singleOrNull()?.takeIf { it.index == 0 }
                        if (row != null && updated != null) {
                            results = results.toMutableList().also { it[pickedIndex] = row.first to updated }
                        } else error = strings.text(UiTextCountryHistory.STAGE_FAILED)
                    } else {
                        val byIndex = response.results.associateBy { it.index }
                        if (response.results.size == entries.size && byIndex.keys == entries.indices.toSet()) {
                            results = entries.mapIndexed { index, entry -> entry to byIndex.getValue(index) }
                        } else {
                            results = emptyList()
                            error = strings.text(UiTextCountryHistory.STAGE_FAILED)
                        }
                    }
                    refreshPending()
                }
                .onFailure { error = strings.text(UiTextCountryHistory.STAGE_FAILED) }
            staging = false
        }
    }

    fun saveEdit(id: String) {
        if (busy() || pendingLoadFailed || !manualAllowed || pending.none { it.id == id }) return
        val pick = editPicks[id] ?: return
        val whenValue = countryWhen(pick)
        editingId = id
        scope.launch {
            cancellableRunCatching {
                flightApi.editCountryHistoryProposal(
                    id,
                    EditCountryHistoryRequestDto(whenValue.precision, whenValue.startsOn, whenValue.endsOn)
                )
            }.onSuccess { updated ->
                pending = pending.map { if (it.id == id) updated else it }
                editPicks.remove(id)
                error = null
            }.onFailure { error = strings.text(UiTextCountryHistory.EDIT_FAILED) }
            editingId = null
        }
    }

    fun dismiss(id: String) {
        if (busy() || pendingLoadFailed) return
        dismissingId = id
        error = null
        scope.launch {
            cancellableRunCatching { flightApi.dismissProposal(id) }
                .onSuccess {
                    pending = pending.filterNot { it.id == id }
                    selected = selected - id
                    editPicks.remove(id)
                    refreshPending()
                }
                .onFailure { error = strings.text(UiTextDiscovery.PROPOSAL_FAILED) }
            dismissingId = null
        }
    }

    fun confirm() {
        if (busy() || pendingLoadFailed || progress?.allowManualCountryMarking != true || selected.any { it in editPicks }) return
        val ids = pending.mapNotNull { proposal -> proposal.id.takeIf(selected::contains) }
        if (ids.isEmpty() || ids.size > MAX_COUNTRY_HISTORY_ENTRIES) return
        confirming = true
        error = null
        scope.launch {
            cancellableRunCatching { flightApi.confirmCountryHistory(ConfirmCountryHistoryRequestDto(ids)) }
                .onSuccess { confirmed ->
                    pending = pending.filterNot { it.id in ids }
                    selected = selected - ids.toSet()
                    ids.forEach { editPicks.remove(it) }
                    refreshPending()
                    message = strings.text(UiTextCountryHistory.CONFIRMED)
                    onCountryChanged()
                }
                .onFailure { error = strings.text(UiTextDiscovery.PROPOSAL_FAILED) }
            confirming = false
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().testTag("country-history-import")
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiTextCountryHistory.TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(strings.text(UiTextCountryHistory.HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            val consentTitle = strings.text(UiText.SETTINGS_MANUAL_MARKING_TITLE)
            Row(
                Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = consentTitle }
                    .toggleable(
                        value = manualAllowed,
                        interactionSource = null,
                        indication = null,
                        enabled = !busy() && progress != null,
                        role = Role.Checkbox,
                        onValueChange = ::setManualMarking
                    )
                    .testTag("country-history-manual-consent"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = manualAllowed,
                    onCheckedChange = null
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(consentTitle, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    Text(strings.text(UiText.SETTINGS_MANUAL_MARKING_DESC), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (preferencesBusy) CircularProgressIndicator(Modifier.heightIn(24.dp))
            }

            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(strings.text(UiTextCountryHistory.INPUT)) },
                minLines = 4,
                isError = names.size > MAX_COUNTRY_HISTORY_ENTRIES,
                modifier = Modifier.fillMaxWidth().testTag("country-history-input")
            )
            if (names.size > MAX_COUNTRY_HISTORY_ENTRIES) {
                Text(
                    strings.text(UiTextCountryHistory.TOO_MANY, MAX_COUNTRY_HISTORY_ENTRIES),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            StepWhenField(
                pick = whenPick,
                onPick = { whenPick = it },
                label = strings.text(UiTextEntity.CHECKIN_WHEN),
                tag = "country-history-when",
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = { stage(names.map { countryEntry(it, whenPick) }) },
                enabled = canStage,
                modifier = Modifier.fillMaxWidth().heightIn(48.dp).testTag("country-history-stage")
            ) {
                if (staging) CircularProgressIndicator(Modifier.heightIn(20.dp))
                else Text(strings.text(UiTextCountryHistory.STAGE))
            }

            results.forEachIndexed { index, (entry, result) ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().testTag("country-history-result-$index")
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val label = when (result.status) {
                            "STAGED" -> strings.text(UiTextCountryHistory.STATUS_STAGED, result.country?.name.orEmpty())
                            "AMBIGUOUS" -> strings.text(UiTextCountryHistory.STATUS_AMBIGUOUS)
                            "UNMATCHED" -> strings.text(UiTextCountryHistory.STATUS_UNMATCHED)
                            "DUPLICATE" -> strings.text(UiTextCountryHistory.STATUS_DUPLICATE, result.country?.name.orEmpty())
                            "OUTSIDE_LENS" -> {
                                val namesOutsideLens = result.candidates.joinToString { it.name }
                                strings.text(UiTextCountryHistory.STATUS_OUTSIDE_LENS,
                                    namesOutsideLens.ifBlank { result.country?.name ?: entry.name.orEmpty() })
                            }
                            else -> result.status
                        }
                        Text("${index + 1}. ${entry.name.orEmpty()}", style = MaterialTheme.typography.labelMedium)
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        if (result.status == "AMBIGUOUS") {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                result.candidates.forEach { candidate ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { stage(listOf(entry.copy(name = null, countryId = candidate.id)), pickedIndex = index) },
                                        enabled = !busy() && manualAllowed,
                                        label = { Text(candidate.name) },
                                        modifier = Modifier.testTag("country-history-candidate-${candidate.id}")
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Text(strings.text(UiTextCountryHistory.PENDING_TITLE), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (loading) {
                Text(strings.text(UiText.WORKING), style = MaterialTheme.typography.bodySmall)
            } else if (!pendingLoadFailed && pending.isEmpty()) {
                Text(strings.text(UiTextCountryHistory.EMPTY), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (!pendingLoadFailed) {
                pending.forEach { proposal ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().testTag("country-history-proposal-${proposal.id}")
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = proposal.id in selected,
                                    onCheckedChange = { checked ->
                                        if (!busy()) selected = toggleCountryHistorySelection(selected, proposal.id, checked)
                                    },
                                    enabled = !busy() && (proposal.id in selected || selected.size < MAX_COUNTRY_HISTORY_ENTRIES),
                                    modifier = Modifier
                                        .semantics { contentDescription = proposal.country.name }
                                        .testTag("country-history-select-${proposal.id}")
                                )
                                Text(proposal.country.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                TextButton(
                                    onClick = { dismiss(proposal.id) },
                                    enabled = !busy(),
                                    modifier = Modifier.testTag("country-history-dismiss-${proposal.id}")
                                ) { Text(strings.text(UiTextImportCleanup.REMOVE_FROM_IMPORT)) }
                            }
                            val pick = editPicks[proposal.id] ?: proposal.pick()
                            StepWhenField(
                                pick = pick,
                                onPick = { next ->
                                    if (!busy() && manualAllowed) {
                                        if (countryWhen(next) == countryWhen(proposal.pick())) editPicks.remove(proposal.id)
                                        else editPicks[proposal.id] = next
                                    }
                                },
                                label = strings.text(UiTextEntity.CHECKIN_WHEN),
                                tag = "country-history-when-${proposal.id}",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy() && manualAllowed
                            )
                            OutlinedButton(
                                onClick = { saveEdit(proposal.id) },
                                enabled = proposal.id in editPicks && !busy() && manualAllowed,
                                modifier = Modifier.testTag("country-history-save-${proposal.id}")
                            ) { Text(strings.text(UiTextDiscovery.VISIT_SAVE)) }
                        }
                    }
                }
                if (selected.size >= MAX_COUNTRY_HISTORY_ENTRIES) {
                    Text(strings.text(UiTextCountryHistory.SELECTION_LIMIT, MAX_COUNTRY_HISTORY_ENTRIES),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(
                    onClick = ::confirm,
                    enabled = !busy() && manualAllowed && selected.size in 1..MAX_COUNTRY_HISTORY_ENTRIES && selected.none { it in editPicks },
                    modifier = Modifier.fillMaxWidth().heightIn(48.dp).testTag("country-history-confirm")
                ) {
                    if (confirming) CircularProgressIndicator(Modifier.heightIn(20.dp))
                    else Text(strings.text(UiTextCountryHistory.CONFIRM_SELECTED, selected.size))
                }
            }

            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("country-history-error"))
            }
            if (!loading && (progress == null || pendingLoadFailed)) {
                OutlinedButton(
                    onClick = {
                        if (!busy()) {
                            loading = true
                            scope.launch { load() }
                        }
                    },
                    enabled = !busy(),
                    modifier = Modifier.testTag("country-history-retry")
                ) { Text(strings.text(UiText.STATE_RETRY)) }
            }
            message?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("country-history-message"))
            }
        }
    }
}

private const val MAX_COUNTRY_HISTORY_ENTRIES = 250

internal fun toggleCountryHistorySelection(selected: Set<String>, id: String, checked: Boolean): Set<String> =
    when {
        !checked -> selected - id
        selected.size < MAX_COUNTRY_HISTORY_ENTRIES -> selected + id
        else -> selected
    }
