package io.tripventory.shared.domain.motion.story

import io.tripventory.shared.domain.motion.*
import kotlin.test.*

class MotionStoryPlannerTest {
    private val prov = MotionFactProvenance(MotionFactSource.DERIVED_READ_TIME, "catalogue-2026.12")
    private val life = MotionFactScope(MotionFactScopeKind.LIFETIME)
    private val cur = MotionFactScope(MotionFactScopeKind.CURRENT)
    private fun yr(y: Int) = MotionFactScope(MotionFactScopeKind.YEAR, y)

    private fun fact(
        metric: String, kind: MotionFactKind, scope: MotionFactScope, value: MotionFactValue, subject: String = "",
        precision: MotionFactPrecision? = null,
    ) = MotionFact(
        id = MotionFactIds.derive("t", "$metric/$subject/${scope.kind}/${scope.year}"), kind = kind, scope = scope,
        precision = precision ?: if (value == MotionFactValue.Unknown) MotionFactPrecision.UNKNOWN else MotionFactPrecision.EXACT,
        value = value, methodKey = "motion.method.$metric", provenance = prov, labelKey = "motion.fact.$metric",
    )

    private fun snap(vararg f: MotionFact) = MotionFactSnapshot(
        purpose = MotionPurpose.PERSONAL_PRIVATE, locale = "en", privacy = MotionPrivacyPolicy(), facts = f.toList(),
    )

    private fun req(s: MotionFactSnapshot, ctx: StoryContext = StoryContext(StoryContextKind.LIFETIME)) =
        StoryPlanRequest(s, ctx, seed = 9)

    private fun planned(r: StoryPlanRequest) = (MotionStoryPlanner.plan(r) as? StoryPlanResult.Planned)?.plan ?: error("rejected")

    private val rich = snap(
        fact("timedFlightsLocal", MotionFactKind.COUNT, life, MotionFactValue.Count(120)),
        fact("timedFlightGreatCircle", MotionFactKind.DISTANCE, life, MotionFactValue.Measure(250000, "km")),
        fact("selectedCountryList", MotionFactKind.SET_PROGRESS, life, MotionFactValue.Count(50, 200)),
        fact("currentWorldSet", MotionFactKind.SET_PROGRESS, cur, MotionFactValue.Count(10, 10), "a"),
        fact("currentWorldSet", MotionFactKind.SET_PROGRESS, cur, MotionFactValue.Count(3, 10), "b"),
        fact("currentResolvedTrophies", MotionFactKind.COUNT, cur, MotionFactValue.Count(7)),
        fact("airportsVisited", MotionFactKind.COUNT, life, MotionFactValue.Count(30)),
    )

    @Test fun emptySnapshotGivesTruthfulFallback() {
        val p = planned(req(snap()))
        assertTrue(p.fallback)
        assertEquals(listOf("hook", "end"), p.script.scenes.map { it.id })
        assertEquals(450, MotionTimelineCompiler.totalFrames(p.script.scenes))
        assertEquals("motion.story.hook.noData", p.script.scenes.first().headlineKeyOrNull)
    }

    @Test fun smallHistoryAndBudgets() {
        for (d in StoryDuration.values()) {
            val p = planned(req(rich).copy(duration = d))
            assertEquals(d.totalFrames, MotionTimelineCompiler.totalFrames(p.script.scenes))
            assertTrue(p.beats.size <= d.maxBeats)
            assertTrue(MotionValidator.validate(p.script, rich.factIds).isEmpty())
        }
        assertEquals(3, planned(req(rich)).beats.size)
        assertEquals(6, planned(req(rich).copy(duration = StoryDuration.STANDARD_30S)).beats.size)
    }

    @Test fun sameInputSamePlanAndOrderIndependent() {
        val a = planned(req(rich))
        val b = planned(req(rich.copy(facts = rich.facts.reversed())))
        assertEquals(a.script, b.script)
        assertEquals(a.beats, b.beats)
        assertEquals(a, planned(req(rich)))
    }

    @Test fun tiesBreakByFactId() {
        val s = snap(
            fact("alphaFlights", MotionFactKind.COUNT, life, MotionFactValue.Count(5)),
            fact("betaFlights", MotionFactKind.COUNT, life, MotionFactValue.Count(5)),
        )
        val p = planned(req(s))
        assertEquals(1, p.beats.size) // one beat per topic
        assertEquals(1, p.skipped.count { it.reason == StorySkipReason.DIVERSITY_CAP })
        assertEquals(p, planned(req(s.copy(facts = s.facts.reversed()))))
    }

    @Test fun unknownAndZeroAreSkippedNotFabricated() {
        val s = snap(
            fact("currentResolvedTrophies", MotionFactKind.COUNT, cur, MotionFactValue.Unknown),
            fact("timedFlightsLocal", MotionFactKind.COUNT, life, MotionFactValue.Count(0)),
        )
        val p = planned(req(s))
        assertTrue(p.fallback)
        assertEquals(setOf(StorySkipReason.UNKNOWN_VALUE, StorySkipReason.ZERO_VALUE), p.skipped.map { it.reason }.toSet())
    }

