package io.tripventory.compose.icons

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException

/** Bundled offline metadata and 80×64 vector artwork for one published Country Seal (TV-349). */
internal data class CountrySealMetadata(
    val slug: String,
    val region: String,
    val scope: String,
    val vector: ImageVector,
)

/** Visual completion state of a Country Seal tile (TV-349). */
internal enum class CountrySealTileState { COMPLETED, IN_PROGRESS, NOT_STARTED, UNAVAILABLE }

private var cachedCountrySeals: Map<String, CountrySealMetadata>? = null

/** Pure parser for `files/seals/country-seals.tsv` (`slug<TAB>region<TAB>scope<TAB>RRGGBB:path|...`). */
internal fun parseCountrySealsTsv(data: String): Map<String, CountrySealMetadata> =
    data.lineSequence()
        .map { it.trimEnd('\r') }
        .filter { it.isNotBlank() && !it.startsWith('#') }
        .associate { line ->
            val parts = line.split('\t', limit = 4)
            require(parts.size == 4) { "Invalid country seal row: $line" }
            val (slug, region, scope, layers) = parts
            val builder = ImageVector.Builder(
                name = "Tripventory.CountrySeal.$slug",
                defaultWidth = 80.dp,
                defaultHeight = 64.dp,
                viewportWidth = 80f,
                viewportHeight = 64f,
            )
            for (layer in layers.split('|')) {
                val color = Color(0xFF000000L or layer.substringBefore(':').toLong(16))
                builder.addPath(
                    pathData = PathParser().parsePathString(layer.substringAfter(':')).toNodes(),
                    fill = SolidColor(color),
                )
            }
            slug to CountrySealMetadata(slug = slug, region = region, scope = scope, vector = builder.build())
        }

/** Loads the bundled Country Seal artwork and metadata once per process. */
@Composable
internal fun rememberCountrySealCatalog(): Map<String, CountrySealMetadata> {
    var catalog by remember { mutableStateOf(cachedCountrySeals.orEmpty()) }
    LaunchedEffect(Unit) {
        if (cachedCountrySeals != null) {
            catalog = cachedCountrySeals.orEmpty()
            return@LaunchedEffect
        }
        try {
            val bytes = readBundledResourceBytes("files/seals/country-seals.tsv")
            val parsed = parseCountrySealsTsv(bytes.decodeToString())
            cachedCountrySeals = parsed
            catalog = parsed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            catalog = emptyMap()
        }
    }
    return catalog
}

/** Renders a Country Seal emblem in a rounded container, scaling crisply at 32 dp, 44–48 dp, and 64 dp. */
@Composable
internal fun CountrySealEmblem(
    metadata: CountrySealMetadata?,
    state: CountrySealTileState,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val artAlpha = when (state) {
        CountrySealTileState.COMPLETED -> 1f
        CountrySealTileState.IN_PROGRESS -> 0.69f
        CountrySealTileState.NOT_STARTED -> 0.37f
        CountrySealTileState.UNAVAILABLE -> 0.25f
    }
    val shape = RoundedCornerShape((size.value * 0.22f).coerceIn(6f, 14f).dp)
    Box(
        modifier = modifier
            .size(width = size, height = size * 0.8f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (metadata != null) {
            Image(
                imageVector = metadata.vector,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().alpha(artAlpha),
            )
        } else {
            CollectibleEmblem(
                category = CollectibleCategory.LANDMARK,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = artAlpha),
                modifier = Modifier.size(size * 0.55f),
            )
        }
    }
}
