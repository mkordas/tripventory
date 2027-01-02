package io.tripventory.compose.explore.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.map.WorldMapRing
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.sqrt
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Tells the graphics system that the picture is finished, so it is sent to the graphics card once and not in every frame. */
internal expect fun ImageBitmap.finished(): ImageBitmap

/** In a browser the files of the app come from the server. */
internal expect val bundledFilesNeedNetwork: Boolean

/** A browser has one thread for everything. The map takes its turn when nothing else waits, at the latest after [atMostMs]. */
internal expect suspend fun whenIdle(atMostMs: Int)

/** What is painted besides the tiles of the atlas. */
internal data class AtlasOverlay(
    val rings: List<WorldMapRing>, val countries: Set<String>, val waters: List<AtlasWater>, val places: Set<String>, val density: Float,
)

/**
 * The painted atlas without names, kept in square pieces. Painting means tens of thousands of points, far too many for every frame of a
 * moving map. So each piece is painted once, and while the map moves it is only put in another place. While the zoom changes, the
 * pieces of the last zoom are stretched, and new ones follow when it rests.
 *
 * Confined to the UI thread. Only the painting itself runs elsewhere, from a fixed copy of what it needs. A path of Compose breaks, and
 * can take the app down, when two threads draw it, even if neither changes it. So there is one [lane] for all painting, and no path in it
 * is ever drawn on the screen.
 */
@Stable
internal class AtlasSheet(private val store: AtlasStore) {
    private data class Spot(val column: Int, val row: Int)
    private class Piece(val image: ImageBitmap, val held: ImageBudget.Reservation, val overlay: AtlasOverlay, val complete: Boolean, val attempt: Int)
    private class Level(val zoom: Double, val world: Double, val side: Int, val samples: Int) {
        /** Replaced as a whole, so drawing never sees it change. */
        var pieces: Map<Spot, Piece> = emptyMap()
    }

    private var level: Level? = null
    private var before: Level? = null
    private var attempt = 0
    private var heldBytes = 0L
    private var targetOverlay: AtlasOverlay? = null
    private var countries: Pair<List<WorldMapRing>, MercatorAtlasGeometry>? = null

    /** Changes whenever there is something new to draw. */
    private var version by mutableIntStateOf(0)
    private var zoomed by mutableIntStateOf(0)

    /** Follows the zoom: at once when the stretched pieces would look coarse, else as soon as it rests. */
    suspend fun followZoom(camera: MapCameraState) {
        snapshotFlow { Triple(camera.zoom, camera.density, camera.viewportSize) }.collectLatest { (zoom, density, _) ->
            val side = maxOf(density * PIECE_DP, PIECE_PX).roundToInt()
            val frame = AtlasFrame(camera)
            val samples = sampleSide(side, frame.width, frame.height, density)
            val now = level
            if (now != null && now.side == side && now.samples == samples && now.zoom == zoom) return@collectLatest
            if (now != null && now.side == side && abs(now.zoom - zoom) < 0.5) delay(RESTS_MS)
            // Only one old map stays: the one that covers more of what is seen now. The newer one wins when both cover the same.
            val old = before
            if (now != null && (old == null || seen(now, frame) >= seen(old, frame) * 0.999)) {
                old?.let(::releaseLevel)
                before = now
            } else now?.let(::releaseLevel)
            level = Level(zoom, camera.worldSizePx, side, samples)
            zoomed++
        }
    }

    /**
     * Paints the pieces in view one after the other and asks the store for the tiles they need. Never ends by itself. A moving map only
     * changes what comes next. It never stops a piece that has been started, or a steady drag would finish none.
     */
    suspend fun paint(camera: MapCameraState, overlay: AtlasOverlay) {
        targetOverlay = overlay
        tryAgain()
        snapshotFlow {
            zoomed
            level to camera.covered
        }.distinctUntilChanged().collectLatest { (level, rests) ->
            if (level == null) return@collectLatest
            if (rests) {
                releaseLevel(level)
                before?.let(::releaseLevel)
                before = null
                snapshotFlow { restingKeys(camera) }.distinctUntilChanged().collect { store.request(it) }
            }
            while (true) {
                val done = paintAll(level, camera, overlay)
                if (!store.reachable || done.spots.all { level.pieces[it]?.let { piece -> piece.complete && piece.overlay == overlay } == true } && store.groundSettled(done.points)) {
                    snapshotFlow { view(level, camera) }.first { it != done }
                } else if (withTimeoutOrNull(RETRY_MS) { snapshotFlow { view(level, camera) }.first { it != done } } == null) {
                    tryAgain() // Something could not be read, or shared image capacity is occupied.
                }
            }
        }
    }

