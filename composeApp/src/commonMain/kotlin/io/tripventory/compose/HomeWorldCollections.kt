package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.catalog.TopSightDefinition
import io.tripventory.shared.catalog.TopSightsCatalog

@Composable
internal fun HomeWorldCollections(
    api: TravelDataApi,
    languageTag: String,
    accountNamespace: String = "local",
    refreshKey: Int = 0
) {
    val strings = LocalUiStrings.current
    var countries by remember(accountNamespace) { mutableStateOf<CountryProgressDto?>(null) }
    var sightsProgress by remember(accountNamespace) { mutableStateOf<TopSightsProgressDto?>(null) }
    var loading by remember(accountNamespace) { mutableStateOf(true) }
    var loadError by remember(accountNamespace) { mutableStateOf(false) }
    var retryTick by remember(accountNamespace) { mutableIntStateOf(0) }
    var expanded by remember(accountNamespace) { mutableStateOf(false) }
    var showVisitedOnly by remember(accountNamespace) { mutableStateOf(false) }

    LaunchedEffect(api, accountNamespace, languageTag, refreshKey, retryTick) {
        loading = true
        val countriesResult = runCatching { api.countriesProgress() }
        val sightsResult = runCatching { api.topSightsProgress() }
        countriesResult.onSuccess { countries = it }
        sightsResult.onSuccess { sightsProgress = it }
        loadError = countriesResult.isFailure || sightsResult.isFailure
        loading = false
    }

    val currentCountries = countries
    val visitedCountries = remember(currentCountries) {
        if (currentCountries == null) emptyList()
        else {
            val includedCodes = currentCountries.categoryProgress
                .filter { it.included }
                .mapTo(hashSetOf()) { it.code }
            currentCountries.countries
                .filter { country ->
                    country.visited && (includedCodes.isEmpty() || country.categoryCodes.any { it in includedCodes })
                }
                .sortedBy { it.name }
        }
    }

    val allSights = remember { TopSightsCatalog.entries.sortedBy { it.rank } }
    val visitedIds = remember(sightsProgress) { sightsProgress?.visitedGeoEntityIds?.toSet().orEmpty() }
    val visitedSights = remember(allSights, visitedIds) {
        allSights.filter { it.geoEntityId in visitedIds }
    }
    val totalCatalogCount = sightsProgress?.totalCount ?: allSights.size

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        if (loadError) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.text(UiText.HOME_COLLECTIONS_ERROR),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { retryTick++ }) {
                        Text(strings.text(UiText.DASHBOARD_RETRY))
                    }
                }
            }
        }

        if (visitedCountries.isNotEmpty() && currentCountries != null) {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.text(UiText.HOME_VISITED_COUNTRIES_TITLE), style = MaterialTheme.typography.titleMedium)
                        Text(
                            currentCountries.visitedCount.toString(),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        visitedCountries.forEach { country ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(64.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                CountryFlag(country, Modifier.size(width = 36.dp, height = 24.dp))
                                Text(
                                    country.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.text(UiText.HOME_TOP_SIGHTS_TITLE), style = MaterialTheme.typography.titleMedium)
                    Text(
                        strings.text(UiText.HOME_SIGHTS_PROGRESS, visitedSights.size.toString(), totalCatalogCount.toString()),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("home-sights-progress")
                    )
                }

                if (visitedSights.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        visitedSights.forEach { sight ->
                            val sightName = TopSightsCatalog.localizedName(sight, languageTag)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(84.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("#${sight.rank}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                }
                                Text(
                                    sightName,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else if (!loading) {
                    Text(
                        strings.text(UiText.HOME_SIGHTS_EMPTY, totalCatalogCount.toString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = { expanded = true },
                        modifier = Modifier.testTag("home-sights-browse-all")
                    ) {
                        Text(strings.text(UiText.HOME_SIGHTS_BROWSE_ALL))
                    }
                }
            }
        }
    }

    if (expanded) {
        val visibleSights = if (showVisitedOnly) visitedSights else allSights
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text(strings.text(UiText.HOME_SIGHTS_DIALOG_TITLE)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !showVisitedOnly,
                            onClick = { showVisitedOnly = false },
                            label = { Text(strings.text(UiText.HOME_SIGHTS_FILTER_ALL)) }
                        )
                        FilterChip(
                            selected = showVisitedOnly,
                            onClick = { showVisitedOnly = true },
                            label = { Text(strings.text(UiText.HOME_SIGHTS_FILTER_VISITED)) }
                        )
                    }
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        visibleSights.forEach { sight ->
                            SightCatalogDialogRow(
                                sight = sight,
                                visited = sight.geoEntityId in visitedIds,
                                languageTag = languageTag,
                                strings = strings
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { expanded = false }) {
                    Text(strings.text(UiText.COUNTRY_CLOSE))
                }
            }
        )
    }
}

@Composable
private fun SightCatalogDialogRow(
    sight: TopSightDefinition,
    visited: Boolean,
    languageTag: String,
    strings: UiStrings
) {
    val name = TopSightsCatalog.localizedName(sight, languageTag)
    val countryLabel = TopSightsCatalog.localizedCountryLabel(sight, languageTag)
    val description = TopSightsCatalog.localizedDescription(sight, languageTag)
    val categoryLabel = when (sight.categoryCode) {
        "NATURAL" -> strings.text(UiText.HOME_SIGHTS_CATEGORY_NATURAL)
        else -> strings.text(UiText.HOME_SIGHTS_CATEGORY_CULTURAL)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "#${sight.rank} · $name",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (visited) {
                    Spacer(Modifier.width(8.dp))
                    Text("✓", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }
            val meta = listOfNotNull(countryLabel, categoryLabel).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (description.isNotBlank()) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
