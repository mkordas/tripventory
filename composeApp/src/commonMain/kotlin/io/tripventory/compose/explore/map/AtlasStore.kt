package io.tripventory.compose.explore.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlin.math.floor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

/** What one frame of the atlas is made of. */
internal class AtlasPlan(
    /** Land and sea in one picture; also the stand-in while sharper tiles load. */
    val world: AtlasKind,
    /** Separate sea and land, cut along the vector coast. */
    val near: Boolean,
    val lines: AtlasKind?,
    val points: Boolean,
) {
    fun kinds(): List<AtlasKind> = buildList {
        if (near) { add(AtlasKind.SEA); add(AtlasKind.LAND) } else add(world)
        lines?.let(::add)
        if (points) add(AtlasKind.POINTS)
    }

    companion object {
        private val WORLDS = listOf(AtlasKind.WORLD_1, AtlasKind.WORLD_2, AtlasKind.WORLD_4, AtlasKind.WORLD_8)

        /**
         * @param covered another opaque basemap hides the atlas: keep only a coarse picture for its gaps.
         */
        fun of(zoom: Double, density: Float, worldPx: Double, covered: Boolean): AtlasPlan {
            if (covered) return AtlasPlan(AtlasKind.WORLD_2, near = false, lines = null, points = false)
            // A dense screen hides a picture stretched about two times; a desktop monitor does not.
            val stretch = (0.65 + 0.4 * density).coerceIn(1.05, 1.85)
            val world = WORLDS.firstOrNull { worldPx <= it.grid * ATLAS_PICTURE_PX * stretch } ?: AtlasKind.WORLD_8
            val near = worldPx > 8 * ATLAS_PICTURE_PX * stretch * 1.2
            val lines = if (near) AtlasKind.LINES_NEAR else if (zoom >= 2.0) AtlasKind.LINES_FAR else null
            return AtlasPlan(world, near, lines, points = zoom >= 3.4)
        }
    }
}

internal const val ATLAS_PICTURE_PX: Int = 1024

/** Tiles of [kind] in view, each with the world copy it stands in. */
internal fun visibleAtlasTiles(camera: MapCameraState, kind: AtlasKind, widthPx: Float, heightPx: Float): List<Pair<AtlasKey, Int>> {
    val world = camera.worldSizePx
    if (world <= 0.0 || widthPx <= 0f || heightPx <= 0f) return emptyList()
    val side = world / kind.grid
    val left = MapCameraState.lonToMercatorX(camera.center.lon) * world - widthPx / 2.0
    val top = MapCameraState.latToMercatorY(camera.center.lat) * world - heightPx / 2.0
    val rows = floor(top / side).toInt().coerceAtLeast(0)..floor((top + heightPx) / side).toInt().coerceAtMost(kind.grid - 1)
    val columns = floor(left / side).toInt()..floor((left + widthPx) / side).toInt()
    return rows.flatMap { row ->
        columns.map { column -> AtlasKey(kind, column.mod(kind.grid), row) to column.floorDiv(kind.grid) }
    }
}

/**
 * Reads and keeps the tiles of the bundled atlas. Nothing here touches the network. Pictures share the memory budget of all
 * maps; lines and points are small and the last [KEPT_DRAWINGS] stay.
 */
@Stable
internal class AtlasStore(
    scope: CoroutineScope,
    private val read: suspend (String) -> ByteArray = { readBundledResourceBytes("files/atlas/$it") },
    private val budget: ImageBudget = mapImages,
) {
    private val loads = VisibleLoads<AtlasKey>(scope)
    private val permits = Semaphore(2)
    private var wanted: Set<AtlasKey> = emptySet()
    private val pictures = ImageLru<AtlasKey, ImageBitmap>(budget, Long.MAX_VALUE, { 0L }, { it in wanted }) { version++ }
    private val lines = LinkedHashMap<AtlasKey, List<AtlasShape>>()
    private val points = LinkedHashMap<AtlasKey, AtlasPoints>()

    /** Files that were read but make no sense. One that could not be fetched is not here: in a browser the network comes back. */
    private val broken = HashSet<String>()
    private var index: Set<String>? = null

    var labels: List<AtlasLabel> = emptyList()
        private set
    var waters: List<AtlasWater> = emptyList()
        private set

    /** Changes whenever there is something new to draw. */
    var version: Int by mutableIntStateOf(0)
        private set

    fun picture(key: AtlasKey): ImageBitmap? = pictures[key]
    fun lines(key: AtlasKey): List<AtlasShape>? = lines[key]
    fun points(key: AtlasKey): AtlasPoints? = points[key]

    /** True for a picture the atlas does not have, such as land in the middle of an ocean. */
    fun absent(key: AtlasKey): Boolean = index?.let { key.path !in it } ?: false

    suspend fun request(keys: Collection<AtlasKey>) {
        val known = index ?: try {
            read("index.txt").decodeToString().lineSequence().filter { it.isNotBlank() }.toSet().also { index = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return // The flat drawing of the countries stays.
        }
        wanted = keys.filterTo(LinkedHashSet()) { it.path in known }
        loads.retain(wanted)
        for (key in wanted) if (key.path !in broken && !ready(key)) loads.start(key) { load(key) }
    }

    suspend fun loadLabels() {
        if (labels.isEmpty()) optional("vector/labels.bin") { decodeAtlasLabels(it) }?.let { labels = it; version++ }
    }

    suspend fun loadWaters() {
        if (waters.isEmpty()) optional("vector/waters.bin") { decodeAtlasWaters(it) }?.let { waters = it; version++ }
    }

    private fun ready(key: AtlasKey) = when {
        key.kind.picture -> pictures[key] != null
        key.kind == AtlasKind.POINTS -> key in points
        else -> key in lines
    }

    private suspend fun load(key: AtlasKey) = permits.withPermit {
        when {
            key.kind.picture -> optional(key.path) { it.decodeToImageBitmap() }?.let { image ->
                pictures.decode(key, image.width.toLong() * image.height * 4) { image }
            }
            key.kind == AtlasKind.POINTS -> optional(key.path, ::decodeAtlasPoints)?.let { points.keep(key, it) }
            else -> optional(key.path, ::decodeAtlasLines)?.let { lines.keep(key, it) }
        }
        Unit
    }

    private suspend fun <T> optional(path: String, decode: (ByteArray) -> T): T? {
        val bytes = orNull { read(path) } ?: return null
        return orNull { withContext(Dispatchers.Default) { decode(bytes) } }.also { if (it == null) broken += path }
    }

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }

    private fun <T> LinkedHashMap<AtlasKey, T>.keep(key: AtlasKey, value: T) {
        remove(key)
        put(key, value)
        if (size > KEPT_DRAWINGS) keys.firstOrNull { it !in wanted }?.let(::remove)
        version++
    }

    fun close() {
        wanted = emptySet()
        loads.retain(wanted)
        pictures.clear()
    }

    private companion object {
        const val KEPT_DRAWINGS = 24
    }
}
