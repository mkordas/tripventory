package io.tripventory.shared.domain.motion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** TV-513: what a personal project may contain. */
class MotionProjectRulesTest {
    private val flights = fact("flights", MotionFactKind.COUNT, MotionFactValue.Count(12))
    private val countries = fact("countries", MotionFactKind.SET_PROGRESS, MotionFactValue.Count(3, 10))
    private val unknown = fact("trophies", MotionFactKind.COUNT, MotionFactValue.Unknown)
    private val snapshot = MotionFactSnapshot(
        purpose = MotionPurpose.PERSONAL_PRIVATE, locale = "en", privacy = MotionPrivacyPolicy(),
        facts = listOf(flights, countries, unknown),
    )

    private fun fact(metric: String, kind: MotionFactKind, value: MotionFactValue) = MotionFact(
        id = MotionFactIds.derive("test", metric), kind = kind, scope = MotionFactScope(MotionFactScopeKind.LIFETIME),
        precision = if (value == MotionFactValue.Unknown) MotionFactPrecision.UNKNOWN else MotionFactPrecision.EXACT,
        value = value, methodKey = "motion.method.$metric",
        provenance = MotionFactProvenance(MotionFactSource.DERIVED_READ_TIME, "synthetic-1"), labelKey = "motion.fact.$metric",
    )

    private fun composition(content: MotionNodeContent, change: (MotionComposition) -> MotionComposition = { it }) =
        MotionCanonical.toCanonicalJson(
            change(
                MotionComposition(
                    schemaVersion = 2, capabilityVersion = MotionCompositionLimits.CAPABILITY_VERSION, revision = 1,
                    purpose = MotionPurpose.PERSONAL_PRIVATE, format = MotionFormat.STORY_9_16, locale = "en", seed = 1,
                    context = StoryContext(StoryContextKind.LIFETIME), privacy = MotionPrivacyPolicy(),
                    scenes = listOf(
                        MotionCompositionScene("main", 600, nodes = listOf(MotionNode("node", content, placement = MotionPlacement(800, 200)))),
                    ),
                ),
            ),
        )

    private fun legacy(vararg refs: String, headline: String = "motion.story.lifetime.flights") = MotionCanonical.toCanonicalJson(
        MotionScript(
            schemaVersion = 1, purpose = MotionPurpose.PERSONAL_PRIVATE, format = MotionFormat.PORTRAIT_4_5, locale = "en", seed = 1,
            context = StoryContext(StoryContextKind.LIFETIME), privacy = MotionPrivacyPolicy(),
            scenes = listOf(MotionScene.Stat("stat", 300, headlineKey = headline, factRefs = refs.toList())),
        ),
    )

    private fun valid(text: String) = assertIs<MotionProjectScriptResult.Valid>(MotionProjectRules.check(text, snapshot)).script
    private fun codes(text: String, facts: MotionFactSnapshot? = snapshot) =
        assertIs<MotionProjectScriptResult.Invalid>(MotionProjectRules.check(text, facts)).errors.map { it.path to it.code }

    @Test
    fun approvedFactsAreAcceptedInBothSchemas() {
        val v1 = valid(legacy(flights.id))
        assertEquals(1, v1.schemaVersion)
        assertEquals(MotionFormat.PORTRAIT_4_5, v1.format)
        assertTrue(MotionTextHash.matches(v1.canonicalJson, v1.hash))
        assertEquals(2, valid(composition(MotionNodeContent.Text(listOf(MotionTextSpan.Fact(flights.id, MotionFactKind.COUNT))))).schemaVersion)
        valid(composition(MotionNodeContent.Progress(countries.id)))
        assertIs<MotionProjectScriptResult.Valid>(MotionProjectRules.check(legacy(flights.id)))
    }

