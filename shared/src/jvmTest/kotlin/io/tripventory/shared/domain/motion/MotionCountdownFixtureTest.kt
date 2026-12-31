package io.tripventory.shared.domain.motion

import io.tripventory.shared.resources.Utf8Properties
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Repeatable 45-second Film countdown fixture (TV-1251). */
class MotionCountdownFixtureTest {
    private val fixtureJson = requireNotNull(
        javaClass.getResourceAsStream("/motion/countdown-film-45s.motion.json"),
    ) { "missing countdown fixture" }.bufferedReader().use { it.readText() }

    private val originalGolden = File("../docs/api/motion/editorial.motion.json")
    private val i18nDir = File("../composeApp/src/commonMain/composeResources/files/i18n").canonicalFile
    private val locales = listOf("en", "pl", "de", "es", "fr", "it", "pt")
    private val expectedTotals = listOf(811, 2021, 3368, 4874, 6334, 7611, 8564, 9275, 9452, 9452)
    private val requiredKeys = listOf(
        "motion.travel.demo.hook",
        "motion.travel.demo.question",
        "motion.travel.demo.title",
        "motion.travel.demo.source",
        "motion.travel.demo.end",
        "motion.compare.runwayStrip",
        "motion.compare.endpointDistance",
        "motion.compare.tie",
    )

    @Test
    fun filmFramesPartitionExactlyOnceAcrossTenRankSlots() {
        val decoded = decode(fixtureJson)
        assertEquals(2700, decoded.timeline.totalFrames)
        assertEquals(60, decoded.script.fps)
        assertEquals(
            listOf(
                "film_hook" to 180,
                "film_compare" to 180,
            ) + (10 downTo 1).map { "rank_${it.toString().padStart(2, '0')}" to 216 } + listOf("film_end_hold" to 180),
            decoded.script.scenes.map { it.id to it.frames },
        )
        assertTrue(decoded.script.scenes.all { it.transition == MotionTransition.CUT && it.transitionFrames == 0 })

        val owners = IntArray(2700)
        for (frame in 0 until 2700) {
            val active = decoded.timeline.frameStateAt(frame)
            assertEquals(1, active.size, "frame $frame belongs to ${active.map { it.sceneId }}")
            owners[frame] += 1
            val expectedScene = sceneIdFor(frame)
            assertEquals(expectedScene, active.single().sceneId, "frame $frame")
        }
        assertTrue(owners.all { it == 1 })
        assertEquals("film_hook", decoded.timeline.frameStateAt(0).single().sceneId)
        assertEquals("film_compare", decoded.timeline.frameStateAt(180).single().sceneId)
        assertEquals("rank_10", decoded.timeline.frameStateAt(360).single().sceneId)
        assertEquals("rank_01", decoded.timeline.frameStateAt(2304).single().sceneId)
        assertEquals("film_end_hold", decoded.timeline.frameStateAt(2520).single().sceneId)
        assertEquals("film_end_hold", decoded.timeline.frameStateAt(2699).single().sceneId)
        assertTrue(decoded.timeline.frameStateAt(2700).isEmpty())
    }

    @Test
    fun rankSlotsKeepTravelTraceHoldTieAndParallelTraces() {
        val decoded = decode(fixtureJson)
        val rankScenes = decoded.script.scenes.filter { it.id.startsWith("rank_") }
        assertEquals(10, rankScenes.size)
        assertEquals(10, rankScenes.map { it.id }.toSet().size)

        rankScenes.forEach { scene ->
            val featured = scene.nodes.map { it.content }.filterIsInstance<MotionNodeContent.RankBadge>().map { it.rank }
            val map = scene.nodes.map { it.content }.filterIsInstance<MotionNodeContent.RankedRouteMap>().single()
            val tracing = map.routes.filter { it.durationFrames > 0 }
            tracing.forEach { route ->
                assertEquals(54, route.startFrame, "${scene.id} ${route.id} travel")
                assertEquals(108, route.durationFrames, "${scene.id} ${route.id} trace")
                assertTrue(route.startFrame + route.durationFrames + 54 <= scene.frames, "${scene.id} hold")
            }
            if (scene.id == "rank_01") {
                assertEquals(setOf(1, 2), featured.toSet())
                assertEquals(2, tracing.size)
                assertEquals(setOf("syn_r1", "syn_r2"), tracing.map { it.id }.toSet())
                assertEquals(setOf("top_distance"), tracing.map { it.tieGroup }.toSet())
                assertEquals(1, tracing.map { it.distanceKm }.distinct().size)
            } else {
                assertEquals(1, featured.size)
                assertEquals(1, tracing.size)
                assertEquals(featured.single(), tracing.single().rank)
            }
        }

        val tied = decoded.script.scenes
            .flatMap { it.nodes }
            .mapNotNull { (it.content as? MotionNodeContent.RankedRouteMap)?.routes }
            .flatten()
            .filter { it.tieGroup == "top_distance" }
            .distinctBy { it.id }
        assertEquals(2, tied.size)
        assertEquals(9452, tied.map { it.distanceKm }.distinct().single())
    }