    private fun tryAgain() {
        attempt++
        store.retry()
    }

    private data class View(val spots: Set<Spot>, val points: List<AtlasKey>)

    private fun view(level: Level, camera: MapCameraState) = View(spots(level, camera).toSet(), points(camera))

    /** Returns the current view when nothing is left to do or budget capacity is exhausted. */
    private suspend fun paintAll(level: Level, camera: MapCameraState, overlay: AtlasOverlay): View {
        while (true) {
            val view = view(level, camera)
            val todo = spots(level, camera).filter { spot ->
                val piece = level.pieces[spot]
                piece == null || piece.overlay != overlay || !piece.complete && piece.attempt != attempt
            }
            val frames = todo.associateWith { frame(level, it) }
            // Not everything at once: a large screen needs more pictures than fit in memory. Finished pieces need none.
            val wanted = LinkedHashSet<AtlasKey>(view.points)
            var admitted = 0
            for (spot in todo) {
                val keys = keys(level, camera, frames.getValue(spot))
                if (admitted > 0 && (wanted + keys).count { it.kind.picture } > store.room) break
                wanted += keys
                admitted++
            }
            store.request(wanted)
            if (todo.isEmpty()) {
                // The zoom may have changed meanwhile. Then [before] is this very level, and the new one still needs it.
                if (level !== this.level) return view
                before?.let(::releaseLevel)
                before = null
                return view
            }
            val seen = store.version
            val spot = todo.firstOrNull { spot -> keys(level, camera, frames.getValue(spot)).let { keys -> wanted.containsAll(keys) && keys.none(store::loading) } }
            if (spot == null) {
                snapshotFlow { store.version != seen || view(level, camera) != view }.first { it }
                continue
            }
            val frame = frames.getValue(spot)
            val keys = keys(level, camera, frame)
            val plan = plan(level, camera)
            // Wait before holding pixels or a snapshot of source tiles. A browser
            // yields to the app, while native draws in its single graphics lane.
            whenIdle(if (repaints == 0) 1000 else 100)
            if (level !== this.level || targetOverlay != overlay) return view
            val bytes = 4L * level.samples * level.samples
            releasePiece(level, spot)
            if (heldBytes + bytes > store.sheetLimit) {
                for (old in level.pieces.keys.toList()) {
                    if (heldBytes + bytes <= store.sheetLimit) break
                    if (old !in view.spots) releasePiece(level, old)
                }
                makeRoom(bytes, level, spot, camera, overlay)
            }
            if (heldBytes + bytes > store.sheetLimit) return view
            val held = store.reserveSheet(bytes) ?: return view
            heldBytes += bytes
            var installed = false
            try {
                val tiles = store.copy(keys)
                val complete = keys.all(store::settled)
                painted++
                val image = try {
                    withContext(lane) { piece(level.side, level.samples, frame, tiles, plan, overlay, shapes(overlay)) }
                } finally {
                    tiles.close()
                }
                // FollowZoom or a changed account/visit overlay can supersede an
                // in-flight native paint. Never reinstall pixels from that view.
                if (level !== this.level || targetOverlay != overlay) return view
                val kept = level.pieces
                val old = if (kept.size >= view.spots.size * 4 / 3) kept.keys.firstOrNull { it !in view.spots } else null
                old?.let { releasePiece(level, it) }
                level.pieces = level.pieces + (spot to Piece(image, held, overlay, complete, attempt))
                installed = true
                version++
                repaints++
                withFrameNanos { } // one piece a frame keeps the map moving where there is only one thread
            } finally {
                if (!installed) {
                    held.release()
                    heldBytes -= bytes
                }
            }
        }
    }

    /** Only for the [lane]: the screen draws its own shapes of the countries. */
    private fun shapes(overlay: AtlasOverlay): MercatorAtlasGeometry {
        countries?.let { (rings, shapes) -> if (rings === overlay.rings) return shapes }
        return buildMercatorAtlasGeometry(if (overlay.countries.isEmpty()) emptyList() else overlay.rings).also { if (overlay.countries.isNotEmpty()) countries = overlay.rings to it }
    }

    /** True when every part of the view is painted from all its tiles. [repaints] counts the finished pieces. */
    fun rests(camera: MapCameraState): Boolean = level?.let { now ->
        now.zoom == camera.zoom && spots(now, camera).all { spot ->
            now.pieces[spot]?.let { it.complete && it.overlay == targetOverlay } == true
        }
    } ?: false
    /** A native render witness also needs the base picture and all visible point data. */
    fun frameComplete(camera: MapCameraState): Boolean =
        rests(camera) && store.groundSettled(points(camera))

    var repaints = 0
        private set

