package io.tripventory.compose.motion.export

import java.nio.ByteBuffer
import kotlin.test.*

class MotionYuv420Test {
    @Test fun limitedRangeAndPaddedInterleavedChroma() {
        val c = MotionYuv420(6)
        val y = ByteBuffer.allocate(16)
        val uv = ByteBuffer.allocate(8)
        val u = MotionPlane(uv.duplicate().apply { position(1) }, 8, 2)
        val v = MotionPlane(uv, 8, 2)
        repeat(2) { c.rows[it * 6 + 2] = 0xffffff
            c.rows[it * 6 + 3] = 0xffffff
            c.rows[it * 6 + 4] = 0xff0000
            c.rows[it * 6 + 5] = 0xff0000
        }
        c.writePair(0, MotionPlane(y, 8, 1), u, v)
        val row = listOf(16, 16, 235, 235, 63, 63, 0, 0)
        assertEquals(row + row, y.array().map { it.toInt() and 255 })
        assertEquals(listOf(128, 128, 128, 128, 240, 102, 0, 0), uv.array().map { it.toInt() and 255 })
    }

    @Test fun exactClockDoesNotAccumulateRoundingError() {
        for (frame in 0 until 3600) assertTrue(motionPtsUs(frame + 1) - motionPtsUs(frame) in 16666L..16667L)
        assertEquals(60_000_000L, motionPtsUs(3600))
    }
}
