package io.tripventory.compose.wrapped

import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.compose.motion.scenes.MotionSceneRequirements
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionCoverage
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import io.tripventory.shared.domain.motion.story.StoryDuration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WrappedMotionAssemblerTest {
    private fun input(flights: Int = 3) = WrappedInput(
        flights = List(flights) {
            WrappedFlight(year = 2020, month = 5, originCode = "KRK", destinationCode = "FRA", distanceKm = 800.0)
        },
        motionCoverage = WrappedMotionCoverage(timedFlights = WrappedReadCoverage.CACHED),
    )

    @Test
    fun yearAndLifetimeStoriesAreExactPresets() {
        val year = WrappedMotionAssembler.story(input(), 2020, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16)
        val life = WrappedMotionAssembler.story(input(), null, "en", StoryDuration.STANDARD_30S, MotionFormat.PORTRAIT_4_5)
        assertNotNull(year.timeline)
        assertNotNull(life.timeline)
        assertEquals(450, year.timeline!!.totalFrames)
        assertEquals(900, life.timeline!!.totalFrames)
        assertEquals(MotionFormat.STORY_9_16, year.script!!.format)
        assertEquals(MotionFormat.PORTRAIT_4_5, life.script!!.format)
        assertTrue(year.usesCachedReads)
        assertFalse(year.fallback)
        assertEquals(
            year.script,
            WrappedMotionAssembler.story(input(), 2020, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16).script,
        )
    }

    @Test
    fun emptyHistoryIsATruthfulFallback() {
        val empty = WrappedInput(motionCoverage = WrappedMotionCoverage(timedFlights = WrappedReadCoverage.CACHED))
        val story = WrappedMotionAssembler.story(empty, null, "pl", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16)
        assertTrue(story.fallback)
        assertEquals(listOf("hook", "end"), story.script!!.scenes.map { it.id })
        assertEquals(450, story.timeline!!.totalFrames)
    }

    @Test
    fun sparseStoriesRespectBasicRendererDurationLimits() {
        for (duration in StoryDuration.entries) {
            for (data in listOf(WrappedInput(), input(1), input(3))) {
                val story = WrappedMotionAssembler.story(data, null, "en", duration, MotionFormat.STORY_9_16)
                val script = assertNotNull(story.script)
                assertEquals(duration.totalFrames, story.timeline?.totalFrames)
                script.scenes.filter { it is MotionScene.Hook || it is MotionScene.Stat || it is MotionScene.EndCard }.forEach {
                    assertTrue(MotionSceneRequirements.issues(it).isEmpty(), it.toString())
                }
            }
        }
    }

    @Test
    fun unknownCacheIsNotZeroFlights() {
        val story = WrappedMotionAssembler.story(WrappedInput(), 2020, "en", StoryDuration.SHORT_15S, MotionFormat.STORY_9_16)
        assertTrue(story.fallback)
        assertFalse(story.usesCachedReads)
    }
}
