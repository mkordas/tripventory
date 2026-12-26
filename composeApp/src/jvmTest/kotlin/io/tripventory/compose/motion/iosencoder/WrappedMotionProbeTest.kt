package io.tripventory.compose.motion.iosencoder

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@OptIn(InternalComposeUiApi::class)
class WrappedMotionProbeTest {
    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    @Test
    fun canonicalProfileAndBoundaries() {
        val probe = WrappedMotionProbe(600)
        assertEquals(2160, probe.profile.width)
        assertEquals(3840, probe.profile.height)
        assertEquals(60, probe.profile.fps)
        assertEquals(true, probe.profile.silent)
        assertFailsWith<IllegalArgumentException> { WrappedMotionProbe(599) }
        assertFailsWith<IllegalArgumentException> { WrappedMotionProbe(3601) }
        val bitmap = ImageBitmap(120, 200)
        assertFailsWith<IllegalArgumentException> { probe.render(-1, bitmap) }
        assertFailsWith<IllegalArgumentException> { probe.render(600, bitmap) }
    }

    @Test
    fun counterSurvivesSeeksAndReuseOfTheSameSurface() {
        val probe = WrappedMotionProbe(3600)
        val bitmap = ImageBitmap(120, 200)
        val pixels = IntArray(120 * 200)
        for (frame in listOf(0, 1, 59, 60, 599, 2048, 3599, 0)) {
            probe.render(frame, bitmap)
            bitmap.readPixels(pixels)
            assertEquals(0xFFDC3424.toInt(), pixels[25 * 120 + 60])
            assertEquals(0xFF1844D8.toInt(), pixels[175 * 120 + 60])
            repeat(12) { bit ->
                assertEquals(if ((frame shr bit) % 2 == 1) -1 else 0xFF000000.toInt(), pixels[100 * 120 + bit * 10 + 5])
            }
        }
    }
}
