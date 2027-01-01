package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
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

    private fun map(zoom: Double, width: Int, height: Int, budget: ImageBudget, read: suspend (String) -> ByteArray, test: Map.() -> Unit) {
        val camera = MapCameraState(GeoPoint(50.0, 12.0), zoom).apply { updateViewport(IntSize(width, height), 2f) }
        lateinit var store: AtlasStore
        lateinit var sheet: AtlasSheet
        val thread = OneThread()
        val scene = ImageComposeScene(width, height, Density(2f), coroutineContext = thread) {
            val scope = rememberCoroutineScope()
            remember { store = AtlasStore(scope, read, budget); sheet = AtlasSheet(store) }
            LaunchedEffect(Unit) { sheet.followZoom(camera) }
            LaunchedEffect(overlay.value) { sheet.paint(camera, overlay.value) }
            Canvas(Modifier.fillMaxSize()) { with(sheet) { drawSheet(AtlasFrame(camera), camera.covered) {} } }
        }
        try {
            Map(thread, camera, scene, { sheet }, { store }).test()
        } finally {
            scene.close()
        }
    }

    /** A 13 inch tablet needs 84 MB of pictures at these zooms and may hold 48 at a time. Every part must become sharp all the same. */
    @Test
    fun aLargeTabletIsPaintedWithFewPicturesAtATime() {
        for (zoom in listOf(3.8, 4.85)) {
            val budget = ImageBudget(48L * 1024 * 1024)
            map(zoom, 2048, 2732, budget, { folder.resolve(it).readBytes() }) {
                assertTrue(run { sheet().rests(camera) }, "zoom $zoom never becomes sharp")
                repeat(40) {
                    camera.panBy(androidx.compose.ui.geometry.Offset(-40f, 0f))
                    run(seconds = 1) { true }
                    assertTrue(store().painted && budget.used <= budget.limit)
                }
                assertTrue(run { sheet().rests(camera) }, "zoom $zoom stays unfinished after moving")
            }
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
