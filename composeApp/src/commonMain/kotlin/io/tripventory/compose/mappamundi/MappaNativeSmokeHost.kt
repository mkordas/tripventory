package io.tripventory.compose.mappamundi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.mappamundi.MappaMundiTotals

/**
 * Synthetic, local-only 200% typography fixture for native simulator/instrumentation tests.
 * No account, storage, route, or provider access. Mirrors MobileVectorPlaybackSmokeHost:
 * Android invokes it from the test APK; the iOS launch flag is available only in Debug.
 * The actual native density is retained; the shared Compose font scale is fixed to 2.
 */
@Composable
fun MappaNativeSmokeHost() {
    val polish = UiLanguages.fromTag("pl")
    val nativeDensity = LocalDensity.current.density
    var world by remember { mutableStateOf<MappaWorld?>(null) }
    LaunchedEffect(Unit) {
        UiStrings.ensureLoaded(polish)
        world = projectWorld(WorldMapData.ensureLoaded())
    }
    val fixture = remember {
        listOf(
            OverviewStatsCountryDto(name = "Italy", isoAlpha2 = "IT", isoAlpha3 = "ITA", mapKey = "ITA",
                annualVisitors = 40_000_000, mappa = MappaMundiTotals(3, 3, 3, 13, 3, 2006, "EU")),
            OverviewStatsCountryDto(name = "Japan", isoAlpha2 = "JP", isoAlpha3 = "JPN", mapKey = "JPN",
                annualVisitors = 25_000_000, mappa = MappaMundiTotals(2, 2, 2, 9, 2, 2012, "AS")),
            OverviewStatsCountryDto(name = "Canada", isoAlpha2 = "CA", isoAlpha3 = "CAN", mapKey = "CAN",
                annualVisitors = 22_000_000, mappa = MappaMundiTotals(1, 1, 1, 5, 1, 2020, "NA")),
        )
    }
    TripventoryTheme {
        CompositionLocalProvider(LocalUiStrings provides UiStrings(polish), LocalDensity provides Density(nativeDensity, 2f)) {
            Surface(Modifier.fillMaxSize().testTag("mappa-native-smoke-host"), color = MaterialTheme.colorScheme.background) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("mappa-native-smoke-scroll")
                    .verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    world?.let { MappaContent(fixture, it) }
                }
            }
        }
    }
}
