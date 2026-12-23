package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.ui.state.ToggleableState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.countries.CountryCategoryCodes
import io.tripventory.compose.countries.CountryCategorySelection
import io.tripventory.shared.api.CountryCategoryProgressDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlin.time.Clock
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

private data class ExpansionOption(
    val code: String,
    val indented: Boolean = false,
    val deFacto: Boolean = false
)

private val EXPANSION_TREE = listOf(
    ExpansionOption(code = CountryCategoryCodes.UN_OBSERVER_STATE),
    ExpansionOption(code = CountryCategoryCodes.DE_FACTO_KOSOVO, indented = true, deFacto = true),
    ExpansionOption(code = CountryCategoryCodes.DE_FACTO_NORTHERN_CYPRUS, indented = true),
    ExpansionOption(code = CountryCategoryCodes.DE_FACTO_CAUCASUS, indented = true),
    ExpansionOption(code = CountryCategoryCodes.DE_FACTO_TAIWAN, indented = true),
    ExpansionOption(code = CountryCategoryCodes.DE_FACTO_TRANSNISTRIA, indented = true),
    ExpansionOption(code = CountryCategoryCodes.DE_FACTO_SOMALILAND, indented = true),
    ExpansionOption(code = CountryCategoryCodes.ISO_3166_1_ENTITY),
    ExpansionOption(code = CountryCategoryCodes.ISO_EXPANDED, indented = true),
    ExpansionOption(code = CountryCategoryCodes.UK_CONSTITUENT_COUNTRY)
)

/** The ISO Expanded groups that the single "ISO Expanded" row switches together (+7) or one by one (the + button). */
private val ISO_EXPANDED_GROUP_CODES = listOf("ISO_EXPANDED_BQ", "ISO_EXPANDED_GG", "ISO_EXPANDED_SH", "ISO_EXPANDED_SJ")

/** Keeps only selectable tree codes and always adds the UN member base category. */
internal fun normalizedPreferenceCodes(includedCodes: List<String>): List<String> {
    val allowedTreeCodes = EXPANSION_TREE.mapTo(hashSetOf()) { it.code } + ISO_EXPANDED_GROUP_CODES + CountryCategoryCodes.UN_MEMBER_STATE
    return (includedCodes.filter { it in allowedTreeCodes } + CountryCategoryCodes.UN_MEMBER_STATE).distinct()
}

/** Optimistic progress shown while [dto] is queued offline; fields [dto] leaves null keep their current value. */
internal fun CountryProgressDto.withPendingPreferences(
    normalizedCodes: List<String>,
    dto: UpdateCountryCategoryPreferencesDto
): CountryProgressDto {
    val nextSet = normalizedCodes.toSet()
    val updatedCategories = categoryProgress.map { it.copy(included = it.code in nextSet) }
    val nextVisitedCount = countries
        .filter { it.visited && it.counts(nextSet) }
        .distinctBy { it.geoEntityId }
        .size
    return copy(
        visitedCount = nextVisitedCount,
        categoryProgress = updatedCategories,
        countWesternSaharaCityVisits = dto.countWesternSaharaCityVisits ?: countWesternSaharaCityVisits,
        countIntegralOverseasInSovereign = dto.countIntegralOverseasInSovereign ?: countIntegralOverseasInSovereign,
        transitThresholdMinutes = dto.transitThresholdMinutes ?: transitThresholdMinutes,
        allowManualCountryMarking = dto.allowManualCountryMarking ?: allowManualCountryMarking
    )
}

/** Canonical count of countries in the user's currently selected counting universe. */
internal fun CountryProgressDto.countingUniverseCount(): Int {
    val activeCodes = CountryCategorySelection.fromProgress(this).includedCodes + CountryCategoryCodes.UN_MEMBER_STATE
    return countries.count { it.counts(activeCodes) }
        .takeIf { it > 0 } ?: 193
}

/**
 * Non-overlapping, additive country-counting tree rendered inside User Options.
 * UN member states (193) are always included as the base; each toggle adds a distinct set
 * of additional territories and shows the exact live delta (+N).
 */
