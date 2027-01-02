package io.tripventory.compose.aircraft

import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.compose.AirlineArtworkMark
import io.tripventory.compose.AirlineMarkFormat
import io.tripventory.compose.FlightAirlineArtwork
import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.explore.map.ImageBudget
import io.tripventory.compose.explore.map.ImageLru
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.jetbrains.compose.resources.decodeToImageBitmap

/** A small cache that forgets what was used least recently, once there are more than [limit] entries or they weigh more than [room]. The newest entry always stays. */
internal class Recent<K, V>(private val limit: Int, private val room: Int = Int.MAX_VALUE, private val weigh: (V) -> Int = { 0 }) {
    private val entries = LinkedHashMap<K, V>()
    val size: Int get() = entries.size
    val values: Collection<V> get() = entries.values

    operator fun get(key: K): V? = entries.remove(key)?.also { entries[key] = it }
    operator fun set(key: K, value: V) {
        entries.remove(key)
        entries[key] = value
        while (entries.size > limit || (entries.size > 1 && entries.values.sumOf(weigh) > room)) entries.remove(entries.keys.first())
    }
    fun clear() = entries.clear()
}

/**
 * The one place that turns an [AircraftAppearance] into something that can be drawn. Meshes, words and marks are made on first use, shared by every screen and film,
 * and kept only in small numbers: making one again takes a few milliseconds and needs no network.
 */
internal class AircraftStudio(val catalogue: AircraftCatalogue, identities: List<io.tripventory.compose.AirlineIdentity>, private val glyphs: AircraftGlyphs, private val marks: Map<String, AirlineArtworkMark>) {
    val resolver = AircraftAppearanceResolver(catalogue, identities)
    val selector = RepresentativeAircraftSelector(catalogue)

    private val lock = Mutex()
    private val meshes = Recent<String, AircraftMesh>(8)
    private val words = Recent<String, AircraftGlyphs.Word>(24)
    private val decals = Recent<String, AircraftDecal>(16, MARKS_BYTES) { it.bytes }

    /** Paint for one thread. Everything heavy in it is shared. */
    suspend fun paint(appearance: AircraftAppearance, detail: Int, strictOfflineArtwork: Boolean = false): AircraftPaint = lock.withLock {
        val id = "${appearance.airframe.id}:$detail"
        val mesh = meshes[id] ?: AircraftGeometry.build(appearance.airframe, detail).also { meshes[id] = it }
        val mark = appearance.markSha?.takeIf { appearance.livery.marks.isNotEmpty() }?.let { mark(it, strictOfflineArtwork) }
        AircraftDecalPlacer.place(appearance, mesh, glyphs, mark) { t ->
            words.get("${t.font}|${t.text}|${t.slant}|${t.spacing}") ?: glyphs.word(t.text, t.font, t.slant, t.spacing).also { words["${t.font}|${t.text}|${t.slant}|${t.spacing}"] = it }
        }
    }

    private suspend fun mark(sha: String, strictOfflineArtwork: Boolean): AircraftDecal? = decals[sha] ?: marks[sha]?.let { art ->
        try {
            if (OfflineMode.disconnected.value) {
                if (strictOfflineArtwork) throw CancellationException("Browser offline before artwork read")
                return@let null
            }
            val bytes = readBundledResourceBytes(art.path)
            if (art.format == AirlineMarkFormat.V) AircraftMarks.vector(bytes.decodeToString()) else AircraftMarks.raster(bytes.decodeToImageBitmap(), art)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (strictOfflineArtwork && OfflineMode.disconnected.value) throw CancellationException("Browser disconnected during artwork read")
            null
        }
    }?.also { decals[sha] = it }

    suspend fun forget() = lock.withLock { meshes.clear(); words.clear(); decals.clear() }

    /** Memory of the shared parts, for tests and measurements. */
    val bytes: Int get() = meshes.values.sumOf { it.bytes } + words.values.sumOf { it.decal.bytes } + decals.values.sumOf { it.bytes }

