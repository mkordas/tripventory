package io.tripventory.compose

import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AirlineRasterSamplingTest {
    @Test
    fun fitsExactPhysicalPixelsWithoutUpscaling() {
        assertEquals(IntSize(118, 22), airlineRasterFit(IntSize(640, 119), IntSize(118, 30)))
        assertEquals(IntSize(46, 28), airlineRasterFit(IntSize(640, 389), IntSize(46, 38)))
        assertEquals(IntSize(249, 83), airlineRasterFit(IntSize(249, 83), IntSize(400, 160)))
        assertEquals(IntSize(1, 1), airlineRasterFit(IntSize(640, 1), IntSize(1, 1)))
        assertEquals(listOf(IntSize(320, 60), IntSize(160, 30), IntSize(118, 22)),
            airlineRasterReductionSizes(IntSize(640, 119), IntSize(118, 22)))
    }

    @Test
    fun thinAlternatingInkSurvivesLargeReductionAndTransparentPixelsStayTransparent() {
        val image = ImageBitmap(8, 8)
        val canvas = Canvas(image)
        val paint = Paint().apply { color = Color.Transparent; isAntiAlias = false; blendMode = BlendMode.Src }
        canvas.drawRect(0f, 0f, 8f, 8f, paint)
        paint.color = Color.Black
        for (y in 0 until 8) for (x in 0 until 8) {
            if ((x + y) % 2 == 0) canvas.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, paint)
        }
        val ink = AirlineInkBounds(0, 0, 8, 8)
        val target = prefilterAirlineRaster(image, ink, IntSize(1, 1))
        val pixels = IntArray(1)
        target.readPixels(pixels)
        val alpha = pixels[0] ushr 24
        assertTrue(alpha in 120..135, "Half the ink coverage must remain, got alpha=$alpha")
        assertEquals(0, pixels[0] and 0xffffff)
        assertSame(image, prefilterAirlineRaster(image, ink, IntSize(8, 8)))
    }

    @Test
    fun croppingNeverSamplesOutsideTheApprovedBounds() {
        val image = ImageBitmap(4, 4)
        val canvas = Canvas(image)
        val paint = Paint().apply { color = Color.Red; isAntiAlias = false }
        canvas.drawRect(0f, 0f, 4f, 4f, paint)
        paint.color = Color.Blue
        canvas.drawRect(1f, 1f, 3f, 3f, paint)
        val target = prefilterAirlineRaster(image, AirlineInkBounds(1, 1, 2, 2), IntSize(2, 2))
        val pixels = IntArray(4)
        target.readPixels(pixels)
        assertTrue(pixels.all { it == 0xff0000ff.toInt() })
    }
}