@Composable
internal fun CountryCountingPreferencesSection(
    api: TravelDataApi,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    refreshOfflineQueue: suspend () -> Unit,
    onPreferencesUpdated: () -> Unit
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val readCache = rememberOfflineReadCache(accountNamespace)
    var progress by remember(accountNamespace) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer()))
    }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(api, accountNamespace) {
        cancellableRunCatching { api.countriesProgress() }
            .onSuccess {
                progress = it
                readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
            }
    }

    fun updatePreferences(
        includedCodes: List<String>,
        westernSaharaCityVisits: Boolean?,
        integralOverseasInSovereign: Boolean?,
        transitMinutes: Int? = null,
        allowManual: Boolean? = null
    ) {
        val normalizedCodes = normalizedPreferenceCodes(includedCodes)
        val dto = UpdateCountryCategoryPreferencesDto(
            includedCategoryCodes = normalizedCodes,
            countWesternSaharaCityVisits = westernSaharaCityVisits,
            countIntegralOverseasInSovereign = integralOverseasInSovereign,
            transitThresholdMinutes = transitMinutes,
            allowManualCountryMarking = allowManual
        )
        busy = true
        scope.launch {
            runCatching { api.updateCountryCategoryPreferences(dto) }
                .onSuccess {
                    progress = it
                    readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
                    statusMessage = null
                    onPreferencesUpdated()
                }
                .onFailure { error ->
                    val retryable = isRetryableForOffline(error)
                    val current = progress
                    if (retryable && current != null) {
                        val optimistic = current.withPendingPreferences(normalizedCodes, dto)
                        progress = optimistic
                        readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), optimistic)
                        runCatching {
                            offlineOutbox.enqueue(
                                mutationType = "COUNTRY_PREFERENCES_UPDATE",
                                payloadJson = Json.encodeToString(CountryPreferencesOfflinePayload(dto)),
                                createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                            )
                        }.onSuccess {
                            statusMessage = strings.text(UiTextWorld.VISIT_SAVED_OFFLINE)
                            refreshOfflineQueue()
                            onPreferencesUpdated()
                        }.onFailure {
                            statusMessage = strings.text(UiTextWorld.COUNTRY_PREFERENCES_FAILED)
                        }
                    } else {
                        statusMessage = strings.text(UiTextWorld.COUNTRY_PREFERENCES_FAILED)
                    }
                }
            busy = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        val current = progress
        if (current == null) {
            Text(strings.text(UiText.WORKING), style = MaterialTheme.typography.bodySmall)
        } else {
            val byCode = current.categoryProgress.associateBy { it.code }
            val activeCodes = remember(current) {
                CountryCategorySelection.fromProgress(current).includedCodes + CountryCategoryCodes.UN_MEMBER_STATE
            }
            val totalTargetCount = remember(current, activeCodes) {
                current.countries.count { item -> item.categoryCodes.any { it in activeCodes } }
            }
            val baseCategory = byCode[CountryCategoryCodes.UN_MEMBER_STATE]

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    strings.text(UiTextWorld.COUNTRY_DEFINITIONS),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        "${current.visitedCount} / $totalTargetCount",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if (baseCategory != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(strings.text(baseCategory.nameKey), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text(strings.text(baseCategory.descriptionKey), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            "${baseCategory.visitedCount}/${baseCategory.totalCount}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            EXPANSION_TREE.forEach { node ->
                if (node.code == "ISO_EXPANDED") {
                    IsoExpandedBlock(
                        progress = current,
                        activeCodes = activeCodes,
                        busy = busy,
                        onChange = { codes ->
                            updatePreferences(
                                includedCodes = codes.toList(),
                                westernSaharaCityVisits = current.countWesternSaharaCityVisits,
                                integralOverseasInSovereign = current.countIntegralOverseasInSovereign
                            )
                        }
                    )
                    return@forEach
                }
                val category: CountryCategoryProgressDto = byCode[node.code] ?: return@forEach
                val otherCodes = activeCodes - node.code
                val addedNames = remember(current, node.code, otherCodes) {
                    current.countries
                        .filter { item -> node.code in item.categoryCodes && item.categoryCodes.none { it in otherCodes } }
                        .map { it.name }
                }
                val removedNames = remember(current, node.code, otherCodes) {
                    current.countries
                        .filter { item -> node.code in item.replacedByCategories && item.categoryCodes.any { it in otherCodes } }
                        .map { it.name }
                }
                val deltaCount = addedNames.size - removedNames.size
                if (node.deFacto) {
                    Text(
                        strings.text(UiTextWorld.COUNTRY_DE_FACTO_SECTION),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = if (node.indented) 24.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = category.included,
                        onCheckedChange = { checked ->
                            val next = (activeCodes.let { if (checked) it + node.code else it - node.code } + CountryCategoryCodes.UN_MEMBER_STATE)
                                .toList()
                            updatePreferences(
                                includedCodes = next,
                                westernSaharaCityVisits = current.countWesternSaharaCityVisits,
                                integralOverseasInSovereign = current.countIntegralOverseasInSovereign
                            )
                        },
                        enabled = !busy
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(strings.text(category.nameKey), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        Text(strings.text(category.descriptionKey), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (addedNames.isNotEmpty()) {
                            Text(
                                strings.text(UiText.SETTINGS_RULE_ADDS, addedNames.joinToString(", ")),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (removedNames.isNotEmpty()) {
                            val removed = removedNames.joinToString(", ")
                            Text(
                                strings.text(UiText.SETTINGS_RULE_REMOVES, removed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                strings.text(UiText.SETTINGS_RULE_REPLACES_NOTE, removed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        if (deltaCount >= 0) "+$deltaCount" else "$deltaCount",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (category.included) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = current.countIntegralOverseasInSovereign,
                    onCheckedChange = { checked ->
                        updatePreferences(
                            includedCodes = activeCodes.toList(),
                            westernSaharaCityVisits = current.countWesternSaharaCityVisits,
                            integralOverseasInSovereign = checked
                        )
                    },
                    enabled = !busy
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(strings.text(UiTextWorld.COUNTRY_INTEGRAL_OVERSEAS_RULE), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    Text(strings.text(UiTextWorld.COUNTRY_INTEGRAL_OVERSEAS_RULE_DESC), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = current.countWesternSaharaCityVisits,
                    onCheckedChange = { checked ->
                        updatePreferences(
                            includedCodes = activeCodes.toList(),
                            westernSaharaCityVisits = checked,
                            integralOverseasInSovereign = current.countIntegralOverseasInSovereign
                        )
                    },
                    enabled = !busy
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(strings.text(UiTextWorld.COUNTRY_WESTERN_SAHARA_CITY_RULE), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    Text(strings.text(UiTextWorld.COUNTRY_WESTERN_SAHARA_CITY_RULE_DESC), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(strings.text(UiText.SETTINGS_TRANSIT_TITLE), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    Text(strings.text(UiText.SETTINGS_TRANSIT_DESC), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(
                    onClick = { updatePreferences(activeCodes.toList(), current.countWesternSaharaCityVisits, current.countIntegralOverseasInSovereign, transitMinutes = (current.transitThresholdMinutes - 30).coerceAtLeast(30)) },
                    enabled = !busy && current.transitThresholdMinutes > 30,
                    modifier = Modifier.semantics { contentDescription = strings.text(UiText.SETTINGS_TRANSIT_LESS) }
                ) { Text("−") }
                Text(
                    "${current.transitThresholdMinutes / 60}:${(current.transitThresholdMinutes % 60).toString().padStart(2, '0')} h",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("transit-threshold-value")
                )
                TextButton(
                    onClick = { updatePreferences(activeCodes.toList(), current.countWesternSaharaCityVisits, current.countIntegralOverseasInSovereign, transitMinutes = (current.transitThresholdMinutes + 30).coerceAtMost(1440)) },
                    enabled = !busy && current.transitThresholdMinutes < 1440,
                    modifier = Modifier.semantics { contentDescription = strings.text(UiText.SETTINGS_TRANSIT_MORE) }
                ) { Text("+") }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = current.allowManualCountryMarking,
                    onCheckedChange = { checked ->
                        updatePreferences(activeCodes.toList(), current.countWesternSaharaCityVisits, current.countIntegralOverseasInSovereign, allowManual = checked)
                    },
                    enabled = !busy
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(strings.text(UiText.SETTINGS_MANUAL_MARKING_TITLE), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    Text(strings.text(UiText.SETTINGS_MANUAL_MARKING_DESC), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        statusMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Entries the given categories add minus the entries they replace, judged against all other switched-on categories. */
private fun categoryDelta(progress: CountryProgressDto, codes: Set<String>, activeCodes: Set<String>): Pair<List<String>, List<String>> {
    val others = activeCodes - codes
    val added = progress.countries
        .filter { item -> item.categoryCodes.any { it in codes } && item.categoryCodes.none { it in others } }
        .map { it.name }
    val removed = progress.countries
        .filter { item -> item.replacedByCategories.any { it in codes } && item.categoryCodes.any { it in others } }
        .map { it.name }
    return added to removed
}

/**
 * ISO Expanded as one row: ticking it splits all four composite ISO entries (BQ, GG, SH, SJ; +7 together); the + button
 * opens one row per group to split only some of them.
 */
@Composable
private fun IsoExpandedBlock(
    progress: CountryProgressDto,
    activeCodes: Set<String>,
    busy: Boolean,
    onChange: (Set<String>) -> Unit
) {
    val strings = LocalUiStrings.current
    var open by remember { mutableStateOf(false) }
    val groups = ISO_EXPANDED_GROUP_CODES
    val on = groups.count { it in activeCodes }
    val state = when (on) {
        0 -> ToggleableState.Off
        groups.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    val all = groups.toSet()
    val (allAdded, allRemoved) = categoryDelta(progress, all, activeCodes)
    val total = allAdded.size - allRemoved.size
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp).testTag("country-iso-expanded"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TriStateCheckbox(
            state = state,
            onClick = { onChange(if (state == ToggleableState.On) activeCodes - all else activeCodes + all) },
            enabled = !busy,
            modifier = Modifier.testTag("country-iso-expanded-all")
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(strings.text(UiTextWorld.COUNTRY_CATEGORY_ISO_EXPANDED), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            Text(strings.text(UiTextWorld.COUNTRY_CATEGORY_ISO_EXPANDED_DESC), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = { open = !open }, modifier = Modifier.testTag("country-iso-expanded-toggle").semantics {
            contentDescription = strings.text(if (open) UiTextWorld.COUNTRY_ISO_EXPANDED_CLOSE else UiTextWorld.COUNTRY_ISO_EXPANDED_OPEN)
        }) { Text(if (open) "−" else "+", style = MaterialTheme.typography.titleMedium) }
        Text(
            if (total >= 0) "+$total" else "$total",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (state != ToggleableState.Off) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (open) {
        val byCode = progress.categoryProgress.associateBy { it.code }
        groups.forEach { code ->
            val category = byCode[code] ?: return@forEach
            val (added, removed) = categoryDelta(progress, setOf(code), activeCodes)
            val delta = added.size - removed.size
            Row(
                Modifier.fillMaxWidth().padding(start = 56.dp).testTag("country-$code"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = code in activeCodes,
                    onCheckedChange = { checked -> onChange(if (checked) activeCodes + code else activeCodes - code) },
                    enabled = !busy
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(strings.text(category.nameKey), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    Text(strings.text(category.descriptionKey), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (added.isNotEmpty()) Text(strings.text(UiText.SETTINGS_RULE_ADDS, added.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (removed.isNotEmpty()) Text(strings.text(UiText.SETTINGS_RULE_REMOVES, removed.joinToString(", ")), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Text(
                    if (delta >= 0) "+$delta" else "$delta",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (code in activeCodes) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
