package io.tripventory.compose.imports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import io.tripventory.compose.achievements.drawFlightGlobe
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.AppLoad
import io.tripventory.compose.AppSessionController
import io.tripventory.compose.FlightApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextCountryHistory
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.countryprofile.HomeChoice
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.fromVisit
import io.tripventory.shared.api.CountryHistoryEntryDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only this account can resume its unfinished list. Never upload free text in a queued action. */
internal class CountryDraft(private val cache: OfflineReadCache) {
    private val accountEpoch = cache.privateReadRevocations.value.accountEpoch
    private fun accountCurrent() = accountEpoch == cache.privateReadRevocations.value.accountEpoch
    private val saved = cache.load(OfflineReadCache.KEY_COUNTRY_DRAFT, CountryHistoryEntryDto.serializer())
    var directoryRetry by mutableIntStateOf(0)
    var input by mutableStateOf(TextFieldValue(saved?.name.orEmpty()))
    var date by mutableStateOf(saved?.let { WhenPick.fromVisit(it.precision, it.startsOn, it.endsOn) } ?: WhenPick())

    var storageResult by mutableStateOf<LocalWriteResult?>(null)
        private set

    suspend fun persist(): LocalWriteResult {
        currentCoroutineContext().ensureActive()
        if (!accountCurrent()) return LocalWriteResult.Failed("account-reset").also { storageResult = it }
        val whenValue = countryWhen(date)
        val entry = CountryHistoryEntryDto(name = input.text, precision = whenValue.precision,
            startsOn = whenValue.startsOn, endsOn = whenValue.endsOn)
        val serializer = CountryHistoryEntryDto.serializer()
        storageResult = null
        val result = cancellableRunCatching {
            if (!accountCurrent()) return@cancellableRunCatching LocalWriteResult.Failed("account-reset")
            val stored = cache.save(OfflineReadCache.KEY_COUNTRY_DRAFT, serializer, entry)
            if (stored == LocalWriteResult.Stored &&
                !cache.confirmsPersisted(OfflineReadCache.KEY_COUNTRY_DRAFT, serializer, entry))
                LocalWriteResult.Failed("draft-persistence") else stored
        }.getOrElse { LocalWriteResult.Failed("draft-persistence") }
        currentCoroutineContext().ensureActive()
        val confirmed = if (accountCurrent()) result else LocalWriteResult.Failed("account-reset")
        storageResult = confirmed
        return confirmed
    }
}

// Public directory only. Never use currency, plug type, or time zone as country aliases.
internal class CountryHints(countries: List<HomeChoice>) {
    private val entries = countries.map { country ->
        country to (country.countryNames + country.iso + country.key.takeIf { it.length == 3 }.orEmpty())
            .filter(String::isNotBlank).map { it.lowercase() }.distinct()
    }
    private val exact = entries.flatMap { (country, names) -> names.map { it to country } }
        .groupBy({ it.first }, { it.second })

    fun matches(name: String) = exact[name.trim().lowercase()]?.singleOrNull()

    fun suggest(line: String): List<HomeChoice> {
        val query = line.trim().lowercase()
        if (query.isEmpty() || matches(query)?.name.equals(query, ignoreCase = true)) return emptyList()
        return entries.filter { (_, names) -> names.any { it.startsWith(query) } }
            .sortedByDescending { (country, _) -> country.name.startsWith(query, ignoreCase = true) }
            .take(4).map { it.first }
    }
}

internal fun completeCountryLine(input: TextFieldValue, name: String): TextFieldValue {
    val start = input.text.take(input.selection.start).lastIndexOf('\n') + 1
    val end = input.text.indexOf('\n', input.selection.start).let { if (it < 0) input.text.length else it }
    val suffix = input.text.substring(end).ifEmpty { "\n" }
    return TextFieldValue(input.text.take(start) + name + suffix, TextRange(start + name.length + 1))
}

