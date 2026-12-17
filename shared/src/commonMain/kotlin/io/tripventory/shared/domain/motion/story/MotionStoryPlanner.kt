package io.tripventory.shared.domain.motion.story

import io.tripventory.shared.domain.motion.MotionError
import io.tripventory.shared.domain.motion.MotionErrorCode
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.motion.MotionTransition
import io.tripventory.shared.domain.motion.MotionValidator
import io.tripventory.shared.domain.motion.StoryContextKind

/**
 * Deterministic personal story planner (TV-510): eligible facts -> scored beats -> bounded 15/30 s [MotionScript].
 *
 * Pure: no clock, I/O, randomness or AI. The same request always yields the same plan; every ordering has a total
 * tie-break (score, narrative order, topic, fact id). The planner only selects and orders facts it was handed. It
 * never invents a figure, a first-time claim or an award date: headline keys are built from the fact's scope and
 * metric only (`motion.story.<year|lifetime|current>.<metric>`), and there is no key vocabulary for "earned in".
 */
object MotionStoryPlanner {
    private const val FADE_FRAMES = 12
    private const val FACT_PREFIX = "motion.fact."
    private const val MAX_GROUP_ROWS = 5
    private const val RECENT_PENALTY = 30
    private const val MAX_BEAT_FRAMES = 240
    private val roundMilestones = setOf(10L, 25L, 50L, 100L, 250L, 500L, 1000L, 5000L, 10_000L, 50_000L, 100_000L)
    private val metricPattern = Regex("[a-z][A-Za-z0-9_]*")

    private enum class Topic(val base: Int, val order: Int) {
        FLIGHT(80, 0), DISTANCE(85, 1), COUNTRY(90, 2), AIRPORT(65, 3), FLEET(60, 4), SET(70, 5),
        LANDMARK(83, 6), TRIP(72, 7), RECORD(75, 8), TROPHY(55, 9), RANK(50, 10),
    }

    private class Candidate(
        val fact: MotionFact,
        val metric: String,
        val topic: Topic,
        val score: Int,
        val reasons: List<StoryReason>,
    )

