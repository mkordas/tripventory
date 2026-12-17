package io.tripventory.compose.wrapped

import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionCamera
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactLimits
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.MotionTransition
import io.tripventory.shared.domain.motion.MotionValidator
import io.tripventory.shared.domain.wrapped.WrappedMotionCountry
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
    val flagCountries: Map<String, WrappedMotionCountry> = emptyMap(),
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
        showGeography: Boolean = false,
        atlasAvailable: Boolean = false,
    ): WrappedMotionStory {
        val preview = WrappedMotionSnapshot.build(input, year, locale, WrappedMotionCatalogue.VERSION, showGeography)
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
        val original = WrappedMotionStory(preview, plan, timeline)
        if (plan == null || preview.geography.isEmpty()) return original
        // Enhance the existing country beat only. Never change total duration or invent a dated visit.
        val countryBeat = plan.beats.firstOrNull { it.metric == "selectedCountryList" || it.metric == "recentCountries" } ?: return original
        val countryScene = plan.script.scenes.firstOrNull { it.id == countryBeat.sceneId } ?: return original
        val fact = preview.snapshot.facts.firstOrNull { it.id == countryScene.factRefList.firstOrNull() } ?: return original
        val available = MotionFactLimits.MAX_FACTS - preview.snapshot.facts.size
        val flags = preview.geography.take(minOf(MotionLimits.MAX_FLAG_GRID, available)).associateBy {
            MotionFactIds.derive("wrapped-country-preview", it.mapKey)
        }
        val canSplit = atlasAvailable && flags.isNotEmpty() && countryScene.frames >= 120
        val useFlags = flags.isNotEmpty() && (canSplit || !atlasAvailable)
        val flagFacts = if (useFlags) flags.keys.map { id ->
            MotionFact(id, MotionFactKind.ENTITY, fact.scope, fact.precision, MotionFactValue.Present,
                "motion.method.countryPreview", fact.provenance, labelKey = null)
        } else emptyList()
        val replacement = buildList {
            if (atlasAvailable) add(MotionScene.MapSequence(
                id = countryScene.id, frames = if (canSplit) countryScene.frames - 60 else countryScene.frames,
                transition = countryScene.transition, transitionFrames = countryScene.transitionFrames,
                easing = countryScene.easing, factRefs = listOf(fact.id), camera = MotionCamera.WORLD,
            ))
            if (useFlags) add(MotionScene.FlagGrid(
                id = if (canSplit) "country_flags" else countryScene.id,
                frames = if (canSplit) 60 else countryScene.frames,
                transition = if (canSplit) MotionTransition.CUT else countryScene.transition,
                transitionFrames = if (canSplit) 0 else countryScene.transitionFrames,
                factRefs = flags.keys.toList(), creditKey = "motion.geo.flagSample",
            ))
        }
        if (replacement.isEmpty()) return original
        val snapshot = preview.snapshot.copy(facts = preview.snapshot.facts + flagFacts)
        val script = plan.script.copy(scenes = plan.script.scenes.flatMap { if (it.id == countryScene.id) replacement else listOf(it) })
        if (MotionFactValidator.validate(snapshot).isNotEmpty() || MotionValidator.validate(script, snapshot.factIds).isNotEmpty()) return original
        val enhancedTimeline = MotionTimelineCompiler.compile(script)
        if (enhancedTimeline.totalFrames != duration.totalFrames) return original
        val enhancedBeats = plan.beats.flatMap { beat ->
            if (beat.sceneId != countryScene.id) listOf(beat) else replacement.map { scene ->
                beat.copy(sceneId = scene.id, factIds = scene.factRefList, frames = scene.frames)
            }
        }
        return WrappedMotionStory(preview.copy(snapshot = snapshot), plan.copy(script = script, beats = enhancedBeats),
            enhancedTimeline, if (useFlags) flags else emptyMap())
    }
}
