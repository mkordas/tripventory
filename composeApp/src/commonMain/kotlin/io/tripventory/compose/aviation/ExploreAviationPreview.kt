package io.tripventory.compose.aviation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.flight.AviationAlbums

/** Compact Aviation Collections entry card inside Explore reusing the canonical AviationAlbums engine. */
@Composable
internal fun ExploreAviationPreview(
    airports: List<AirportSnapshotEntryDto>,
    visitedAirportIds: Set<String>,
    onOpenCollection: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val journal = LocalJournal.current
    val albums = remember(airports, visitedAirportIds) {
        AviationAlbums.buildAirportAlbums(airports, visitedAirportIds).take(3)
    }
    if (albums.isEmpty() || onOpenCollection == null) return

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth().testTag("explore-aviation-collections"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    strings.text(UiTextAviationCollection.EXPLORE_AVIATION_TITLE),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { journal?.open("aircraft") ?: onOpenCollection() },
                    modifier = Modifier.heightIn(min = 40.dp).testTag("explore-aviation-open"),
                ) {
                    Text(strings.text(UiTextAviationCollection.EXPLORE_AVIATION_OPEN))
                }
            }
            albums.forEach { album ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        if (journal != null) {
                            journal.open("airports")
                            journal.album = album.id
                        } else onOpenCollection()
                    }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AviationAlbumEmblem(album.id, album.isComplete, Modifier.size(34.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                strings.text(album.id.titleKey),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                strings.text(UiTextAviationCollection.ALBUM_PROGRESS, album.done, album.total),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (album.isComplete) TripventorySemanticColors.achievement else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { album.fraction },
                            color = if (album.isComplete) TripventorySemanticColors.achievement else MaterialTheme.colorScheme.primary,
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