    fun plan(request: StoryPlanRequest): StoryPlanResult {
        val errors = ArrayList<MotionError>()
        if (request.snapshot.purpose != MotionPurpose.PERSONAL_PRIVATE) {
            errors += MotionError("$.snapshot.purpose", MotionErrorCode.INVALID_CONTEXT, "personal planner only")
        }
        errors += MotionFactValidator.validate(request.snapshot)
        if (errors.isNotEmpty()) return StoryPlanResult.Rejected(errors)

        val skipped = ArrayList<StorySkip>()
        val eligible = ArrayList<Candidate>()
        for (fact in request.snapshot.facts) {
            val metric = metricOf(fact)
            val topic = metric?.let { topicOf(fact, it) }
            val reason = if (metric == null || topic == null) StorySkipReason.UNSUPPORTED_KEY else skipReason(fact, topic, request)
            if (reason != null) skipped += StorySkip(fact.id, reason) else eligible += score(fact, metric!!, topic!!, request)
        }

        // One beat per topic: group by (topic, metric, scope); the best group per topic wins.
        val groups = eligible.groupBy { Triple(it.topic, it.metric, it.fact.scope) }.values
            .map { members -> members.sortedWith(memberOrder) }
            .sortedWith(
                compareByDescending<List<Candidate>> { it.first().score }
                    .thenBy { it.first().topic.order }
                    .thenBy { it.first().metric }
                    .thenBy { it.first().fact.id },
            )
        val chosen = ArrayList<List<Candidate>>()
        val usedTopics = HashSet<Topic>()
        for (group in groups) {
            val topic = group.first().topic
            val reason = when {
                topic in usedTopics -> StorySkipReason.DIVERSITY_CAP
                chosen.size >= request.duration.maxBeats -> StorySkipReason.OVER_BUDGET
                else -> null
            }
            if (reason != null) {
                group.forEach { skipped += StorySkip(it.fact.id, reason) }
            } else {
                usedTopics += topic
                chosen += group
            }
        }

        // Narrative order, not score order: volume first, collections later, then records/awards.
        val ordered = chosen.sortedWith(
            compareBy<List<Candidate>> { it.first().topic.order }.thenBy { it.first().metric }.thenBy { it.first().fact.id },
        )
        val frames = allocate(request.duration, ordered.size)
        val beatScenes = ordered.mapIndexed { i, group -> sceneFor(request, group, "beat${i + 1}", frames.beats[i]) }

        val scenes = ArrayList<MotionScene>()
        scenes += MotionScene.Hook(id = "hook", frames = frames.hook, headlineKey = hookKey(request, ordered.isNotEmpty()))
        beatScenes.forEach { scenes += it }
        scenes += endCard(frames.end, ordered.isNotEmpty())

        val script = MotionScript(
            schemaVersion = MotionLimits.SCHEMA_VERSION,
            purpose = MotionPurpose.PERSONAL_PRIVATE,
            format = request.format,
            locale = request.snapshot.locale,
            seed = request.seed,
            context = request.context,
            privacy = request.snapshot.privacy,
            scenes = scenes,
        )
        val problems = MotionValidator.validate(script, request.snapshot.factIds)
        if (problems.isNotEmpty()) return StoryPlanResult.Rejected(problems)

        ordered.forEachIndexed { i, group ->
            val shown = beatScenes[i].factRefList.toSet()
            group.filter { it.fact.id !in shown }.forEach { skipped += StorySkip(it.fact.id, StorySkipReason.OVER_BUDGET) }
        }
        val beats = ordered.mapIndexed { i, group ->
            StoryBeat(
                sceneId = "beat${i + 1}",
                metric = group.first().metric,
                scope = group.first().fact.scope,
                factIds = beatScenes[i].factRefList,
                score = group.first().score,
                reasons = group.first().reasons,
                frames = frames.beats[i],
                provenance = group.map { it.fact.provenance }.distinctBy { it.source to it.version }
                    .sortedWith(compareBy({ it.source }, { it.version })),
            )
        }
        return StoryPlanResult.Planned(
            StoryPlan(
                script = script, beats = beats, skipped = skipped.sortedWith(compareBy({ it.factId }, { it.reason })),
                fallback = ordered.isEmpty(),
            ),
        )
    }

    private val memberOrder = compareByDescending<Candidate> { it.score }
        .thenByDescending { magnitudeKey(it.fact.value) }.thenBy { it.fact.id }

    private fun metricOf(fact: MotionFact): String? {
        val key = fact.labelKey ?: return null
        if (!key.startsWith(FACT_PREFIX)) return null
        return key.removePrefix(FACT_PREFIX).takeIf { metricPattern.matches(it) }
    }

    /** Null for a metric the planner does not know: unknown metrics are skipped, never guessed into a topic. */
    private fun topicOf(fact: MotionFact, metric: String): Topic? {
        val m = metric.lowercase()
        return when {
            "rank" in m || "tier" in m || "level" in m -> Topic.RANK
            "trophy" in m || "trophies" in m -> Topic.TROPHY
            fact.kind == MotionFactKind.DISTANCE -> Topic.DISTANCE
            fact.kind == MotionFactKind.RECORD -> Topic.RECORD
            "airport" in m -> Topic.AIRPORT
            "fleet" in m || "aircraft" in m -> Topic.FLEET
            "flight" in m -> Topic.FLIGHT
            "countr" in m || "passport" in m -> Topic.COUNTRY
            m == "recordedattractions" -> Topic.LANDMARK
            m == "completedtrips" -> Topic.TRIP
            fact.kind == MotionFactKind.SET_PROGRESS || fact.kind == MotionFactKind.MEMBERSHIP -> Topic.SET
            else -> null
        }
    }

