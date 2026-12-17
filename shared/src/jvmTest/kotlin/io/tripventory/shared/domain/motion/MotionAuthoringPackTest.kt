package io.tripventory.shared.domain.motion

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
}