    companion object {
        private const val FILES = "files/aircraft"
        private const val MARKS_BYTES = 3 * 1024 * 1024
        private val opening = Mutex()
        private var studio: AircraftStudio? = null

        val opened: AircraftStudio? get() = studio

        /** Reads the bundled catalogue once. Null when it cannot be read; the next call tries again. */
        suspend fun open(): AircraftStudio? = studio ?: opening.withLock {
            studio ?: try {
                if (OfflineMode.disconnected.value) return@withLock null
                val carriers = FlightReferenceNames.carriers().takeIf { it.isNotEmpty() } ?: return@withLock null
                val art = FlightAirlineArtwork.load() ?: return@withLock null
                withContext(Dispatchers.Default) {
                    suspend fun read(name: String): String {
                        check(!OfflineMode.disconnected.value) { "Browser offline before catalogue read" }
                        return readBundledResourceBytes("$FILES/$name.tsv").decodeToString()
                    }
                    AircraftStudio(AircraftCatalogue(read("airframes"), read("types"), read("liveries"), read("specials"), read("brand-colours")), carriers, AircraftGlyphs(read("glyphs")), art)
                }.takeUnless { OfflineMode.disconnected.value }?.also { studio = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }
}

internal data class AircraftThumbnailKey(val appearance: String, val width: Int, val height: Int, val version: Int = AircraftThumbnails.VERSION)

/**
 * Still pictures for cards. One rasteriser draws them one after another away from the interface, in the order in which cards came into view; a card that leaves the screen
 * cancels its request, and two cards that need the same picture share it. A finished card holds a bitmap and nothing else.
 * Call it on the interface thread.
 */
internal object AircraftThumbnails {
    /** Goes up when the renderer draws the same input differently. */
    const val VERSION = 1
    const val LIMIT_BYTES = 12L * 1024 * 1024

    private val cache = ImageLru<AircraftThumbnailKey, ImageBitmap>(ImageBudget(LIMIT_BYTES), Long.MAX_VALUE, { 0L }, { false }, {})
    private val queue = Mutex()
    private var rasterizer: AircraftRasterizer? = null
    /** Pictures drawn so far; tests use it to prove that nothing is drawn twice. */
    var drawn = 0
        private set

    val bytes: Long get() = cache.totalBytes

    fun cached(appearance: AircraftAppearance, width: Int, height: Int): ImageBitmap? = cache[AircraftThumbnailKey(appearance.key, width, height)]

    suspend fun load(studio: AircraftStudio, appearance: AircraftAppearance, width: Int, height: Int): ImageBitmap = cached(appearance, width, height) ?: queue.withLock {
        // Another card may have asked for the same picture while this one waited.
        cached(appearance, width, height) ?: withContext(Dispatchers.Default) {
            if (OfflineMode.disconnected.value) throw CancellationException("Browser offline before thumbnail render")
            val raster = rasterizer ?: AircraftRasterizer().also { rasterizer = it }
            val pixels = IntArray(width * height)
            draw(studio, raster, appearance, AircraftView.STILL, pixels, width, height, if (width < 280) 3 else 2)
            AircraftSurface(width, height).apply { write(pixels) }.image
        }.also {
            if (!OfflineMode.disconnected.value) {
                drawn++
                cache.decode(AircraftThumbnailKey(appearance.key, width, height), width * height * 4L) { it }
            }
        }
    }

    /** Frees every picture and the buffers behind them. Cards that are on the screen keep the bitmap they already show. */
    fun clear() {
        cache.clear()
        if (!queue.isLocked) rasterizer = null
    }

    suspend fun draw(studio: AircraftStudio, raster: AircraftRasterizer, appearance: AircraftAppearance, view: AircraftView, pixels: IntArray, width: Int, height: Int, samples: Int) {
        val paint = studio.paint(appearance, aircraftDetail(maxOf(width, height).toFloat()), strictOfflineArtwork = true)
        yield()
        raster.begin(paint, view, raster.fit(paint.mesh, view, width, height), pixels, width, height, samples)
        // On the web this runs on the interface thread, so it gives way between two bands.
        while (raster.step()) yield()
    }
}
