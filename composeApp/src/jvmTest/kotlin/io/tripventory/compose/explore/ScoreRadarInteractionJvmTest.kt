package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.motion.LocalMotionForegroundState
import io.tripventory.compose.motion.MotionForegroundState
import io.tripventory.shared.api.SightScore
import kotlin.coroutines.CoroutineContext
import kotlin.system.measureNanoTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers

/** Drives the real component with pointer events, inside a scrolling page like the detail screens. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ScoreRadarInteractionJvmTest {
    private object ReducedMotion : MotionDurationScale {
        override val scaleFactor = 0f
    }

    @BeforeTest
    fun initSkiko() = registerSkikoComposeImplementation()

    @AfterTest
    fun cleanupSkiko() = clearSkikoComposeImplementation()

    private inner class Page(
        context: CoroutineContext = Dispatchers.Unconfined,
        allowSculpture: Boolean = true,
    ) : AutoCloseable {
        val lifecycle = MotionForegroundState(true)
        val camera = RadarCamera()
        val list = LazyListState()
        var shown by mutableStateOf(true)
        var recompositions = 0
        var neighbourDraws = 0
        private var frame = 0L
        private var clock = 1_000L

        val scene = ImageComposeScene(WIDTH, HEIGHT, Density(1f), coroutineContext = context) {
            TripventoryTheme {
                CompositionLocalProvider(LocalMotionForegroundState provides lifecycle) {
                    LazyColumn(Modifier.fillMaxWidth().height(HEIGHT.dp), list) {
                        item {
                            Column {
                                SideEffect { recompositions++ }
                                Spacer(Modifier.fillMaxWidth().height(TOP.dp).drawBehind { neighbourDraws++ })
                                if (shown) ScoreRadar(
                                    SCORE, scoreAxisAccents(), Modifier.fillMaxWidth(), 208.dp, camera, allowSculpture,
                                )
                            }
                        }
                        items(20) { Spacer(Modifier.fillMaxWidth().height(200.dp)) }
                    }
                }
            }
        }

        val center = Offset(WIDTH / 2f, TOP + 104f)

        fun frame(millis: Long = 16) {
            frame += millis * 1_000_000
            scene.render(frame).close()
        }

        /** Renders until nothing is pending; returns the number of frames that took. */
        fun settle(limit: Int = 200): Int {
            var frames = 0
            while (scene.hasInvalidations()) {
                frame()
                check(++frames < limit) { "The page never became idle" }
            }
            return frames
        }

        fun send(type: PointerEventType, at: Offset, pointer: PointerType = PointerType.Touch, after: Long = 16,
            buttons: PointerButtons? = null) {
            clock += after
            scene.sendPointerEvent(type, at, timeMillis = clock, type = pointer, buttons = buttons)
        }

        fun touches(type: PointerEventType, at: List<Offset>, pressed: Boolean = true) {
            clock += 16
            scene.sendPointerEvent(
                type,
                at.mapIndexed { i, offset -> ComposeScenePointer(PointerId(i + 1L), offset, pressed, PointerType.Touch) },
                timeMillis = clock,
            )
        }

        fun wheel(delta: Float, ctrl: Boolean) {
            clock += 16
            scene.sendPointerEvent(PointerEventType.Scroll, center, Offset(0f, delta), timeMillis = clock,
                type = PointerType.Mouse, keyboardModifiers = PointerKeyboardModifiers(isCtrlPressed = ctrl))
        }

        fun drag(by: Offset, pointer: PointerType = PointerType.Touch, steps: Int = 10, holdBeforeRelease: Boolean = true) {
            val buttons = if (pointer == PointerType.Mouse) PointerButtons(isPrimaryPressed = true) else null
            send(PointerEventType.Press, center, pointer, buttons = buttons)
            for (step in 1..steps) {
                send(PointerEventType.Move, center + by * (step / steps.toFloat()), pointer, buttons = buttons)
                frame()
            }
            if (holdBeforeRelease) send(PointerEventType.Move, center + by, pointer, after = 200, buttons = buttons)
            send(PointerEventType.Release, center + by, pointer, buttons = if (buttons != null) PointerButtons() else null)
        }

        fun tap() {
            send(PointerEventType.Press, center, after = 60)
            send(PointerEventType.Release, center, after = 30)
        }

        override fun close() = scene.close()
    }

    private fun page(context: CoroutineContext = Dispatchers.Unconfined, block: Page.() -> Unit) = Page(context).use {
        it.frame()
        it.settle()
        it.block()
    }

    @Test
    fun `stationary chart requests no frames`() = page {
        assertFalse(scene.hasInvalidations())
        repeat(5) {
            frame(1_000)
            assertFalse(scene.hasInvalidations(), "An idle radar scheduled work")
        }
    }

    @Test
    fun `sideways touch drag turns both axes and does not scroll`() = page {
        drag(Offset(90f, 30f))
        assertTrue(camera.yaw > RadarCamera.DEFAULT_YAW + 0.3f)
        assertTrue(camera.pitch < RadarCamera.DEFAULT_PITCH)
        assertEquals(0, list.firstVisibleItemScrollOffset)
        settle()
    }

    @Test
    fun `vertical and diagonal touch drags scroll the page and leave the chart alone`() {
        for (by in listOf(Offset(0f, -120f), Offset(12f, -120f), Offset(80f, -90f))) page {
            drag(by)
            settle()
            assertTrue(camera.isCanonical, "The radar trapped $by")
            assertTrue(list.firstVisibleItemScrollOffset > 40, "The page did not scroll for $by")
        }
    }

    @Test
    fun `gesture keeps its owner after the direction changes`() = page {
        send(PointerEventType.Press, center)
        send(PointerEventType.Move, center + Offset(30f, 0f))
        send(PointerEventType.Move, center + Offset(30f, -40f))
        val pitch = camera.pitch
        send(PointerEventType.Move, center + Offset(30f, -80f))
        assertNotEquals(pitch, camera.pitch)
        send(PointerEventType.Release, center + Offset(30f, -80f), after = 200)
        settle()
        assertEquals(0, list.firstVisibleItemScrollOffset)
    }

    @Test
    fun `mouse drag turns in any direction with the primary button only`() = page {
        drag(Offset(0f, 60f), PointerType.Mouse)
        assertTrue(camera.pitch < RadarCamera.DEFAULT_PITCH - 0.3f)
        camera.reset()
        val secondary = PointerButtons(isSecondaryPressed = true)
        send(PointerEventType.Press, center, PointerType.Mouse, buttons = secondary)
        send(PointerEventType.Move, center + Offset(60f, 0f), PointerType.Mouse, buttons = secondary)
        send(PointerEventType.Release, center + Offset(60f, 0f), PointerType.Mouse, buttons = PointerButtons())
        assertTrue(camera.isCanonical)
    }

    @Test
    fun `pinch magnifies within bounds and works after the second finger lands`() = page {
        touches(PointerEventType.Press, listOf(center - Offset(20f, 0f)))
        touches(PointerEventType.Press, listOf(center - Offset(20f, 0f), center + Offset(20f, 0f)))
        for (reach in 25..100 step 5) {
            touches(PointerEventType.Move, listOf(center - Offset(reach.toFloat(), 0f), center + Offset(reach.toFloat(), 0f)))
        }
        assertTrue(camera.zoom > 1.2f)
        assertTrue(camera.zoom <= RadarViewport(WIDTH.toFloat(), 208f, 12f, 1f).maxZoom + 0.02f)
        assertEquals(0, list.firstVisibleItemScrollOffset)
        touches(PointerEventType.Release, listOf(center - Offset(100f, 0f), center + Offset(100f, 0f)), pressed = false)
        settle()
    }

    @Test
    fun `plain wheel scrolls the page and only a modified wheel magnifies`() = page {
        wheel(3f, ctrl = false)
        settle()
        assertTrue(camera.isCanonical)
        val scrolled = list.firstVisibleItemScrollOffset
        assertTrue(scrolled > 0 || list.firstVisibleItemIndex > 0)
        wheel(-3f, ctrl = true)
        settle()
        assertTrue(camera.zoom > 1f)
        assertEquals(scrolled, list.firstVisibleItemScrollOffset)
    }

    @Test
    fun `double tap returns to the canonical pose and then goes idle`() = page {
        drag(Offset(80f, 0f))
        settle()
        assertFalse(camera.isCanonical)
        tap()
        assertFalse(scene.hasInvalidations(), "A single tap must not schedule anything")
        tap()
        val frames = settle()
        assertTrue(camera.isCanonical)
        assertTrue(frames in 5..40, "Reset took $frames frames")
        assertFalse(scene.hasInvalidations())
    }

    @Test
    fun `flick inertia is short and then stops requesting frames`() = page {
        drag(Offset(70f, 0f), holdBeforeRelease = false)
        val released = camera.yaw
        val frames = settle()
        assertTrue(camera.yaw > released, "No inertia after a flick")
        assertTrue(frames in 2..40, "Inertia took $frames frames")
        val rest = camera.yaw
        frame(1_000)
        assertEquals(rest, camera.yaw)
        assertFalse(scene.hasInvalidations())
    }

    @Test
    fun `reduced motion keeps direct manipulation without inertia or animated reset`() =
        page(Dispatchers.Unconfined + ReducedMotion) {
            drag(Offset(70f, 0f), holdBeforeRelease = false)
            val released = camera.yaw
            assertNotEquals(RadarCamera.DEFAULT_YAW, released)
            settle()
            assertEquals(released, camera.yaw)
            tap()
            tap()
            assertTrue(settle() <= 3)
            assertTrue(camera.isCanonical)
        }

    @Test
    fun `backgrounding cancels inertia even when resume occurs before the next frame`() = page {
        drag(Offset(70f, 0f), holdBeforeRelease = false)
        frame()
        val before = camera.yaw
        lifecycle.update(false)
        lifecycle.update(true)
        frame()
        settle()
        assertEquals(before, camera.yaw)
        assertFalse(scene.hasInvalidations())
        drag(Offset(-40f, 0f))
        settle()
        assertTrue(camera.yaw < before)
    }

    @Test
    fun `backgrounding stops a reset and retains the current pose`() = page {
        drag(Offset(80f, 0f))
        settle()
        tap()
        tap()
        frame()
        val before = camera.yaw
        lifecycle.update(false)
        frame()
        settle()
        assertEquals(before, camera.yaw)
        assertFalse(scene.hasInvalidations())
        lifecycle.update(true)
        tap()
        tap()
        settle()
        assertTrue(camera.isCanonical)
    }

    @Test
    fun `a primary mouse click focuses the chart for subsequent keyboard input`() = page {
        send(PointerEventType.Press, center, PointerType.Mouse, buttons = PointerButtons(isPrimaryPressed = true))
        send(PointerEventType.Release, center, PointerType.Mouse, buttons = PointerButtons())
        settle()
        assertTrue(camera.focused)
        fun press(key: Key) {
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
            settle()
        }
        press(Key.DirectionRight)
        assertTrue(camera.yaw > RadarCamera.DEFAULT_YAW)
        press(Key.Equals)
        assertTrue(camera.zoom > 1f)
        press(Key.MoveHome)
        assertTrue(camera.isCanonical)
        assertFalse(scene.hasInvalidations())
    }

    @Test
    fun `paired chart CPU-render diagnostic and idle regression guard`() {
        // Same Compose page, viewport, scores and deterministic scroll sequence, flat fallback vs 3D.
        // Alternate order after warming both modes so neither benefits solely from later JVM/Skia warm-up.
        // CPU Skiko timings are diagnostic, not native presentation FPS or a timing gate on shared CI.
        val scrollSamples = mapOf(false to mutableListOf<Long>(), true to mutableListOf<Long>())
        val initialSamples = mapOf(false to mutableListOf<Long>(), true to mutableListOf<Long>())
        val activeSamples = mutableListOf<Long>()
        fun percentile(samples: List<Long>, fraction: Double): Double {
            val sorted = samples.sorted()
            return sorted[(sorted.lastIndex * fraction).toInt()] / 1e6
        }
        fun report(name: String, samples: List<Long>) {
            println("ScoreRadar $name: n=${samples.size} p50=${percentile(samples, 0.50)}ms " +
                "p95=${percentile(samples, 0.95)}ms p99=${percentile(samples, 0.99)}ms")
        }
        fun run(sculpture: Boolean, record: Boolean) = Page(allowSculpture = sculpture).use { page ->
            val initial = measureNanoTime { page.frame(); page.settle() }
            if (record) initialSamples.getValue(sculpture).add(initial)
            assertFalse(page.scene.hasInvalidations())
            fun scroll(frame: Int) {
                page.list.requestScrollToItem(0, frame % 12 * 8)
                page.frame()
            }
            repeat(24) { scroll(it) }
            repeat(60) { frame ->
                val nanos = measureNanoTime { scroll(frame) }
                if (record) scrollSamples.getValue(sculpture).add(nanos)
            }
            page.list.requestScrollToItem(0)
            page.frame()
            page.settle()
            assertFalse(page.scene.hasInvalidations())
            if (sculpture) {
                fun rotate(frame: Int) {
                    page.camera.orient((frame % 20 - 10) * 0.05f, 0.34f)
                    page.frame()
                }
                repeat(24) { rotate(it) }
                repeat(60) { frame ->
                    val nanos = measureNanoTime { rotate(frame) }
                    if (record) activeSamples.add(nanos)
                }
                page.settle()
                assertFalse(page.scene.hasInvalidations())
            }
        }
        run(false, record = false)
        run(true, record = false)
        repeat(4) { round ->
            run(round % 2 != 0, record = true)
            run(round % 2 == 0, record = true)
        }
        val flat = scrollSamples.getValue(false)
        val sculpture = scrollSamples.getValue(true)
        report("flat scroll", flat)
        report("3d scroll", sculpture)
        report("3d active", activeSamples)
        println("ScoreRadar scroll p95 delta: ${percentile(sculpture, 0.95) - percentile(flat, 0.95)}ms")
        // Four warm scene starts per mode are enough to compare the median, not a meaningful p99.
        for ((mode, samples) in initialSamples) {
            println("ScoreRadar ${if (mode) "3d" else "flat"} warm initial plus settle: " +
                "n=${samples.size} p50=${percentile(samples, 0.50)}ms")
        }
    }

    @Test
    fun `leaving the composition cancels a running animation`() = page {
        drag(Offset(70f, 0f), holdBeforeRelease = false)
        frame()
        shown = false
        frame()
        settle(limit = 5)
        val frozen = camera.yaw
        frame(100)
        assertEquals(frozen, camera.yaw)
        assertFalse(scene.hasInvalidations())
    }

    @Test
    fun `scrolling the chart out of sight ends its animation`() = page {
        drag(Offset(70f, 0f), holdBeforeRelease = false)
        frame()
        list.requestScrollToItem(6)
        frame()
        assertTrue(settle(limit = 6) < 6)
    }

    @Test
    fun `cancelled touch leaves a stable pose and accepts the next gesture`() = page {
        send(PointerEventType.Press, center)
        send(PointerEventType.Move, center + Offset(40f, 0f))
        scene.cancelPointers()
        settle()
        val pose = camera.yaw
        drag(Offset(-60f, 0f))
        assertTrue(camera.yaw < pose)
    }

    @Test
    fun `camera movement neither recomposes the page nor redraws its neighbours`() = page {
        val recompositionsBefore = recompositions
        val drawsBefore = neighbourDraws
        drag(Offset(90f, 20f), steps = 30)
        settle()
        assertFalse(camera.isCanonical)
        assertEquals(recompositionsBefore, recompositions)
        assertEquals(drawsBefore, neighbourDraws)
    }

    @Test
    fun `semantics stay the same in every pose`() = page {
        fun tree() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
            .map { it.config.getOrNull(SemanticsProperties.TestTag) to it.boundsInRoot }
        val before = tree()
        assertTrue(before.any { it.first == "sight-score-radar" })
        drag(Offset(90f, 20f))
        settle()
        assertEquals(before, tree())
    }

    @Test
    fun `canonical render is deterministic and extreme scores draw`() {
        fun pixels(score: SightScore, width: Int = 302, height: Int = 208, pose: RadarCamera.() -> Unit = {}): IntArray {
            val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = Dispatchers.Unconfined) {
                TripventoryTheme {
                    ScoreRadar(score, scoreAxisAccents(), Modifier.fillMaxWidth(), height.dp, RadarCamera().apply(pose))
                }
            }
            return scene.use { it.render(0).toComposeImageBitmap().toPixelMap().buffer.copyOf() }
        }
        assertTrue(pixels(SCORE).contentEquals(pixels(SCORE)))
        assertFalse(pixels(SCORE).contentEquals(pixels(SCORE) { orient(0.5f, 0.5f) }))
        val zero = score(0, 0, 0, 0, 0)
        for (extreme in listOf(zero, score(1000, 1000, 1000, 1000, 1000), score(1000, 0, 0, 0, 0))) {
            assertTrue(pixels(extreme).any { it != 0 })
        }
        // Too small for facets: the flat fallback ignores the camera.
        assertTrue(pixels(SCORE, 120, 90).contentEquals(pixels(SCORE, 120, 90) { orient(0.5f, 0.5f) }))
    }

    private fun ImageComposeScene.cancelPointers() =
        // A second pointer stream of another type cancels the active touch, as the platform hosts do.
        sendPointerEvent(PointerEventType.Release, Offset(-1f, -1f), type = PointerType.Touch)

    private inline fun <T> ImageComposeScene.use(block: (ImageComposeScene) -> T): T = try {
        block(this)
    } finally {
        close()
    }

    private fun SemanticsNode.subtree(): List<SemanticsNode> = listOf(this) + children.flatMap { it.subtree() }

    private companion object {
        const val WIDTH = 360
        const val HEIGHT = 640
        const val TOP = 120
        fun score(a: Int, b: Int, c: Int, d: Int, e: Int) = SightScore(a, b, c, d, e, "Synthetic.", "https://example.invalid")
        val SCORE = score(991, 620, 880, 450, 720)
    }
}
