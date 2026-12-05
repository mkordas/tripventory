package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.SightCatalogItemDto

@Composable
internal fun HomeWorldCollections(api: TravelDataApi, languageTag: String) {
    var countries by remember { mutableStateOf<CountryProgressDto?>(null) }
    var sights by remember { mutableStateOf<List<SightCatalogItemDto>>(emptyList()) }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(api) {
        runCatching { api.countriesProgress() }.onSuccess { countries = it }
        runCatching { api.listTopSights() }.onSuccess { sights = it }
    }
    val visitedCountries = countries?.countries.orEmpty().filter { it.visited }.sortedBy { it.name }
    val visitedSights = sights.filter { it.visited }.sortedBy { it.rank }
    val polish = languageTag.lowercase().startsWith("pl")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (visitedCountries.isNotEmpty()) Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (polish) "Odwiedzone kraje" else "Visited countries", style = MaterialTheme.typography.titleMedium)
                    Text(visitedCountries.size.toString(), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    visitedCountries.forEach { country ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(48.dp)) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                Text(country.flagEmoji ?: "🏳️", style = MaterialTheme.typography.headlineSmall)
                            }
                            Text(country.name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (visitedSights.isNotEmpty()) Card(shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (polish) "Top 1000 atrakcji" else "Top 1000 sights", style = MaterialTheme.typography.titleMedium)
                    Text("${visitedSights.size} / 1000", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    visitedSights.forEach { sight ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp)) {
                            Box(Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                                Text(sight.rank.toString(), style = MaterialTheme.typography.titleMedium)
                            }
                            Text(sight.name, style = MaterialTheme.typography.labelSmall, maxLines = 2)
                        }
                    }
                }
                TextButton(onClick = { expanded = true }, modifier = Modifier.align(Alignment.End)) {
                    Text(if (polish) "Zobacz wszystkie" else "View all")
                }
            }
        }
    }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text(if (polish) "Odwiedzone atrakcje" else "Visited sights") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visitedSights.forEach { sight ->
                    Text("#${sight.rank}  ${sight.name}${sight.countryName?.let { " · $it" }.orEmpty()}")
                }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text(if (polish) "Zamknij" else "Close") } }
    )
}
