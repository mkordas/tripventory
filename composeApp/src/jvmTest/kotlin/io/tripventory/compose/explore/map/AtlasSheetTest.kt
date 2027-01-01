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

    /** A 13 inch tablet needs 84 MB of pictures at these zooms and has 48. Every part must become sharp all the same. */
    @Test
    fun aLargeTabletIsPaintedWithinTheMemoryOfAPhone() {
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

    @Test
    fun aMissingTileLeavesTheRestPainted() {
        map(6.4, 800, 1000, ImageBudget(64L * 1024 * 1024), { if (it.startsWith("relief/l16")) throw IOException("offline") else folder.resolve(it).readBytes() }) {
            assertTrue(run { sheet().repaints >= 6 }, "a tile that cannot be read must not stop the painting")
            assertFalse(sheet().rests(camera))
            val painted = sheet().repaints
            run(seconds = 2) { false }
            assertTrue(sheet().repaints - painted < 40, "painted again and again")
            assertEquals(true, store().painted)
        }
    }
}