    /** Pieces whose painting was started. */
    var painted = 0
        private set

    internal val retainedPixelBytes: Long get() = listOfNotNull(level, before).distinct().sumOf { page ->
        page.pieces.values.sumOf { it.image.width.toLong() * it.image.height * 4 }
    }

    private fun releasePiece(level: Level, spot: Spot) {
        level.pieces[spot]?.let { piece ->
            level.pieces = level.pieces - spot
            piece.held.release()
            heldBytes -= piece.held.bytes
            version++
        }
    }

    /**
     * Gives up pieces of the old zoom one by one, so the map does not turn coarse at once: first those nobody sees, then those under
     * the piece that is painted next, then those farthest from the middle, which are replaced last.
     */
    private fun makeRoom(bytes: Long, now: Level, next: Spot, camera: MapCameraState, overlay: AtlasOverlay) {
        val old = before ?: return
        val frame = AtlasFrame(camera)
        val left = frame.left / frame.world
        val top = frame.top / frame.world
        val right = left + frame.width / frame.world
        val bottom = top + frame.height / frame.world
        fun hidden(spot: Spot): Boolean {
            val unit = old.side / old.world
            val l = maxOf(left, spot.column * unit)
            val t = maxOf(top, spot.row * unit)
            val r = minOf(right, (spot.column + 1) * unit)
            val b = minOf(bottom, (spot.row + 1) * unit)
            return old.pieces[spot]?.overlay != overlay || l >= r || t >= b || spotsIn(now, l, t, r - l, b - t).all { now.pieces[it]?.overlay == overlay }
        }
        val unit = now.side / now.world
        val under = spotsIn(old, next.column * unit, next.row * unit, unit, unit).toSet()
        val x = (left + right) / 2 * old.world / old.side - 0.5
        val y = (top + bottom) / 2 * old.world / old.side - 0.5
        val order = old.pieces.keys.sortedWith(compareBy({ if (hidden(it)) 0 else if (it in under) 1 else 2 }, { -abs(it.column - x) - abs(it.row - y) }))
        for (spot in order) {
            if (heldBytes + bytes <= store.sheetLimit) return
            releasePiece(old, spot)
        }
    }

    /** How much of the view the pieces of [level] cover, as an area in widths of the world. */
    private fun seen(level: Level, frame: AtlasFrame): Double {
        val unit = level.side / level.world
        val left = frame.left / frame.world
        val top = frame.top / frame.world
        return level.pieces.entries.sumOf { (spot, piece) ->
            val width = minOf(left + frame.width / frame.world, (spot.column + 1) * unit) - maxOf(left, spot.column * unit)
            val height = minOf(top + frame.height / frame.world, (spot.row + 1) * unit) - maxOf(top, spot.row * unit)
            if (width <= 0 || height <= 0 || piece.overlay != targetOverlay) 0.0 else width * height
        }
    }

    private fun releaseLevel(level: Level) {
        level.pieces.keys.toList().forEach { releasePiece(level, it) }
    }

    fun clear() {
        level?.let(::releaseLevel)
        before?.let(::releaseLevel)
        level = null
        before = null
        targetOverlay = null
    }

    // One viewport, with alignment and the prefetch fringe, always fits the
    // sheet's budget. A tablet may sample more coarsely, not retain more RAM.
    private fun sampleSide(side: Int, width: Float, height: Float, density: Float): Int {
        val fringe = 2 * AHEAD_DP * density
        val columns = ceil((width + fringe) / side).toLong().coerceAtLeast(1) + 1
        val rows = ceil((height + fringe) / side).toLong().coerceAtLeast(1) + 1
        return sqrt(store.sheetLimit.toDouble() / (4.0 * columns * rows)).toInt().coerceIn(1, side)
    }

    /** Returns false while a part of the view has no piece yet. */
    fun DrawScope.drawSheet(frame: AtlasFrame, covered: Boolean, overlay: AtlasOverlay, under: DrawScope.() -> Unit) {
        version
        if (covered) return under()
        val now = level
        if (now == null || !covers(now, frame, overlay)) {
            under()
            before?.let { put(it, frame, overlay) }
        }
        now?.let { put(it, frame, overlay) }
    }

    private fun covers(level: Level, frame: AtlasFrame, overlay: AtlasOverlay): Boolean = spotsIn(level, frame.left / frame.world, frame.top / frame.world, frame.width / frame.world, frame.height / frame.world)
        .all { level.pieces[it]?.overlay == overlay }

