@file:OptIn(ExperimentalSerializationApi::class)

package io.tripventory.shared.domain.motion

import io.tripventory.shared.domain.motion.story.MotionStoryPlanner
import io.tripventory.shared.domain.motion.story.StoryPlanRequest
import io.tripventory.shared.domain.motion.story.StoryPlanResult
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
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
                        MotionCompositionScene("scene1", 600, nodes = listOf(MotionNode("node1", content, placement = MotionPlacement(800, 200)))),
                    ),
                ),
            ),
        )

    private fun legacy(vararg refs: String, headline: String = "motion.story.lifetime.flights") = MotionCanonical.toCanonicalJson(
        MotionScript(
            schemaVersion = 1, purpose = MotionPurpose.PERSONAL_PRIVATE, format = MotionFormat.PORTRAIT_4_5, locale = "en", seed = 1,
            context = StoryContext(StoryContextKind.LIFETIME), privacy = MotionPrivacyPolicy(),
            scenes = listOf(MotionScene.Stat("beat1", 300, headlineKey = headline, factRefs = refs.toList())),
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
        valid(composition(text) { it.copy(context = StoryContext(StoryContextKind.TROPHY, ref = "gold")) })
        assertEquals(
            "$.context.kind" to MotionErrorCode.INVALID_CONTEXT,
            changed { it.copy(context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "topic")) }.single(),
        )
        val editorial = changed {
            it.copy(purpose = MotionPurpose.EDITORIAL_PUBLIC, context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "topic"))
        }
        assertTrue("$.purpose" to MotionErrorCode.INVALID_CONTEXT in editorial)
        assertEquals("$.purpose" to MotionErrorCode.INVALID_CONTEXT, codes(MotionFixtures.editorialJson, null).first())
    }

    @Test
    fun keysAndIdsCannotCarryHistory() {
        val flightFact = MotionTextSpan.Fact(flights.id, MotionFactKind.COUNT)
        fun keyed(key: String) = composition(MotionNodeContent.Text(listOf(MotionTextSpan.Key(key), flightFact)))
        listOf("motion.story.lifetime.flights", "motion.fact.flights", "motion.story.hook.lifetime", "motion.story.end")
            .forEach { valid(keyed(it)) }
        listOf(
            "motion.FlightSYNTH123.KrakowToFrankfurt.On2021x01x04.BookingABC123", "motion.story.lifetime.krakow", "motion.krakow",
            "motion.fact.countries", "motion.story.year.flights", "motion.method.flights",
            "motion.story.hook.year", "motion.story.hook.noData", "motion.story.endEmpty",
        ).forEach {
            assertEquals(listOf("$.scenes[0].nodes[0].content.spans[0].key" to MotionErrorCode.INVALID_HEADLINE_KEY), codes(keyed(it)), it)
        }
        listOf("motion.flew_SYNTH123_from_Krakow_on_2021_01_04", "motion.story.lifetime.countries").forEach {
            assertEquals(listOf("$.scenes[0].headlineKey" to MotionErrorCode.INVALID_HEADLINE_KEY), codes(legacy(flights.id, headline = it)), it)
        }

        val text = MotionNodeContent.Text(listOf(flightFact))
        listOf("krk_fra_2021_01_04_synth123_abc", "krakow", "node_krakow", "node2021", "nodekrk").forEach { id ->
            val scene = composition(text) { it.copy(scenes = it.scenes.map { scene -> scene.copy(id = id) }) }
            val node = composition(text) { it.copy(scenes = it.scenes.map { s -> s.copy(nodes = s.nodes.map { n -> n.copy(id = id) }) }) }
            assertEquals(listOf("$.scenes[0].id" to MotionErrorCode.INVALID_ID), codes(scene), id)
            assertEquals(listOf("$.scenes[0].nodes[0].id" to MotionErrorCode.INVALID_ID), codes(node), id)
        }
    }

    /** A new text field could hold anything the owner types. Add a rule for it before adding it here. */
    @Test
    fun everyTextFieldOfTheSchemasIsCoveredByARule() {
        val fields = sortedSetOf<String>()
        val seen = hashSetOf<Pair<String, List<String>>>()
        fun visit(descriptor: SerialDescriptor) {
            if (descriptor.kind != StructureKind.LIST && !seen.add(descriptor.serialName to descriptor.elementNames.toList())) return
            if (descriptor.kind == SerialKind.ENUM) return
            repeat(descriptor.elementsCount) { i ->
                var child = descriptor.getElementDescriptor(i)
                while (child.kind == StructureKind.LIST) child = child.getElementDescriptor(0)
                if (child.kind == PrimitiveKind.STRING && descriptor.kind == StructureKind.CLASS) {
                    fields += "${descriptor.serialName.substringAfterLast('.')}.${descriptor.getElementName(i)}"
                }
                visit(child)
            }
        }
        visit(MotionScript.serializer().descriptor)
        visit(MotionComposition.serializer().descriptor)
        assertEquals(
            setOf(
                // Fixed values.
                "MotionScript.locale", "MotionComposition.locale", "MotionComposition.capabilityVersion",
                // Role ids and references to them.
                "HOOK.id", "STAT.id", "MAP_SEQUENCE.id", "COLLECTION_REVEAL.id", "RANKED_LIST.id", "FLAG_GRID.id", "COMPARISON.id",
                "END_CARD.id", "MotionCompositionScene.id", "MotionNode.id", "MotionNode.parentId", "MotionTrack.nodeId",
                // Approved facts.
                "STAT.factRefs", "MAP_SEQUENCE.factRefs", "COLLECTION_REVEAL.factRefs", "RANKED_LIST.factRefs", "FLAG_GRID.factRefs",
                "COMPARISON.factRefs", "FACT.factId", "PROGRESS.factId",
                // Allowlist of text keys.
                "HOOK.headlineKey", "STAT.headlineKey", "RANKED_LIST.headlineKey", "COMPARISON.headlineKey", "END_CARD.headlineKey",
                "COMPARISON.methodKey", "FLAG_GRID.creditKey", "KEY.key",
                // Refused by context or purpose, or because nothing is approved.
                "StoryContext.ref", "MotionComposition.claimRefs", "EDITORIAL.text", "ASSET.assetId", "FLAG_LABEL.assetId", "FLAG_LABEL.label",
                // Part of refused content.
                "MAP_BACKGROUND.countries", "RANKED_ROUTE_MAP.countries", "MotionRankedRoute.id", "MotionRankedRoute.originLabel",
                "MotionRankedRoute.destinationLabel", "MotionRankedRoute.tieGroup", "STAT_CARD.label", "STAT_CARD.unit", "STAT_CARD.method",
                "MotionCounterValue.unit", "COMPARISON.equalityKey",
            ),
            fields.toSet(),
        )
    }

    @Test
    fun errorPathsNameSchemaFieldsOnly() {
        val script = legacy(flights.id)
        fun paths(text: String) = codes(text)
        assertEquals(listOf("$" to MotionErrorCode.UNKNOWN_KEY), paths(script.replaceFirst("{", """{"I flew SYNTH123.from Krakow":1,""")))
        assertEquals(listOf("$" to MotionErrorCode.DUPLICATE_KEY), paths("""{"SECRET PROMPT":1,"SECRET PROMPT":2}"""))
        assertEquals(listOf("$.scenes[0]" to MotionErrorCode.DUPLICATE_KEY), paths("""{"scenes":[{"SECRET":{"id":1,"id":2}}]}"""))
        assertEquals(listOf("$" to MotionErrorCode.UNKNOWN_KEY), paths(script.replace("\"scenes\":[", "\"scenes.SECRET\":1,\"scenes\":[")))
        assertEquals(listOf("$.scenes[0].frames" to MotionErrorCode.WRONG_TYPE), paths(script.replace("\"frames\":300", "\"frames\":\"SECRET\"")))
        val span = """"spans":[{"factId""""
        assertEquals(
            listOf("$.scenes[0].nodes[0].content.spans[0]" to MotionErrorCode.UNKNOWN_KEY),
            paths(composition(MotionNodeContent.Text(listOf(MotionTextSpan.Fact(flights.id, MotionFactKind.COUNT)))).replace(span, """"spans":[{"SECRET":1,"factId"""")),
        )
    }

    @Test
    fun craftedPropertyNamesCannotImitateAPath() {
        listOf("id[50061].id[19938]", "scenes[50061]", "scenes[0].id", "id.".repeat(10_000), "x".repeat(10_000)).forEach { name ->
            assertEquals(listOf("$" to MotionErrorCode.UNKNOWN_KEY), codes(legacy(flights.id).replaceFirst("{", "{\"$name\":1,")))
            assertEquals(listOf("$" to MotionErrorCode.DUPLICATE_KEY), codes("{\"$name\":1,\"$name\":2}"))
            assertEquals(listOf("$" to MotionErrorCode.DUPLICATE_KEY), codes("{\"$name\":{\"id\":1,\"id\":2}}"))
        }
    }

    @Test
    fun aLabelStaysWithItsFact() {
        val label = MotionNodeContent.Text(listOf(MotionTextSpan.Key("motion.fact.flights")))
        val value = MotionNodeContent.Text(listOf(MotionTextSpan.Fact(flights.id, MotionFactKind.COUNT)))
        val box = MotionPlacement(800, 200)
        fun scene(labelParent: String?, valueParent: String?, valueEnd: Int? = null) = composition(label) {
            it.copy(
                scenes = it.scenes.map { scene ->
                    scene.copy(
                        nodes = listOf(
                            MotionNode("group1", MotionNodeContent.Group(), placement = box),
                            MotionNode("group2", MotionNodeContent.Group(), placement = box),
                            MotionNode("label1", label, labelParent, box),
                            MotionNode("value1", value, valueParent, box, endFrame = valueEnd),
                        ),
                    )
                },
            )
        }
        valid(scene("group1", "group1"))
        listOf(scene("group1", "group2"), scene(null, null), scene("group1", "group1", valueEnd = 1)).forEach {
            assertEquals(listOf("$.scenes[0].nodes[2].content.spans[0].key" to MotionErrorCode.INVALID_HEADLINE_KEY), codes(it))
        }
    }

    @Test
    fun aProgressBarEndsAtTheApprovedFigure() {
        fun track(vararg amounts: Int) = composition(MotionNodeContent.Progress(countries.id)) {
            val keys = amounts.mapIndexed { i, amount -> MotionKeyframe(i * 60, MotionTrackValue.Scalar(amount)) }
            it.copy(scenes = it.scenes.map { scene -> scene.copy(tracks = listOf(MotionTrack("node1", MotionTrackProperty.PROGRESS, keys))) })
        }
        valid(track(0, 1000))
        assertEquals(1, codes(track(500, 0, 1000)).size, "a falling bar")
        assertEquals(1, codes(track(*IntArray(8) { 100 }, 1000)).size, "full too late")
        valid(track(*IntArray(6) { 100 }, 1000))

        // The outer group ends at frame 360, so 60% of the visible time is frame 216.
        fun grouped(fullAt: Int) = composition(MotionNodeContent.Progress(countries.id)) {
            val box = MotionPlacement(800, 200)
            val keys = listOf(MotionKeyframe(0, MotionTrackValue.Scalar(100)), MotionKeyframe(fullAt, MotionTrackValue.Scalar(1000)))
            it.copy(
                scenes = it.scenes.map { scene ->
                    scene.copy(
                        nodes = listOf(
                            MotionNode("group1", MotionNodeContent.Group(), placement = box, endFrame = 360),
                            MotionNode("group2", MotionNodeContent.Group(), "group1", box),
                            MotionNode("bar1", MotionNodeContent.Progress(countries.id), "group2", box),
                        ),
                        tracks = listOf(MotionTrack("bar1", MotionTrackProperty.PROGRESS, keys)),
                    )
                },
            )
        }
        valid(grouped(216))
        listOf(217, 360).forEach { frame ->
            assertEquals(listOf("$.scenes[0].tracks[0]" to MotionErrorCode.INVALID_TRACK), codes(grouped(frame)))
        }
        assertEquals(listOf("$.scenes[0].tracks[0]" to MotionErrorCode.INVALID_TRACK), codes(track(100)))
        assertEquals(listOf("$.scenes[0].tracks[0]" to MotionErrorCode.INVALID_TRACK), codes(track(1000, 100)))
    }

    @Test
    fun plannedStoriesPass() {
        listOf(snapshot, snapshot.copy(facts = listOf(unknown))).forEach { facts ->
            val request = StoryPlanRequest(snapshot = facts, context = StoryContext(StoryContextKind.LIFETIME), seed = 1)
            val plan = assertIs<StoryPlanResult.Planned>(MotionStoryPlanner.plan(request)).plan
            assertIs<MotionProjectScriptResult.Valid>(MotionProjectRules.check(MotionCanonical.toCanonicalJson(plan.script), facts))
        }
    }

    @Test
    fun manifestHashPinsEveryInput() {
        fun hash(
            project: String = "p", revision: Int = 1, script: String = "s", snapshot: String = "n", facts: String = "f", zone: String = "z",
            rules: String = "r", catalogue: String = "c", format: MotionFormat = MotionFormat.STORY_9_16,
        ) = MotionProjectManifest.hash(project, revision, script, snapshot, facts, zone, rules, catalogue, format)
        assertEquals(hash(), hash())
        val changed = listOf(
            hash(project = "x"), hash(revision = 2), hash(script = "x"), hash(snapshot = "x"), hash(facts = "x"), hash(zone = "x"),
            hash(rules = "x"), hash(catalogue = "x"), hash(format = MotionFormat.PORTRAIT_4_5),
        )
        changed.forEach { assertNotEquals(hash(), it) }
        assertEquals(changed.size, changed.toSet().size)
    }
}