    /** Null means eligible. Order matters only for which reason is reported; the outcome is the same. */
    private fun skipReason(fact: MotionFact, topic: Topic, request: StoryPlanRequest): StorySkipReason? {
        val ctx = request.context
        if (fact.value is MotionFactValue.Unknown) return StorySkipReason.UNKNOWN_VALUE
        val v = fact.value
        if ((v is MotionFactValue.Count && v.n == 0L) || (v is MotionFactValue.Measure && v.amount == 0L)) {
            return StorySkipReason.ZERO_VALUE
        }
        if (topic == Topic.RANK && !request.explorerRankEnabled) return StorySkipReason.EXPLORER_RANK_DISABLED
        val scope = fact.scope
        val scopeOk = when (ctx.kind) {
            StoryContextKind.LIFETIME -> scope.kind != MotionFactScopeKind.YEAR
            // CURRENT passes here only so the next rule reports why it cannot appear in an annual story.
            StoryContextKind.YEAR -> scope.kind == MotionFactScopeKind.CURRENT ||
                (scope.kind == MotionFactScopeKind.YEAR && scope.year == ctx.year)
            else -> true
        }
        if (!scopeOk) return StorySkipReason.SCOPE_MISMATCH
        // Trophies and rank exist only as current progress: shown as an annual or dated beat they would imply an
        // acquisition date that is not proven.
        if (ctx.kind == StoryContextKind.YEAR && scope.kind == MotionFactScopeKind.CURRENT) {
            return StorySkipReason.UNPROVEN_AWARD_DATE
        }
        // Import stories attribute only what the TV-255 delta named; everything else is current state at most.
        if (ctx.kind == StoryContextKind.IMPORT_RESULT && scope.kind != MotionFactScopeKind.CURRENT &&
            fact.id !in request.importDeltaFactIds
        ) {
            return StorySkipReason.IMPORT_WITHOUT_DELTA
        }
        return null
    }

    private fun score(fact: MotionFact, metric: String, topic: Topic, request: StoryPlanRequest): Candidate {
        val reasons = ArrayList<StoryReason>()
        var s = topic.base
        reasons += StoryReason.BASE_SALIENCE
        if (metric in request.preferredMetrics) { s += 1000; reasons += StoryReason.USER_PREFERENCE }
        val magnitude = magnitudeKey(fact.value)
        val bonus = minOf(20, (64 - magnitude.countLeadingZeroBits()) * 2)
        if (bonus > 0) { s += bonus; reasons += StoryReason.MAGNITUDE }
        val v = fact.value
        if (v is MotionFactValue.Count) {
            val of = v.of
            when {
                of != null && of > 0 && v.n == of -> { s += 40; reasons += StoryReason.SET_COMPLETE }
                of != null && of > 0 && v.n * 2 >= of -> { s += 10; reasons += StoryReason.SET_HALFWAY }
                of == null && v.n in roundMilestones -> { s += 25; reasons += StoryReason.MILESTONE_ROUND }
            }
        }
        val ctx = request.context
        val matches = (ctx.kind == StoryContextKind.YEAR && fact.scope.kind == MotionFactScopeKind.YEAR) ||
            (ctx.kind == StoryContextKind.LIFETIME && fact.scope.kind == MotionFactScopeKind.LIFETIME)
        if (matches) { s += 12; reasons += StoryReason.SCOPE_MATCH }
        if (fact.precision == MotionFactPrecision.APPROXIMATE) { s -= 5; reasons += StoryReason.APPROXIMATE }
        if (metric in request.recentlyShownMetrics) { s -= RECENT_PENALTY; reasons += StoryReason.RECENTLY_SHOWN }
        return Candidate(fact, metric, topic, s, reasons)
    }

