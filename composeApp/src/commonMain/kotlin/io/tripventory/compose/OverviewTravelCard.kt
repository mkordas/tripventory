package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.achievements.AchievementsLogic
import io.tripventory.compose.achievements.VaultDomain
import io.tripventory.compose.achievements.VaultEntry
import io.tripventory.compose.countries.CountryCategorySelection
import io.tripventory.compose.map.CountryMapPicker
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.timeline.LogbookApi
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.offline.airports.AirportSetProgress
import io.tripventory.shared.offline.airports.AirportWorldSet
import io.tripventory.shared.offline.airports.AirportWorldSets
import io.tripventory.shared.offline.airports.RarestVisitedAirports
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import kotlin.time.Clock
import kotlinx.serialization.json.Json
import kotlinx.coroutines.launch

/**
 * The Overview's one travel card: the world-explored banner, the figures as tiles (all time or one year), the months chart, the
 * flag collection (rarest first) and one interactive map with the flights of the chosen period. Selecting a country on the map
 * shows what it is and how to record a visit properly (flights and trips); marking by hand stays a small secondary action when
 * the profile allows it. Everything is cached, so the card also works offline.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OverviewTravelCard(
    api: TravelDataApi,
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    accountNamespace: String,
    year: Int?,
    onYearSelected: (Int?) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFlights: () -> Unit,
    onOpenTrips: () -> Unit,
    refreshKey: Any? = null,
    /** Bumped whenever the user changes the country definition in the settings, so the map, figures and lists follow at once. */
    countryPrefsVersion: Int = 0,
    /** Called after a quick change of the country definition made from a country card, so other screens refresh too. */
    onCountryPreferencesChanged: () -> Unit = {},
    /** Source of the Era scrubber's years (the Life Logbook's dated eras); null falls back to the years the figures report. */
    logbook: LogbookApi? = null,
    /** Store for per-account secondary Overview section visibility switches (TV-245). */
    sectionPrefsStore: OverviewSectionPrefsStore? = null
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val prefsStore = sectionPrefsStore ?: remember { OverviewSectionPrefsStore() }
    var sectionPrefs by remember(accountNamespace, prefsStore) { mutableStateOf(prefsStore.load(accountNamespace)) }
    fun toggleSection(section: OverviewSection) {
        val updated = sectionPrefs.toggled(section)
        sectionPrefs = updated
        prefsStore.save(accountNamespace, updated)
    }
    var years by remember(accountNamespace) { mutableStateOf<List<Int>>(emptyList()) }
    var eraYears by remember(accountNamespace) { mutableStateOf<List<Int>>(emptyList()) }
    // Era scrubber position: cumulative "up to the end of this year", only in the all-time view; null is all time itself.
    var through by remember(accountNamespace, year) { mutableStateOf<Int?>(null) }
    // Figures of another period are never shown for the chosen one: the state restarts from this period's cache on a period change.
    var stats by remember(accountNamespace, year, through) { mutableStateOf<OverviewStatsDto?>(readCache.load(statsKey(year, through), OverviewStatsDto.serializer())) }
    var progress by remember(readCache) { mutableStateOf(readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())) }
    var reload by remember { mutableIntStateOf(0) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var marking by remember { mutableStateOf(false) }
    var showUnvisited by remember { mutableStateOf(false) }
    var rarestAirport by remember { mutableStateOf<AirportSnapshotEntryDto?>(null) }
    var airportSets by remember(accountNamespace) { mutableStateOf<List<AirportSetProgress>>(emptyList()) }
    LaunchedEffect(catalogue, readCache, outbox, refreshKey) {
        val airports = catalogue.all()
        val visitedIds = loadVisitedAirportIds(airports, readCache, outbox)
        rarestAirport = RarestVisitedAirports.top(airports, visitedIds, limit = 1).firstOrNull()
        airportSets = AirportWorldSets.progress(airports, visitedIds).filter { it.total > 0 }
    }
    var vault by remember(accountNamespace) { mutableStateOf<Map<VaultDomain, List<VaultEntry>>?>(null) }
    var vaultLoaded by remember(accountNamespace) { mutableStateOf(false) }
    LaunchedEffect(api, accountNamespace, refreshKey, reload, sectionPrefs.showRarityVaultPreview) {
        if (!sectionPrefs.showRarityVaultPreview) return@LaunchedEffect
        val dto = cancellableRunCatching { api.achievements() }.getOrNull()
        if (dto != null) {
            vault = AchievementsLogic.vault(dto.families)
        }
        vaultLoaded = true
    }
    // Rarity tiers switched on in the flag legend; they narrow the flags, the map and its flight lines together.
    var activeTiers by remember(accountNamespace) { mutableStateOf(emptySet<CountryRarity>()) }

    // The settings save the new definition into the cache first, so the map and the unvisited list switch immediately; the
    // fetches below then bring the server's figures (counted countries, percentage, flags) up to date.
    LaunchedEffect(countryPrefsVersion) {
        if (countryPrefsVersion > 0) readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())?.let { progress = it }
    }
    LaunchedEffect(api, accountNamespace, year, through, refreshKey, reload, countryPrefsVersion) {
        val zone = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        val fresh = cancellableRunCatching { api.overviewStats(year, zone, through) }.getOrNull()
        if (fresh != null) {
            stats = fresh
            cache(readCache, year, through, fresh)
            if (fresh.availableYears.isNotEmpty()) years = fresh.availableYears
        } else {
            stats = readCache.load(statsKey(year, through), OverviewStatsDto.serializer()) ?: stats?.takeIf { it.year == year && it.through == through }
        }
    }
    LaunchedEffect(logbook, accountNamespace, refreshKey) {
        val eras = logbook?.let { cancellableRunCatching { it.eras() }.getOrNull() } ?: return@LaunchedEffect
        eraYears = eras.map { it.year }
    }
    val eraStops = remember(eraYears, years) { EraStops.of(eraYears, years) }
    // A refresh can drop the chosen year from the stops; the scrubber then goes back to all time instead of disagreeing with the figures.
    LaunchedEffect(eraStops) { through?.let { if (eraStops.years.isNotEmpty() && it !in eraStops.years) through = null } }
    LaunchedEffect(api, readCache, refreshKey, reload, countryPrefsVersion) {
        cancellableRunCatching { api.countriesProgress() }.getOrNull()?.let {
            progress = it
            readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
        }
    }

    // Only the flights of the chosen year are drawn, like the figures above them.
    val routes = rememberFlightRouteMap(catalogue, readCache, outbox, refreshKey, year, through)
    val selection = remember(progress) { CountryCategorySelection.fromProgress(progress) }
    val current = stats
    // In a single-year (or Era) view the map highlights the countries of that period, not everything ever visited.
    val mapCountries = remember(progress, current, year, through) {
        val all = progress?.countries.orEmpty()
        if (year == null && through == null) all
        // While a period's figures load (or offline without a copy), nothing is shown as visited rather than every visit ever.
        else if (current == null) all.map { it.copy(visited = false) }
        else {
            val names = current.countries.mapTo(hashSetOf()) { it.name }
            val isos = current.countries.mapNotNullTo(hashSetOf()) { it.isoAlpha2 }
            all.map { it.copy(visited = it.name in names || (it.isoAlpha2 != null && it.isoAlpha2 in isos)) }
        }
    }
    // A tier switched on earlier may have no country in the chosen period; it is then not shown in the legend and must not
    // keep emptying the shelf and the map, so only tiers that exist in this period filter.
    val benchmarks = remember(progress) { progress?.countries?.let { CountryBenchmarks.of(it) } }
    var definitionBusy by remember { mutableStateOf(false) }
    var definitionFailed by remember { mutableStateOf(false) }
    // Splitting a group (Svalbard and Jan Mayen) removes the joined entry and merging removes the parts, so the open card moves to the entry that now exists.
    fun reselectAfter(action: DefinitionAction, updated: CountryProgressDto) {
        val (composite, units) = WorldMapData.ISO_EXPANDED_GROUPS[action.group ?: return] ?: return
        val target = if (action.kind == DefinitionAction.Kind.SPLIT) units.first() else composite
        updated.countries.firstOrNull { it.mapKey == target }?.let { selectedId = it.geoEntityId }
    }
    fun markVisited(geoEntityId: String, year: Int?) {
        marking = true
        scope.launch {
            val request = if (year == null) CreateVisitRequestDto(geoEntityId = geoEntityId, precision = "UNKNOWN")
            else CreateVisitRequestDto(geoEntityId = geoEntityId, precision = "YEAR", startsOn = "$year-01-01", endsOn = "$year-12-31")
            runCatching { api.createVisit(request) }
            marking = false
            reload++
        }
    }
    fun applyDefinition(action: DefinitionAction) {
        val before = progress ?: return
        val next = normalizedPreferenceCodes(action.apply(selection.includedCodes).toList())
        val request = UpdateCountryCategoryPreferencesDto(includedCategoryCodes = next)
        definitionBusy = true
        definitionFailed = false
        scope.launch {
            runCatching { api.updateCountryCategoryPreferences(request) }
                .onSuccess {
                    progress = it
                    readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
                    reselectAfter(action, it)
                    onCountryPreferencesChanged()
                }
                .onFailure { error ->
                    if (isRetryableForOffline(error)) {
                        // Offline: show the new definition at once and send it when the connection returns, like the settings do.
                        val optimistic = before.withPendingPreferences(next, request)
                        progress = optimistic
                        reselectAfter(action, optimistic)
                        readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), optimistic)
                        runCatching {
                            outbox.enqueue(
                                mutationType = "COUNTRY_PREFERENCES_UPDATE",
                                payloadJson = Json.encodeToString(CountryPreferencesOfflinePayload(request)),
                                createdAtEpochMillis = Clock.System.now().toEpochMilliseconds()
                            )
                        }.onSuccess { onCountryPreferencesChanged() }.onFailure { definitionFailed = true }
                    } else definitionFailed = true
                }
            definitionBusy = false
        }
    }
    val presentTiers = remember(current) { current?.countries.orEmpty().mapNotNullTo(hashSetOf()) { CountryRarity.of(it.annualVisitors) } }
    val tiers = remember(activeTiers, presentTiers) { activeTiers.filterTo(hashSetOf()) { it in presentTiers } }
    val shownCountries = remember(mapCountries, tiers) { withRarityFilter(mapCountries, tiers) }
    val shownRoutes = remember(routes, tiers, current) { withRarityFilter(routes, tiers, airportsOfTiers(current?.countries.orEmpty(), tiers)) }
    // Only countries the current country definition counts (and draws) are still missing; the others are not part of the 195.
    val unvisited = remember(mapCountries, selection) {
        mapCountries.distinctBy { it.geoEntityId }.filter {
            !it.visited && selection.isCounted(it) &&
                WorldMapData.isVisibleKey(it.mapKey, selection.includeUkConstituents, false, selection.includeDisputedOverlays, selection.isoExpandedGroups)
        }
    }
    val allTimeById = remember(progress) { progress?.countries.orEmpty().associateBy { it.geoEntityId } }
    val selected: CountryItemDto? = mapCountries.firstOrNull { it.geoEntityId == selectedId }
    val manualMarking = progress?.allowManualCountryMarking == true

    CompositionLocalProvider(LocalCountryBenchmarks provides benchmarks) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().testTag("overview-stats")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(strings.text(UiTextWorld.OVERVIEW_STATS_TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = year == null,
                    onClick = { onYearSelected(null) },
                    label = { Text(strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME)) },
                    modifier = Modifier.testTag("overview-stats-year-all")
                )
                years.forEach { y ->
                    FilterChip(
                        selected = year == y,
                        onClick = { onYearSelected(y) },
                        label = { Text(y.toString()) },
                        modifier = Modifier.testTag("overview-stats-year-$y")
                    )
                }
            }
            if (year == null) OverviewEraScrubber(eraStops, through, onThroughChange = { through = it; selectedId = null })
            CountryMapPicker(
                countries = shownCountries,
                selectedCountryId = selectedId,
                description = strings.text(UiTextWorld.GM_TITLE),
                selection = selection,
                flightRoutes = shownRoutes?.takeIf { it.routes.isNotEmpty() },
                onSelect = { selectedId = it.geoEntityId }
            )
            if (current != null) FlagCollection(current.countries, tiers, onActiveTiersChange = { activeTiers = it; selectedId = null }, selectedId = selectedId, onSelect = { selectedId = it })
            selected?.let { selectedCountry ->
                // In a single-year (or Era) view a country can be grey because it was visited in another year, not because it never was.
                val allTime = allTimeById[selectedCountry.geoEntityId]
                val period = year ?: through
                val inOtherYear = period != null && !selectedCountry.visited && allTime?.visited == true
                val country = if (inOtherYear) selectedCountry.copy(lastVisitedOn = allTime?.lastVisitedOn) else selectedCountry
                CountryInfoCard(
                    country = country,
                    notVisitedInYear = if (inOtherYear) period else null,
                    eraView = through != null,
                    visits = current?.countries?.firstOrNull { it.geoEntityId == selectedCountry.geoEntityId }?.visits ?: 1,
                    dependentOf = selectedCountry.dependentOfIso?.let { iso -> progress?.countries?.firstOrNull { it.isoAlpha2 == iso }?.name },
                    definition = progress?.let { p ->
                        val included = selection.includedCodes
                        val everyone = p.countries.distinctBy { it.geoEntityId }
                        CountryDefinitionUi(
                            counted = selection.isCounted(selectedCountry),
                            actions = definitionActions(selectedCountry, included).map { action ->
                                // Which countries the change would add to (or take off) the list, so the user knows what they are switching.
                                val after = action.apply(included)
                                val affected = when (action.kind) {
                                    DefinitionAction.Kind.INCLUDE -> everyone.filter { !it.counts(included) && it.counts(after) }
                                    DefinitionAction.Kind.EXCLUDE -> everyone.filter { it.counts(included) && !it.counts(after) }
                                    else -> emptyList()
                                }.map { it.name }.distinct().sorted()
                                val label = strings.definitionLabel(action, p)
                                // A change that only touches this very country needs no list.
                                DefinitionOption(action, if (action.kind == DefinitionAction.Kind.INCLUDE && affected.isNotEmpty()) "$label (+${affected.size})" else label, affected.takeUnless { it == listOf(selectedCountry.name) }.orEmpty())
                            },
                            busy = definitionBusy, failed = definitionFailed, onApply = ::applyDefinition
                        )
                    },
                    actions = CountryCardActions.Record(
                        onAddFlight = onOpenFlights,
                        onAddTrip = onOpenTrips,
                        onMarkVisited = { markYear -> markVisited(country.geoEntityId, markYear) },
                        marking = marking,
                        manualAllowed = manualMarking,
                        onAllowManualAndMark = {
                            scope.launch {
                                // Allow marking by hand once; the explaining dialog then never shows again.
                                val request = UpdateCountryCategoryPreferencesDto(
                                    includedCategoryCodes = normalizedPreferenceCodes(selection.includedCodes.toList()), allowManualCountryMarking = true
                                )
                                runCatching { api.updateCountryCategoryPreferences(request) }.onSuccess {
                                    progress = it
                                    readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
                                    onCountryPreferencesChanged()
                                    markVisited(country.geoEntityId, null)
                                }
                            }
                        }
                    ),
                    onClose = { selectedId = null }
                )
            }
            if (current != null) {
                WorldHero(current, onOpenUnvisited = { showUnvisited = true })
                OverviewStatTiles(current, rarestAirport = rarestAirport)
            }
            OverviewSectionSwitches(prefs = sectionPrefs, onToggle = ::toggleSection)
            if (sectionPrefs.showActiveWorldSets) {
                OverviewActiveWorldSetsBand(airportSets)
            }
            if (sectionPrefs.showRarityVaultPreview) {
                OverviewRarityVaultPreviewBand(vault = vault, loaded = vaultLoaded)
            }
            if (current != null && sectionPrefs.showMonthlyChart && (current.monthly.isNotEmpty() || current.flights == 0)) {
                // Figures cached by an older version have no months yet; the chart waits for the refresh instead of claiming no flights.
                OverviewMonthlyChart(current.monthly, year)
            }
        }
    }
    if (showUnvisited) UnvisitedCountriesDialog(unvisited, onClose = { showUnvisited = false })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverviewSectionSwitches(
    prefs: OverviewSectionPrefs,
    onToggle: (OverviewSection) -> Unit
) {
    val strings = LocalUiStrings.current
    Column(
        modifier = Modifier.fillMaxWidth().testTag("overview-section-switches"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            strings.text(UiTextWorld.OVERVIEW_SECTIONS_LABEL),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OverviewSection.entries.forEach { section ->
                FilterChip(
                    selected = prefs.isVisible(section),
                    onClick = { onToggle(section) },
                    label = { Text(strings.text(section.labelKey)) },
                    modifier = Modifier.testTag(section.toggleTestTag)
                )
            }
        }
    }
}

