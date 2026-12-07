package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.CountryMapPicker
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlin.coroutines.cancellation.CancellationException

/**
 * The one global map on the Overview: visited countries and every flight flown, together. It works offline from the cached
 * country progress, cached and queued flights and the on-device airport copy. Flights are drawn as great-circle arcs.
 */
@Composable
internal fun GlobalTravelMapCard(
    api: TravelDataApi,
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    strings: UiStrings,
    refreshKey: Any? = null
) {
    var progress by remember(readCache) { mutableStateOf(readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())) }
    LaunchedEffect(api, readCache) {
        try {
            api.countriesProgress().also {
                progress = it
                readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), it)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Offline or signed out: keep showing the cached progress.
        }
    }
    val routes = rememberFlightRouteMap(catalogue, readCache, outbox, refreshKey)
    val included = remember(progress) { progress?.categoryProgress.orEmpty().filter { it.included }.mapTo(hashSetOf()) { it.code } }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("global-travel-map"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiText.GM_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiText.GM_INTRO), style = MaterialTheme.typography.bodySmall)
            CountryMapPicker(
                countries = progress?.countries.orEmpty(),
                selectedCountryId = null,
                description = strings.text(UiText.GM_TITLE),
                includeUkConstituents = "UK_CONSTITUENT_COUNTRY" in included,
                includeIsoExpanded = "ISO_EXPANDED" in included,
                includeDisputedOverlays = included.any { it.startsWith("DE_FACTO") } || "DISPUTED_AREA" in included,
                includedCategoryCodes = included,
                flightRoutes = routes?.takeIf { it.routes.isNotEmpty() },
                onSelect = {}
            )
            Text(strings.text(UiText.FM_LEGEND), style = MaterialTheme.typography.bodySmall)
        }
    }
}
