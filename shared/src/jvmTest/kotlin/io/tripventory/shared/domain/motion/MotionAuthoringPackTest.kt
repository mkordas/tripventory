package io.tripventory.shared.domain.motion

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

class MotionAuthoringPackTest {
    private val packDirectory = File("../docs/api/motion")

    @Test
    fun publishedPackMatchesTheAuthoringContract() {
        val targets = mapOf(
            "motionscript-v2.schema.json" to MotionAuthoringPack.schemaJson(),
            "capabilities.json" to MotionAuthoringPack.capabilitiesJson(),
        )
        for ((name, generated) in targets) {
            val file = packDirectory.resolve(name)
            if (System.getenv("TRIPVENTORY_REGENERATE_MOTION_PACK") == "1") {
                val formatted = Json { prettyPrint = true }.encodeToString(Json.parseToJsonElement(generated))
                file.writeText(formatted + "\n")
            }
            assertEquals(Json.parseToJsonElement(generated), Json.parseToJsonElement(file.readText()), "Regenerate $name")
        }
    }

    @Test
    fun publishedEditorialExampleDecodesAndCanSeekThroughItsFade() {
        val example = packDirectory.resolve("editorial.motion.json").readText()
        val result = assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(example))
        assertEquals(2700, result.timeline.totalFrames)
        assertEquals(
            listOf("countdown_opening", "countdown_final_pairs"),
            result.timeline.frameStateAt(890).map { it.sceneId },
        )
        assertEquals(listOf("countdown_final_pairs"), result.timeline.frameStateAt(930).map { it.sceneId })
        assertEquals(listOf("end_hold"), result.timeline.frameStateAt(1800).map { it.sceneId })
        val canonical = assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(result.canonicalJson))
        assertEquals(result.hash, canonical.hash)
    }

    @Test
    fun publishedEditorialExampleContainsTheRankedRouteContract() {
        val example = packDirectory.resolve("editorial.motion.json").readText()
        val result = assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(example))
        val routes = result.script.scenes
            .flatMap { scene -> scene.nodes }
            .mapNotNull { (it.content as? MotionNodeContent.RankedRouteMap)?.routes }
            .flatMap { it.toList() }
            .distinctBy { it.id }

        assertEquals(MotionCompositionLimits.CAPABILITY_VERSION, result.script.capabilityVersion)
        assertEquals(10, routes.size)
        assertEquals((1..10).toSet(), routes.map { it.rank }.toSet())
        assertEquals(9452, routes.filter { it.tieGroup == "top-distance" }.map { it.distanceKm }.distinct().single())
        assertEquals(2, routes.count { it.tieGroup == "top-distance" })
    }

    @Test
    fun finalRankBadgesKeepTheirOwnStripBetweenMapAndStatistics() {
        val example = packDirectory.resolve("editorial.motion.json").readText()
        val result = assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(example))
        val finalPairs = result.script.scenes.single { it.id == "countdown_final_pairs" }
        val map = assertNotNull(finalPairs.nodes.single { it.content is MotionNodeContent.RankedRouteMap }.placement)
        val badges = finalPairs.nodes.filter { it.content is MotionNodeContent.RankBadge }
            .map { assertNotNull(it.placement, it.id) }.sortedBy { it.x }
        val firstStatistic = finalPairs.nodes
            .filter { it.content is MotionNodeContent.StatCard || it.content is MotionNodeContent.Comparison }
            .minOf { assertNotNull(it.placement, it.id).y }

        assertEquals(4, badges.size)
        assertTrue(badges.all { it.y > map.y + map.height && it.y + it.height < firstStatistic })
        assertTrue(badges.zipWithNext().all { (left, right) -> left.x + left.width < right.x })
    }

    @Test
    fun exampleNeverOverlapsCardsInTheSameSlot() {
        val example = packDirectory.resolve("editorial.motion.json").readText()
        val result = assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(example))
        result.script.scenes.forEach { scene ->
            val cards = scene.nodes.filter { it.content is MotionNodeContent.StatCard }
            cards.groupBy { it.placement }.values.forEach { slot ->
                slot.sortedBy { it.startFrame }.zipWithNext().forEach { (first, next) ->
                    assertTrue((first.endFrame ?: scene.frames) <= next.startFrame, "${first.id} covers ${next.id}")
                }
            }
        }
    }

    @Test
    fun terminalFrameMustFitAncestorsAndCannotAssertFalseEquality() {
        val example = packDirectory.resolve("editorial.motion.json").readText()
        val source = assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(example)).script
        val group = MotionNode("outer", MotionNodeContent.Group(), placement = MotionPlacement(1000, 1000), endFrame = 100)
        val counter = MotionNode(
            "count", MotionNodeContent.Counter(MotionCounterValue(200, 50, 50)),
            parentId = group.id, placement = MotionPlacement(500, 300),
        )
        fun decode(nodes: List<MotionNode>) = MotionScriptDecoder.decodeVersioned(
            MotionCanonical.toCanonicalJson(source.copy(scenes = listOf(MotionCompositionScene("fixture", 600, nodes = nodes)))),
        )
        val terminal = assertIs<MotionDocumentResult.Failure>(decode(listOf(group, counter)))
        assertTrue(terminal.errors.any { it.code == MotionErrorCode.INVALID_INTERVAL && it.path.endsWith(".content") })
        assertIs<MotionDocumentResult.Composition>(decode(listOf(group.copy(endFrame = 101), counter)))

        val route = MotionRankedRoute(
            id = "route", rank = 1, distanceKm = 100, originLabel = "Origin", destinationLabel = "Destination",
            origin = MotionGeoCoordinate(0, 0), destination = MotionGeoCoordinate(0, 1_000_000),
            startFrame = 50, durationFrames = 50,
        )
        val map = counter.copy(content = MotionNodeContent.RankedRouteMap(listOf("FR"), listOf(route)))
        val incompleteRoute = assertIs<MotionDocumentResult.Failure>(decode(listOf(group, map)))
        assertTrue(incompleteRoute.errors.any { it.path.endsWith(".routes[0]") && it.code == MotionErrorCode.INVALID_INTERVAL })
        assertIs<MotionDocumentResult.Composition>(decode(listOf(group.copy(endFrame = 101), map)))

        val falseEqual = counter.copy(
            parentId = null, content = MotionNodeContent.Comparison(
                MotionCounterValue(100, 1, 59, "km"), MotionCounterValue(200, 1, 59, "km"), "motion.compare.tie",
            ),
        )
        val invalidTie = assertIs<MotionDocumentResult.Failure>(decode(listOf(falseEqual)))
        assertTrue(invalidTie.errors.any { it.path.endsWith(".equalityKey") })
    }
}
