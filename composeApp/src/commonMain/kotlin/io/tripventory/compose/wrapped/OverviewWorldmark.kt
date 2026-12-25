package io.tripventory.compose.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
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
 * The small Worldmark on the Overview (TV-351). Local history renders immediately, independently of network refreshes.
 * It shows nothing when no travel evidence is available and opens the Studio on the Worldmark template when tapped.
 */
@Composable
internal fun OverviewWorldmark(
    api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String, airportCatalogue: AirportOfflineCatalogue?,
    aircraftTypeApi: io.tripventory.compose.AircraftTypeApi?, refreshKey: Any?, localRevision: Int = 0, showLabel: Boolean = false, onOpen: () -> Unit
) {
    val strings = LocalUiStrings.current
    var rings by remember(accountNamespace) { mutableStateOf<List<AtlasRing>>(emptyList()) }
    var achievements by remember(accountNamespace, readCache) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer()))
    }
    var catalogueRevision by remember(accountNamespace) { mutableStateOf(0) }
    // Local writes reproject the emblem, but do not cause repeated network reads.
    LaunchedEffect(api, accountNamespace, readCache, aircraftTypeApi, refreshKey, strings.language) {
        delay(300)
        cancellableRunCatching { api.achievements() }.getOrNull()?.let { dto ->
            readCache.save(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer(), dto.copy(checklistLanguage = strings.language.code))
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
    val focus = LocalFocusManager.current
    val labeled = showLabel && LocalDensity.current.fontScale <= 1.3f
    Row(
        modifier = Modifier.clip(RoundedCornerShape(28.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = strings.text(UiTextWrapped.WORLDMARK_OPEN_HINT),
                onClick = { focus.clearFocus(force = true); onOpen() }
            )
            .semantics {
                contentDescription = (listOf(title) + rings.map { worldmarkRingDescription(it, strings) }).joinToString(". ")
            }
            .testTag("overview-worldmark"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (labeled) {
            Text(
                title,
                modifier = Modifier.padding(start = 12.dp).widthIn(max = 160.dp),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
        Box(
            Modifier.size(72.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(62.dp).testTag("overview-worldmark-rings")) {
                drawWorldmark(
                    rings, Offset(size.width / 2f, size.height / 2f), minOf(size.width, size.height) / 2f,
                    scale = 0.75f * density, trackAlpha = 0.46f
                )
            }
        }
    }
}
