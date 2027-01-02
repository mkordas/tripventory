package io.tripventory.compose.aviation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.AircraftTypeApi
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.common.LoadingState
import io.tripventory.shared.flight.AviationAlbumCategory
import io.tripventory.shared.flight.AviationAlmostComplete
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue

internal enum class AviationCollectionCategory(val routeKey: String, val labelKey: String) {
    AIRCRAFT("aircraft", UiTextAviationCollection.CAT_AIRCRAFT),
    AIRPORTS("airports", UiTextAviationCollection.CAT_AIRPORTS),
    AIRLINES("airlines", UiTextAviationCollection.CAT_AIRLINES);

    companion object {
        fun fromRoute(raw: String?): AviationCollectionCategory =
            entries.firstOrNull { it.routeKey.equals(raw, ignoreCase = true) } ?: AIRCRAFT
    }
}

/** First-class Personal Aviation Collection inside Flights (no extra primary navigation destination). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightsCollectionScreen(
    initialCategory: String?,
    airportCatalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    aircraftTypeApi: AircraftTypeApi?,
    refreshKey: Any?,
    historyAvailability: io.tripventory.compose.FlightHistoryAvailability,
    historyAllowed: Boolean,
    onOpenAircraft: (String) -> Unit,
    onOpenAirport: (String) -> Unit,
    onFilterByAirline: (String) -> Unit,
    onAddFlight: () -> Unit,
    onImportFlights: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val state = rememberAviationCollectionState(airportCatalogue, readCache, outbox, aircraftTypeApi, refreshKey, historyAvailability, historyAllowed)
    val journal = LocalJournal.current ?: remember { CollectionJournal {} }
    var category by remember(initialCategory) { mutableStateOf(AviationCollectionCategory.fromRoute(initialCategory)) }
    val selectedAlbum = state.allAlbums.firstOrNull {
        it.id == journal.album && when (it.id.category) {
            AviationAlbumCategory.AIRCRAFT -> category == AviationCollectionCategory.AIRCRAFT
            AviationAlbumCategory.AIRPORT -> category == AviationCollectionCategory.AIRPORTS
        }
    }
    val almostComplete = remember(state.aircraftAlbums, state.airportAlbums) {
        AviationAlmostComplete.rank(state.allAlbums, limit = 3)
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("flights-collection-screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (state.denied || state.historyUnavailable) {
            Text(journalText("unknown"), modifier = Modifier.testTag("aviation-history-unavailable"))
            return@Column
        }
        if (state.loading) {
            LoadingState(tag = "flights-collection-loading")
            return@Column
        }

        if (selectedAlbum != null) {
            androidx.compose.material3.TextButton(onClick = { journal.album = null }) {
                Text(strings.text(UiTextAviationCollection.PASSPORT_BACK_COLLECTION))
            }
            AviationAlbumCard(selectedAlbum, initiallyExpanded = true, onMemberClick = { member ->
                if (selectedAlbum.id.category == AviationAlbumCategory.AIRCRAFT) onOpenAircraft(member.key)
                else member.entityId?.let(onOpenAirport)
            })
            return@Column
        }
        val carrier = state.airlines.firstOrNull { category == AviationCollectionCategory.AIRLINES && it.eraKey == journal.airline }
        if (carrier != null) {
            AirlinePassport(state, carrier, journal, onOpenAirport, onOpenAircraft)
            return@Column
        }
        // Accomplishment Hero Strip: earned totals only (no demotivating global denominators)
        CollectionSummaryHero(state)
        if (state.aircraftRecords.isNotEmpty()) {
            val representative = state.aircraftRecords.filter { it.isKnownType }.minByOrNull { it.rarity?.ordinal ?: Int.MAX_VALUE }
            if (representative != null) {
                AviationStory(strings.text(UiTextAviationCollection.EXPLORE_AVIATION_TITLE),
                    strings.text(UiTextAviationCollection.AIRLINES_TYPES, state.summary.distinctKnownTypes),
                    representative.typeCode, MaterialTheme.colorScheme.primary)
            }
        }

        // Friendly empty state for 0 flights inviting first flight capture or import
        if (state.summary.totalFlights == 0) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth().testTag("flights-collection-empty"),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(strings.text(UiTextAviationCollection.EMPTY_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(strings.text(UiTextAviationCollection.EMPTY_BODY), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onAddFlight, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(strings.text(UiTextAviationCollection.EMPTY_ADD_FLIGHT))
                        }
                        OutlinedButton(onClick = onImportFlights, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(strings.text(UiTextAviationCollection.EMPTY_IMPORT))
                        }
                    }
                }
            }
        }

        // Almost Complete spotlight (excludes retired legacy albums)
        if (almostComplete.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("almost-complete-section")) {
                Text(
                    strings.text(UiTextAviationCollection.ALMOST_COMPLETE_TITLE),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val effective = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val cols = if (effective >= 840f) minOf(3, almostComplete.size) else 1
                    val spacing = 10.dp
                    val w = (maxWidth - spacing * (cols - 1)) / cols
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing), verticalArrangement = Arrangement.spacedBy(spacing)) {
                        almostComplete.forEach { item ->
                            val album = item.album
                            Surface(
                                onClick = {
                                    journal.album = album.id
                                    category = when (album.id.category) {
                                        AviationAlbumCategory.AIRCRAFT -> AviationCollectionCategory.AIRCRAFT
                                        AviationAlbumCategory.AIRPORT -> AviationCollectionCategory.AIRPORTS
                                    }
                                    journal.category = category.routeKey
                                },
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                modifier = Modifier.width(w).testTag("almost-complete-${album.id.name.lowercase()}"),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        AviationAlbumEmblem(album.id, false, Modifier.size(34.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(strings.text(album.id.titleKey), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                strings.text(UiTextAviationCollection.ALMOST_COMPLETE_REMAINING, album.remaining),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        Text(
                                            strings.text(UiTextAviationCollection.ALBUM_PROGRESS, album.done, album.total),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { album.fraction },
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        gapSize = 0.dp,
                                        drawStopIndicator = {},
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3-category selector: Aircraft | Airports | Airlines
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().testTag("collection-category-tabs"),
        ) {
            Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AviationCollectionCategory.entries.forEach { tab ->
                    val selected = tab == category
                    Surface(
                        onClick = { category = tab; journal.open(tab.routeKey) },
                        shape = RoundedCornerShape(50),
                        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else androidx.compose.ui.graphics.Color.Transparent,
                        modifier = Modifier.weight(1f).heightIn(min = 40.dp).testTag("collection-tab-${tab.routeKey}"),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        ) {
                            Text(
                                strings.text(tab.labelKey),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (category == AviationCollectionCategory.AIRCRAFT) {
            NextDiscovery(state, onOpenAircraft)
        }
        when (category) {
            AviationCollectionCategory.AIRCRAFT -> AircraftCollectionSection(state, onOpenAircraft)
            AviationCollectionCategory.AIRPORTS -> AirportCollectionSection(state, onOpenAirport)
            AviationCollectionCategory.AIRLINES -> AirlineCollectionSection(state, onFilterByAirline)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollectionSummaryHero(state: AviationCollectionState) {
    val strings = LocalUiStrings.current
    val s = state.summary
    val stats = listOf(
        Triple(s.distinctAirports, UiTextAviationCollection.STAT_AIRPORTS, TripventorySemanticColors.hub),
        Triple(s.distinctAircraftTypes, UiTextAviationCollection.STAT_AIRCRAFT, MaterialTheme.colorScheme.primary),
        Triple(s.distinctFamilies, UiTextAviationCollection.STAT_FAMILIES, MaterialTheme.colorScheme.onSurface),
        Triple(s.distinctRegistrations, UiTextAviationCollection.STAT_TAILS, MaterialTheme.colorScheme.onSurface),
        Triple(s.distinctAirlines, UiTextAviationCollection.STAT_AIRLINES, MaterialTheme.colorScheme.onSurface),
        Triple(s.completedAlbums, UiTextAviationCollection.STAT_ALBUMS, TripventorySemanticColors.achievement),
    )
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().testTag("collection-summary-hero"),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp)) {
            val effective = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val cols = if (effective >= 700f) 6 else 3
            val spacing = 10.dp
            val cellW = (maxWidth - spacing * (cols - 1)) / cols
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                stats.forEach { (value, labelKey, tint) ->
                    Column(Modifier.width(cellW), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            value.toString(),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (value > 0) tint else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            strings.text(labelKey),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
