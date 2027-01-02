package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import io.tripventory.shared.explore.GeoPoint
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AtlasSheetTest {
    private val folder = File("src/commonMain/composeResources/files/atlas")
    private val overlay = mutableStateOf(nothing())
    private fun nothing() = AtlasOverlay(emptyList(), emptySet(), emptyList(), emptySet(), 2f)

    private class Map(val thread: OneThread, val camera: MapCameraState, val scene: ImageComposeScene, val sheet: () -> AtlasSheet, val store: () -> AtlasStore) {
        private var time = 0L

        /** How much of the view shows only what lies under the sheet. */
        fun uncovered(): Double = scene.render(time++ * 16_000_000L).use { image ->
            val bitmap = image.toComposeImageBitmap()
            val out = IntArray(bitmap.width * bitmap.height)
            bitmap.readPixels(out)
            out.count { it == 0xffff00ff.toInt() }.toDouble() / out.size
        }

        fun centerPixel(): Int = scene.render(time++ * 16_000_000L).use { image ->
            val bitmap = image.toComposeImageBitmap()
            val out = IntArray(1)
            bitmap.readPixels(out, startX = bitmap.width / 2, startY = bitmap.height / 2, width = 1, height = 1, stride = 1)
            out.single()
        }

        /** Renders frames until [done] or, if it never is, for about [seconds]. */
        fun run(seconds: Int = 30, done: () -> Boolean): Boolean {
            val end = System.nanoTime() + seconds * 1_000_000_000L
            while (System.nanoTime() < end) {
                thread.run()
                scene.render(time++ * 16_000_000L).close()
                if (done()) return true
                Thread.sleep(4)
            }
            return false
        }
    }

    private fun map(zoom: Double, width: Int, height: Int, budget: ImageBudget, read: suspend (String) -> ByteArray, density: Float = 2f, test: Map.() -> Unit) {
        overlay.value = nothing().copy(density = density)
        val camera = MapCameraState(GeoPoint(50.0, 12.0), zoom).apply { updateViewport(IntSize(width, height), density) }
        lateinit var store: AtlasStore
        lateinit var sheet: AtlasSheet
        val thread = OneThread()
        val scene = ImageComposeScene(width, height, Density(density), coroutineContext = thread) {
            val scope = rememberCoroutineScope()
            remember { store = AtlasStore(scope, read, budget); sheet = AtlasSheet(store) }
            DisposableEffect(Unit) { onDispose { sheet.clear(); store.close() } }
            LaunchedEffect(Unit) { sheet.followZoom(camera) }
            LaunchedEffect(overlay.value) { sheet.paint(camera, overlay.value) }
            Canvas(Modifier.fillMaxSize()) { with(sheet) { drawSheet(AtlasFrame(camera), camera.covered, overlay.value) { drawRect(Color.Magenta) } } }
        }
        try {
            Map(thread, camera, scene, { sheet }, { store }).test()
        } finally {
            scene.close()
            val deadline = System.nanoTime() + 10_000_000_000L
            while (budget.used > 0 && System.nanoTime() < deadline) {
                thread.run()
                Thread.sleep(4)
            }
            assertEquals(0L, budget.used, "All sheet and source reservations released on disposal")
        }
    }

    /** A 13 inch tablet needs 84 MB of pictures at these zooms and may hold 48 at a time. Every part must become sharp all the same. */
    @Test
    fun aLargeTabletIsPaintedWithFewPicturesAtATime() {
        for (zoom in listOf(3.8, 4.85)) {
            val budget = ImageBudget(48L * 1024 * 1024)
            map(zoom, 2048, 2732, budget, { folder.resolve(it).readBytes() }) {
                assertTrue(run { sheet().rests(camera) }, "zoom $zoom never settles")
                assertTrue(sheet().retainedPixelBytes > 0)
                assertTrue(sheet().retainedPixelBytes <= store().sheetLimit)
                assertTrue(budget.used >= sheet().retainedPixelBytes)
                repeat(40) {
                    camera.panBy(androidx.compose.ui.geometry.Offset(-40f, 0f))
                    run(seconds = 1) { true }
                    assertTrue(store().painted && budget.used <= budget.limit)
                    assertTrue(sheet().retainedPixelBytes <= store().sheetLimit)
                    assertTrue(budget.used >= sheet().retainedPixelBytes)
                }
                assertTrue(run { sheet().rests(camera) }, "zoom $zoom stays unfinished after moving")
            }
        }
    }

    @Test
    fun phoneAndDesktopBoundMemoryAcrossZoomAndRejectStaleOverlayPixels() {
        for ((width, height, density) in listOf(Triple(390, 844, 3f), Triple(1440, 1000, 1f))) {
            val budget = ImageBudget(48L * 1024 * 1024)
            map(4.85, width, height, budget, { folder.resolve(it).readBytes() }, density) {
                assertTrue(run { sheet().rests(camera) })
                assertTrue(centerPixel() != 0xffff00ff.toInt(), "A settled center must contain real atlas pixels")
                // Do not run pending background dispatches: the old pieces must be
                // rejected synchronously on the next frame when the overlay changes.
                overlay.value = overlay.value.copy(places = setOf("SYNTHETIC"))
                assertEquals(0xffff00ff.toInt(), centerPixel(), "Old overlay cannot paint over the fallback")
                assertTrue(run { sheet().rests(camera) })
                assertTrue(camera.zoomBy(1.6))
                assertTrue(run {
                    assertTrue(budget.used <= budget.limit)
                    assertTrue(sheet().retainedPixelBytes <= store().sheetLimit)
                    sheet().rests(camera)
                })
                assertTrue(centerPixel() != 0xffff00ff.toInt())
                camera.covered = true
                assertTrue(run { sheet().retainedPixelBytes == 0L })
            }
        }
    }

    /** The old zoom stays below the new one, piece by piece, although both do not fit into the memory of the sheet. */
    @Test
    fun aZoomKeepsTheOldPiecesUntilNewOnesCoverThem() {
        for ((width, height, density) in listOf(Triple(1080, 1320, 2.625f), Triple(1080, 2400, 2.625f), Triple(1440, 1000, 1f))) {
            map(6.0, width, height, ImageBudget(48L * 1024 * 1024), { folder.resolve(it).readBytes() }, density) {
                assertTrue(run { sheet().rests(camera) })
                assertEquals(0.0, uncovered())
                // Zooming out, the old pieces can cover only the middle quarter.
                for ((factor, bare) in listOf(2.0 to 0.1, 0.5 to 0.8)) {
                    camera.zoomBy(factor)
                    var worst = 0.0
                    assertTrue(run {
                        worst = maxOf(worst, uncovered())
                        assertTrue(sheet().retainedPixelBytes <= store().sheetLimit)
                        sheet().rests(camera)
                    })
                    assertTrue(worst < bare, "$width x $height by $factor: $worst of the view was bare")
                }
            }
        }
    }

    /** One wheel step after the other: the last finished map stays, not an older one that has already given up its pieces. */
    @Test
    fun aZoomRightAfterAnotherKeepsTheFinishedMap() = map(6.0, 1440, 1000, ImageBudget(48L * 1024 * 1024), { folder.resolve(it).readBytes() }, 1f) {
        assertTrue(run { sheet().rests(camera) })
        for (round in 1..8) for ((factor, bare) in listOf(2.0 to 0.1, 0.5 to 0.8)) {
            camera.zoomBy(factor)
            var worst = 0.0
            // The next step comes as soon as the last piece is there, before the old map is put away.
            assertTrue(run { sheet().rests(camera) || false.also { worst = maxOf(worst, uncovered()) } })
            assertTrue(worst < bare, "round $round by $factor: $worst of the view was bare")
        }
    }

    @Test
    fun aSmallMovePaintsNothingAgain() = map(6.4, 800, 1000, ImageBudget(64L * 1024 * 1024), { folder.resolve(it).readBytes() }) {
        assertTrue(run { sheet().rests(camera) })
        val before = sheet().repaints
        repeat(10) {
            camera.panBy(androidx.compose.ui.geometry.Offset(if (it % 2 == 0) 6f else -6f, 0f))
            run(seconds = 1) { true }
        }
        assertTrue(sheet().repaints - before <= 6, "painted ${sheet().repaints - before} pieces again")
        run(seconds = 1) { false }
        assertTrue(sheet().rests(camera))
    }

    /** A visit that arrives while a piece is being painted starts the next painting before the last one has ended. */
    @Test
    fun visitsThatChangeWhilePaintingNeverStopIt() {
        val budget = ImageBudget(64L * 1024 * 1024)
        map(6.4, 800, 1000, budget, { folder.resolve(it).readBytes() }) {
            assertTrue(run { sheet().repaints > 0 })
            repeat(150) {
                overlay.value = nothing().copy(places = setOf("$it"))
                run(seconds = 1) { true }
            }
            assertTrue(run { sheet().rests(camera) }, "the painting has stopped")
        }
    }

    /** Finished pieces used to be thrown away whenever the view changed, so a steady drag left only the coarse world behind. */
    @Test
    fun aSteadyDragKeepsEveryPieceItPaints() = map(6.4, 800, 1000, ImageBudget(64L * 1024 * 1024), { folder.resolve(it).readBytes() }) {
        assertTrue(run { sheet().rests(camera) })
        val before = sheet().painted
        val kept = sheet().repaints
        repeat(150) {
            camera.panBy(androidx.compose.ui.geometry.Offset(-27f, -5f)) // 800 dp a second
            run(seconds = 1) { true }
        }
        assertTrue(run { sheet().rests(camera) })
        val started = sheet().painted - before
        assertTrue(started >= 1, "only $started pieces")
        assertEquals(started, sheet().repaints - kept, "painted for nothing")
    }

    /** Neither the whole world nor the points belong to a piece. Without them the flat map would stay, or the town names would be missing. */
    @Test
    fun theWholeWorldIsAskedForAgainWhenOnlyItFailed() {
        val failures = java.util.concurrent.ConcurrentHashMap<String, Int>()
        map(6.4, 800, 1000, ImageBudget(64L * 1024 * 1024), { path ->
            if ((path.startsWith("relief/m1") || path.startsWith("vector/p")) && failures.merge(path, 1, Int::plus) == 1) throw IOException("bad gateway") else folder.resolve(path).readBytes()
        }) {
            assertTrue(run(seconds = 60) { store().painted && failures.values.all { it > 1 } }, "asked only once: $failures")
        }
    }

    @Test
    fun aMissingTileLeavesTheRestPainted() {
        val failed = java.util.concurrent.atomic.AtomicInteger()
        map(6.4, 800, 1000, ImageBudget(64L * 1024 * 1024), { if (it.startsWith("relief/l16")) { failed.incrementAndGet(); throw IOException("offline") } else folder.resolve(it).readBytes() }) {
            assertTrue(run { sheet().repaints >= 6 }, "a tile that cannot be read must not stop the painting")
            assertFalse(sheet().rests(camera))
            val painted = sheet().repaints
            run(seconds = 2) { false }
            assertTrue(sheet().repaints - painted < 40, "painted again and again")
            assertTrue(failed.get() < 60, "asked ${failed.get()} times for tiles that do not come")
            assertEquals(true, store().painted)
        }
    }
}