@Composable
internal fun CountryMemoryHeader() {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier.fillMaxWidth().clipToBounds()
            .background(Brush.linearGradient(listOf(colors.surfaceContainerHigh, colors.background)))
            .drawBehind { drawFlightGlobe(colors.tertiary, colors.primary) }
    ) {
        val inset = when {
            maxWidth > 920.dp -> 240.dp
            maxWidth >= 440.dp -> 132.dp
            else -> 20.dp
        }
        Column(Modifier.padding(start = 20.dp, end = inset, top = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextCountryHistory.TITLE), style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = if (this@BoxWithConstraints.maxWidth < 440.dp) 96.dp else 0.dp))
            Text(strings.text(UiTextCountryHistory.HINT), style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CountryMemoryEditor(draft: CountryDraft, names: List<String>, limit: Int, countries: List<HomeChoice>) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val hints = remember(countries) { CountryHints(countries) }
    val input = draft.input
    val line = input.text.take(input.selection.start).substringAfterLast('\n') +
        input.text.substring(input.selection.start).substringBefore('\n')
    val suggestions = remember(hints, line) { hints.suggest(line) }
    val matched = remember(hints, names) {
        if (names.size <= limit) names.count { hints.matches(it) != null } else 0
    }

    OutlinedTextField(
        value = input,
        onValueChange = { draft.input = it },
        label = { Text(strings.text(UiTextCountryHistory.INPUT)) },
        placeholder = { Text(strings.text(UiTextCountryHistory.EXAMPLE)) },
        minLines = 3, maxLines = 7,
        shape = MaterialTheme.shapes.medium,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = colors.surfaceContainerLowest,
            focusedContainerColor = colors.surfaceContainerLowest,
            unfocusedBorderColor = colors.outlineVariant
        ),
        isError = names.size > limit,
        modifier = Modifier.fillMaxWidth().testTag("country-history-input")
    )
    if (names.size > limit) {
        Text(strings.text(UiTextCountryHistory.TOO_MANY, limit), color = colors.error, style = MaterialTheme.typography.bodySmall)
    } else {
        if (suggestions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                suggestions.forEach { choice ->
                    SuggestionChip(
                        onClick = {
                            focus.clearFocus(force = true)
                            draft.input = completeCountryLine(input, choice.name)
                        },
                        label = { Text(choice.name) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("country-history-hint-${choice.key}")
                    )
                }
            }
        }
        if (names.isNotEmpty() && countries.isNotEmpty()) {
            Text(strings.text(UiTextCountryHistory.PREVIEW, matched, names.size),
                color = colors.tertiary, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.testTag("country-history-preview"))
        }
    }
}

internal fun addCountryMemoriesItems(
    list: LazyListScope,
    accountNamespace: String,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    api: TravelDataApi,
    flightApi: FlightApi,
    pendingMutations: List<PendingMutation>,
    controller: AppSessionController,
    onBack: () -> Unit,
    onCountryChanged: () -> Unit,
) {
    list.item("country-memories-back") {
        val strings = LocalUiStrings.current
        TextButton(onClick = onBack, modifier = Modifier.testTag("country-memories-back")) {
            Text("‹  " + strings.text(UiTextWorld.COUNTRY_LOG))
        }
    }
    list.item("country-memories") {
        key(accountNamespace) {
            CountryHistoryImportCard(
                cache = readCache,
                outbox = offlineOutbox,
                onQueued = { send ->
                    controller.refreshPendingMutations()
                    if (send) controller.performOfflineSync()
                },
                queue = pendingMutations,
                api = api,
                flightApi = flightApi,
                onCountryChanged = {
                    onCountryChanged()
                    readCache.remove(OfflineReadCache.KEY_ON_THIS_DAY)
                    controller.launchLoads(listOf(AppLoad.DASHBOARD, AppLoad.STATISTICS))
                },
            )
        }
    }
}
