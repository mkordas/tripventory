package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.map.CountryMapPicker
import io.tripventory.compose.map.OptionalVisitDateParser
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryFlightReasonsDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

private enum class CountryPickerMode { MAP, LIST }

@Composable
internal fun WorldCountriesCard(
    api: TravelDataApi,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String = "local",
    onOpenRoadTrips: (() -> Unit)? = null,
    onOpenFlights: (() -> Unit)? = null,
    onOpenFlight: ((String) -> Unit)? = null,
    countryPrefsVersion: Int = 0,
    active: Boolean = true,
    refreshOfflineQueue: suspend () -> Unit
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val readCache = remember(accountNamespace) { OfflineReadCache(namespace = accountNamespace) }
    var progress by remember(accountNamespace) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer()))
    }
    var loading by remember(accountNamespace) { mutableStateOf(progress == null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(CountryPickerMode.MAP) }
    var query by remember { mutableStateOf("") }
    var remoteMatches by remember { mutableStateOf(emptyList<PlaceDto>()) }
    var selectedCountryId by remember { mutableStateOf<String?>(null) }
    var reasons by remember(accountNamespace) { mutableStateOf<Map<String, CountryFlightReasonsDto>>(emptyMap()) }
    androidx.compose.runtime.LaunchedEffect(accountNamespace, countryPrefsVersion, progress?.visitedCount, active) {
        if (active) reasons = runCatching { api.countryFlightReasons() }.getOrDefault(emptyList()).associateBy { it.countryId }
    }
    var visitYear by remember { mutableStateOf("") }
    var visitMonth by remember { mutableStateOf("") }
    var visitDay by remember { mutableStateOf("") }
    var showVisitDatePicker by remember { mutableStateOf(false) }
    var showVisitDates by remember { mutableStateOf(false) }
    val manualMarking = progress?.allowManualCountryMarking == true

    suspend fun reload() {
        loading = progress == null
        cancellableRunCatching { api.countriesProgress() }
            .onSuccess {
                progress = it
                readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
                message = null
            }
            .onFailure {
                if (progress == null) {
                    TerritoryNames.ensureLoaded(strings.language)
                    WorldMapData.ensureLoaded()
                    val names = TerritoryNames.allFor(strings.language)
                    if (names.isNotEmpty()) {
                        progress = CountryProgressDto(
                            visitedCount = 0,
                            categoryProgress = emptyList(),
                            countries = names.entries.sortedBy { it.value }.map { (mapKey, localizedName) ->
                                CountryItemDto(
                                    geoEntityId = "offline:$mapKey",
                                    name = localizedName,
                                    isoAlpha2 = null,
                                    isoAlpha3 = mapKey.takeIf { it.length == 3 },
                                    mapKey = mapKey,
                                    flagEmoji = null,
                                    flagAssetKey = mapKey.takeIf { it.length > 3 },
                                    mapLatitude = null,
                                    mapLongitude = null,
                                    categoryCodes = emptyList(),
                                    visited = false,
                                    lastVisitedOn = null
                                )
                            },
                            countWesternSaharaCityVisits = true
                        )
                    }
                    message = strings.text(UiText.COUNTRY_LOAD_FAILED)
                }
            }
        loading = false
    }

    LaunchedEffect(api, active, countryPrefsVersion) { if (active) reload() }
    LaunchedEffect(query, api, selectedCountryId, progress) {
        val clean = query.trim()
        val selectedName = progress?.countries?.firstOrNull { it.geoEntityId == selectedCountryId }?.name
        if (clean.length < 2 || (selectedName != null && clean.equals(selectedName, ignoreCase = true))) {
            remoteMatches = emptyList()
        } else {
            delay(250)
            runCatching { api.searchPlaces(clean, "TERRITORIAL_UNIT") }
                .onSuccess { remoteMatches = it }
                .onFailure { remoteMatches = emptyList() }
        }
    }

    val rawCountries = progress?.countries.orEmpty()
    val countries = remember(rawCountries, strings.language.code) {
        if (!TerritoryNames.isLoaded(strings.language)) rawCountries
        else rawCountries.map { item ->
            val localized = TerritoryNames.nameFor(item.mapKey, strings.language)
            if (localized != item.mapKey && localized != item.name) item.copy(name = localized) else item
        }
    }
    val selectedCountry = countries.firstOrNull { it.geoEntityId == selectedCountryId }
    val parsedVisitDate = remember(visitYear, visitMonth, visitDay) {
        OptionalVisitDateParser.parse(visitYear, visitMonth, visitDay)
    }
    val localMatches = remember(countries, query) {
        val clean = query.trim()
        if (clean.length < 2) emptyList() else countries.filter { country ->
            country.name.contains(clean, ignoreCase = true) ||
                country.mapKey.contains(clean, ignoreCase = true) ||
                country.isoAlpha2?.contains(clean, ignoreCase = true) == true ||
                country.isoAlpha3?.contains(clean, ignoreCase = true) == true
        }
    }
    val suggestions = remember(localMatches, remoteMatches, countries, selectedCountry, query) {
        if (selectedCountry != null && query.trim().equals(selectedCountry.name, ignoreCase = true)) emptyList()
        else (remoteMatches.mapNotNull { place -> countries.firstOrNull { it.geoEntityId == place.geoEntityId } } + localMatches)
            .distinctBy { it.geoEntityId }
            .take(10)
    }

    fun updatePreferences(
        includedCodes: List<String>,
        westernSaharaCityVisits: Boolean?,
        integralOverseasInSovereign: Boolean?
    ) {
        val dto = UpdateCountryCategoryPreferencesDto(
            includedCategoryCodes = includedCodes,
            countWesternSaharaCityVisits = westernSaharaCityVisits,
            countIntegralOverseasInSovereign = integralOverseasInSovereign
        )
        busy = true
        scope.launch {
            runCatching { api.updateCountryCategoryPreferences(dto) }
                .onSuccess {
                    progress = it
                    readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
                    message = null
                }
                .onFailure { error ->
                    val statusCode = (error as? ApiCallException)?.statusCode
                    val retryable = statusCode == null || statusCode == 408 || statusCode == 429 || statusCode >= 500
                    val current = progress
                    if (retryable && current != null) {
                        val nextSet = includedCodes.toSet()
                        val updatedCategories = current.categoryProgress.map { it.copy(included = it.code in nextSet) }
                        val nextVisitedCount = current.countries
                            .filter { it.visited && it.counts(nextSet) }
                            .distinctBy { it.geoEntityId }
                            .size
                        val optimistic = current.copy(
                            visitedCount = nextVisitedCount,
                            categoryProgress = updatedCategories,
                            countWesternSaharaCityVisits = westernSaharaCityVisits ?: current.countWesternSaharaCityVisits,
                            countIntegralOverseasInSovereign = integralOverseasInSovereign ?: current.countIntegralOverseasInSovereign
                        )
                        progress = optimistic
                        readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), optimistic)
                        runCatching {
                            offlineOutbox.enqueue(
                                mutationType = "COUNTRY_PREFERENCES_UPDATE",
                                payloadJson = Json.encodeToString(CountryPreferencesOfflinePayload(dto)),
                                createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                            )
                        }.onSuccess {
                            message = strings.text(UiText.VISIT_SAVED_OFFLINE)
                            refreshOfflineQueue()
                        }.onFailure {
                            message = strings.text(UiText.COUNTRY_PREFERENCES_FAILED)
                        }
                    } else {
                        message = strings.text(UiText.COUNTRY_PREFERENCES_FAILED)
                    }
                }
            busy = false
        }
    }

    fun applyOptimisticVisit(countryId: String, visitedOn: String?) {
        val current = progress ?: return
        var newlyVisited = false
        var visitedItemCategoryCodes: List<String> = emptyList()
        val updatedCountries = current.countries.map { item ->
            if (item.geoEntityId == countryId) {
                if (!item.visited) {
                    newlyVisited = true
                    visitedItemCategoryCodes = item.categoryCodes
                }
                val latestDate = listOfNotNull(item.lastVisitedOn, visitedOn).maxOrNull()
                item.copy(visited = true, lastVisitedOn = latestDate)
            } else item
        }
        val includedCodes = current.categoryProgress.filter { it.included }.mapTo(hashSetOf()) { it.code }
        val countsTowardHomeTotal = newlyVisited && (includedCodes.isEmpty() || visitedItemCategoryCodes.any { it in includedCodes })
        val updatedCategories = if (newlyVisited) {
            current.categoryProgress.map { cat ->
                if (cat.code in visitedItemCategoryCodes) cat.copy(visitedCount = cat.visitedCount + 1) else cat
            }
        } else current.categoryProgress
        val updated = current.copy(
            visitedCount = current.visitedCount + if (countsTowardHomeTotal) 1 else 0,
            categoryProgress = updatedCategories,
            countries = updatedCountries
        )
        progress = updated
        readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), updated)
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiText.COUNTRY_LOG), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (loading && progress == null) {
                Text(strings.text(UiText.WORKING), style = MaterialTheme.typography.bodyMedium)
            } else {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        (progress?.visitedCount ?: 0).toString(),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        strings.text(UiText.COUNTRY_TOTAL, progress?.visitedCount ?: 0)
                            .substringBeforeLast(":"),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                // ISO_EXPANDED is only the label of the "all four groups" switch; the four group chips carry the numbers.
                val categoryStats = progress?.categoryProgress.orEmpty().filter { it.code != "ISO_EXPANDED" }
                if (categoryStats.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        categoryStats.forEach { category ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (category.included) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                tonalElevation = 1.dp
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        strings.text(category.nameKey),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (category.included) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        "${category.visitedCount}/${category.totalCount}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (category.included) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().testTag("country-search").semantics { contentDescription = strings.text(UiText.COUNTRY_SEARCH) },
                    label = { Text(strings.text(UiText.COUNTRY_SEARCH)) },
                    singleLine = true
                )
                suggestions.forEach { item ->
                    CountrySuggestionRow(item, selected = item.geoEntityId == selectedCountryId) {
                        selectedCountryId = item.geoEntityId
                        query = item.name
                        remoteMatches = emptyList()
                    }
                }
                if (query.trim().length >= 2 && suggestions.isEmpty()) {
                    Text(strings.text(UiText.COUNTRY_SEARCH_EMPTY), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val includedCategoryCodes = remember(progress) {
                    progress?.categoryProgress.orEmpty().filter { it.included }.mapTo(hashSetOf()) { it.code }
                }
                val includeUkConstituents = "UK_CONSTITUENT_COUNTRY" in includedCategoryCodes
                val isoExpandedGroups = WorldMapData.isoExpandedGroups(includedCategoryCodes)
                val includeDisputedOverlays = includedCategoryCodes.any { it.startsWith("DE_FACTO") } || "DISPUTED_AREA" in includedCategoryCodes
                CountryMapPicker(
                    countries = countries,
                    selectedCountryId = selectedCountryId,
                    description = strings.text(UiText.COUNTRY_MAP_HELP),
                    includeUkConstituents = includeUkConstituents,
                    isoExpandedGroups = isoExpandedGroups,
                    includeDisputedOverlays = includeDisputedOverlays,
                    includedCategoryCodes = includedCategoryCodes
                ) { item ->
                    selectedCountryId = item.geoEntityId
                    query = item.name
                }

                selectedCountry?.let { country ->
                    val isCountedByCurrentDefinitions = includedCategoryCodes.isEmpty() ||
                        country.counts(includedCategoryCodes)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CountryFlag(country, Modifier.size(width = 42.dp, height = 28.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(country.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                    val suffix = listOfNotNull(country.isoAlpha2, country.isoAlpha3).joinToString(" · ")
                                    if (suffix.isNotBlank()) Text(suffix, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (country.visited) Icon(Icons.Filled.Check, contentDescription = strings.text(UiText.VISITED), tint = MaterialTheme.colorScheme.primary)
                            }
                            if (!isCountedByCurrentDefinitions) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        strings.text(UiText.COUNTRY_NOT_COUNTED_NOTE),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (country.visited) {
                                Text(
                                    strings.text(UiText.COUNTRY_ALREADY_VISITED, country.lastVisitedOn?.let { strings.date(it) } ?: strings.text(UiText.UNKNOWN_DATE)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (country.visited) CountryReasonLines(reasons[country.geoEntityId], strings, onOpenFlight)
                            if (!manualMarking) {
                                Text(
                                    strings.text(UiText.COUNTRY_DERIVED_NOTE),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("country-derived-note")
                                )
                            } else {
                                if (!showVisitDates) {
                                    TextButton(onClick = { showVisitDates = true }, modifier = Modifier.testTag("country-visit-add-date")) {
                                        Text(strings.text(UiText.COUNTRY_ADD_DATE), style = MaterialTheme.typography.labelSmall)
                                    }
                                } else {
                                    Text(
                                        strings.text(UiText.COUNTRY_VISIT_DATE_HINT),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = visitYear,
                                            onValueChange = { input ->
                                                val digits = input.filter(Char::isDigit).take(4)
                                                visitYear = digits
                                                if (digits.isEmpty()) {
                                                    visitMonth = ""
                                                    visitDay = ""
                                                }
                                            },
                                            label = { Text(strings.text(UiText.COUNTRY_VISIT_YEAR)) },
                                            modifier = Modifier.weight(1.2f).testTag("country-visit-year"),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            singleLine = true
                                        )
                                        OutlinedTextField(
                                            value = visitMonth,
                                            onValueChange = { input ->
                                                val digits = input.filter(Char::isDigit).take(2)
                                                visitMonth = digits
                                                if (digits.isEmpty()) visitDay = ""
                                            },
                                            enabled = visitYear.length == 4,
                                            label = { Text(strings.text(UiText.COUNTRY_VISIT_MONTH)) },
                                            modifier = Modifier.weight(1f).testTag("country-visit-month"),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            singleLine = true
                                        )
                                        OutlinedTextField(
                                            value = visitDay,
                                            onValueChange = { input -> visitDay = input.filter(Char::isDigit).take(2) },
                                            enabled = visitYear.length == 4 && visitMonth.isNotBlank(),
                                            label = { Text(strings.text(UiText.COUNTRY_VISIT_DAY)) },
                                            modifier = Modifier.weight(1f).testTag("country-visit-day"),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            singleLine = true
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        TextButton(onClick = {
                                            visitYear = ""
                                            visitMonth = ""
                                            visitDay = ""
                                        }) { Text(strings.text(UiText.UNKNOWN_DATE)) }
                                        IconButton(onClick = { showVisitDatePicker = true }) {
                                            Icon(Icons.Filled.DateRange, contentDescription = strings.text(UiText.COUNTRY_VISIT_DATE_HINT))
                                        }
                                    }
                                    if (showVisitDatePicker) {
                                        val visitDateValue = parsedVisitDate?.takeIf { it.precision == "EXACT_DAY" }?.startsOn.orEmpty()
                                        val selectedMillis = epochMillisFromIsoDate(visitDateValue)
                                        @OptIn(ExperimentalMaterial3Api::class)
                                        val pickerState = rememberDatePickerState(
                                            initialSelectedDateMillis = selectedMillis,
                                            initialDisplayedMonthMillis = selectedMillis
                                        )
                                        @OptIn(ExperimentalMaterial3Api::class)
                                        androidx.compose.foundation.text.selection.DisableSelection { DatePickerDialog(
                                            onDismissRequest = { showVisitDatePicker = false },
                                            confirmButton = {
                                                TextButton(onClick = {
                                                    pickerState.selectedDateMillis?.let { millis ->
                                                        val parts = isoDateFromEpochMillis(millis).split("-")
                                                        visitYear = parts.getOrNull(0).orEmpty()
                                                        visitMonth = parts.getOrNull(1).orEmpty()
                                                        visitDay = parts.getOrNull(2).orEmpty()
                                                    }
                                                    showVisitDatePicker = false
                                                }) { Text(strings.text(UiText.COMMON_OK)) }
                                            },
                                            dismissButton = {
                                                TextButton(onClick = { showVisitDatePicker = false }) {
                                                    Text(strings.text(UiText.COMMON_CANCEL))
                                                }
                                            }
                                        ) { DatePicker(state = pickerState) } }
                                    }
                                    if (parsedVisitDate == null) {
                                        Text(
                                            strings.text(UiText.COUNTRY_VISIT_DATE_INVALID),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                                val isColdOfflinePlaceholder = country.geoEntityId.startsWith("offline:")
                                if (isColdOfflinePlaceholder) {
                                    Text(
                                        strings.text(UiText.COUNTRY_OFFLINE_SYNC_NEEDED),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Button(
                                    onClick = {
                                        val dateSpec = parsedVisitDate ?: return@Button
                                        busy = true
                                        val request = CreateVisitRequestDto(
                                            geoEntityId = country.geoEntityId,
                                            precision = dateSpec.precision,
                                            startsOn = dateSpec.startsOn,
                                            endsOn = dateSpec.endsOn
                                        )
                                        scope.launch {
                                            runCatching { api.createVisit(request) }
                                                .onSuccess {
                                                    reload()
                                                    selectedCountryId = country.geoEntityId
                                                    visitYear = ""
                                                    visitMonth = ""
                                                    visitDay = ""
                                                    message = strings.text(UiText.COUNTRY_SAVED)
                                                }
                                                .onFailure { error ->
                                                    val statusCode = (error as? ApiCallException)?.statusCode
                                                    val retryable = statusCode == null || statusCode == 408 || statusCode == 429 || statusCode >= 500
                                                    if (retryable) {
                                                        runCatching {
                                                            offlineOutbox.enqueue(
                                                                mutationType = "VISIT_CREATE",
                                                                payloadJson = Json.encodeToString(VisitCreateOfflinePayload(request)),
                                                                createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                                                            )
                                                        }.onSuccess {
                                                            applyOptimisticVisit(country.geoEntityId, dateSpec.endsOn)
                                                            visitYear = ""
                                                            visitMonth = ""
                                                            visitDay = ""
                                                            message = strings.text(UiText.VISIT_SAVED_OFFLINE)
                                                            refreshOfflineQueue()
                                                        }.onFailure { message = strings.text(UiText.VISIT_OFFLINE_FAILED) }
                                                    } else message = strings.text(UiText.COUNTRY_SAVE_FAILED)
                                                }
                                            busy = false
                                        }
                                    },
                                    enabled = !busy && !isColdOfflinePlaceholder && parsedVisitDate != null,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(strings.text(if (country.visited) UiText.COUNTRY_ADD_ANOTHER else UiText.COUNTRY_MARK_VISITED))
                                }
                            }

                            if (onOpenRoadTrips != null || onOpenFlights != null) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            strings.text(UiText.COUNTRY_SUGGEST_AUTO_TITLE),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Text(
                                            strings.text(UiText.COUNTRY_SUGGEST_AUTO_BODY),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (onOpenRoadTrips != null) {
                                                OutlinedButton(
                                                    onClick = onOpenRoadTrips,
                                                    modifier = Modifier.weight(1f)
                                                ) { Text(strings.text(UiText.COUNTRY_SUGGEST_RECORD_TRIP)) }
                                            }
                                            if (onOpenFlights != null) {
                                                OutlinedButton(
                                                    onClick = onOpenFlights,
                                                    modifier = Modifier.weight(1f)
                                                ) { Text(strings.text(UiText.COUNTRY_SUGGEST_IMPORT_FLIGHTS)) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            message?.let {
                val isPositive = it == strings.text(UiText.COUNTRY_SAVED) || it == strings.text(UiText.VISIT_SAVED_OFFLINE)
                Text(it, color = if (isPositive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

}

@Composable
private fun CountrySuggestionRow(item: CountryItemDto, selected: Boolean, onClick: () -> Unit) {
    val strings = LocalUiStrings.current
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp)
            .semantics {
                contentDescription = listOfNotNull(
                    item.name,
                    strings.text(UiText.COUNTRY_FLAG, item.name),
                    if (item.visited) strings.text(UiText.VISITED) else strings.text(UiText.NOT_VISITED)
                ).joinToString(", ")
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        CountryFlag(item, Modifier.size(width = 34.dp, height = 23.dp))
        Text(item.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (item.visited) Icon(Icons.Filled.Check, contentDescription = strings.text(UiText.VISITED), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun CountryFlag(item: CountryItemDto, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val flagDescription = strings.text(UiText.COUNTRY_FLAG, item.name)
    val key = item.flagAssetKey ?: item.mapKey
    if (key in CUSTOM_FLAGS) {
        Canvas(modifier.clip(RoundedCornerShape(4.dp)).background(Color.White).semantics {
            contentDescription = flagDescription
        }) { drawCustomFlag(key) }
    } else {
        Text(
            text = item.flagEmoji ?: "🌍",
            modifier = modifier.semantics { contentDescription = flagDescription },
            fontSize = 23.sp,
            maxLines = 1
        )
    }
}

private val CUSTOM_FLAGS = setOf(
    "TRANSNISTRIA", "NORTHERN_CYPRUS", "SABA", "KOSOVO", "SOMALILAND",
    "ABKHAZIA", "SOUTH_OSSETIA", "WESTERN_SAHARA",
    "ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND",
    "BONAIRE", "SINT_EUSTATIUS", "GUERNSEY", "JERSEY", "ISLE_OF_MAN", "ALDERNEY", "SARK", "SAINT_HELENA", "NORWAY"
)

private fun DrawScope.drawCustomFlag(key: String) {
    val w = size.width
    val h = size.height
    when (key) {
        "TRANSNISTRIA" -> {
            drawRect(Color(0xFFB91C2B)); drawRect(Color(0xFF16834A), topLeft = Offset(0f, h / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            val gold = Color(0xFFFFD34D)
            // Compact hammer-and-sickle emblem in the hoist canton.
            val sickle = Path().apply {
                moveTo(w * .17f, h * .58f)
                cubicTo(w * .18f, h * .42f, w * .27f, h * .34f, w * .36f, h * .40f)
                cubicTo(w * .29f, h * .39f, w * .24f, h * .48f, w * .23f, h * .59f)
            }
            drawPath(sickle, gold, style = Stroke(width = h * .045f))
            val hammerHead = Path().apply {
                moveTo(w * .21f, h * .32f); lineTo(w * .29f, h * .25f)
                lineTo(w * .37f, h * .33f); lineTo(w * .30f, h * .40f); close()
            }
            drawPath(hammerHead, gold)
            drawLine(gold, Offset(w * .29f, h * .38f), Offset(w * .40f, h * .54f), strokeWidth = h * .045f)
            drawStar(Offset(w * .25f, h * .16f), h * .07f, gold)
        }
        "NORTHERN_CYPRUS" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCF142B), size = androidx.compose.ui.geometry.Size(w, h * .16f))
            drawRect(Color(0xFFCF142B), topLeft = Offset(0f, h * .84f), size = androidx.compose.ui.geometry.Size(w, h * .16f))
            val red = Color(0xFFCF142B)
            drawCircle(red, h * .22f, Offset(w * .42f, h * .51f))
            drawCircle(Color.White, h * .18f, Offset(w * .47f, h * .47f))
            drawStar(Offset(w * .68f, h * .5f), h * .14f, red)
        }
        "SABA" -> {
            drawRect(Color(0xFFCB2027), size = androidx.compose.ui.geometry.Size(w, h / 2))
            drawRect(Color(0xFF164B9A), topLeft = Offset(0f, h / 2), size = androidx.compose.ui.geometry.Size(w, h / 2))
            val diamond = Path().apply { moveTo(w * .5f, h * .06f); lineTo(w * .94f, h * .5f); lineTo(w * .5f, h * .94f); lineTo(w * .06f, h * .5f); close() }
            drawPath(diamond, Color.White)
            drawStar(Offset(w * .5f, h * .5f), h * .22f, Color(0xFFFFD21F))
        }
        "KOSOVO" -> {
            drawRect(Color(0xFF244AA5))
            drawPath(Path().apply { moveTo(w * .43f, h * .12f); lineTo(w * .57f, h * .12f); lineTo(w * .52f, h * .40f); lineTo(w * .65f, h * .54f); lineTo(w * .50f, h * .86f); lineTo(w * .36f, h * .57f); close() }, Color(0xFFFFD43B))
            for (i in 0..5) drawStar(Offset(w * (.19f + i * .125f), h * .27f), h * .07f, Color.White)
        }
        "SOMALILAND" -> {
            drawRect(Color(0xFF16853D), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color.White, topLeft = Offset(0f, h / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * 2 / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawStar(Offset(w * .5f, h * .5f), h * .18f, Color.Black)
        }
        "ABKHAZIA" -> {
            val green = Color(0xFF159447)
            repeat(7) { index ->
                drawRect(if (index % 2 == 0) green else Color.White,
                    topLeft = Offset(0f, h * index / 7f),
                    size = androidx.compose.ui.geometry.Size(w, h / 7f))
            }
            drawRect(Color(0xFFDA2028), size = androidx.compose.ui.geometry.Size(w * .42f, h * .48f))
            repeat(7) { index -> drawStar(Offset(w * (.07f + (index % 4) * .09f), h * (.10f + (index / 4) * .14f)), h * .035f, Color.White) }
            // Simplified open hand emblem at flag-chip scale.
            val hand = Path().apply {
                moveTo(w * .15f, h * .43f); lineTo(w * .17f, h * .31f); lineTo(w * .20f, h * .31f)
                lineTo(w * .22f, h * .43f); lineTo(w * .24f, h * .25f); lineTo(w * .28f, h * .25f)
                lineTo(w * .29f, h * .43f); lineTo(w * .32f, h * .30f); lineTo(w * .36f, h * .31f)
                lineTo(w * .35f, h * .48f); lineTo(w * .39f, h * .41f); lineTo(w * .42f, h * .43f)
                lineTo(w * .38f, h * .62f); lineTo(w * .31f, h * .70f); lineTo(w * .24f, h * .65f)
                lineTo(w * .18f, h * .55f); close()
            }
            drawPath(hand, Color.White)
        }
        "SOUTH_OSSETIA" -> {
            drawRect(Color.White, size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color(0xFFFFD83D), topLeft = Offset(0f, h / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color(0xFFFF2028), topLeft = Offset(0f, h * 2 / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
        }
        "WESTERN_SAHARA" -> {
            drawRect(Color.Black, size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color.White, topLeft = Offset(0f, h / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            drawRect(Color(0xFF087A3D), topLeft = Offset(0f, h * 2 / 3), size = androidx.compose.ui.geometry.Size(w, h / 3))
            val red = Color(0xFFCE1126)
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * .43f, h * .5f); lineTo(0f, h); close() }, red)
            drawCircle(red, h * .105f, Offset(w * .60f, h * .5f))
            drawCircle(Color.White, h * .083f, Offset(w * .63f, h * .47f))
            drawStar(Offset(w * .68f, h * .53f), h * .075f, red)
        }
        "ENGLAND" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCE1126), topLeft = Offset(w * .40f, 0f), size = androidx.compose.ui.geometry.Size(w * .20f, h))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * .38f), size = androidx.compose.ui.geometry.Size(w, h * .24f))
        }
        "SCOTLAND" -> {
            drawRect(Color(0xFF0065BD))
            val white = Color.White
            val first = Path().apply { moveTo(0f, 0f); lineTo(w * .18f, 0f); lineTo(w, h * .82f); lineTo(w, h); lineTo(w * .82f, h); lineTo(0f, h * .18f); close() }
            val second = Path().apply { moveTo(w * .82f, 0f); lineTo(w, 0f); lineTo(w, h * .18f); lineTo(w * .18f, h); lineTo(0f, h); lineTo(0f, h * .82f); close() }
            drawPath(first, white); drawPath(second, white)
        }
        "WALES" -> {
            drawRect(Color.White, size = androidx.compose.ui.geometry.Size(w, h / 2))
            drawRect(Color(0xFF16834A), topLeft = Offset(0f, h / 2), size = androidx.compose.ui.geometry.Size(w, h / 2))
            val dragon = Path().apply {
                moveTo(w * .27f, h * .72f); lineTo(w * .42f, h * .62f); lineTo(w * .38f, h * .42f)
                lineTo(w * .53f, h * .49f); lineTo(w * .62f, h * .30f); lineTo(w * .64f, h * .52f)
                lineTo(w * .78f, h * .42f); lineTo(w * .70f, h * .65f); lineTo(w * .57f, h * .74f)
                lineTo(w * .62f, h * .90f); lineTo(w * .48f, h * .79f); lineTo(w * .35f, h * .92f); close()
            }
            drawPath(dragon, Color(0xFFCE1126))
        }
        "NORTHERN_IRELAND" -> {
            // Neutral Union Flag representation: Northern Ireland has no separate current official flag.
            drawRect(Color(0xFF012169))
            val white = Color.White
            val red = Color(0xFFC8102E)
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * .12f, 0f); lineTo(w, h * .88f); lineTo(w, h); lineTo(w * .88f, h); lineTo(0f, h * .12f); close() }, white)
            drawPath(Path().apply { moveTo(w * .88f, 0f); lineTo(w, 0f); lineTo(w, h * .12f); lineTo(w * .12f, h); lineTo(0f, h); lineTo(0f, h * .88f); close() }, white)
            drawRect(white, topLeft = Offset(w * .36f, 0f), size = androidx.compose.ui.geometry.Size(w * .28f, h))
            drawRect(white, topLeft = Offset(0f, h * .34f), size = androidx.compose.ui.geometry.Size(w, h * .32f))
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * .055f, 0f); lineTo(w, h * .945f); lineTo(w, h); lineTo(w * .945f, h); lineTo(0f, h * .055f); close() }, red)
            drawPath(Path().apply { moveTo(w * .945f, 0f); lineTo(w, 0f); lineTo(w, h * .055f); lineTo(w * .055f, h); lineTo(0f, h); lineTo(0f, h * .945f); close() }, red)
            drawRect(red, topLeft = Offset(w * .43f, 0f), size = androidx.compose.ui.geometry.Size(w * .14f, h))
            drawRect(red, topLeft = Offset(0f, h * .42f), size = androidx.compose.ui.geometry.Size(w, h * .16f))
        }
        "BONAIRE" -> {
            drawRect(Color(0xFF0055A4))
            drawRect(Color(0xFFFFD500), topLeft = Offset(w * .36f, 0f), size = androidx.compose.ui.geometry.Size(w * .64f, h * .42f))
            drawPath(Path().apply { moveTo(0f, h); lineTo(w * .50f, h * .46f); lineTo(w, h); close() }, Color(0xFFFFD500))
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(w * .43f, 0f); lineTo(0f, h * .48f); close() }, Color.White)
            drawStar(Offset(w * .18f, h * .22f), h * .11f, Color(0xFFCE1126))
        }
        "SINT_EUSTATIUS" -> {
            drawRect(Color(0xFF204A87))
            val diamond = Path().apply { moveTo(w * .5f, h * .06f); lineTo(w * .95f, h * .5f); lineTo(w * .5f, h * .94f); lineTo(w * .05f, h * .5f); close() }
            drawPath(diamond, Color(0xFFCE1126))
            val inner = Path().apply { moveTo(w * .5f, h * .13f); lineTo(w * .88f, h * .5f); lineTo(w * .5f, h * .87f); lineTo(w * .12f, h * .5f); close() }
            drawPath(inner, Color.White)
            val island = Path().apply {
                moveTo(w * .21f, h * .58f); lineTo(w * .32f, h * .52f); lineTo(w * .40f, h * .55f)
                lineTo(w * .51f, h * .49f); lineTo(w * .66f, h * .54f); lineTo(w * .78f, h * .64f)
                lineTo(w * .63f, h * .68f); lineTo(w * .40f, h * .67f); close()
            }
            drawPath(island, Color(0xFF16834A))
            drawStar(Offset(w * .5f, h * .34f), h * .10f, Color(0xFFFFD21F))
        }
        "GUERNSEY" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCE1126), topLeft = Offset(w * .39f, 0f), size = androidx.compose.ui.geometry.Size(w * .22f, h))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * .36f), size = androidx.compose.ui.geometry.Size(w, h * .28f))
            drawRect(Color(0xFFFFD21F), topLeft = Offset(w * .45f, 0f), size = androidx.compose.ui.geometry.Size(w * .10f, h))
            drawRect(Color(0xFFFFD21F), topLeft = Offset(0f, h * .43f), size = androidx.compose.ui.geometry.Size(w, h * .14f))
        }
        "JERSEY" -> {
            drawRect(Color.White)
            val red = Color(0xFFCE1126)
            val saltire = Path().apply {
                moveTo(w * .43f, 0f); lineTo(w * .57f, 0f); lineTo(w, h * .43f)
                lineTo(w, h * .57f); lineTo(w * .57f, h); lineTo(w * .43f, h)
                lineTo(0f, h * .57f); lineTo(0f, h * .43f); close()
            }
            drawPath(saltire, red)
            val shield = Path().apply {
                moveTo(w * .42f, h * .31f); lineTo(w * .58f, h * .31f)
                lineTo(w * .56f, h * .55f); lineTo(w * .50f, h * .68f)
                lineTo(w * .44f, h * .55f); close()
            }
            drawPath(shield, Color(0xFFFFD21F))
            drawLine(Color(0xFFCE1126), Offset(w * .45f, h * .42f), Offset(w * .55f, h * .42f), h * .035f)
        }
        "ISLE_OF_MAN" -> {
            drawRect(Color(0xFFCE1126))
            val gold = Color(0xFFFFD21F)
            val center = Offset(w * .5f, h * .5f)
            // Compact triskelion: three stylised legs radiating from a shared centre.
            repeat(3) { index ->
                val angle = (-90.0 + index * 120.0) * (kotlin.math.PI / 180.0)
                val mid = Offset(
                    center.x + kotlin.math.cos(angle).toFloat() * w * .18f,
                    center.y + kotlin.math.sin(angle).toFloat() * h * .18f
                )
                val end = Offset(
                    center.x + kotlin.math.cos(angle).toFloat() * w * .34f,
                    center.y + kotlin.math.sin(angle).toFloat() * h * .34f
                )
                drawLine(gold, center, mid, strokeWidth = h * .11f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(gold, mid, end, strokeWidth = h * .10f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(gold, h * .075f, mid)
                drawCircle(gold, h * .055f, end)
            }
        }
        "ALDERNEY" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCE1126), topLeft = Offset(w * .40f, 0f), size = androidx.compose.ui.geometry.Size(w * .20f, h))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * .39f), size = androidx.compose.ui.geometry.Size(w, h * .22f))
            drawCircle(Color(0xFFFFD21F), h * .26f, Offset(w * .5f, h * .5f))
            drawCircle(Color(0xFF16834A), h * .205f, Offset(w * .5f, h * .5f))
            val lion = Path().apply {
                moveTo(w * .42f, h * .62f); lineTo(w * .39f, h * .47f); lineTo(w * .47f, h * .40f)
                lineTo(w * .55f, h * .45f); lineTo(w * .58f, h * .36f); lineTo(w * .64f, h * .45f)
                lineTo(w * .60f, h * .54f); lineTo(w * .54f, h * .62f); lineTo(w * .58f, h * .70f)
                lineTo(w * .48f, h * .66f); close()
            }
            drawPath(lion, Color(0xFFFFD21F))
        }
        "SARK" -> {
            drawRect(Color.White)
            drawRect(Color(0xFFCE1126), topLeft = Offset(w * .40f, 0f), size = androidx.compose.ui.geometry.Size(w * .20f, h))
            drawRect(Color(0xFFCE1126), topLeft = Offset(0f, h * .39f), size = androidx.compose.ui.geometry.Size(w, h * .22f))
            // Norman lions in the upper hoist canton, reduced to clear golden heraldic marks.
            repeat(2) { index ->
                val y = h * (.16f + index * .15f)
                val lion = Path().apply {
                    moveTo(w * .07f, y + h * .045f); lineTo(w * .14f, y); lineTo(w * .19f, y + h * .035f)
                    lineTo(w * .28f, y + h * .015f); lineTo(w * .25f, y + h * .075f)
                    lineTo(w * .20f, y + h * .09f); lineTo(w * .12f, y + h * .085f); close()
                }
                drawPath(lion, Color(0xFFFFD21F))
            }
        }
        "SAINT_HELENA" -> {
            drawRect(Color(0xFF1F3B7A))
            drawRect(Color(0xFFCE1126), size = androidx.compose.ui.geometry.Size(w * .38f, h * .45f))
            drawRect(Color.White, topLeft = Offset(w * .12f, 0f), size = androidx.compose.ui.geometry.Size(w * .12f, h * .45f))
            drawRect(Color.White, topLeft = Offset(0f, h * .15f), size = androidx.compose.ui.geometry.Size(w * .38f, h * .15f))
            drawPath(Path().apply { moveTo(w * .62f, h * .45f); lineTo(w * .83f, h * .45f); lineTo(w * .92f, h * .72f); lineTo(w * .72f, h * .90f); lineTo(w * .56f, h * .67f); close() }, Color(0xFFFFD21F))
        }
        "NORWAY" -> {
            drawRect(Color(0xFFBA0C2F))
            drawRect(Color.White, topLeft = Offset(w * .27f, 0f), size = androidx.compose.ui.geometry.Size(w * .22f, h))
            drawRect(Color.White, topLeft = Offset(0f, h * .36f), size = androidx.compose.ui.geometry.Size(w, h * .28f))
            drawRect(Color(0xFF00205B), topLeft = Offset(w * .32f, 0f), size = androidx.compose.ui.geometry.Size(w * .12f, h))
            drawRect(Color(0xFF00205B), topLeft = Offset(0f, h * .42f), size = androidx.compose.ui.geometry.Size(w, h * .16f))
        }
    }
}

private fun DrawScope.drawStar(center: Offset, radius: Float, color: Color) {
    val path = Path()
    for (index in 0 until 10) {
        val angle = (-90.0 + index * 36.0) * (kotlin.math.PI / 180.0)
        val r = if (index % 2 == 0) radius else radius * .43f
        val point = Offset(center.x + kotlin.math.cos(angle).toFloat() * r, center.y + kotlin.math.sin(angle).toFloat() * r)
        if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
    }
    path.close()
    drawPath(path, color)
}

/** "Counted because of flight LX1328 (KRK → ZRH)": every flight behind a visited country, the first few shown. */
@Composable
private fun CountryReasonLines(reasons: CountryFlightReasonsDto?, strings: UiStrings, onOpenFlight: ((String) -> Unit)?) {
    if (reasons == null) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.testTag("country-reasons")) {
        if (reasons.flights.isEmpty()) {
            Text(strings.text(UiText.COUNTRIES_REASON_OTHER), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        reasons.flights.take(3).forEach { flight ->
            val label = strings.text(UiText.COUNTRIES_REASON_FLIGHT, flight.flightNumber, "${flight.originIata.orEmpty()} → ${flight.destinationIata.orEmpty()}")
            if (onOpenFlight != null) {
                TextButton(onClick = { onOpenFlight(flight.flightId) }, modifier = Modifier.testTag("country-reason-${flight.flightId}")) {
                    Text(label, style = MaterialTheme.typography.bodySmall)
                }
            } else Text(label, style = MaterialTheme.typography.bodySmall)
        }
        if (reasons.flights.size > 3) Text(strings.text(UiText.COUNTRIES_REASON_MORE, reasons.flights.size - 3), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