    @Test fun yearStoryNeverMixesLifetimeAndNeverDatesTrophies() {
        val s = snap(
            fact("timedFlightsLocal", MotionFactKind.COUNT, yr(2025), MotionFactValue.Count(12)),
            fact("timedFlightsLocal", MotionFactKind.COUNT, yr(2024), MotionFactValue.Count(40), "old"),
            fact("selectedCountryList", MotionFactKind.SET_PROGRESS, life, MotionFactValue.Count(50, 200)),
            fact("currentResolvedTrophies", MotionFactKind.COUNT, cur, MotionFactValue.Count(7)),
        )
        val p = planned(req(s, StoryContext(StoryContextKind.YEAR, year = 2025)))
        assertEquals(listOf("motion.story.year.timedFlightsLocal"), p.script.scenes.mapNotNull { it.headlineKeyOrNull }.filter { it.contains(".year.") })
        val reasons = p.skipped.map { it.reason }.toSet()
        assertTrue(StorySkipReason.SCOPE_MISMATCH in reasons)
        assertTrue(StorySkipReason.UNPROVEN_AWARD_DATE in reasons)
        assertEquals(1, p.beats.size)
    }

    @Test fun lifetimeStoryExcludesAnnualFacts() {
        val s = snap(fact("timedFlightsLocal", MotionFactKind.COUNT, yr(2025), MotionFactValue.Count(12)))
        assertTrue(planned(req(s)).fallback)
    }

    @Test fun trophyHeadlineIsCurrentNeverDated() {
        val p = planned(req(rich).copy(duration = StoryDuration.STANDARD_30S))
        val trophy = p.beats.single { it.metric == "currentResolvedTrophies" }
        assertEquals(MotionFactScopeKind.CURRENT, trophy.scope.kind)
        val keys = p.script.scenes.mapNotNull { it.headlineKeyOrNull }
        assertTrue(keys.none { it.contains("first", true) || it.contains("earned", true) || it.contains("unlocked", true) })
    }

    @Test fun explorerRankOnlyWhenEnabled() {
        val s = snap(fact("explorerRank", MotionFactKind.COUNT, cur, MotionFactValue.Count(4)))
        assertTrue(planned(req(s)).fallback)
        assertEquals(1, planned(req(s).copy(explorerRankEnabled = true)).beats.size)
    }

    @Test fun importWithoutCoherentDeltaShowsCurrentStateOnly() {
        val s = snap(
            fact("importedFlights", MotionFactKind.COUNT, life, MotionFactValue.Count(30)),
            fact("currentWorldSet", MotionFactKind.SET_PROGRESS, cur, MotionFactValue.Count(2, 10)),
        )
        val ctx = StoryContext(StoryContextKind.IMPORT_RESULT, ref = "batch1")
        val p = planned(req(s, ctx))
        assertEquals(listOf(MotionFactScopeKind.CURRENT), p.beats.map { it.scope.kind })
        val deltaId = s.facts.first { it.scope.kind == MotionFactScopeKind.LIFETIME }.id
        assertEquals(2, planned(req(s, ctx).copy(importDeltaFactIds = setOf(deltaId))).beats.size)
    }

    @Test fun recentlyShownIsDemotedNotRemoved() {
        val s = snap(
            fact("timedFlightsLocal", MotionFactKind.COUNT, life, MotionFactValue.Count(120)),
            fact("airportsVisited", MotionFactKind.COUNT, life, MotionFactValue.Count(30)),
        )
        val base = planned(req(s)).beats.associateBy { it.metric }
        val demoted = planned(req(s).copy(recentlyShownMetrics = setOf("timedFlightsLocal"))).beats.associateBy { it.metric }
        assertEquals(2, demoted.size)
        assertTrue(demoted.getValue("timedFlightsLocal").score < base.getValue("timedFlightsLocal").score)
        assertTrue(StoryReason.RECENTLY_SHOWN in demoted.getValue("timedFlightsLocal").reasons)
    }

    @Test fun setsAggregateIntoOneCollectionBeatAndCompleteGetsParticles() {
        val p = planned(req(rich).copy(duration = StoryDuration.STANDARD_30S))
        val reveal = p.script.scenes.filterIsInstance<MotionScene.CollectionReveal>().single { it.factRefs.size == 2 }
        assertEquals(24, reveal.particles)
    }

    @Test fun rejectsEditorialAndInvalidInput() {
        val editorial = rich.copy(purpose = MotionPurpose.EDITORIAL_PUBLIC)
        assertIs<StoryPlanResult.Rejected>(MotionStoryPlanner.plan(req(editorial)))
        val badCtx = req(rich, StoryContext(StoryContextKind.YEAR))
        assertIs<StoryPlanResult.Rejected>(MotionStoryPlanner.plan(badCtx))
    }