@Composable
private fun OverviewActiveWorldSetsBand(sets: List<AirportSetProgress>) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().testTag(OverviewSection.ACTIVE_WORLD_SETS.bandTestTag)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                strings.text(UiTextWorld.OVERVIEW_SECTION_WORLD_SETS),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (sets.isEmpty()) {
                Text(
                    strings.text(UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                sets.forEach { set ->
                    Row(
                        Modifier.fillMaxWidth().testTag("overview-world-set-${set.set.name.lowercase()}"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            strings.text(set.set.overviewTitleKey()),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            strings.text(UiTextAviation.SETS_PROGRESS, set.done, set.total),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}

private fun AirportWorldSet.overviewTitleKey(): String = when (this) {
    AirportWorldSet.MEGA_HUBS -> UiTextAviation.SET_MEGA_HUBS
    AirportWorldSet.EXTREME_APPROACHES_STOL -> UiTextAviation.SET_EXTREME
    AirportWorldSet.POLAR_RUNWAYS -> UiTextAviation.SET_POLAR
    AirportWorldSet.VAULTED_LEGENDS -> UiTextAviation.SET_VAULTED
}

@Composable
private fun OverviewRarityVaultPreviewBand(
    vault: Map<VaultDomain, List<VaultEntry>>?,
    loaded: Boolean
) {
    val strings = LocalUiStrings.current
    val highlights = remember(vault) {
        VaultDomain.entries.flatMap { domain -> vault?.get(domain).orEmpty() }
            .sortedByDescending { it.tier.ordinal }
            .take(5)
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().testTag(OverviewSection.RARITY_VAULT_PREVIEW.bandTestTag)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                strings.text(UiTextWorld.OVERVIEW_SECTION_RARITY_VAULT),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            when {
                !loaded -> Text(
                    strings.text(UiTextAchievements.LOADING),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                vault == null -> Text(
                    strings.text(UiTextWorld.OVERVIEW_RARITY_VAULT_UNAVAILABLE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                highlights.isEmpty() -> Text(
                    strings.text(UiTextAchievements.VAULT_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                else -> highlights.forEach { entry ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RarityBadge(entry.tier)
                        Text(strings.text(entry.family.titleKey), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        if (entry.vaulted) {
                            Text(strings.text(UiTextAchievements.VAULTED), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

private fun statsKey(year: Int?, through: Int? = null) =
    if (through != null) "overview_stats_through_$through" else "overview_stats_${year ?: "all"}"

private fun cache(readCache: OfflineReadCache, year: Int?, through: Int?, stats: OverviewStatsDto) =
    readCache.save(statsKey(year, through), OverviewStatsDto.serializer(), stats)