    /** Sort key for "bigger first": measure amount, count, or per-mille progress for sets. */
    private fun magnitudeKey(v: MotionFactValue): Long = when (v) {
        is MotionFactValue.Count -> if (v.of != null && v.of > 0) v.n * 1000 / v.of else v.n
        is MotionFactValue.Measure -> v.amount
        else -> 0L
    }

    private class Frames(val hook: Int, val beats: List<Int>, val end: Int)

    /** Exact total: scene frames minus fade overlaps equal the target. Remainders go to the earliest beats. */
    private fun allocate(d: StoryDuration, beatCount: Int): Frames {
        if (beatCount == 0) return Frames(d.totalFrames / 2, emptyList(), d.totalFrames - d.totalFrames / 2)
        val fades = FADE_FRAMES * (beatCount + 1)
        val room = d.totalFrames + fades - d.hookFrames - d.endFrames
        val perBeat = minOf(room / beatCount, MAX_BEAT_FRAMES)
        val extra = if (perBeat < MAX_BEAT_FRAMES) room % beatCount else 0
        val beats = List(beatCount) { perBeat + if (it < extra) 1 else 0 }
        // Surplus (few beats) goes to the opening and closing scenes so no single stat lingers for many seconds.
        val surplus = room - beats.sum()
        return Frames(d.hookFrames + surplus / 2, beats, d.endFrames + surplus - surplus / 2)
    }

    private fun scopeWord(scope: MotionFactScope) = when (scope.kind) {
        MotionFactScopeKind.YEAR -> "year"
        MotionFactScopeKind.LIFETIME -> "lifetime"
        MotionFactScopeKind.CURRENT -> "current"
    }

    private fun hookKey(request: StoryPlanRequest, hasBeats: Boolean) = when {
        !hasBeats -> "motion.story.hook.noData"
        request.context.kind == StoryContextKind.YEAR -> "motion.story.hook.year"
        request.context.kind == StoryContextKind.LIFETIME -> "motion.story.hook.lifetime"
        else -> "motion.story.hook.selection"
    }

    private fun endCard(frames: Int, hasBeats: Boolean) = MotionScene.EndCard(
        id = "end", frames = frames, headlineKey = if (hasBeats) "motion.story.end" else "motion.story.endEmpty",
        transition = if (hasBeats) MotionTransition.FADE else MotionTransition.CUT,
        transitionFrames = if (hasBeats) FADE_FRAMES else 0,
    )

    private fun sceneFor(request: StoryPlanRequest, group: List<Candidate>, id: String, frames: Int): MotionScene {
        val first = group.first()
        val sameKind = group.filter { it.fact.kind == first.fact.kind }
        val key = "motion.story.${scopeWord(first.fact.scope)}.${first.metric}"
        val common = Triple(id, frames, FADE_FRAMES)
        return when (first.fact.kind) {
            MotionFactKind.SET_PROGRESS, MotionFactKind.MEMBERSHIP, MotionFactKind.ENTITY -> {
                val complete = first.fact.precision == MotionFactPrecision.EXACT && first.reasons.contains(StoryReason.SET_COMPLETE)
                MotionScene.CollectionReveal(
                    id = common.first, frames = common.second, transition = MotionTransition.FADE,
                    transitionFrames = common.third,
                    factRefs = sameKind.take(3).map { it.fact.id },
                    particles = if (complete) 24 else 0,
                )
            }
            else -> if (sameKind.size == 1 || first.fact.kind == MotionFactKind.DISTANCE) {
                MotionScene.Stat(
                    id = common.first, frames = common.second, transition = MotionTransition.FADE,
                    transitionFrames = common.third, headlineKey = key, factRefs = listOf(first.fact.id),
                )
            } else {
                MotionScene.RankedList(
                    id = common.first, frames = common.second, transition = MotionTransition.FADE,
                    transitionFrames = common.third, headlineKey = key,
                    factRefs = sameKind.take(MAX_GROUP_ROWS).map { it.fact.id },
                )
            }
        }
    }
}