    @Test fun unsupportedKeySkipped() {
        val f = fact("timedFlightsLocal", MotionFactKind.COUNT, life, MotionFactValue.Count(5)).copy(labelKey = null)
        val p = planned(req(snap(f)))
        assertEquals(StorySkipReason.UNSUPPORTED_KEY, p.skipped.single().reason)
    }

    @Test fun yearStoryExcludesCurrentSetsToo() {
        val s = snap(
            fact("timedFlightsLocal", MotionFactKind.COUNT, yr(2025), MotionFactValue.Count(12)),
            fact("currentWorldSet", MotionFactKind.SET_PROGRESS, cur, MotionFactValue.Count(10, 10)),
        )
        val p = planned(req(s, StoryContext(StoryContextKind.YEAR, year = 2025)))
        assertEquals(1, p.beats.size)
        assertEquals(StorySkipReason.UNPROVEN_AWARD_DATE, p.skipped.single().reason)
        assertTrue(p.script.scenes.filterIsInstance<MotionScene.CollectionReveal>().isEmpty())
    }

    @Test fun unknownMetricsAndRankLikeNamesAreNotGuessed() {
        val s = snap(
            fact("museumsVisited", MotionFactKind.COUNT, life, MotionFactValue.Count(4)),
            fact("explorerTier", MotionFactKind.COUNT, cur, MotionFactValue.Count(4)),
        )
        assertTrue(planned(req(s)).fallback)
        assertEquals(StorySkipReason.UNSUPPORTED_KEY, planned(req(s)).skipped.first { it.factId == s.facts[0].id }.reason)
        assertEquals(StorySkipReason.EXPLORER_RANK_DISABLED, planned(req(s)).skipped.first { it.factId == s.facts[1].id }.reason)
    }

    @Test fun fallbackHookSaysNoDataWhenEveryFactIsSkipped() {
        val s = snap(fact("timedFlightsLocal", MotionFactKind.COUNT, life, MotionFactValue.Unknown))
        assertEquals("motion.story.hook.noData", planned(req(s)).script.scenes.first().headlineKeyOrNull)
    }

    @Test fun singleBeatDoesNotLingerAndTotalStaysExact() {
        val s = snap(fact("timedFlightsLocal", MotionFactKind.COUNT, life, MotionFactValue.Count(12)))
        val p = planned(req(s).copy(duration = StoryDuration.STANDARD_30S))
        assertTrue(p.beats.single().frames <= 240)
        assertEquals(900, MotionTimelineCompiler.totalFrames(p.script.scenes))
    }

    @Test fun multipleFactsOfOneMetricBecomeRankedListAndDroppedOnesAreRecorded() {
        val flights = (1..7).map { fact("airportsVisited", MotionFactKind.COUNT, life, MotionFactValue.Count(10L + it), "a$it") }
        val p = planned(req(snap(*flights.toTypedArray())))
        val list = p.script.scenes.filterIsInstance<MotionScene.RankedList>().single()
        assertEquals(5, list.factRefs.size)
        assertEquals(2, p.skipped.count { it.reason == StorySkipReason.OVER_BUDGET })
    }

    @Test fun portraitFormatAndDecoderRoundTrip() {
        val p = planned(req(rich).copy(format = MotionFormat.PORTRAIT_4_5))
        assertEquals(MotionFormat.PORTRAIT_4_5, p.script.format)
        val json = MotionCanonical.render(MotionCanonical.json.encodeToJsonElement(MotionScript.serializer(), p.script))
        assertIs<MotionDecodeResult.Success>(MotionScriptDecoder.decode(json, rich.factIds))
    }

    @Test fun contextualStoriesUseTheSelectionHook() {
        val p = planned(req(rich, StoryContext(StoryContextKind.COLLECTED_ENTITY, ref = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")))
        val hook = p.script.scenes.filterIsInstance<MotionScene.Hook>().single()
        assertEquals(MotionStoryKeys.HOOK_SELECTION, hook.headlineKey)
        assertTrue(MotionStoryKeys.HOOK_SELECTION in MotionStoryKeys.framing(StoryContextKind.COLLECTED_ENTITY, true))
    }

    @Test fun largeHistoryStaysBounded() {
        val many = (1..400).map { fact("currentWorldSet", MotionFactKind.SET_PROGRESS, cur, MotionFactValue.Count(it.toLong() % 7 + 1, 10), "s$it") }
        val p = planned(req(snap(*many.toTypedArray())).copy(duration = StoryDuration.STANDARD_30S))
        assertEquals(1, p.beats.size)
        assertTrue(p.script.scenes.sumOf { it.factRefList.size } <= MotionLimits.MAX_RANKED_ROWS)
    }
}
