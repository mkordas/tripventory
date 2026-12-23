package io.tripventory.compose.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException

/** One local shard per UUID prefix. Only decode drawings for the requested attraction. */
@Composable
internal fun rememberMilestoneArtwork(parentId: String): Map<String, ImageVector> {
    var artwork by remember(parentId) { mutableStateOf(emptyMap<String, ImageVector>()) }
    LaunchedEffect(parentId) {
        val id = parentId.lowercase()
        val shard = id.firstOrNull()?.takeIf { it in "0123456789abcdef" } ?: return@LaunchedEffect
        try {
            val text = readBundledResourceBytes("files/milestones/$shard.tsv").decodeToString()
            artwork = milestoneArtwork(id, text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A missing offline asset must never block the user's checklist.
            artwork = emptyMap()
        }
    }
    return artwork
}

internal fun milestoneArtwork(id: String, data: String): Map<String, ImageVector> =
    data.lineSequence().filter { it.startsWith("$id/") }.associate { row ->
        val (key, _, layers) = row.split('\t', limit = 3)
        val vector = ImageVector.Builder(
            name = key, defaultWidth = 80.dp, defaultHeight = 64.dp,
            viewportWidth = 80f, viewportHeight = 64f,
        )
        for (layer in layers.split('|')) {
            val color = Color(0xFF000000L or layer.substringBefore(':').toLong(16))
            vector.addPath(PathParser().parsePathString(layer.substringAfter(':')).toNodes(), fill = SolidColor(color))
        }
        key.substringAfter('/') to vector.build()
    }
