package io.tripventory.compose.globe

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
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
            press(Key.Equals)
            assertTrue(camera.pose.range < range, "Plus must bring the globe closer")
        } finally {
            ui.close()
        }
    }
}
