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
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.TravelMode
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
    // Render-only facts may refer to local catalogue projections. Never use this for export or serialization.
    val renderSnapshot: MotionFactSnapshot = preview.snapshot,
    // Undecorated planner script for TV-513/TV-515 server authorization (preview decorations are local-only).
    val plannerScript: MotionScript? = plan?.script,
) {
    val script: MotionScript? get() = plan?.script
    val fallback: Boolean get() = plan?.fallback == true
    val usesCachedReads: Boolean get() = preview.usesCachedReads
    val prefersShortRecap: Boolean get() = plan?.beats.orEmpty().map { it.metric }.distinct().size <= 1

    fun hasMissingAtlasGeometry(atlasKeys: Set<String>): Boolean = preview.geography.any { it.mapKey !in atlasKeys }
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
        currentYear: Int,
        storyContext: StoryContext? = null,
        selectedFacts: MotionFactSnapshot? = null,
    ): WrappedMotionStory {
        require((storyContext?.kind?.needsRef == true) == (selectedFacts != null))
        val preview = if (selectedFacts != null) WrappedMotionPreview(selectedFacts, usesCachedReads = false)
        else WrappedMotionSnapshot.build(input, year, locale, WrappedMotionCatalogue.VERSION, showGeography)
        val context = storyContext ?: if (year == null) {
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
                // The selected story topics must not depend on permission to display names.
                // A country beat has the same priority in anonymous and identifying previews.
                preferredMetrics = setOf(if (year == null) "selectedCountryList" else "recentCountries"),
            ),
        )
        val plan = (result as? StoryPlanResult.Planned)?.plan
        val timeline = plan?.script?.let { MotionTimelineCompiler.compile(it) }
        // The serialized base retains all eligible and skipped facts. Only facts actually referenced by the
        // local story occupy render slots, leaving bounded room for presentation-only flags and rankings.
        val used = plan?.script?.scenes.orEmpty().flatMap { it.factRefList }.toSet()
        val base = WrappedMotionStory(preview, plan, timeline,
            renderSnapshot = preview.snapshot.copy(facts = preview.snapshot.facts.filter { it.id in used }),
            plannerScript = plan?.script)
        if (selectedFacts != null) return base
        val original = if (year != null && year < currentYear)
            withYearComparison(base, input, year) else base
        return withGeography(withTravelModes(original, input, year), input, atlasAvailable, atlasKeys)
    }

    private fun withYearComparison(story: WrappedMotionStory, input: WrappedInput, year: Int): WrappedMotionStory {
        if (year <= 1900) return story
        val countsByYear = input.videoFlightCountsByYear ?: return story
        val plan = story.plan ?: return story
        val scene = plan.script.scenes.filterIsInstance<MotionScene.Stat>().firstOrNull {
            it.headlineKey == "motion.story.year.recordedFlights"
        } ?: return story
        val snapshot = story.renderSnapshot
        if (snapshot.facts.size >= MotionFactLimits.MAX_FACTS) return story
        val current = snapshot.facts.firstOrNull { it.id == scene.factRefs.singleOrNull() } ?: return story
        val previousCount = countsByYear[year - 1] ?: 0L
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

    /** A bounded ranking of recorded completed trips; no names, routes or inferred dates. */
    private fun withTravelModes(story: WrappedMotionStory, input: WrappedInput, year: Int?): WrappedMotionStory {
        if (input.motionCoverage.trips == WrappedReadCoverage.UNAVAILABLE) return story
        val plan = story.plan ?: return story
        val beat = plan.beats.firstOrNull { it.metric == "completedTrips" } ?: return story
        val scene = plan.script.scenes.filterIsInstance<MotionScene.Stat>().firstOrNull { it.id == beat.sceneId } ?: return story
        val snapshot = story.renderSnapshot
        val fact = snapshot.facts.firstOrNull { it.id == scene.factRefs.singleOrNull() } ?: return story
        val modes = input.trips.filter { year == null || it.year == year }
            .groupingBy { TravelMode.fromApi(it.mode) }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<TravelMode, Int>> { it.value }.thenBy { it.key.ordinal })
            .take(minOf(3, MotionFactLimits.MAX_FACTS - snapshot.facts.size))
        if (modes.size < 2) return story
        val rows = modes.map { (mode, count) ->
            fact.copy(id = MotionFactIds.derive("wrapped-mode-ranking", "${year ?: "all"}/${mode.name}"),
                value = MotionFactValue.Count(count.toLong()), methodKey = "motion.method.completedTripsByMode",
                labelKey = "motion.mode.${mode.name.lowercase()}")
        }
        val rank = MotionScene.RankedList(id = scene.id, frames = scene.frames, transition = scene.transition,
            transitionFrames = scene.transitionFrames, easing = scene.easing, headlineKey = "motion.story.tripModes",
            factRefs = listOf(fact.id) + rows.map { it.id })
        return replaceBeat(story, scene.id, listOf(rank), snapshot.facts + rows)
    }

    private fun withGeography(story: WrappedMotionStory, input: WrappedInput, atlasAvailable: Boolean, atlasKeys: Set<String>?): WrappedMotionStory {
        val plan = story.plan ?: return story
        val preview = story.preview
        if (!preview.snapshot.privacy.showNames || preview.geography.isEmpty()) return story
        val countryBeat = plan.beats.firstOrNull { it.metric == "selectedCountryList" || it.metric == "mappedCountries" || it.metric == "recentCountries" } ?: return story
        val countryScene = plan.script.scenes.firstOrNull { it.id == countryBeat.sceneId } ?: return story
        val snapshot = story.renderSnapshot
        val fact = snapshot.facts.firstOrNull { it.id == countryScene.factRefList.firstOrNull() } ?: return story
        val mapped = if (atlasAvailable) preview.geography.filter { atlasKeys == null || it.mapKey in atlasKeys } else emptyList()
        val available = MotionFactLimits.MAX_FACTS - snapshot.facts.size
        val flagFrames = minOf(90, countryScene.frames - 60)
        val visitDates = input.countries.groupBy { it.mapKey }.mapValues { (_, entries) ->
            entries.mapNotNull { it.lastVisitedOn?.let { date ->
                runCatching { kotlinx.datetime.LocalDate.parse(date) }.getOrNull()
            } }.maxOrNull()
        }
        val flagLimit = if (flagFrames in 1 until 90) 4 else 6
        val sample = preview.geography.sortedWith(compareByDescending<WrappedMotionCountry> { visitDates[it.mapKey] }
            .thenBy { it.mapKey }).take(minOf(flagLimit, available))
        // Positional render slots, never hashes of a country identity.
        val flags = sample.mapIndexed { index, country ->
            MotionFactIds.derive("wrapped-local-flag-slot", index.toString()) to country
        }.toMap()
        val hasMap = mapped.isNotEmpty()
        val canSplit = flags.isNotEmpty() && countryScene.frames >= 120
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
            if (!hasMap && canSplit) {
                add(when (countryScene) {
                    is MotionScene.CollectionReveal -> countryScene.copy(frames = countryScene.frames - flagFrames)
                    is MotionScene.Stat -> countryScene.copy(frames = countryScene.frames - flagFrames)
                    else -> countryScene
                })
            }
            if (useFlags) add(MotionScene.FlagGrid(
                id = if (canSplit) "country_flags" else countryScene.id,
                frames = if (canSplit) flagFrames else countryScene.frames,
                transition = if (canSplit) MotionTransition.CUT else countryScene.transition,
                transitionFrames = if (canSplit) 0 else countryScene.transitionFrames,
                factRefs = flags.keys.toList(), creditKey = "motion.geo.flagSample",
            ))
        }
        if (replacement.isEmpty()) return story
        val enhanced = replaceBeat(story, countryScene.id, replacement, snapshot.facts + flagFacts)
        if (enhanced === story) return story
        return enhanced.copy(flagCountries = if (useFlags) flags else emptyMap(), mapCountries = mapped)
    }

    private fun replaceBeat(
        story: WrappedMotionStory, sceneId: String, replacement: List<MotionScene>, facts: List<MotionFact>,
    ): WrappedMotionStory {
        val plan = story.plan ?: return story
        val snapshot = story.renderSnapshot.copy(facts = facts)
        val script = plan.script.copy(scenes = plan.script.scenes.flatMap { if (it.id == sceneId) replacement else listOf(it) })
        if (MotionFactValidator.validate(snapshot).isNotEmpty() || MotionValidator.validate(script, snapshot.factIds).isNotEmpty()) return story
        val timeline = MotionTimelineCompiler.compile(script)
        if (timeline.totalFrames != story.timeline?.totalFrames) return story
        val beats = plan.beats.flatMap { beat ->
            if (beat.sceneId != sceneId) listOf(beat) else replacement.map { scene ->
                beat.copy(sceneId = scene.id, factIds = scene.factRefList, frames = scene.frames)
            }
        }
        return story.copy(renderSnapshot = snapshot, plan = plan.copy(script = script, beats = beats), timeline = timeline)
    }
}
