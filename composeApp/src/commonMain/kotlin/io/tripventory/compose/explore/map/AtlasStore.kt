package io.tripventory.compose.explore.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.io.IOException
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
internal fun visibleAtlasTiles(camera: MapCameraState, kind: AtlasKind, widthPx: Float, heightPx: Float): List<Pair<AtlasKey, Int>> =
    AtlasFrame(camera, widthPx, heightPx).tiles(kind)

internal fun visibleAtlasTiles(world: Double, left: Double, top: Double, kind: AtlasKind, widthPx: Float, heightPx: Float): List<Pair<AtlasKey, Int>> {
    if (world <= 0.0 || widthPx <= 0f || heightPx <= 0f) return emptyList()
    val side = world / kind.grid
    val rows = floor(top / side).toInt().coerceAtLeast(0)..floor((top + heightPx) / side).toInt().coerceAtMost(kind.grid - 1)
    val columns = floor(left / side).toInt()..floor((left + widthPx) / side).toInt()
    return rows.flatMap { row ->
        columns.map { column -> AtlasKey(kind, column.mod(kind.grid), row) to column.floorDiv(kind.grid) }
    }
}

/** Tiles to paint from. */
internal interface AtlasTiles {
    fun picture(key: AtlasKey): ImageBitmap?
    fun lines(key: AtlasKey): List<AtlasShape>?

    /** True for a picture the atlas does not have, such as land in the middle of an ocean. */
    fun absent(key: AtlasKey): Boolean
}

internal class AtlasSnapshot(
    private var pictures: Map<AtlasKey, ImageBitmap>,
    private var drawings: Map<AtlasKey, List<AtlasShape>>,
    private val missing: Set<AtlasKey>,
    private val leases: List<() -> Unit>,
) : AtlasTiles {
    override fun picture(key: AtlasKey) = pictures[key]
    override fun lines(key: AtlasKey) = drawings[key]
    override fun absent(key: AtlasKey) = key in missing
    fun close() {
        pictures = emptyMap()
        drawings = emptyMap()
        leases.forEach { it() }
    }
}

/**
 * Reads and keeps bundled atlas tiles (same-origin resource fetches on web, never a provider). Pictures share the memory budget of all
 * maps; lines and points are small and the last [KEPT_DRAWINGS] stay.
 */
