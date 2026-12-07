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