    @Test
    fun finalHoldKeepsTotalsLocalesAndPrivateDataFreeIds() {
        val decoded = decode(fixtureJson)
        val hold = decoded.script.scenes.single { it.id == "film_end_hold" }
        val routes = hold.nodes.map { it.content }.filterIsInstance<MotionNodeContent.RankedRouteMap>().single().routes
        assertEquals((1..10).toSet(), routes.map { it.rank }.toSet())
        assertEquals(expectedTotals, routes.sortedByDescending { it.rank }.map { it.distanceKm })
        assertEquals(9452, hold.nodes.map { it.content }.filterIsInstance<MotionNodeContent.Counter>().single().value.amount)
        assertTrue(hold.nodes.any { node ->
            (node.content as? MotionNodeContent.Text)?.spans?.any { span ->
                span is MotionTextSpan.Key && span.key == "motion.travel.demo.end"
            } == true
        })

        val ids = buildSet {
            add(decoded.script.context.ref!!)
            decoded.script.scenes.forEach { scene ->
                add(scene.id)
                scene.nodes.forEach { node ->
                    add(node.id)
                    (node.content as? MotionNodeContent.RankedRouteMap)?.routes?.forEach { route ->
                        add(route.id)
                        route.tieGroup?.let(::add)
                    }
                }
            }
        }
        assertTrue(ids.all { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}")) })
        assertTrue(ids.none { it.contains("@") || it.contains("user:") || it.contains("flight:") })
        assertTrue(routes.all { it.id.startsWith("syn_") })
        assertEquals("syn-film-countdown-45s", decoded.script.context.ref)
        assertEquals(MotionPurpose.EDITORIAL_PUBLIC, decoded.script.purpose)

        locales.forEach { locale ->
            val localized = decode(fixtureJson.replace("\"locale\": \"en\"", "\"locale\": \"$locale\""))
            assertEquals(locale, localized.script.locale)
            assertEquals(2700, localized.timeline.totalFrames)
            val labels = Utf8Properties.parseStrict(File(i18nDir, "$locale.properties").readText())
            requiredKeys.forEach { key ->
                assertTrue(!labels[key].isNullOrBlank(), "missing $key in $locale")
            }
        }

        val portrait = decode(fixtureJson.replace("\"format\": \"STORY_9_16\"", "\"format\": \"PORTRAIT_4_5\""))
        assertEquals(MotionFormat.PORTRAIT_4_5, portrait.script.format)
        assertEquals(2700, portrait.timeline.totalFrames)
    }

    @Test
    fun schemaRejectsInventedComponentAndOriginalGoldenStaysIntact() {
        val invented = fixtureJson.replaceFirst("\"MAP_BACKGROUND\"", "\"INVENTED_COMPONENT\"")
        val failure = assertIs<MotionDocumentResult.Failure>(MotionScriptDecoder.decodeVersioned(invented))
        assertTrue(failure.errors.any { it.code == MotionErrorCode.UNKNOWN_VARIANT })

        val original = originalGolden.readText()
        val golden = decode(original)
        assertEquals(2700, golden.timeline.totalFrames)
        assertEquals(listOf("countdown_opening", "countdown_final_pairs", "end_hold"), golden.script.scenes.map { it.id })
        assertNotEquals(original, fixtureJson)
        val originalTree = Json.parseToJsonElement(original).jsonObject
        val fixtureTree = Json.parseToJsonElement(fixtureJson).jsonObject
        assertEquals("synthetic-ranked-route-reel", originalTree.contextRef())
        assertEquals("syn-film-countdown-45s", fixtureTree.contextRef())
        assertTrue(originalTree.sceneIds().none { it.startsWith("rank_") || it.startsWith("film_") })
    }

    @Test
    fun comparisonSceneKeepsRunwayAndDistanceKindsSeparate() {
        val decoded = decode(fixtureJson)
        val compare = decoded.script.scenes.single { it.id == "film_compare" }
        val cards = compare.nodes.map { it.content }.filterIsInstance<MotionNodeContent.StatCard>()
        assertEquals(setOf("runway-strip", "great-circle"), cards.map { it.method }.toSet())
        assertEquals(3700, cards.single { it.method == "runway-strip" }.value)
        assertEquals("m", cards.single { it.method == "runway-strip" }.unit)
        assertEquals(811, cards.single { it.method == "great-circle" }.value)
        assertEquals("km", cards.single { it.method == "great-circle" }.unit)

        val comparison = assertIs<MotionRunwayComparisonOutcome.Valid>(
            MotionRunwayComparisonEngine.compare(
                MotionRunwayComparisonInput(
                    comparisonId = "cmp-syn-film",
                    runway = MotionRunwayMeasure(
                        "SYN-AP-A", "syn-rwy-09-27", "synthetic-1", 3_700.0, MotionVerificationStatus.SYNTHETIC_FIXTURE,
                    ),
                    distance = MotionDistanceMeasure(
                        routeId = "syn_r10",
                        originAirportId = "SYN-AP-A",
                        destinationAirportId = "SYN-AP-B",
                        sourceEdition = "synthetic-1",
                        distanceMeters = 400.0,
                        kind = MotionDistanceKind.ENDPOINT_GREAT_CIRCLE,
                        verification = MotionVerificationStatus.SYNTHETIC_FIXTURE,
                    ),
                ),
            ),
        ).comparison
        assertEquals(9.25, comparison.exactRatio)
    }

    private fun decode(json: String) =
        assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(json))

    private fun sceneIdFor(frame: Int): String = when (frame) {
        in 0 until 180 -> "film_hook"
        in 180 until 360 -> "film_compare"
        in 2520 until 2700 -> "film_end_hold"
        else -> {
            val slot = (frame - 360) / 216
            "rank_${(10 - slot).toString().padStart(2, '0')}"
        }
    }

    private fun JsonObject.contextRef() = getValue("context").jsonObject.getValue("ref").jsonPrimitive.content

    private fun JsonObject.sceneIds() = getValue("scenes").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
}
