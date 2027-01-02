package io.tripventory.compose.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.rememberOneShotLocation
import io.tripventory.shared.countryprofile.TravellerSettingsDto
import io.tripventory.shared.deals.NearbyBase
import io.tripventory.shared.deals.nearbyBases
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun BaseSuggestions(
    catalogue: AirportOfflineCatalogue, settings: TravellerSettingsDto, enabled: Boolean,
    change: (TravellerSettingsDto) -> Unit,
) {
    val strings = LocalUiStrings.current
    val locate = rememberOneShotLocation()
    var locating by remember { mutableStateOf(false) }
    var nearby by remember { mutableStateOf<List<NearbyBase>?>(null) }
    var radius by remember { mutableStateOf(120) }
    var query by remember { mutableStateOf("") }
    val matches by produceState<List<io.tripventory.shared.api.AirportSnapshotEntryDto>>(emptyList(), query, catalogue) {
        value = emptyList()
        if (query.trim().length >= 2) value = cancellableRunCatching {
            catalogue.search(query.trim(), 6).filter { it.lifecycleStatus == "ACTIVE" && !it.isVaulted }
        }.getOrDefault(emptyList())
    }
    LaunchedEffect(locating) {
        if (!locating) return@LaunchedEffect
        nearby = cancellableRunCatching {
            val result = CompletableDeferred<io.tripventory.compose.OneShotLocationResult>()
            val cancel = locate { result.complete(it) }
            val sample = try { withTimeoutOrNull(12000) { result.await() }?.sample } finally { cancel() }
            if (sample == null) emptyList() else nearbyBases(catalogue.all(), sample.latitude,
                sample.longitude, sample.accuracyMeters).filterIndexed { index, base -> index < 3 || base.km <= 500 }
        }.getOrDefault(emptyList())
        locating = false
    }
    OutlinedTextField(query, { query = it.take(80) }, singleLine = true,
        label = { Text(strings.text("deals.search")) }, modifier = Modifier.fillMaxWidth().testTag("deals-airport-search"))
    TextButton(onClick = { locating = true; query = "" }, enabled = enabled && !locating,
        modifier = Modifier.testTag("deals-locate")) { Text(strings.text("deals.nearest")) }
    if (locating) LinearProgressIndicator()
    if (nearby?.isEmpty() == true) Text(strings.text("deals.noGps"))
    if (query.isBlank() && !nearby.isNullOrEmpty()) {
        Text(strings.text("deals.radius", radius))
        Slider(radius.toFloat(), { radius = it.toInt() }, valueRange = 20f..500f)
    }
    val candidates = if (query.isBlank()) nearby.orEmpty().filterIndexed { i, a -> i < 3 || a.km <= radius }
        else matches.map { NearbyBase(it, -1) }
    for ((airport, km) in candidates) {
        TextButton(onClick = {
            change(settings.copy(homeAirportIatas = settings.homeAirportIatas + airport.iataCode))
        }, enabled = enabled && settings.homeAirportIatas.size < 10 && airport.iataCode !in settings.homeAirportIatas) {
            Text(listOfNotNull(airport.iataCode, airport.cityName ?: airport.name, airport.countryName,
                if (km >= 0) "$km km" else null).joinToString(" · "))
        }
    }
}
