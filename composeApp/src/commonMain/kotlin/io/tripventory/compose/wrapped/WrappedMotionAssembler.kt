package io.tripventory.compose.wrapped

import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.motion.MotionTimeline
import io.tripventory.shared.domain.motion.MotionTimelineCompiler
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import io.tripventory.shared.domain.motion.story.MotionStoryPlanner
import io.tripventory.shared.domain.motion.story.StoryDuration
import io.tripventory.shared.domain.motion.story.StoryPlan
import io.tripventory.shared.domain.motion.story.StoryPlanRequest
import io.tripventory.shared.domain.motion.story.StoryPlanResult
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionPreview
import io.tripventory.shared.domain.wrapped.WrappedMotionSnapshot

internal object WrappedMotionCatalogue {
    const val VERSION = "catalogue-2026.12"
}

internal object WrappedMotionSeed {
    fun of(year: Int?, duration: StoryDuration, format: MotionFormat): Long {
        val y = (year ?: 0).toLong()
        return ((y * 31 + duration.totalFrames) * 7 + format.ordinal) and MotionLimits.MAX_SEED
    }
}

internal fun WrappedFormat.toMotion(): MotionFormat = when (this) {
    WrappedFormat.STORY_9_16 -> MotionFormat.STORY_9_16
    WrappedFormat.PORTRAIT_4_5 -> MotionFormat.PORTRAIT_4_5
}

internal data class WrappedMotionStory(
    val preview: WrappedMotionPreview,
    val plan: StoryPlan?,
    val timeline: MotionTimeline?,
) {
    val script: MotionScript? get() = plan?.script
    val fallback: Boolean get() = plan?.fallback == true
    val usesCachedReads: Boolean get() = preview.usesCachedReads
}

internal object WrappedMotionAssembler {
    fun story(
        input: WrappedInput,
        year: Int?,
        locale: String,
        duration: StoryDuration,
        format: MotionFormat,
        explorerRankEnabled: Boolean = false,
    ): WrappedMotionStory {
        val preview = WrappedMotionSnapshot.build(input, year, locale, WrappedMotionCatalogue.VERSION)
        val context = if (year == null) {
            StoryContext(StoryContextKind.LIFETIME)
        } else {
            StoryContext(StoryContextKind.YEAR, year)
        }
        val result = MotionStoryPlanner.plan(
            StoryPlanRequest(
                snapshot = preview.snapshot,
                context = context,
                seed = WrappedMotionSeed.of(year, duration, format),
                duration = duration,
                format = format,
                explorerRankEnabled = explorerRankEnabled,
            ),
        )
        val plan = (result as? StoryPlanResult.Planned)?.plan
        val timeline = plan?.script?.let { MotionTimelineCompiler.compile(it) }
        return WrappedMotionStory(preview, plan, timeline)
    }
}
