package io.tripventory.compose.globe

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.cancellableRunCatching
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.decodeToImageBitmap

/** `manifest.json` beside the pictures on the server. [types] are ICAO designators, [kinds] are names of [GlobeTravellerKind]. */
@Serializable
internal data class GlobeCraftManifest(val version: Int, val sprites: Map<String, Entry>, val types: Map<String, String>, val kinds: Map<String, String>) {
    /** @param units how many lengths of the craft one side of the square picture covers. @param dp size of the craft in the film. */
    @Serializable
    data class Entry(val file: String, val units: Float, val dp: Float)

    /** A recorded type wins; anything else gets the picture of its rough class. */
    fun key(kind: GlobeTravellerKind, type: String?): String? = (type?.let { types[it] } ?: kinds[kind.name])?.takeIf { it in sprites }
}

/** One craft from above, nose up. Each level has half the size of the one before, so a small craft on a phone does not shimmer. */
internal class GlobeSprite(image: ImageBitmap, val units: Float, val dp: Float) {
    private val levels: List<ImageBitmap> = generateSequence(image) { if (it.width > SMALLEST) half(it) else null }.toList()

    /** The smallest level that still has a pixel for each of the [pixels] on the screen. */
    fun level(pixels: Float): ImageBitmap = levels.lastOrNull { it.width >= pixels } ?: levels.first()

    private companion object {
        const val SMALLEST = 64

        fun half(from: ImageBitmap): ImageBitmap = ImageBitmap(from.width / 2, from.height / 2).also { to ->
            Canvas(to).drawImageRect(from, dstSize = IntSize(to.width, to.height), paint = Paint().apply { filterQuality = FilterQuality.Low })
        }
    }
}

/** Pictures of the vehicles of one film. Everything that is missing falls back to the drawn silhouettes. */
internal class GlobeCraft(private val manifest: GlobeCraftManifest, private val sprites: Map<String, GlobeSprite>) {
    fun of(kind: GlobeTravellerKind, type: String?): GlobeSprite? = manifest.key(kind, type)?.let(sprites::get)

    companion object {
        const val MANIFEST = "manifest.json"
        private const val VERSION = 1
        private const val MAX_BYTES = 200_000
        private val FILE = Regex("[a-z0-9]{1,16}-[0-9a-f]{12}\\.webp")
        private val json = Json { ignoreUnknownKeys = true }

        /** Loads only the pictures for [wanted]. [read] returns null for anything it cannot get. */
        suspend fun load(wanted: Set<Pair<GlobeTravellerKind, String?>>, read: suspend (String) -> ByteArray?): GlobeCraft? = cancellableRunCatching {
            val manifest = json.decodeFromString(GlobeCraftManifest.serializer(), (read(MANIFEST) ?: return null).decodeToString())
            if (manifest.version != VERSION) return null
            val sprites = wanted.mapNotNull { (kind, type) -> manifest.key(kind, type) }.distinct().mapNotNull { key ->
                val entry = manifest.sprites.getValue(key)
                if (!FILE.matches(entry.file) || entry.units !in 1f..2f || entry.dp !in 16f..80f) return@mapNotNull null
                val image = cancellableRunCatching { read(entry.file)?.takeIf { it.size <= MAX_BYTES }?.decodeToImageBitmap() }.getOrNull() ?: return@mapNotNull null
                if (image.width == image.height && image.width in 64..512) key to GlobeSprite(image, entry.units, entry.dp) else null
            }.toMap()
            GlobeCraft(manifest, sprites).takeIf { sprites.isNotEmpty() }
        }.getOrNull()
    }
}