    private fun DrawScope.put(level: Level, frame: AtlasFrame, overlay: AtlasOverlay) {
        val scale = frame.world / level.world
        // Shared edges are rounded alike, so pieces leave no gap. Without stretching every pixel stays as it was painted.
        fun x(column: Int) = (column * level.side * scale - frame.left).roundToInt()
        fun y(row: Int) = (row * level.side * scale - frame.top).roundToInt()
        val still = abs(scale - 1) < 1e-9
        for ((spot, piece) in level.pieces) {
            if (piece.overlay != overlay) continue
            val l = x(spot.column)
            val t = y(spot.row)
            val w = if (still) level.side else x(spot.column + 1) - l
            val h = if (still) level.side else y(spot.row + 1) - t
            if (l >= size.width || t >= size.height || l + w <= 0 || t + h <= 0) continue
            drawImage(
                piece.image, IntOffset.Zero, IntSize(piece.image.width, piece.image.height), IntOffset(l, t), IntSize(w, h),
                filterQuality = if (still && level.samples == level.side) FilterQuality.None else FilterQuality.Low,
            )
        }
    }

    private fun frame(level: Level, spot: Spot) = AtlasFrame(
        level.world, level.zoom, spot.column.toDouble() * level.side, spot.row.toDouble() * level.side, level.side.toFloat(), level.side.toFloat(),
    )

    private fun plan(level: Level, camera: MapCameraState) = AtlasPlan.of(level.zoom, camera.density, level.world, covered = false)

    private fun keys(level: Level, camera: MapCameraState, frame: AtlasFrame): Set<AtlasKey> =
        plan(level, camera).kinds().filter { it != AtlasKind.POINTS }.flatMapTo(LinkedHashSet()) { kind -> frame.tiles(kind).map { it.first } }

    /** Names are drawn from the points in every frame, so these are read for the view itself. */
    private fun points(camera: MapCameraState): List<AtlasKey> {
        if (!AtlasPlan.of(camera.zoom, camera.density, camera.worldSizePx, camera.covered).points) return emptyList()
        return AtlasFrame(camera).tiles(AtlasKind.POINTS).map { it.first }
    }

    private fun restingKeys(camera: MapCameraState): List<AtlasKey> = AtlasFrame(camera).let { frame ->
        AtlasPlan.of(camera.zoom, camera.density, camera.worldSizePx, covered = true).kinds().flatMap { kind -> frame.tiles(kind).map { it.first } }
    }

    /** Pieces in view and a little beyond it, the middle first. */
    private fun spots(level: Level, camera: MapCameraState): List<Spot> {
        val frame = AtlasFrame(camera)
        if (frame.width <= 0f || frame.height <= 0f) return emptyList()
        val more = AHEAD_DP * camera.density
        val spots = spotsIn(level, (frame.left - more) / frame.world, (frame.top - more) / frame.world, (frame.width + 2 * more) / frame.world, (frame.height + 2 * more) / frame.world)
        val x = (frame.left + frame.width / 2) / frame.world * level.world / level.side - 0.5
        val y = (frame.top + frame.height / 2) / frame.world * level.world / level.side - 0.5
        return spots.sortedBy { abs(it.column - x) + abs(it.row - y) }
    }

    /** All measures in widths of the world. */
    private fun spotsIn(level: Level, left: Double, top: Double, width: Double, height: Double): List<Spot> {
        val unit = level.world / level.side
        val columns = floor(left * unit).toInt()..floor((left + width) * unit - 1e-6).toInt()
        val rows = floor(top * unit).toInt()..floor((top + height) * unit - 1e-6).toInt()
        return rows.flatMap { row -> columns.map { Spot(it, row) } }
    }

    private companion object {
        val lane = Dispatchers.Default.limitedParallelism(1)
        const val PIECE_DP = 192f
        const val PIECE_PX = 384f
        const val AHEAD_DP = 40f
        const val RESTS_MS = 90L
        const val RETRY_MS = 15_000L
    }
}

private fun piece(side: Int, samples: Int, frame: AtlasFrame, tiles: AtlasTiles, plan: AtlasPlan, overlay: AtlasOverlay, shapes: MercatorAtlasGeometry): ImageBitmap {
    val image = ImageBitmap(samples, samples)
    CanvasDrawScope().draw(Density(overlay.density), LayoutDirection.Ltr, Canvas(image), Size(side.toFloat(), side.toFloat())) {
        scale(samples.toFloat() / side, pivot = Offset.Zero) {
            val copies = frame.copies()
            drawAtlasGround(frame, tiles, plan) { drawVisitedCountries(frame, shapes, overlay.countries, copies, onLand = plan.near) }
            drawAtlasGrid(frame, copies)
            plan.lines?.let { drawAtlasLines(frame, tiles, it) }
            drawVisitedWaters(frame, overlay.waters, overlay.places, copies)
        }
    }
    return image.finished()
}
