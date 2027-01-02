package io.tripventory.compose.timelinefilm

import io.tripventory.shared.domain.timeline.TimelineLength
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimelineEncodeCadenceTest {
    @Test
    fun onlyThirtyAvailableStillExportsAtThirtyOnEitherStage() {
        val slow = TimelineEncodeChoice("avc1.640028", "prefer-software", 30)
        for (gpu in listOf(true, false)) {
            val choice = requireNotNull(timelineEncodeChoice(gpu, null, slow))
            assertEquals(slow, choice)
            assertEquals(2, choice.step)
            assertEquals(90, TimelineLength.LONG.frames * TimelineLength.PICTURES / choice.step / choice.fps)
        }
    }

    @Test
    fun stagesUseTheirOwnProvenCodecAndPreserveDuration() {
        val fast = TimelineEncodeChoice("avc1.64002a", "no-preference", 60)
        val slow = TimelineEncodeChoice("avc1.640028", "prefer-software", 30)
        assertEquals(fast, timelineEncodeChoice(true, fast, slow))
        assertEquals(slow, timelineEncodeChoice(false, fast, slow))
        assertEquals(fast, timelineEncodeChoice(false, fast, null))
        assertNull(timelineEncodeChoice(true, null, null))
        assertEquals(1, fast.step)
    }
}