@Stable
internal class AtlasStore(
    scope: CoroutineScope,
    private val read: suspend (String) -> ByteArray = { readBundledResourceBytes("files/atlas/$it") },
    private val budget: ImageBudget = mapImages,
    private val needsNetwork: Boolean = bundledFilesNeedNetwork,
    private val online: () -> Boolean = { !OfflineMode.disconnected.value },
) : AtlasTiles {
    /** Without a connection a browser can only fail, and it reports every failure. */
    val reachable: Boolean get() = !needsNetwork || online()

    /** Files as they came over the network, so places seen before can be painted again without a connection. */
    private val fetched = LinkedHashMap<String, ByteArray>()

    private suspend fun file(path: String): ByteArray {
        if (!needsNetwork) return read(path)
        val bytes = fetched.remove(path) ?: if (reachable) read(path) else throw IOException("Browser offline")
        if (bytes.size <= FETCHED_BYTES) {
            fetched[path] = bytes
            while (fetched.values.sumOf { it.size } > FETCHED_BYTES) fetched.remove(fetched.keys.first())
        }
        return bytes
    }

    private val loads = VisibleLoads<AtlasKey>(scope)
    private val permits = Semaphore(2)
    private var wanted: Set<AtlasKey> = emptySet()
    private val pictures = ImageLru<AtlasKey, ImageBitmap>(budget, Long.MAX_VALUE, { 0L }, { it in wanted }) { version++ }
    private val lines = LinkedHashMap<AtlasKey, List<AtlasShape>>()
    private val points = LinkedHashMap<AtlasKey, AtlasPoints>()

    /** Files that were read but make no sense. One that could not be fetched is not here: in a browser the network comes back. */
    private val broken = HashSet<String>()

    /** Tiles that did not come. They are left alone until [retry], or the map would ask for them without end. */
    private val missed = HashSet<AtlasKey>()
    private var index: Set<String>? = null

    var labels: List<AtlasLabel> = emptyList()
        private set
    var waters: List<AtlasWater> by mutableStateOf(emptyList())
        private set

    /** Changes whenever there is something new to draw. */
    var version: Int by mutableIntStateOf(0)
        private set

    /** The whole world in one picture stands in for everything else, so no other picture may push it out. */
    private var base: ImageBitmap? = null
    private var baseHeld: ImageBudget.Reservation? = null
    val painted: Boolean get() = base != null

    /** Reserve capacity for the painted sheet and base world before requesting detailed pictures.
     * Each source picture is conservatively budgeted for the generator's largest dimension. */
    val sheetLimit: Long = (budget.limit / 4).coerceAtLeast(4L)
    val room: Int = ((budget.limit - sheetLimit - PICTURE_BYTES) / PICTURE_BYTES).toInt().coerceAtLeast(1)

    fun reserveSheet(bytes: Long): ImageBudget.Reservation? = budget.reserve(bytes)

    override fun picture(key: AtlasKey): ImageBitmap? = if (key == BASE) base else pictures[key]
    override fun lines(key: AtlasKey): List<AtlasShape>? = lines[key]
    fun points(key: AtlasKey): AtlasPoints? = points[key]

    override fun absent(key: AtlasKey): Boolean = index?.let { key.path !in it } ?: false

    private var wasReachable = reachable

    suspend fun request(keys: Collection<AtlasKey>) {
        // Cancel queued and in-flight uncached browser reads when connectivity
        // changes, but keep the author's bounded offline source cache usable.
        if (wasReachable && !reachable) loads.retain(emptySet())
        if (!wasReachable && reachable) retry()
        wasReachable = reachable
        val known = index ?: try {
            file("index.txt").decodeToString().lineSequence().filter { it.isNotBlank() }.toSet().also { index = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return // The flat drawing of the countries stays.
        }
        wanted = keys.filterTo(linkedSetOf(BASE)) { it.path in known }
        val readable = if (reachable) wanted else wanted.filterTo(linkedSetOf()) { it.path in fetched }
        loads.retain(readable)
        missed.retainAll(wanted)
        for (key in readable) if (key.path !in broken && key !in missed && !ready(key)) {
            loads.start(key) {
                load(key)
                if (!ready(key)) {
                    missed += key
                    version++ // whoever waits for the tile goes on without it
                }
            }
        }
    }

    /** The next [request] asks again for what did not come. */
    fun retry() = missed.clear()

    suspend fun loadLabels() {
        if (labels.isEmpty()) optional("vector/labels.bin") { decodeAtlasLabels(it) }?.let { labels = it; version++ }
    }

    suspend fun loadWaters() {
        if (waters.isEmpty()) optional("vector/waters.bin") { decodeAtlasWaters(it) }?.let { waters = it; version++ }
    }

    /** What painting needs from [keys], fixed, and budgeted until the graphics lane returns. */
    fun copy(keys: Collection<AtlasKey>): AtlasSnapshot {
        val worlds = AtlasKind.entries.filter { it.picture && it != AtlasKind.SEA && it != AtlasKind.LAND }
        val standIns = keys.filter { it.kind.picture }.flatMap { key -> worlds.filter { it.grid <= key.kind.grid }.map { kind -> (key.kind.grid / kind.grid).let { AtlasKey(kind, key.column / it, key.row / it) } } }
        val leases = mutableListOf<() -> Unit>()
        val snapshot = (keys.filter { it.kind.picture } + standIns).toSet().mapNotNull { key ->
            val lease = if (key == BASE) base?.let { image -> baseHeld?.let { image to it.borrow() } } else pictures.borrow(key)
            lease?.let { (image, release) -> leases += release; key to image }
        }.toMap()
        val drawings = keys.mapNotNull { key -> lines[key]?.let { key to it } }.toMap()
        val missing = keys.filterTo(HashSet(), ::absent)
        return AtlasSnapshot(snapshot, drawings, missing, leases)
    }

    fun loading(key: AtlasKey): Boolean = loads.contains(key) && !ready(key) && key !in missed

    /** True when asking again cannot bring more. */
    fun settled(key: AtlasKey): Boolean = ready(key) || absent(key) || key.path in broken

    /** True when the whole world and the [points] are there, or cannot come. Neither is part of a piece, so the sheet has to ask. */
    fun groundSettled(points: Collection<AtlasKey>): Boolean = settled(BASE) && points.all(::settled)

    private fun ready(key: AtlasKey) = when {
        key.kind.picture -> picture(key) != null
        key.kind == AtlasKind.POINTS -> key in points
        else -> key in lines
    }

    private suspend fun load(key: AtlasKey) = permits.withPermit {
        when {
            key.kind.picture -> loadPicture(key)
            key.kind == AtlasKind.POINTS -> optional(key.path, ::decodeAtlasPoints)?.let { points.keep(key, it) }
            else -> optional(key.path, ::decodeAtlasLines)?.let { lines.keep(key, it) }
        }
        Unit
    }

    private suspend fun loadPicture(key: AtlasKey) {
        val encoded = orNull { file(key.path) } ?: return
        whenIdle(if (painted) 100 else 1000)
        // Every bundled picture is either 512 or 1024 pixels square;
        // the generator's certified maximum is reserved before decoding.
        val held = budget.reserve(PICTURE_BYTES) ?: return
        var transferred = false
        try {
            val image = orNull { withContext(Dispatchers.Default) { encoded.decodeToImageBitmap() } }
            if (image == null || image.width !in 1..ATLAS_PICTURE_PX || image.height !in 1..ATLAS_PICTURE_PX) {
                broken += key.path
                return
            }
            held.shrinkTo(image.width.toLong() * image.height * 4)
            if (key == BASE) {
                baseHeld?.release()
                baseHeld = held
                base = image
                transferred = true
                version++
            } else {
                transferred = true
                pictures.admitReserved(key, held) { image }
            }
        } finally {
            if (!transferred) held.release()
        }
    }

    private suspend fun <T> optional(path: String, decode: (ByteArray) -> T): T? {
        val bytes = orNull { file(path) } ?: return null
        whenIdle(if (painted) 100 else 1000)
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
        baseHeld?.release()
        baseHeld = null
        base = null
    }

    private companion object {
        const val KEPT_DRAWINGS = 24
        const val FETCHED_BYTES = 8 * 1024 * 1024
        const val PICTURE_BYTES = 4L * ATLAS_PICTURE_PX * ATLAS_PICTURE_PX
        val BASE = AtlasKey(AtlasKind.WORLD_1, 0, 0)
    }
}
