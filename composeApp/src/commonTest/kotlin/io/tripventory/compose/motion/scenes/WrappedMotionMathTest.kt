package io.tripventory.compose.motion.scenes

import io.tripventory.compose.wrapped.BarRow
import io.tripventory.compose.wrapped.RankRow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WrappedMotionMathTest {
    @Test
    fun `row progress is staggered monotonic and complete at full reveal`() {
        for (n in 1..8) {
            for (i in 0 until n) {
                var prev = -1f
                for (r in 0..1000 step 50) {
                    val v = WrappedMotionMath.rowProgress(r, i, n)
                    assertTrue(v in 0f..1f && v >= prev)
                    prev = v
                }
                assertEquals(1f, WrappedMotionMath.rowProgress(1000, i, n))
            }
            assertEquals(0f, WrappedMotionMath.rowProgress(0, n - 1, n))
        }
        assertTrue(WrappedMotionMath.rowProgress(400, 0, 4) > WrappedMotionMath.rowProgress(400, 3, 4))
    }

    @Test
    fun `ranking keeps order, caps at eight and sanitises fractions`() {
        val rows = (1..12).map { RankRow(it, "n$it", null, "$it", if (it == 3) Float.NaN else if (it == 4) 7f else -1f) }
        val out = WrappedMotionMath.rankRows(rows)
        assertEquals((1..8).toList(), out.map { it.rank })
        assertEquals(listOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f), out.map { it.fraction })
        assertEquals(emptyList(), WrappedMotionMath.rankRows(emptyList()))
    }

    @Test
    fun `bars never go negative and are capped`() {
        val out = WrappedMotionMath.bars((1..30).map { BarRow("m$it", if (it == 2) -5L else it.toLong()) })
        assertEquals(WrappedMotionMath.MAX_BARS, out.size)
        assertEquals(0L, out[1].value)
        assertEquals(emptyList(), WrappedMotionMath.bars(emptyList()))
    }
}
