package io.tripventory.compose.wrapped

import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionCamera
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactPrecision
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
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage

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
    val mapCountries: List<WrappedMotionCountry> = emptyList(),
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
        atlasKeys: Set<String>? = null,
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
                preferredMetrics = if (preview.geography.isEmpty()) emptySet()
                    else setOf(if (year == null) "mappedCountries" else "recentCountries"),
            ),
        )
        val plan = (result as? StoryPlanResult.Planned)?.plan
        val timeline = plan?.script?.let { MotionTimelineCompiler.compile(it) }
        val base = WrappedMotionStory(preview, plan, timeline)
        val original = if (year != null) withYearComparison(base, input, year) else base
        return withGeography(original, atlasAvailable, atlasKeys)
    }

    private fun withYearComparison(story: WrappedMotionStory, input: WrappedInput, year: Int): WrappedMotionStory {
        if (year <= 1900 || input.motionCoverage.timedFlights == WrappedReadCoverage.UNAVAILABLE) return story
        val plan = story.plan ?: return story
        val scene = plan.script.scenes.filterIsInstance<MotionScene.Stat>().firstOrNull {
            it.headlineKey == "motion.story.year.timedFlightsLocal"
        } ?: return story
        val snapshot = story.preview.snapshot
        if (snapshot.facts.size >= MotionFactLimits.MAX_FACTS) return story
        val current = snapshot.facts.firstOrNull { it.id == scene.factRefs.singleOrNull() } ?: return story
        val previousCount = input.flights.count { it.year == year - 1 }.toLong()
        // Same completed-flight source and definition; an absent previous year is not evidence of a zero.
        if (previousCount == 0L || current.precision != MotionFactPrecision.EXACT || current.value !is MotionFactValue.Count) return story
        val previous = current.copy(
            id = MotionFactIds.derive("wrapped-flight-comparison", (year - 1).toString()),
            scope = MotionFactScope(MotionFactScopeKind.YEAR, year - 1),
            value = MotionFactValue.Count(previousCount),
            labelKey = "motion.fact.previousYear",
        )
        val selected = current.copy(labelKey = "motion.fact.selectedYear")
        val facts = snapshot.facts.map { if (it.id == current.id) selected else it } + previous
        val comparison = MotionScene.Comparison(
            id = scene.id, frames = scene.frames, transition = scene.transition, transitionFrames = scene.transitionFrames,
            easing = scene.easing, headlineKey = "motion.story.year.flightComparison", methodKey = "motion.compare.flightYears",
            factRefs = listOf(selected.id, previous.id),
        )
        return replaceBeat(story, scene.id, listOf(comparison), facts)
    }

    private fun withGeography(story: WrappedMotionStory, atlasAvailable: Boolean, atlasKeys: Set<String>?): WrappedMotionStory {
        val plan = story.plan ?: return story
        val preview = story.preview
        if (!preview.snapshot.privacy.showNames || preview.geography.isEmpty()) return story
        val countryBeat = plan.beats.firstOrNull { it.metric == "mappedCountries" || it.metric == "recentCountries" } ?: return story
        val countryScene = plan.script.scenes.firstOrNull { it.id == countryBeat.sceneId } ?: return story
        val fact = preview.snapshot.facts.firstOrNull { it.id == countryScene.factRefList.firstOrNull() } ?: return story
        val mapped = if (atlasAvailable) preview.geography.filter { atlasKeys == null || it.mapKey in atlasKeys } else emptyList()
        val available = MotionFactLimits.MAX_FACTS - preview.snapshot.facts.size
        val flagFrames = minOf(90, countryScene.frames - 60)
        val flagLimit = if (mapped.isNotEmpty() && flagFrames < 90) 6 else MotionLimits.MAX_FLAG_GRID
        val flags = preview.geography.take(minOf(flagLimit, available)).associateBy {
            MotionFactIds.derive("wrapped-country-preview", it.mapKey)
        }
        val hasMap = mapped.isNotEmpty()
        val canSplit = hasMap && flags.isNotEmpty() && countryScene.frames >= 120
        val useFlags = flags.isNotEmpty() && (canSplit || !hasMap)
        val flagFacts = if (useFlags) flags.keys.map { id ->
            MotionFact(id, MotionFactKind.ENTITY, fact.scope, fact.precision, MotionFactValue.Present,
                "motion.method.countryPreview", fact.provenance, labelKey = null)
        } else emptyList()
        val replacement = buildList {
            if (hasMap) add(MotionScene.MapSequence(
                id = countryScene.id, frames = if (canSplit) countryScene.frames - flagFrames else countryScene.frames,
                transition = countryScene.transition, transitionFrames = countryScene.transitionFrames,
                easing = countryScene.easing, factRefs = listOf(fact.id), camera = MotionCamera.WORLD,
            ))
            if (useFlags) add(MotionScene.FlagGrid(
                id = if (canSplit) "country_flags" else countryScene.id,
                frames = if (canSplit) flagFrames else countryScene.frames,
                transition = if (canSplit) MotionTransition.CUT else countryScene.transition,
                transitionFrames = if (canSplit) 0 else countryScene.transitionFrames,
                factRefs = flags.keys.toList(), creditKey = "motion.geo.flagSample",
            ))
        }
        if (replacement.isEmpty()) return story
        val enhanced = replaceBeat(story, countryScene.id, replacement, preview.snapshot.facts + flagFacts)
        if (enhanced === story) return story
        return enhanced.copy(flagCountries = if (useFlags) flags else emptyMap(), mapCountries = mapped)
    }

    private fun replaceBeat(
        story: WrappedMotionStory, sceneId: String, replacement: List<MotionScene>, facts: List<MotionFact>,
    ): WrappedMotionStory {
        val plan = story.plan ?: return story
        val snapshot = story.preview.snapshot.copy(facts = facts)
        val script = plan.script.copy(scenes = plan.script.scenes.flatMap { if (it.id == sceneId) replacement else listOf(it) })
        if (MotionFactValidator.validate(snapshot).isNotEmpty() || MotionValidator.validate(script, snapshot.factIds).isNotEmpty()) return story
        val timeline = MotionTimelineCompiler.compile(script)
        if (timeline.totalFrames != story.timeline?.totalFrames) return story
        val beats = plan.beats.flatMap { beat ->
            if (beat.sceneId != sceneId) listOf(beat) else replacement.map { scene ->
                beat.copy(sceneId = scene.id, factIds = scene.factRefList, frames = scene.frames)
            }
        }
        return story.copy(preview = story.preview.copy(snapshot = snapshot), plan = plan.copy(script = script, beats = beats), timeline = timeline)
    }
}
