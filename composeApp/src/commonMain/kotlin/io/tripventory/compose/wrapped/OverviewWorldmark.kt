package io.tripventory.compose.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.domain.wrapped.AtlasRing
import io.tripventory.shared.domain.wrapped.AtlasRings
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.delay

/**
 * The small Worldmark on the Overview (TV-351). It reads the same private figures as the Wrapped Studio on this device, shows nothing
 * while they are loading, unavailable or still empty, and opens the Studio on the Worldmark template when tapped.
 */
@Composable
internal fun OverviewWorldmark(
    api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String, airportCatalogue: AirportOfflineCatalogue?,
    aircraftTypeApi: io.tripventory.compose.AircraftTypeApi?, refreshKey: Any?, localRevision: Int = 0, onOpen: () -> Unit
) {
    val strings = LocalUiStrings.current
    var rings by remember(accountNamespace) { mutableStateOf<List<AtlasRing>>(emptyList()) }
    var achievements by remember(accountNamespace, readCache) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer()))
    }
    var catalogueRevision by remember(accountNamespace) { mutableStateOf(0) }
    // Local writes reproject the emblem, but do not cause repeated network reads.
    LaunchedEffect(api, accountNamespace, readCache, aircraftTypeApi, refreshKey) {
        delay(300)
        cancellableRunCatching { api.achievements() }.getOrNull()?.let { dto ->
            readCache.save(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer(), dto)
            achievements = dto
        }
        refreshWrappedAircraftTiers(readCache, aircraftTypeApi)
        catalogueRevision++
    }
    LaunchedEffect(accountNamespace, readCache, airportCatalogue, achievements, localRevision, catalogueRevision) {
        val found = cancellableRunCatching {
            AtlasRings.of(loadWrappedInput(achievements ?: AchievementsDto(), readCache, airportCatalogue, worldmarkOnly = true))
        }.getOrNull()
        if (found != null) rings = if (AtlasRings.hasAnything(found)) found else emptyList()
    }
    if (rings.isEmpty()) return
    val title = strings.text(UiTextWrapped.WORLDMARK_OPEN)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .clickable(role = Role.Button, onClick = onOpen).semantics { contentDescription = (listOf(title) + rings.map { worldmarkRingDescription(it, strings) }).joinToString(". ") }.padding(12.dp).testTag("overview-worldmark"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Canvas(Modifier.size(64.dp).background(Color(0xFF0B1B2B), RoundedCornerShape(16.dp)).padding(4.dp).testTag("overview-worldmark-rings")) {
            drawWorldmark(rings, Offset(size.width / 2f, size.height / 2f), minOf(size.width, size.height) / 2f, 0.1f)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
            Text(strings.text(UiTextWrapped.WORLDMARK_OPEN_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
