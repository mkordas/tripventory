package io.tripventory.compose.globe

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.motion.LocalMotionForegroundState
import io.tripventory.compose.motion.MotionForegroundState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.system.measureNanoTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Real pointer and key events through a real scene: what a mouse and a keyboard do to the globe. */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class GlobeCanvasInputTest {
    private var nanos = 0L

    private fun ImageComposeScene.settle(camera: GlobeCameraState) {
        repeat(400) {
            nanos += 16_000_000
            render(nanos).close()
            if (it > 5 && !camera.isMoving) return
        }
        error("The globe never came to rest")
    }

    @Test
    fun arrowsAndZoomKeysWorkRightAfterClickingTheGlobe() {
        val camera = GlobeCameraState()
        var moves = 0
        val scene = GlobeFrames.journey(GlobeFrames.LHR, GlobeFrames.JFK, 0.5, GlobeRouteKind.RECORDED, null)
        val ui = ImageComposeScene(400, 400, Density(1f)) {
            GlobeCanvas(scene, camera, GlobeCameraMode.FREE, emptyList(), "globe", onUserMove = { moves++ })
        }
        try {
            ui.settle(camera)
            fun pointer(type: PointerEventType, x: Float) = ui.sendPointerEvent(type, Offset(x, 200f), type = PointerType.Mouse)
            pointer(PointerEventType.Move, 200f)
            pointer(PointerEventType.Press, 200f)
            pointer(PointerEventType.Release, 200f)
            ui.settle(camera)

            fun press(key: Key) {
                ui.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
                ui.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
                ui.settle(camera)
            }
            val before = camera.pose
            press(Key.DirectionLeft)
            assertNotEquals(before, camera.pose, "An arrow key must turn the globe after a click")
            val range = camera.pose.range
            val pose = camera.pose
            for (event in listOf(
                KeyEvent(Key.Equals, KeyEventType.KeyDown, isCtrlPressed = true),
                KeyEvent(Key.Minus, KeyEventType.KeyDown, isMetaPressed = true),
                KeyEvent(Key.DirectionRight, KeyEventType.KeyDown, isAltPressed = true),
            )) {
                assertFalse(ui.sendKeyEvent(event), "Host shortcuts must not be consumed by the globe.")
                ui.settle(camera)
                assertEquals(pose, camera.pose)
            }
            press(Key.Equals)
            assertTrue(camera.pose.range < range, "Plus must bring the globe closer")
        } finally {
            ui.close()
        }
    }

    @Test
    fun freeCameraStopsOnStickyPauseAndDoesNotScheduleIdleFrames() {
        // Load the immutable geography first, so async resource arrival cannot look like an idle animation.
        runBlocking { GlobeGeography.ensureLoaded() }
        val foreground = MotionForegroundState(true)
        val camera = GlobeCameraState()
        val scene = GlobeFrames.journey(GlobeFrames.LHR, GlobeFrames.JFK, 0.5, GlobeRouteKind.RECORDED, null)
        var neighbourCompositions = 0
        val ui = ImageComposeScene(240, 240, Density(1f), coroutineContext = Dispatchers.Unconfined) {
            CompositionLocalProvider(LocalMotionForegroundState provides foreground) {
                Box {
                    SideEffect { neighbourCompositions++ }
                    Spacer(Modifier.size(12.dp))
                    GlobeCanvas(scene, camera, GlobeCameraMode.FREE, emptyList(), "globe")
                }
            }
        }
        try {
            ui.settle(camera)
            repeat(3) { nanos += 16_000_000; ui.render(nanos).close() }
            assertFalse(ui.hasInvalidations(), "A settled globe must not request frames.")
            val initialCompositions = neighbourCompositions
            // Drive the same real draw path as a drag. Warm first; report CPU scene-render samples,
            // not a browser/native GPU FPS comparison. Timing is diagnostic, not a flaky CI threshold.
            fun movingFrame(index: Int) {
                camera.drag(if (index % 2 == 0) 3f else -3f, 0f)
                nanos += 16_000_000
                ui.render(nanos).close()
            }
            camera.beginInteraction()
            repeat(12) { movingFrame(it) }
            val samples = List(60) { index -> measureNanoTime { movingFrame(index) } / 1_000_000.0 }.sorted()
            fun percentile(fraction: Double) = samples[((samples.size - 1) * fraction).toInt()]
            println("GlobeCanvas FREE CPU 240x240 n=${samples.size} p50=${percentile(0.50)}ms p95=${percentile(0.95)}ms p99=${percentile(0.99)}ms")
            assertEquals(initialCompositions, neighbourCompositions, "Camera-only frames must not recompose the owner.")
            // A stationary finger still owns the gesture but must not keep requesting frames.
            repeat(4) { nanos += 16_000_000; ui.render(nanos).close() }
            assertFalse(ui.hasInvalidations(), "A stationary held gesture must not run a frame clock.")
            camera.endInteraction()

            camera.release(Offset(700f, 0f))
            nanos += 16_000_000
            ui.render(nanos).close()
            val beforePause = camera.pose
            foreground.update(false)
            foreground.update(true)
            ui.settle(camera)
            assertEquals(beforePause, camera.pose, "A flick cannot survive a background/resume between frames.")
            assertFalse(camera.isMoving)
            assertFalse(ui.hasInvalidations(), "After the pause the free camera must be idle.")

            camera.release(Offset(700f, 0f))
            foreground.update(false)
            ui.settle(camera)
            assertEquals(beforePause, camera.pose)
            assertFalse(ui.hasInvalidations(), "A hidden globe must not request frames.")
        } finally {
            ui.close()
        }
    }

}
