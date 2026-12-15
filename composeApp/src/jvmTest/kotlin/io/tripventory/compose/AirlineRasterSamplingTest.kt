package io.tripventory.compose

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Headless JVM verifies the exact sampling plan. Real alpha compositing and sampling
 * are covered by the browser's actual rendered-pixel regression, not a mock GPU.
 */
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
    fun passesCropOnceThenReduceWithoutSkippingThinInk() {
        val passes = airlineRasterPasses(IntSize(660, 140), AirlineInkBounds(10, 7, 640, 119), IntSize(118, 22))
        assertEquals(listOf(
            AirlineRasterPass(IntOffset(10, 7), IntSize(640, 119), IntSize(320, 60)),
            AirlineRasterPass(IntOffset.Zero, IntSize(320, 60), IntSize(160, 30)),
            AirlineRasterPass(IntOffset.Zero, IntSize(160, 30), IntSize(118, 22))
        ), passes)
        assertTrue(passes.all { it.source.width <= it.target.width * 2 && it.source.height <= it.target.height * 2 })
    }

    @Test
    fun cropOnlyIsOnePassAndExactFullSizeNeedsNoAllocation() {
        assertEquals(listOf(AirlineRasterPass(IntOffset(1, 1), IntSize(2, 2), IntSize(2, 2))),
            airlineRasterPasses(IntSize(4, 4), AirlineInkBounds(1, 1, 2, 2), IntSize(2, 2)))
        assertTrue(airlineRasterPasses(IntSize(4, 4), AirlineInkBounds(0, 0, 4, 4), IntSize(4, 4)).isEmpty())
        assertFailsWith<IllegalArgumentException> {
            airlineRasterPasses(IntSize(4, 4), AirlineInkBounds(3, 3, 2, 2), IntSize(2, 2))
        }
        assertFailsWith<IllegalArgumentException> {
            airlineRasterPasses(IntSize(4, 4), AirlineInkBounds(0, 0, 4, 4), IntSize(5, 5))
        }
    }
}