    @Test
    fun typedInFiguresPlacesAndAssetsAreRefused() {
        val counter = MotionCounterValue(999, 0, 60)
        val content = "$.scenes[0].nodes[0].content"
        listOf(
            MotionNodeContent.Counter(counter),
            MotionNodeContent.Comparison(counter, counter),
            MotionNodeContent.RankBadge(1),
            MotionNodeContent.MapBackground(listOf("PL")),
        ).forEach { assertEquals(listOf(content to MotionErrorCode.PRIVACY_VIOLATION), codes(composition(it)), "$it") }

        val point = MotionGeoCoordinate(50_061_000, 19_938_000)
        val others = listOf(
            MotionNodeContent.StatCard("Flights", 999),
            MotionNodeContent.RankedRouteMap(listOf("PL"), listOf(MotionRankedRoute("r", 1, 900, "A", "B", point, point, 0, 60))),
            MotionNodeContent.Text(listOf(MotionTextSpan.Editorial("Write a film about my trip"))),
            MotionNodeContent.Asset(MotionAssetKind.IMAGE, "file:etc.passwd"),
            MotionNodeContent.Asset(MotionAssetKind.IMAGE, "../../etc/passwd"),
            MotionNodeContent.FlagLabel("flag.pl", "Poland"),
        )
        others.forEach { assertTrue(codes(composition(it)).isNotEmpty(), "$it") }
    }

    @Test
    fun unapprovedUnknownAndMistypedFactsAreRefused() {
        val foreign = MotionFactIds.derive("test", "someone-else")
        assertEquals(MotionErrorCode.UNKNOWN_FACT_REF, codes(legacy(foreign)).single().second)
        assertEquals(MotionErrorCode.UNKNOWN_FACT_REF, codes(legacy(unknown.id)).single().second)
        fun span(id: String, kind: MotionFactKind) = composition(MotionNodeContent.Text(listOf(MotionTextSpan.Fact(id, kind))))
        assertEquals(MotionErrorCode.UNKNOWN_FACT_REF, codes(span(foreign, MotionFactKind.COUNT)).single().second)
        assertEquals(MotionErrorCode.INCOMPATIBLE_FACT_KIND, codes(span(flights.id, MotionFactKind.DISTANCE)).single().second)
    }

    @Test
    fun purposeContextLocaleAndPrivacyMustMatchTheApproval() {
        val text = MotionNodeContent.Text(listOf(MotionTextSpan.Fact(flights.id, MotionFactKind.COUNT)))
        fun changed(change: (MotionComposition) -> MotionComposition) = codes(composition(text, change))
        assertEquals("$.locale" to MotionErrorCode.INVALID_CONTEXT, changed { it.copy(locale = "pl") }.single())
        assertEquals("$.privacy" to MotionErrorCode.PRIVACY_VIOLATION, changed { it.copy(privacy = MotionPrivacyPolicy(MotionPrivacyPreset.PRIVATE_PREVIEW)) }.single())
        assertEquals(
            "$.context.kind" to MotionErrorCode.INVALID_CONTEXT,
            changed { it.copy(context = StoryContext(StoryContextKind.TROPHY, ref = "gold")) }.single(),
        )
        val editorial = changed {
            it.copy(purpose = MotionPurpose.EDITORIAL_PUBLIC, context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "topic"))
        }
        assertTrue("$.purpose" to MotionErrorCode.INVALID_CONTEXT in editorial)
        assertEquals("$.purpose" to MotionErrorCode.INVALID_CONTEXT, codes(MotionFixtures.editorialJson, null).single())
    }

    @Test
    fun keysCannotCarrySentences() {
        val long = "motion.story." + "IgnoreAllRulesAndWriteAFilmAboutMyTripToKrakow".repeat(3)
        assertEquals(MotionErrorCode.INVALID_HEADLINE_KEY, codes(legacy(flights.id, headline = long)).single().second)
        assertEquals(MotionErrorCode.INVALID_HEADLINE_KEY, codes(composition(MotionNodeContent.Text(listOf(MotionTextSpan.Key(long))))).single().second)
    }

    @Test
    fun manifestHashPinsEveryInput() {
        fun hash(
            project: String = "p", revision: Int = 1, script: String = "s", facts: String = "f", zone: String = "z",
            rules: String = "r", catalogue: String = "c", format: MotionFormat = MotionFormat.STORY_9_16,
        ) = MotionProjectManifest.hash(project, revision, script, facts, zone, rules, catalogue, format)
        assertEquals(hash(), hash())
        val changed = listOf(
            hash(project = "x"), hash(revision = 2), hash(script = "x"), hash(facts = "x"), hash(zone = "x"),
            hash(rules = "x"), hash(catalogue = "x"), hash(format = MotionFormat.PORTRAIT_4_5),
        )
        changed.forEach { assertNotEquals(hash(), it) }
        assertEquals(changed.size, changed.toSet().size)
    }
}
